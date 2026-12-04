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
 * ({@code highlight} and the trail) and {@link Banners}. Call {@link #sweep} once a second, on the world thread.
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
    public Tri installed(String mod) {
        return mod == null ? Tri.UNKNOWN : game.installed(mod);
    }

    /**
     * A shared condition, as JSON. The engine resolved an alias subject into {@code subject} and dropped the field;
     * a subject left in the condition (a placeholder, an id) is the library's to resolve (quest-format.md 11.1).
     */
    @Override
    public Tri condition(Condition c, String subject) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("type", c.type());
        json.putAll(c.fields());
        try {
            return game.condition(Json.write(json), subject);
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

    /** Where an alias is now: a stored position, a route's node, or its entity's position (an NPC, a player). */
    Pos where(Instance in, String alias) {
        if (alias == null) return null;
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

    @Override
    public Tri nearPlace(Instance in, String at, String entity, long within) {
        Pos p = at != null && at.indexOf('/') >= 0 ? place(in, at) : where(in, at);
        if (p == null) return Tri.FALSE;
        Pos me = game.entityPos(entity);
        if (me == null) return Tri.UNKNOWN;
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
                    case "place" -> place(in, a.text("place"));
                    case "site", "prefab", "nearest" -> {
                        searches.find(in, name, a);
                        yield null; // filled when the map provider answers (sweep)
                    }
                    default -> game.worldSpawn();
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
                Pos p = at == null || "world-spawn".equals(at) ? game.worldSpawn() : where(in, at);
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

    /**
     * {@code fill: nearest} on an {@code npc} alias (quest-format.md 6.3): the nearest existing NPC within
     * {@code within} (default 16) of {@code at} whose role fits the thing. With {@code exclusive} (the default), one
     * already cast in another running instance is passed over. Null when none is found.
     */
    private String nearestNpc(Instance in, String name, Node a) {
        String at = a.text("at");
        Pos p = at == null || "world-spawn".equals(at) ? game.worldSpawn() : where(in, at);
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
        if (near == null) return null;
        for (String[] npc : near) {
            if (npc[1] == null || !thingMatches(in, a.text("thing"), npc[1])) continue;
            String id = npc[0];
            if (exclusive && others.stream().anyMatch(o -> o != in && o.aliasOf(id) != null)) continue;
            log(in, "alias " + name + ": the nearest " + npc[1] + ", " + id);
            return id;
        }
        return null;
    }

    /** A place: another mod's registered one (a qualified name), or one from the quest's binding. */
    private Pos place(Instance in, String place) {
        String world = game.defaultWorld() == null ? "default" : game.defaultWorld();
        if (place != null && place.indexOf('/') >= 0) {
            Engine.Place r = engine == null ? null : engine.place(place);
            return r == null ? null : new Pos(r.world() != null ? r.world() : world, r.x(), r.y(), r.z());
        }
        Binding.Place p = in.binding == null || place == null ? null : in.binding.places().get(place);
        if (p == null || p.at().size() != 3) return null;
        return new Pos(p.world() != null ? p.world() : world, p.at().get(0), p.at().get(1), p.at().get(2));
    }

    @Override
    public Tri fillState(Instance in, String alias) {
        return searches.fillState(in, alias, 0);
    }

    @Override
    public void refill(Instance in, String alias) {
        searches.refill(in, alias);
        // A spot that was waiting for its area to load when the server stopped.
        Node a = in.quest.aliases().get(alias);
        String anchor = a == null || !"location".equals(a.type()) ? null : a.text("anchor");
        if (in.alias(alias) != null || !"player".equals(anchor) && !"place".equals(anchor)) return;
        String v = fill(in, alias, a);
        if (v != null) in.fillAlias(alias, v);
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
        if (id != null) game.spawned(id, role);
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
        Pos c = area == null ? game.worldSpawn() : where(in, area);
        if (b == null || c == null) {
            log(in, "spawn_items " + n.text("id") + ": nothing spawned (" + (b == null ? "no binding for " + n.text("thing") : "no place") + ")");
            return;
        }
        double radius = Things.radius(area == null ? null : in.quest.aliases().get(area));
        int made = 0;
        for (long k = 0; k < a.count(); k++) {
            String item = Things.pickItem(in, b);
            if (item == null) break;
            double[] xz = Things.scatter(in, c, radius);
            String id = game.spawnItem(item, c, xz[0], xz[1], "owner".equals(n.text("protect")));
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
        Pos p = at == null ? game.worldSpawn() : where(in, at);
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
        for (String r : refs) {
            game.remove(r);
            in.forget(Roles.prefix(r));
            if (engine != null) engine.spawnGone(r);
        }
        log(in, "despawn: " + refs.size());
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
    }

    @Override
    public void stepEnded(Instance in, String step) {
        giving.stepEnded(in, step);
        searches.stepEnded(in, step);
        lights.stepEnded(in, step);
    }

    // ---- what other parts of the adapter hear about --------------------------------------------------------

    /** A player used a block: a placed container whose fill didn't happen pays its kit to them, once. */
    public void opened(String player, String world, int x, int y, int z) {
        placing.opened(player, world, x, y, z);
    }

    /** A player used a block: a placed chest that's been opened is left as it is at cleanup. */
    public void touched(int x, int y, int z) {
        placing.touched(x, y, z);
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
