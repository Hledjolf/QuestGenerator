package questgenerator.run;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import questgenerator.json.Json;
import questgenerator.model.Binding;
import questgenerator.model.Condition;
import questgenerator.model.Count;
import questgenerator.model.Node;
import questgenerator.model.Quest;
import questgenerator.model.Step;

/**
 * The core's {@link Host}: every decision about what a quest does in the world, made here and carried out through a
 * {@link Game}. The adapter reads the game and acts on it; this class decides which alias fills how, where things
 * spawn, what's put back at cleanup, who's told what, and when to try again.
 *
 * <p>Its parts: {@link Searches} (aliases a map provider fills, routes, markers and words), {@link Placing}
 * ({@code place_block}, chest fills, cleanup), {@link Giving} (rewards, boons and effects), {@link Lights}
 * ({@code highlight} and the trail), {@link Banners}, {@link Performs} (verbs on blocks), {@link BusEvents} (other mods'
 * events), {@link Commands} and {@link Drops}. Call {@link #sweep} once a second, on the world thread.
 */
public final class Director implements Host {
    /** QuestGenerator's own mod id: its samples, and its own marker owners. */
    public static final String OWN_MOD = "Hledjolf:QuestGenerator";

    final Game game;
    private volatile Engine engine;
    final Searches searches = new Searches(this);
    final Placing placing = new Placing(this);
    final Giving giving = new Giving(this);
    final Lights lights = new Lights(this);
    final Banners banners = new Banners(this);
    final Roles roles = new Roles(this);
    final Spawners spawners = new Spawners(this);
    final Performs performs = new Performs(this);
    final BusEvents busEvents = new BusEvents(this);
    final Commands commands = new Commands(this);
    final Drops drops = new Drops(this);

    public Director(Game game) {
        this.game = game;
    }

    /** The engine this host serves (set at boot and at each reload). */
    public void attach(Engine e) {
        this.engine = e;
    }

    Engine engine() {
        return engine;
    }

    /** Once a second: what waits on chunks loading, players coming back, or a map provider answering. */
    public void sweep() {
        placing.sweep();
        giving.sweep();
        searches.sweep();
        lights.sweep();
        settle();
        spawners.sweep();
        busEvents.sweep();
        performs.sweep();
        commands.sweep();
        drops.sweep();
    }

    // ---- time and players ---------------------------------------------------------------------------------

    @Override
    public long now() {
        return game.now();
    }

    @Override
    public long gameNow() {
        return game.gameNow();
    }

    @Override
    public List<String> online() {
        return game.online();
    }

    @Override
    public Set<String> engines() {
        return game.engines();
    }

    @Override
    public boolean hintsOn(String player) {
        return game.setting("hints");
    }

    @Override
    public boolean playtests() {
        return game.setting("playtests");
    }

    /**
     * The size of a quest's gifts: its zone and band, or zone 1 and {@code errand} for a showcase quest, whatever it
     * says (showcase.md). Null when the quest has no band (a silent quest without rewards).
     */
    static Game.Gifts.Size sizeOf(questgenerator.model.Quest q) {
        if (q.showcase() != null) return new Game.Gifts.Size(1, "errand");
        return q.band() == null ? null : new Game.Gifts.Size(Math.max(1, q.zone()), q.band());
    }

    /** A mod's showcase quests are switched on and off together (3.8). */
    @Override
    public boolean questOn(Quest q) {
        return q.showcase() == null || game.showcase(q.mod());
    }

    @Override
    public void news(News n) {
        game.event(n.type(), Json.writeLine(n.payload()), n.player());
    }

    /** Operators' per-quest reward switches come with Mod Settings Manager's lists; on until then. */
    public boolean rewardsOn(Quest q) {
        return true;
    }

    @Override
    public boolean ownUse(String block) {
        return block != null && game.ownUse(block);
    }

    @Override
    public Tri installed(String mod) {
        return mod == null ? Tri.UNKNOWN : game.installed(mod);
    }

    /**
     * A shared condition, as JSON. The engine resolved an alias subject into {@code subject} and dropped the field;
     * a subject left in the condition (a placeholder, an id) is the library's to resolve (quest-format.md 11.1).
     */
    @Override
    public Tri condition(Condition c, String subject) {
        return condition(c, subject, null);
    }

    @Override
    public Tri condition(Condition c, String subject, Pos here) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("type", c.type());
        json.putAll(c.fields());
        try {
            return here == null ? game.condition(Json.write(json), subject) : game.condition(Json.write(json), subject, here);
        } catch (RuntimeException e) {
            return Tri.UNKNOWN;
        }
    }

    // ---- things -------------------------------------------------------------------------------------------

    static Binding.ThingBinding thingOf(Instance in, String thing) {
        return in.binding == null || thing == null ? null : in.binding.things().get(thing);
    }

    @Override
    public boolean thingMatches(Instance in, String thing, String gameId) {
        return Things.isThing(thingOf(in, thing), gameId, game::hasTag);
    }

    @Override
    public long held(Instance in, String player, String thing) {
        Binding.ThingBinding b = thingOf(in, thing);
        if (b == null) return -1;
        return game.count(player, id -> Things.isThing(b, id, game::hasTag));
    }

    @Override
    public String itemOf(Instance in, String thing) {
        Binding.ThingBinding b = thingOf(in, thing);
        return b == null ? null : b.item();
    }

    // ---- places -------------------------------------------------------------------------------------------

    /** How far past its offset a spot set off across the ground may be looked for, to stand on it. */
    static final double SETTLE_WITHIN = 4;
    /** Beyond this offset the ground is looked for around the spot itself, not walked to from the anchor. */
    static final double SETTLE_NEAR = 32;
    /** How long a spot waits for its area to load before it's taken as written. */
    static final long SETTLE_WAIT_MILLIS = 30_000;
    /** How often that area is asked to load. */
    static final long SETTLE_ASK_MILLIS = 5_000;

    /** A spot set off from {@code base}, waiting for its area to load so that it can stand on the ground. */
    private record Settling(Instance in, String alias, Pos base, double[] off, long since, long[] asked) {}

    /** The world a run is in: the one it started in, or the default one (a quest for the whole server). */
    String runWorld(Instance in) {
        return in != null && in.world != null ? in.world : game.defaultWorld();
    }

    /** Worlds that weren't there at the last look: since when. */
    private final Map<String, Long> missing = new LinkedHashMap<>();
    /** How long a world must have been missing before it counts as gone. */
    private static final long GONE_AFTER_MILLIS = 10_000;

    @Override
    public boolean worldGone(String world) {
        if (world == null || game.hasWorld(world)) {
            missing.remove(world);
            return false;
        }
        long since = missing.computeIfAbsent(world, w -> game.millis());
        return game.millis() - since >= GONE_AFTER_MILLIS && game.worldGone(world);
    }

    /** {@code world-spawn}: the spawn of the run's own world; null while it isn't known. */
    Pos spawn(Instance in) {
        return game.worldSpawn(runWorld(in));
    }

    /**
     * An alias that can't be filled yet because the game hasn't said something about another world (its spawn, who
     * stands there): it's tried again at each tick, and counts as still filling until then. A world that isn't
     * running is never waited for.
     */
    void await(Instance in, String alias, String what) {
        if (!game.hasWorld(runWorld(in))) {
            log(in, "alias " + alias + ": the world " + runWorld(in) + " isn't running");
            return;
        }
        if (settling.putIfAbsent(settlingKey(in, alias), new Settling(in, alias, null, null, game.millis(), new long[1])) == null) {
            log(in, "alias " + alias + ": waits for " + what);
        }
    }

    /** Tries an awaited alias again; one that hasn't filled in time is given up. */
    private void retry(String key, Settling s) {
        Instance in = s.in();
        settling.remove(key);
        if (in.alias(s.alias()) != null) return;
        String v = fill(in, s.alias(), in.aliasNode(s.alias()));
        if (v != null) {
            in.fillAlias(s.alias(), v);
            log(in, "alias " + s.alias() + " = " + v);
            refilled(in);
            return;
        }
        Settling again = settling.get(key);
        if (again == null || again.base() != null) return; // found nothing, or waits for its area now
        if (game.millis() - s.since() < SETTLE_WAIT_MILLIS) {
            settling.put(key, s);
            return;
        }
        settling.remove(key);
        log(in, "alias " + s.alias() + ": gave up waiting");
        refilled(in);
    }

    private final Map<String, Settling> settling = new LinkedHashMap<>();

    private static String settlingKey(Instance in, String alias) {
        return in.id + "|" + alias;
    }

    /** Whether a spot is still waiting for its area to load. */
    boolean settling(Instance in, String alias) {
        return settling.containsKey(settlingKey(in, alias));
    }

    /** Where a spot set off across the ground stands: the nearest ground a player can walk to; null while its area isn't loaded. */
    private Pos ground(Pos base, double[] off) {
        Pos to = base.plus(off[0], off[1], off[2]);
        int y = Math.max(0, Math.min(319, (int) Math.floor(to.y())));
        if (game.block(to.world(), (int) Math.floor(to.x()), y, (int) Math.floor(to.z())) == null) return null;
        double far = Math.hypot(off[0], off[2]);
        boolean near = far <= SETTLE_NEAR;
        Pos from = near ? base : new Pos(to.world(), to.x(), game.groundY(to.world(), to.x(), to.z(), to.y()), to.z());
        Pos p = game.standing(from, to.x(), to.z(), (near ? far : 0) + SETTLE_WITHIN);
        return p == null ? to : p;
    }

    /** Spots whose area has loaded since; one that hasn't in time is taken as written. */
    private void settle() {
        for (Map.Entry<String, Settling> e : List.copyOf(settling.entrySet())) {
            Settling s = e.getValue();
            if (!s.in().running()) {
                settling.remove(e.getKey());
                continue;
            }
            if (s.base() == null) {
                retry(e.getKey(), s);
                continue;
            }
            Pos p = ground(s.base(), s.off());
            long now = game.millis();
            if (p == null && now - s.since() < SETTLE_WAIT_MILLIS) {
                Pos to = s.base().plus(s.off()[0], s.off()[1], s.off()[2]);
                if (now - s.asked()[0] >= SETTLE_ASK_MILLIS) {
                    s.asked()[0] = now;
                    game.loadChunk(to.world(), (int) Math.floor(to.x()), (int) Math.floor(to.y()), (int) Math.floor(to.z()));
                }
                continue;
            }
            settling.remove(e.getKey());
            if (p == null) {
                p = s.base().plus(s.off()[0], s.off()[1], s.off()[2]);
                log(s.in(), "alias " + s.alias() + ": its area didn't load in time, so it isn't put on the ground");
            }
            s.in().fillAlias(s.alias(), p.text());
            log(s.in(), "alias " + s.alias() + " = " + p.text());
            refilled(s.in());
        }
    }

    /** {@code otherwise} (1.2): fills an alias whose first definition found nothing from its second. False when it can't. */
    private boolean fallBack(Instance in, String name) {
        if (!(in.quest.aliases().get(name).fields().get("otherwise") instanceof Node second)) return false;
        in.useOtherwise(name, true);
        String v = fill(in, name, second);
        if (v != null) {
            in.fillAlias(name, v);
            log(in, "alias " + name + " = " + v + " (otherwise)");
            return true;
        }
        if (settling(in, name)) return true;
        in.useOtherwise(name, false);
        return false;
    }

    @Override
    public boolean otherwise(Instance in, String alias) {
        searches.drop(in, alias);
        if (!fallBack(in, alias)) return false;
        if (in.alias(alias) != null) refilled(in);
        return true;
    }

    /** Fills an alias again from the start, as when the quest began (a lost block's {@code rebind}). */
    void fillAgain(Instance in, String alias) {
        searches.drop(in, alias);
        settling.remove(settlingKey(in, alias));
        in.emptyAlias(alias);
        log(in, "alias " + alias + " is filled again");
        refilled(in);
    }

    /** Where an alias is now: a stored position, a route's node, or its entity's position (an NPC, a player). */
    Pos where(Instance in, String alias) {
        if (alias == null) return null;
        // An area stands where its centre does now: placing a block there may have moved the spot to the ground.
        questgenerator.model.Node shape = in.quest.aliases().get(alias);
        if (shape != null && "area".equals(shape.type()) && shape.text("centre") != null && !alias.equals(shape.text("centre"))) {
            Pos c = where(in, shape.text("centre"));
            if (c != null) return c;
        }
        String v = in.alias(alias);
        int dot = alias.lastIndexOf('.');
        String r = v == null && dot > 0 ? in.alias(alias.substring(0, dot)) : null;
        if (r != null && r.startsWith(Routes.ROUTE)) return searches.routeNode(in, alias.substring(0, dot), r, alias.substring(dot + 1));
        if (v != null && v.startsWith(Routes.ROUTE)) return searches.routeNode(in, alias, v, "last");
        if (v == null) return null;
        Pos p = Pos.parse(v);
        return p != null ? p : game.entityPos(v);
    }

    @Override
    public double[] position(Instance in, String alias) {
        Pos p = where(in, alias);
        return p == null ? null : p.xyz();
    }

    @Override
    public Pos aliasPlace(Instance in, String alias) {
        return where(in, alias);
    }

    @Override
    public String worldOf(String player) {
        Pos p = player == null ? null : game.entityPos(player);
        return p == null ? null : p.world();
    }

    @Override
    public String homeWorld() {
        return game.defaultWorld();
    }

    @Override
    public String placeOf(String player, double[] pos) {
        if (pos == null || pos.length < 3) return null;
        Pos me = game.entityPos(player);
        String world = me != null ? me.world() : game.defaultWorld();
        return world == null ? null : new Pos(world, pos[0], pos[1], pos[2]).text();
    }

    @Override
    public double[] playerPosition(String player) {
        Pos p = game.entityPos(player);
        return p == null ? null : p.xyz();
    }

    @Override
    public Tri near(Instance in, String alias, double[] pos, long within) {
        if (pos == null) return Tri.UNKNOWN;
        Pos p = where(in, alias);
        if (p == null) return Tri.UNKNOWN;
        return Tri.of(p.distance(pos) <= within);
    }

    /** Whether an event happened in another world than an alias is in (false while either isn't known). */
    private boolean elsewhere(Instance in, String alias, Event e) {
        Pos p = where(in, alias);
        String there = p == null ? null : e.world() != null ? e.world() : worldOf(e.player());
        return there != null && !there.equals(p.world());
    }

    @Override
    public Tri near(Instance in, String alias, Event e, long within) {
        return e.pos() != null && elsewhere(in, alias, e) ? Tri.FALSE : near(in, alias, e.pos(), within);
    }

    @Override
    public Tri inArea(Instance in, String area, Event e) {
        return e.pos() != null && elsewhere(in, area, e) ? Tri.FALSE : inArea(in, area, e.pos());
    }

    @Override
    public Tri nearPlace(Instance in, String at, String entity, long within) {
        Pos p = at != null && at.indexOf('/') >= 0 ? null : where(in, at);
        boolean registered = at != null && at.indexOf('/') >= 0;
        if (p == null && !registered || registered && engine != null && engine.place(at) == null) return Tri.FALSE;
        Pos me = game.entityPos(entity);
        if (me == null) return Tri.UNKNOWN;
        if (registered) p = place(in, at, me.world()); // the one in the world they're in
        if (p == null) return Tri.FALSE;
        return Tri.of(me.world().equals(p.world()) && me.distance(p.xyz()) <= within);
    }

    @Override
    public Tri inArea(Instance in, String area, double[] pos) {
        Node a = in.quest.aliases().get(area);
        Pos c = a == null ? null : where(in, area);
        if (c == null || pos == null) return Tri.UNKNOWN;
        return Tri.of(Things.inside(a, c, pos));
    }

    @Override
    public int routeNodes(Instance in, String route) {
        return Routes.count(in.alias(route));
    }

    // ---- filling aliases ----------------------------------------------------------------------------------

    /** Fills the aliases a new instance can fill now: locations, areas, the starter, NPCs it spawns. */
    @Override
    public void starting(Instance in) {
        Map<String, Node> aliases = in.quest.aliases();
        for (int pass = 0; pass < 3; pass++) {
            for (Map.Entry<String, Node> e : aliases.entrySet()) {
                if (in.alias(e.getKey()) != null) continue;
                String v = fill(in, e.getKey(), e.getValue());
                if (v != null) {
                    in.fillAlias(e.getKey(), v);
                    log(in, "alias " + e.getKey() + " = " + v);
                } else if (e.getValue().fields().get("otherwise") != null && fillState(in, e.getKey()) == Tri.FALSE) {
                    fallBack(in, e.getKey());
                }
            }
        }
        for (Map.Entry<String, Node> e : aliases.entrySet()) {
            Node n = e.getValue();
            // A giver alias fills when the player reaches the giver; an optional one may stay empty.
            if (in.alias(e.getKey()) == null && !n.flag("optional") && !"giver".equals(n.text("fill")) && fillState(in, e.getKey()) != Tri.UNKNOWN) {
                log(in, "alias " + e.getKey() + " couldn't be filled (" + n.type() + ")");
            }
        }
    }

    /** Fills what a map provider has just answered for leans on (aliases anchored on it, routes to it). */
    void refilled(Instance in) {
        starting(in);
    }

    private String fill(Instance in, String name, Node a) {
        switch (a.type()) {
            case "player" -> {
                return in.starter;
            }
            case "location" -> {
                Pos base = switch (String.valueOf(a.text("anchor"))) {
                    case "player" -> in.starter == null ? null : game.entityPos(in.starter);
                    case "alias" -> where(in, a.text("of"));
                    case "place" -> place(in, a.text("place"), a.text("world") != null ? a.text("world") : in.world);
                    case "site", "prefab", "nearest" -> {
                        searches.find(in, name, a);
                        yield null; // filled when the map provider answers (sweep)
                    }
                    default -> {
                        Pos s = spawn(in);
                        if (s == null) await(in, name, "the spawn of the world " + runWorld(in));
                        yield s;
                    }
                };
                if (base == null || settling(in, name)) return null;
                double[] off = Things.offset(a);
                // A spot set off across the ground from a player or a place is one they can walk to, not inside a hill.
                boolean across = "player".equals(a.text("anchor")) || "place".equals(a.text("anchor"));
                if (across && off[1] == 0 && (off[0] != 0 || off[2] != 0)) {
                    Pos p = ground(base, off);
                    if (p != null) return p.text();
                    settling.put(settlingKey(in, name), new Settling(in, name, base, off, game.millis(), new long[1]));
                    log(in, "alias " + name + ": waits for its area to load, to stand on the ground");
                    return null;
                }
                return base.plus(off[0], off[1], off[2]).text();
            }
            case "area" -> {
                Pos c = where(in, a.text("centre"));
                return c == null ? null : c.text();
            }
            case "route" -> {
                if ("halsmapper".equals(a.text("fill"))) searches.route(in, name, a);
                return null;
            }
            case "npc" -> {
                if ("nearest".equals(a.text("fill"))) return nearestNpc(in, name, a);
                if (!"spawn".equals(a.text("fill"))) return null; // giver: when the player reaches the giver
                String at = a.text("at");
                Pos p = spot(in, name, at);
                if (p == null) return null;
                String role = Things.role(thingOf(in, a.text("thing")));
                String id = role == null ? null : spawnNpc(role, p, a.whole("within") == null ? 0 : a.whole("within"), in);
                if (id == null) log(in, "alias " + name + ": no NPC spawned (role " + role + ")");
                // fill: spawn gets a nameplate: a giver of its role's name, or the role's own.
                else game.nameplate(id, giverName(role));
                return id;
            }
            default -> {
                return null;
            }
        }
    }

    /** Where an {@code npc} alias's {@code at} is (the run's world's spawn without one), or null, waited for if it's only not known yet. */
    private Pos spot(Instance in, String name, String at) {
        if (at != null && !"world-spawn".equals(at)) return where(in, at);
        Pos p = spawn(in);
        if (p == null) await(in, name, "the spawn of the world " + runWorld(in));
        return p;
    }

    /**
     * {@code fill: nearest} on an {@code npc} alias (quest-format.md 6.3): the nearest existing NPC within
     * {@code within} (default 16) of {@code at} whose role fits the thing. With {@code exclusive} (the default), one
     * already cast in another running instance is passed over. Null when none is found.
     */
    private String nearestNpc(Instance in, String name, Node a) {
        String at = a.text("at");
        Pos p = spot(in, name, at);
        if (p == null) return null;
        long within = a.whole("within") == null ? 16 : a.whole("within");
        boolean exclusive = !Boolean.FALSE.equals(a.fields().get("exclusive"));
        List<Instance> others = engine == null ? List.of() : engine.running();
        List<String[]> near;
        try {
            near = game.npcsNear(p, within);
        } catch (RuntimeException e) {
            log(in, "alias " + name + ": the NPC search failed: " + e);
            return null;
        }
        if (near == null) {
            // Another world answers a moment later; the default one has nothing more to say.
            if (!p.world().equals(game.defaultWorld())) await(in, name, "who stands near " + p.text());
            return null;
        }
        for (String[] npc : near) {
            if (npc[1] == null || !thingMatches(in, a.text("thing"), npc[1])) continue;
            String id = npc[0];
            if (exclusive && others.stream().anyMatch(o -> o != in && o.aliasOf(id) != null)) continue;
            log(in, "alias " + name + ": the nearest " + npc[1] + ", " + id);
            return id;
        }
        return null;
    }

    /**
     * A place: another mod's registered one (a qualified name) in the world {@code from}, or, with none given, in the
     * default world or wherever it stands; or one from the quest's binding, in the run's world unless it names one.
     */
    private Pos place(Instance in, String place, String from) {
        String world = game.defaultWorld() == null ? "default" : game.defaultWorld();
        if (place != null && place.indexOf('/') >= 0) {
            Engine.Place r = engine == null ? null : from == null ? engine.place(place) : engine.place(place, from);
            return r == null ? null : new Pos(r.world() != null ? r.world() : world, r.x(), r.y(), r.z());
        }
        Binding.Place p = in.binding == null || place == null ? null : in.binding.places().get(place);
        if (p == null || p.at().size() != 3) return null;
        return new Pos(p.world() != null ? p.world() : runWorld(in) != null ? runWorld(in) : world, p.at().get(0), p.at().get(1), p.at().get(2));
    }

    @Override
    public Tri fillState(Instance in, String alias) {
        return searches.fillState(in, alias, 0);
    }

    @Override
    public void refill(Instance in, String alias) {
        searches.refill(in, alias);
        // A spot that was waiting for its area to load, or for its world to say where players spawn, when the server stopped.
        Node a = in.quest.aliases().get(alias);
        String anchor = a == null || !"location".equals(a.type()) ? null : a.text("anchor");
        if (in.alias(alias) != null || !"player".equals(anchor) && !"place".equals(anchor) && !"world-spawn".equals(anchor)) return;
        String v = fill(in, alias, a);
        if (v != null) in.fillAlias(alias, v);
    }

    // ---- other mods' reports -------------------------------------------------------------------------------

    /** An event on the server's event bus, of a type the game was asked to listen to. On the world thread. */
    public void heard(String type, String world, Map<String, Object> payload) {
        busEvents.heard(type, world, payload);
    }

    /** A player did a bound verb. On the world thread, after the mod that reports it is done. */
    public void performed(String handle, String player) {
        performs.completed(handle, player);
    }

    /** A bound block is gone ({@link Performs#lost}). On the world thread, after the mod that reports it is done. */
    public void blockLost(String handle, String player, String reason, String type, int facing) {
        performs.lost(handle, player, reason, type, facing);
    }

    static final String WRONG_NPC = "questgenerator.turn_in.wrong";

    /**
     * A player used an NPC with an item in their hand that a quest wants handed to another: they're told so. The NPC's
     * own dialogue opens as ever.
     */
    public void wrongHandOver(String player, String npc) {
        String item = engine == null || npc == null ? null : game.inHand(player);
        if (item == null) return;
        for (Instance in : engine.running()) {
            String meant = in.meantFor(player, npc, item);
            if (meant == null) continue;
            String name = speaker(in, meant);
            game.say(player, null, WRONG_NPC, t -> Text.fill(t, k -> "npc".equals(k) ? name : null));
            return;
        }
    }

    /** A quest item a player had, still needs and hasn't got: its name in the quest, and in words. */
    public record Lost(String item, String name) {}

    @Override
    public List<Lost> lost(Instance in, String player) {
        List<Lost> out = new ArrayList<>();
        if (in.test || game.gifts() == null) return out;
        for (questgenerator.model.Quest.QuestItem q : in.quest.items().values()) {
            if (q.kit() == null || !"reissue".equals(q.reobtain()) || !in.hadItems.contains(q.name() + "|" + player)) continue;
            if (in.stillNeeds(q.thing(), player) == 0 || held(in, player, q.thing()) != 0) continue;
            String id = itemOf(in, q.thing());
            out.add(new Lost(q.name(), id == null ? q.name() : game.itemName(player, id)));
        }
        return out;
    }

    /** "I lost my ...": the item's kit again. What came of it is returned when it's known at once, else told in chat. */
    @Override
    public String giveLost(Instance in, String player, String item) {
        return giveLost(in, player, item, true);
    }

    @Override
    public String giveLost(Instance in, String player, String item, boolean look) {
        Lost l = null;
        for (Lost x : lost(in, player)) {
            if (x.item().equals(item)) l = x;
        }
        if (l == null) return text(player, "questgenerator.log.not_lost");
        String name = l.name();
        String key = item + "|" + player;
        if (look && looksFirst(in) && !in.pointed.contains(key)) {
            // runs.md 5: on Easy, the first press looks where the item left the bag; a second one gives it again.
            in.pointed.add(key);
            Game.ItemSpot spot = lookFor(in, player, in.quest.items().get(item));
            if (spot != null) {
                lights.point(in, key, player, spot.at());
                log(in, player + "'s lost " + item + " is " + (spot.container() == null ? "on the ground" : "in " + spot.container()) + " at " + spot.at().text());
                String container = spot.container() == null ? null : game.itemName(player, spot.container());
                return Text.fill(text(player, container == null ? "questgenerator.log.lost_on_ground" : "questgenerator.log.lost_in_container"),
                        k -> "item".equals(k) ? name : "container".equals(k) ? container : null);
            }
        }
        boolean[] returned = {false};
        String[] answer = {null};
        giving.reissue(in, in.quest.items().get(item), player, problem -> {
            String line = text(player, problem == null ? "questgenerator.log.given_again" : "questgenerator.log.not_given_again");
            String said = Text.fill(line, k -> "item".equals(k) ? name : "why".equals(k) ? problem : null);
            if (returned[0]) game.chat(player, said);
            else answer[0] = said;
        });
        returned[0] = true;
        return answer[0] != null ? answer[0] : Text.fill(text(player, "questgenerator.log.asked_again"), k -> "item".equals(k) ? name : null);
    }

    /** How far from where it left the bag a lost item is looked for, in blocks. */
    static final double LOOK_WITHIN = 8;

    /** Whether "I lost my ..." looks for the item before giving it again: on Easy, and in a quest without modes. */
    static boolean looksFirst(Instance in) {
        return in.mode == null || "easy".equals(in.mode);
    }

    /** Where a lost quest item is now, near where it left the player's bag (or the player, if that wasn't seen). */
    private Game.ItemSpot lookFor(Instance in, String player, questgenerator.model.Quest.QuestItem q) {
        String id = q == null ? null : itemOf(in, q.thing());
        if (id == null) return null;
        String at = in.lostAt.get(q.name() + "|" + player);
        Pos near = at != null ? Pos.parse(at) : game.entityPos(player);
        return near == null ? null : game.findItem(id, near, LOOK_WITHIN);
    }

    @Override
    public String placeOf(String player) {
        Pos p = game.entityPos(player);
        return p == null ? null : p.text();
    }

    /** The server is stopping: takes out what isn't saved. */
    public void stopping() {
        drops.clear();
    }

    @Override
    public String gaveUpLine(Instance in, String alias) {
        return searches.notMapped(in, alias, 0) ? Searches.NOT_MAPPED_LINE : null;
    }

    // ---- spawning -----------------------------------------------------------------------------------------

    /** How far from its spot a placed giver may stand, to find ground reachable on foot (quest-format.md 9, place). */
    public static final double GIVER_WITHIN = 8;

    private String spawnNpc(String role, Pos at, long within, Instance in) {
        if (!game.roleLoaded(role)) {
            log(in, "NPC role " + role + " isn't loaded");
            return null;
        }
        double[] xz = Things.scatter(in, at, within);
        String id = game.spawnNpc(role, at, xz[0], xz[1], within);
        // A quest-spawned NPC of a giver's role is a giver too: keywords near it, and trigger: approach.
        if (id != null) {
            game.spawned(id, role);
            // Where it stood, against where it was wanted: an NPC nobody can find is in a bad spot, or has gone.
            Pos stood = game.entityPos(id);
            log(in, "spawned " + role + " " + id + " at " + (stood == null ? "an unknown place" : stood.text()) + ", wanted " + Math.round(xz[0]) + "," + Math.round(xz[1])
                    + (game.onFoot(at, xz[0], xz[1], within) ? " (reachable on foot)" : " (the surface: nowhere reachable on foot)"));
        }
        return id;
    }

    /** The {@code name} of a giver whose NPC is this role, or null (then the role's own name is used). */
    String giverName(String role) {
        Engine e = engine;
        if (e == null || role == null) return null;
        for (questgenerator.model.Giver g : e.talks().givers().values()) {
            if (role.equals(g.npc().get(e.game())) && g.name() != null) return g.name();
        }
        return null;
    }

    private void spawnItems(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        Binding.ThingBinding b = thingOf(in, n.text("thing"));
        String area = n.text("in");
        Pos c = area == null ? spawn(in) : where(in, area);
        if (b == null || c == null) {
            log(in, "spawn_items " + n.text("id") + ": nothing spawned (" + (b == null ? "no binding for " + n.text("thing") : "no place") + ")");
            return;
        }
        double radius = Things.radius(area == null ? null : in.quest.aliases().get(area));
        String owner = !"owner".equals(n.text("protect")) ? null : a.player() != null ? a.player() : in.owner.player();
        int made = 0;
        for (long k = 0; k < a.count(); k++) {
            String item = Things.pickItem(in, b);
            if (item == null) break;
            double[] xz = Things.scatter(in, c, radius);
            String id = game.spawnItem(item, c, xz[0], xz[1], owner);
            if (id == null) continue;
            in.recordSpawn(n.text("id"), id);
            made++;
        }
        log(in, "spawn_items " + n.text("id") + ": " + made + " of " + a.count() + " near " + c.text());
    }

    private void spawnNpcs(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        String role = Things.role(thingOf(in, n.text("thing")));
        String at = n.text("at");
        if (at == null) {
            for (Map.Entry<String, Node> e : in.quest.aliases().entrySet()) {
                if ("location".equals(e.getValue().type())) {
                    at = e.getKey();
                    break;
                }
            }
        }
        Pos p = at == null ? spawn(in) : where(in, at);
        if (role == null || p == null) {
            log(in, "spawn_npcs " + n.text("id") + ": nothing spawned (" + (role == null ? "no role for " + n.text("thing") : "no place") + ")");
            return;
        }
        long within = n.whole("within") == null ? 8 : n.whole("within");
        int made = 0;
        for (long k = 0; k < a.count(); k++) {
            String id = spawnNpc(role, p, within, in);
            if (id == null) continue;
            in.recordSpawn(n.text("id"), id);
            made++;
        }
        log(in, "spawn_npcs " + n.text("id") + ": " + made + " of " + a.count() + " " + role + " near " + p.text());
    }

    private void despawn(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        List<String> refs = new ArrayList<>();
        if (n.flag("this") && a.self() != null) refs.add(a.self());
        if (n.text("alias") != null && in.alias(n.text("alias")) != null) refs.add(in.alias(n.text("alias")));
        List<String> groups = n.ids("spawns");
        for (Map.Entry<String, String> e : in.ledger().entrySet()) {
            if (groups.contains(e.getValue())) refs.add(e.getKey());
        }
        int there = 0;
        for (String r : refs) {
            if (game.entityPos(r) != null) there++;
            game.remove(r);
            in.forget(Roles.prefix(r));
            if (engine != null) engine.spawnGone(r);
        }
        log(in, "despawn: " + refs.size() + " (" + there + " found)");
    }

    private void take(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        Binding.ThingBinding b = thingOf(in, n.text("thing"));
        long want = n.fields().get("count") instanceof Long l ? l : n.fields().get("count") instanceof Count.Whole w ? w.value() : Long.MAX_VALUE;
        if (b == null) return;
        for (String player : a.to()) {
            long taken = game.take(player, id -> Things.isThing(b, id, game::hasTag), want);
            if (taken < 0) continue;
            log(in, "take_items " + n.text("thing") + " from " + game.name(player) + ": " + (want == Long.MAX_VALUE ? "all" : taken + " of " + want));
        }
    }

    // ---- actions ------------------------------------------------------------------------------------------

    @Override
    public void act(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        switch (n.type()) {
            case "say" -> {
                String who = n.text("npc");
                String speaker = who == null || "this".equals(who) ? null : speaker(in, who);
                tell(a.to().isEmpty() ? in.participants() : a.to(), speaker, n.text("line"), in, a.player());
            }
            case "message" -> {
                // style title or popup: a banner with an optional subtitle, and the line in chat.
                String style = n.text("style");
                Iterable<String> to = a.to().isEmpty() ? in.participants() : a.to();
                if ("title".equals(style) || "popup".equals(style)) {
                    for (String p : to) {
                        game.banner(p, n.text("line"), n.text("subtitle"), "title".equals(style) ? Game.Banner.MAJOR : Game.Banner.LIGHT, fill(in, p, a.player()));
                    }
                } else {
                    tell(to, null, n.text("line"), in, a.player());
                }
            }
            case "announce" -> tell(a.to().isEmpty() ? online() : a.to(), null, n.text("line"), in, a.player());
            case "spawn_items" -> spawnItems(a);
            case "spawn_npcs" -> spawnNpcs(a);
            case "despawn" -> despawn(a);
            case "take_items" -> take(a);
            case "give" -> giving.give(a);
            case "place_block" -> placing.place(a);
            case "marker" -> searches.marker(a);
            case "highlight" -> lights.add(a);
            case "describe" -> searches.describe(a);
            case "apply_effect" -> giving.applyEffect(a);
            case "remove_effect" -> giving.removeEffect(a);
            case "cure_effects" -> giving.cureEffects(a);
            case "swap_role" -> roles.swap(a);
            case "command", "run_macro" -> commands.run(a);
            case "hytale.set_game_flag" -> gameFlag(a);
            default -> log(in, n.type() + " at " + n.pointer() + ": not in this build yet, skipped");
        }
    }

    /** {@code hytale.set_game_flag}: sets a flag's level, or raises it to at least a level. Skipped on a game without them. */
    private void gameFlag(Action a) {
        Node n = a.action();
        String flag = n.text("flag");
        Long raise = n.whole("raise");
        long by = raise != null ? raise : n.whole("level") == null ? 1 : n.whole("level");
        String did = game.gameFlag(flag, by, raise != null);
        log(a.instance(), "game flag " + flag + ": " + (did == null ? "this game has none, skipped" : did));
    }

    @Override
    public void reward(Instance in, Step.Reward r, List<String> players) {
        giving.reward(in, r, players);
    }

    @Override
    public void wouldReward(Instance in, Step.Reward r, List<String> players) {
        for (String id : players) game.chat(id, "[Try it] The reward would be " + String.join(", ", r.kits()) + " (not given in a test).");
    }

    @Override
    public void started(Instance in) {
        banners.started(in);
    }

    @Override
    public void ended(Instance in) {
        banners.ended(in);
        giving.ended(in);
        searches.ended(in);
        lights.ended(in);
        placing.ended(in);
        roles.ended(in);
        spawners.ended(in);
        performs.ended(in, null);
        commands.ended(in);
    }

    @Override
    public void stepEnded(Instance in, String step) {
        giving.stepEnded(in, step);
        searches.stepEnded(in, step);
        lights.stepEnded(in, step);
        performs.ended(in, step);
    }

    // ---- what other parts of the adapter hear about --------------------------------------------------------

    /** A player used a block: a placed container whose fill didn't happen pays its kit to them, once. */
    public void opened(String player, String world, int x, int y, int z) {
        placing.opened(player, world, x, y, z);
    }

    /** A player used a block: a placed chest that's been opened is left as it is at cleanup. */
    public void touched(String world, int x, int y, int z) {
        placing.touched(world, x, y, z);
    }

    /** Puts back what an author's finished tests left (opened chests); the number put back. */
    public int clearLeftovers(String player) {
        return placing.clearLeftovers(player);
    }

    /** A player is back: the completions they missed, in chat. */
    public void tellMissed(String player) {
        banners.tellMissed(player);
    }

    /** The missed completions still waiting, for the save. */
    public Map<String, Object> saveMissed() {
        return banners.save();
    }

    public void restoreMissed(Object saved) {
        banners.restore(saved);
    }

    // ---- text ---------------------------------------------------------------------------------------------

    /** The placeholders for one recipient: {@code {player}} is {@code about} or else the recipient. */
    Function<String, String> fill(Instance in, String recipient, String about) {
        String who = about != null ? about : recipient;
        return t -> Text.fill(t, Text.of(in, who, who == null ? null : game.name(who), game::onlineName));
    }

    /** A text key to players, with a speaker as "[Speaker] line", the instance's placeholders filled for each. */
    void tell(Iterable<String> players, String speaker, String key, Instance in, String about) {
        if (key == null) return;
        for (String p : players) game.say(p, speaker, key, fill(in, p, about));
    }

    /** The name an alias's NPC speaks under: its role's name. */
    private String speaker(Instance in, String alias) {
        Node a = in.quest.aliases().get(alias);
        Binding.ThingBinding b = a == null ? null : thingOf(in, a.text("thing"));
        return game.roleName(b == null || b.npc() == null ? alias : b.npc());
    }

    @Override
    public List<String> phrases(Instance in, String player, String textKey) {
        return game.phrases(player, textKey);
    }

    @Override
    public String text(String player, String textKey) {
        return textKey == null ? "" : game.text(player, textKey);
    }

    @Override
    public void journal(Instance in, String player, String textKey) {
        game.say(player, text(player, in.quest.title()), textKey, fill(in, player, player));
    }

    @Override
    public void log(Instance in, String line) {
        game.log((in == null ? "" : in.quest.fullId() + " #" + in.id + ": ") + line);
    }
}
