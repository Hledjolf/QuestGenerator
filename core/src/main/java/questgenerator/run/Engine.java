package questgenerator.run;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import questgenerator.load.ModContent;
import questgenerator.load.Names;
import questgenerator.model.Binding;
import questgenerator.model.Condition;
import questgenerator.model.Quest;

/**
 * The quests on one server: the loaded quests, the running instances, quest history and server-scope facts. The
 * host calls {@link #tick()} about once a second, and the signal methods as things happen in the game.
 *
 * <p>{@link #save()} and {@link #restore} carry everything across a restart. Not yet here: givers and dialogue,
 * availability beyond {@code start: auto} and trigger entries (repeat, cooldown, offers), and {@code opt-in}
 * joining. Waiting records (a trigger entry's count so far) aren't saved.
 */
public final class Engine {
    private final Host host;
    private final String game;
    private final Map<String, Quest> quests = new LinkedHashMap<>();
    private final Map<String, Binding> bindings = new HashMap<>();
    /** Each quest's definition hash, by full id. */
    private final Map<String, String> hashes = new HashMap<>();
    /** Saved instances of quests not loaded now (a mod removed, or its quest refused): kept, and saved again. */
    private final List<Map<String, Object>> onHold = new ArrayList<>();
    private final List<Instance> running = new ArrayList<>();
    /** Quest full id, then player ("" for a shared quest's server) to its last state. */
    private final Map<String, Map<String, Instance.State>> history = new HashMap<>();
    private final Map<String, Object> serverFacts = new HashMap<>();
    /** Facts of scope {@code player_quest}: "quest#fact" to player to value, kept across a quest's instances (5). */
    private final Map<String, Map<String, Object>> playerQuestFacts = new HashMap<>();
    /** Exported facts of ended instances, by quest full id, then player ("" for non-player scopes). */
    private final Map<String, Map<String, Map<String, Object>>> exported = new HashMap<>();
    private long nextId = 1;
    private long seedBase;
    private final Rng rng;
    private final Talks talks;
    /** When each quest last ended, by full id and player ("" for shared): for cooldowns and repeats. */
    private final Map<String, Map<String, Long>> endedAt = new HashMap<>();
    /** How many runs of each quest each owner has begun, by full id and owner ("" for shared): the next one's number. */
    private final Map<String, Map<String, Long>> runs = new HashMap<>();

    /** A quest another quest started while its player was already on it: it starts when that run ends. */
    private record Queued(String quest, String player, String mode) {}

    private final List<Queued> queued = new ArrayList<>();
    /** The NPC a quest is being started from (a giver's), while it starts: its {@code fill: giver} aliases. */
    String startingGiver;
    /** The run being started over, while the next one starts: what it paid out isn't paid again. */
    Instance startingFrom;

    public Engine(Host host, String game, long seed) {
        this.host = host;
        this.game = game;
        this.seedBase = seed;
        this.rng = new Rng(seed ^ 0x5DEECE66DL);
        this.talks = new Talks(this, host);
    }

    /** A line in a player's quest history: a step's or option's journal text, when it was written. */
    public record JournalLine(String quest, long instance, String key, long at) {}

    /** The most journal lines kept per player; older ones go first. */
    public static final int JOURNAL_KEEP = 500;

    /** Each player's journal lines, oldest first. */
    private final Map<String, List<JournalLine>> journals = new HashMap<>();

    void journal(Instance in, String player, String key) {
        if (in.id == 0 || player == null) return;
        if (in.test) {
            host.journal(in, player, key);
            return;
        }
        List<JournalLine> l = journals.computeIfAbsent(player, k -> new ArrayList<>());
        l.add(new JournalLine(in.quest.fullId(), in.id, key, host.now()));
        if (l.size() > JOURNAL_KEEP) l.subList(0, l.size() - JOURNAL_KEEP).clear();
        host.journal(in, player, key);
    }

    /** A player's journal lines, oldest first. */
    public List<JournalLine> journal(String player) {
        return List.copyOf(journals.getOrDefault(player, List.of()));
    }

    /** Every quest a player has a history with: its last state, by full id (personal quests, and shared ones they joined). */
    public Map<String, Instance.State> history(String player) {
        Map<String, Instance.State> out = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Instance.State>> e : history.entrySet()) {
            Instance.State st = e.getValue().get(player);
            if (st != null) out.put(e.getKey(), st);
        }
        return out;
    }

    /** When a quest last ended for a player, or null. */
    public Long endedAt(String fullId, String player) {
        return endedAt.getOrDefault(fullId, Map.of()).get(player);
    }

    // ---- places reached, for exclude: reached (6.2) ------------------------------------------------------------------

    /** The most places kept per quest and player; older ones go first. */
    public static final int REACHED_KEEP = 64;

    /**
     * Where each player reached a place in a quest's instances: quest full id to player to entries, oldest first. An
     * entry is x, y, z, the instance's id and the in-game day that instance began.
     */
    private final Map<String, Map<String, List<double[]>>> reachedPlaces = new HashMap<>();
    /** The in-game day each running instance began on (for {@code exclude: { "reached": "today" }}). */
    private final Map<Long, Long> instanceDays = new HashMap<>();

    /** The in-game day an instance began on (today, for one restored from before this was kept). */
    private long dayBegun(long instanceId) {
        Long d = instanceDays.get(instanceId);
        return d != null ? d : host.gameNow() / 86400;
    }

    /** A {@code reach} objective was met here (Instance): remembered for {@code exclude: reached}. */
    void reachedPlace(String fullId, String player, double[] pos, long instanceId) {
        if (player == null || pos == null || pos.length < 3) return;
        addReached(fullId, player, new double[] {pos[0], pos[1], pos[2], instanceId, dayBegun(instanceId)});
    }

    private void addReached(String fullId, String player, double[] entry) {
        List<double[]> l = reachedPlaces.computeIfAbsent(fullId, k -> new HashMap<>()).computeIfAbsent(player, k -> new ArrayList<>());
        l.add(entry);
        if (l.size() > REACHED_KEEP) l.subList(0, l.size() - REACHED_KEEP).clear();
    }

    /** Every place a player has reached in this quest's instances (the last 64), oldest first. */
    public List<double[]> reachedPlaces(String fullId, String player) {
        return reachedPlaces(fullId, player, "ever", 0);
    }

    /**
     * The places a player has reached (6.2, {@code exclude: reached}), oldest first, as x, y, z: in this instance
     * ({@code instance}), in this quest's instances begun this in-game day ({@code today}), or in any ({@code ever}).
     */
    public List<double[]> reachedPlaces(String fullId, String player, String scope, long instanceId) {
        long today = host.gameNow() / 86400;
        List<double[]> out = new ArrayList<>();
        for (double[] d : reachedPlaces.getOrDefault(fullId, Map.of()).getOrDefault(player, List.of())) {
            boolean keep = switch (scope == null ? "instance" : scope) {
                case "ever" -> true;
                case "today" -> d.length >= 5 && (long) d[4] == today;
                default -> d.length >= 4 && (long) d[3] == instanceId;
            };
            if (keep) out.add(new double[] {d[0], d[1], d[2]});
        }
        return out;
    }

    /** Questgivers and dialogue. */
    public Talks talks() {
        return talks;
    }

    Host host() {
        return host;
    }

    /** The quest items of a run a player has lost and could have again, by their name in the quest. */
    public List<String> lostItems(Instance in, String player) {
        List<String> out = new ArrayList<>();
        for (Director.Lost l : host.lost(in, player)) out.add(l.item());
        return out;
    }

    /** An operator's {@code /quest reissue}: the item again, without looking for it first. What came of it, in words. */
    public String reissue(Instance in, String player, String item) {
        return host.giveLost(in, player, item, false);
    }

        String game() {
        return game;
    }

    Rng rng() {
        return rng;
    }

    /** A quest of a mod, any one (for a dialogue with no quest of its own, to evaluate in). */
    Quest anyQuestOf(String mod) {
        for (Quest q : quests.values()) {
            if (q.mod().equals(mod) && !q.isShared()) return q;
        }
        return null;
    }

    public void add(ModContent content) {
        for (Quest q : content.quests().values()) {
            quests.put(q.fullId(), q);
            String h = content.hashes().get(q.id());
            if (h != null) hashes.put(q.fullId(), h);
            Map<String, Binding> b = content.bindings().get(q.id());
            if (b != null && b.get(game) != null) bindings.put(q.fullId(), b.get(game));
            changed(q);
        }
        talks.add(content.mod(), content.givers(), content.dialogues());
    }

    /** A loaded quest's title key, or null when it isn't loaded. */
    public String titleKey(String fullId) {
        Quest q = quests.get(fullId);
        return q == null ? null : q.title();
    }

    public Quest quest(String fullId) {
        return quests.get(fullId);
    }

    public List<Instance> running() {
        return List.copyOf(running);
    }

    /**
     * Starts a quest: for {@code player} (a personal quest), or for the server (a shared one, {@code player}
     * null). Returns null if it's already running for them.
     */
    public Instance start(String fullId, String player, boolean byOccasion) {
        return start(fullId, player, byOccasion, null, null);
    }

    /**
     * Starts a quest in a mode (null: its default), by a way in (null: its command entry, or its first; without
     * entries, {@code start}). If it's already running for them, a way in not yet taken is recorded and its
     * actions run (3.2), and null is returned.
     */
    public Instance start(String fullId, String player, boolean byOccasion, String mode, String entry) {
        return start(fullId, player, byOccasion, mode, entry, false);
    }

    /**
     * Starts a constructor draft as a <b>test instance</b> for its author (constructor.md, section 6, "Try it"):
     * rewards are only logged ({@link Host#wouldReward}), nothing is added to the author's history or journal, and
     * it's never saved, so it doesn't survive a restart. Stop it with {@link #stop}; its cleanup runs as usual.
     */
    public Instance startTest(String fullId, String player, String mode) {
        Quest q = quests.get(fullId);
        if (q == null) throw new IllegalArgumentException("no quest " + fullId);
        if (q.isShared()) {
            // A test is the author's alone, whatever the scope says.
            Instance in = start(fullId, null, false, mode, null, true);
            if (in != null) in.join(player);
            return in;
        }
        return start(fullId, player, false, mode, null, true);
    }

    /** Takes a quest out again (a test quest after its Stop). Running instances of it are stopped first. */
    public void remove(String fullId) {
        for (Instance in : List.copyOf(running)) {
            if (in.quest.fullId().equals(fullId)) in.end(Instance.State.FAILED);
        }
        quests.remove(fullId);
        bindings.remove(fullId);
        hashes.remove(fullId);
        history.remove(fullId);
        endedAt.remove(fullId);
        playerQuestFacts.keySet().removeIf(k -> k.startsWith(fullId + "#"));
        waiting.keySet().removeIf(k -> k.startsWith(fullId + "|"));
        lastSteps.remove(fullId);
        standings = standings.without(fullId);
    }

    private Instance start(String fullId, String player, boolean byOccasion, String mode, String entry, boolean test) {
        Quest q = quests.get(fullId);
        if (q == null) throw new IllegalArgumentException("no quest " + fullId);
        if (q.isShared() != (player == null)) throw new IllegalArgumentException(q.isShared() ? "a shared quest starts for the server" : "a personal quest starts for a player");
        String way = entry != null ? entry : defaultEntry(q);
        Instance existing = runningFor(q, player);
        if (existing != null) {
            if (!q.availability().entries().isEmpty() && !existing.entered().contains(way)) {
                existing.enter(way);
                existing.update();
            }
            return null;
        }
        if (q.retired() && !test) throw new IllegalArgumentException(fullId + " is retired: it can't be started any more");
        if (!test && !missingPartners(q).isEmpty()) throw new IllegalArgumentException("it needs " + String.join(", ", missingPartners(q)) + ", which this server doesn't have");
        List<String> worlds = worldsFor(q, player);
        if (!worlds.isEmpty()) throw new IllegalArgumentException("its places aren't in the world " + host.worldOf(player) + (worlds.contains("?") ? "" : ", but in " + String.join(", ", worlds)));
        if (mode != null && (q.modes() == null || !q.modes().has(mode))) throw new IllegalArgumentException("quest " + fullId + " has no mode " + mode);
        if (q.modes() != null) {
            // A mode's requires (3.7, 2026-11-14): an unavailable mode can't start; the default falls back on the first available.
            if (mode != null && !modeAvailable(fullId, mode, player)) throw new IllegalArgumentException("the mode " + mode + " of " + fullId + " isn't available here");
            if (mode == null) {
                List<String> modes = availableModes(fullId, player);
                if (modes.isEmpty()) throw new IllegalArgumentException("no mode of " + fullId + " is available here");
                mode = modes.contains(q.modes().defaultMode()) ? q.modes().defaultMode() : modes.get(0);
            }
        }
        long seed = seedBase ^ (nextId * 0x9E3779B97F4A7C15L);
        Instance in = new Instance(this, host, nextId++, q, bindings.get(fullId), player, byOccasion, mode, seed);
        instanceDays.put(in.id, host.gameNow() / 86400);
        in.definition = hashes.get(fullId);
        in.world = player == null ? null : host.worldOf(player);
        in.test = test;
        if (startingFrom != null && startingFrom.quest.fullId().equals(fullId)) {
            in.paidBefore.addAll(startingFrom.paidBefore);
            in.paidBefore.addAll(startingFrom.paid);
        }
        if (!test) in.run = runs.computeIfAbsent(fullId, k -> new HashMap<>()).merge(in.owner.key(), 1L, Long::sum);
        running.add(in);
        waiting.remove(fullId + "|" + player);
        if (q.isShared() && "all-online".equals(q.scope().join()) && !test) {
            for (String p : host.online()) in.join(p);
        }
        if (!test) history.computeIfAbsent(fullId, k -> new HashMap<>()).put(in.owner.key(), Instance.State.RUNNING);
        changed(in);
        host.log(in, (test ? "test started" : "started") + (player == null ? "" : " for " + player) + (in.run > 0 ? ", run " + in.run : "") + (in.mode == null ? "" : ", mode " + in.mode)
                + ", seed " + Long.toHexString(seed));
        host.started(in);
        in.start(way);
        return in;
    }

    private static String defaultEntry(Quest q) {
        List<Quest.Entry> entries = q.availability().entries();
        if (entries.isEmpty()) return "start";
        for (Quest.Entry e : entries) {
            if ("command".equals(e.start())) return e.id();
        }
        return entries.get(0).id();
    }

    /**
     * The running instance of a quest that belongs to the owner a player stands for: the player, for a
     * personal quest; the server, for a shared one. With {@code player} null, a personal quest's first instance.
     */
    Instance runningFor(Quest q, String player) {
        Owner want = q.isShared() ? Owner.SERVER : player == null ? null : Owner.of(q, player);
        for (Instance in : running) {
            // By id, not by definition: a quest read again under the same id is still the same quest.
            if (in.quest.fullId().equals(q.fullId()) && (want == null || want.equals(in.owner))) return in;
        }
        return null;
    }

    // ---- chains (one quest starting another) ------------------------------------------------------------------

    /** What a player is told when a quest another one starts is one they're on already. */
    static final String QUEUED_LINE = "questgenerator.log.queued";

    /**
     * {@code start_quest} for one player. If they're already on that quest, no second copy starts: it's queued, saved,
     * and starts when the run under way ends. A quest with several ways in records this one instead, as always.
     */
    void startNext(Instance from, Quest target, String player, String mode) {
        Instance live = runningFor(target, player);
        boolean away = live == null && !worldsFor(target, player).isEmpty();
        if (!away && (live == null || !target.availability().entries().isEmpty())) {
            start(target.fullId(), player, false, mode, null);
            return;
        }
        if (queued.stream().noneMatch(w -> w.quest().equals(target.fullId()) && w.player().equals(player))) {
            queued.add(new Queued(target.fullId(), player, mode));
            if (live != null && !target.silent()) host.journal(live, player, QUEUED_LINE);
        }
        host.log(from, "start_quest " + target.fullId() + ": " + (away ? player + " isn't in a world with its places, so it starts when they are (" + String.join(", ", worldsFor(target, player)) + ")"
                : player + " is already on it (#" + live.id + "), so it starts when that run ends"));
    }

    /** Starts what was queued and is free now. One that can't start any more is dropped, with a line in the log. */
    private void startQueued() {
        for (Queued w : List.copyOf(queued)) {
            Quest q = quests.get(w.quest());
            // Not loaded now: it waits, as its runs do. Not here: it waits for them.
            if (q == null || !host.online().contains(w.player()) || runningFor(q, w.player()) != null) continue;
            if (!worldsFor(q, w.player()).isEmpty()) continue; // its places are in another world: once they're there
            queued.remove(w);
            String why = q.retired() ? "retired" : !dormant(w.quest()).isEmpty() ? String.join(", ", dormant(w.quest())) : !host.questOn(q) ? "switched off"
                    : "once".equals(repeatOf(q)) && state(w.quest(), w.player()) == Instance.State.COMPLETE ? "once only, and they've done it" : null;
            if (why == null) {
                try {
                    start(w.quest(), w.player(), false, w.mode(), null);
                    continue;
                } catch (IllegalArgumentException e) {
                    why = e.getMessage();
                }
            }
            host.log(null, w.quest() + ": was queued for " + w.player() + ", and is dropped: " + why);
        }
    }

    private static String repeatOf(Quest q) {
        return q.availability().repeat() == null ? "once" : q.availability().repeat();
    }

    /**
     * The quest that's in the way of starting this one: one it starts ({@code start_quest}), or one those start, that
     * the player is on now. Null when there's none. A shared quest has one run for everyone, so it's never in the way.
     */
    public String chainBlocker(String fullId, String player) {
        java.util.Set<String> seen = new java.util.HashSet<>(List.of(fullId));
        java.util.ArrayDeque<String> next = new java.util.ArrayDeque<>(List.of(fullId));
        while (!next.isEmpty()) {
            Quest q = quests.get(next.poll());
            if (q == null) continue;
            for (questgenerator.model.Node a : questgenerator.model.Walk.actions(q)) {
                if (!"start_quest".equals(a.type())) continue;
                String to = a.text("quest");
                String full = to.indexOf('/') < 0 ? q.mod() + "/" + to : to;
                Quest target = quests.get(full);
                if (target == null || !seen.add(full)) continue;
                if (!target.isShared() && target.availability().entries().isEmpty() && runningFor(target, player) != null) return full;
                next.add(full);
            }
        }
        return null;
    }

    /** Re-checks every instance (timers, conditions on time and the world), and starts what starts by itself. */
    public void tick() {
        for (Instance in : List.copyOf(running)) {
            in.noteItems();
            in.update();
            in.endIfWorldGone();
        }
        startQueued();
        for (String p : host.online()) autoStart(p);
        occasionDay();
        occasionStarts();
        noteAvailable();
    }

    /**
     * Personal quests that start by themselves (3.2, 3.6): {@code start: auto} with no occasion, or an entry with
     * {@code start: auto}, for a player who has never had them, once {@code requires} holds for them.
     */
    private void autoStart(String player) {
        for (Quest q : List.copyOf(quests.values())) {
            if (q.retired() || q.isShared() || q.availability().occasion() != null || !q.availability().startsBy("auto")) continue;
            if (!dormant(q.fullId()).isEmpty()) continue;
            if (state(q.fullId(), player) != null || !worldsFor(q, player).isEmpty()) continue; // it waits for them to come
            Instance probe = probe(q, player);
            if (probe.eval(q.availability().requires(), player) != Tri.TRUE) continue;
            String entry = null;
            for (Quest.Entry e : q.availability().entries()) {
                if ("auto".equals(e.start()) && probe.eval(e.requires(), player) == Tri.TRUE) {
                    entry = e.id();
                    break;
                }
            }
            if (!q.availability().entries().isEmpty() && entry == null) continue;
            start(q.fullId(), player, false, null, entry);
        }
    }

    /** Waiting records (3.2, 3.6): a stand-in instance per quest and player, never started, for checking. */
    private final Map<String, Instance> waiting = new HashMap<>();

    /** Per mod and player: the stand-in a quest-less dialogue's actions run in when its mod has no quest. */
    private final Map<String, Instance> talkStandIns = new HashMap<>();

    /**
     * Where a dialogue with no {@code quest} runs its actions when the giver's mod has no quest of its own (a mod
     * whose NPCs only talk, or open its own windows by a command): a quest with no steps, never started or listed.
     */
    Instance talkStandIn(String mod, String player) {
        Quest q = talkQuests.computeIfAbsent(mod, m -> {
            Quest made = questgenerator.load.ContentLoader.load(m, Map.of("dialogue-stand-in.json", TALK_STAND_IN),
                    questgenerator.load.Lookups.NONE).quests().get(TALK_STAND_IN_ID);
            return made == null ? NO_QUEST : made;
        });
        if (q == NO_QUEST) return null;
        return talkStandIns.computeIfAbsent(mod + "|" + player, k -> new Instance(this, host, 0, q, null, player, false, null, 0));
    }

    private final Map<String, Quest> talkQuests = new HashMap<>();
    private static final Quest NO_QUEST = null;
    private static final String TALK_STAND_IN_ID = "dialogue-stand-in";
    static final String TALK_STAND_IN = "{ \"format\": \"questgenerator.quests\", \"format_version\": \"1.2\", \"kind\": \"quest\", "
            + "\"id\": \"" + TALK_STAND_IN_ID + "\", \"type\": \"side\", \"zone\": 1, \"band\": \"errand\", \"title\": \"dialogue-stand-in\", \"scope\": {}, "
            + "\"availability\": { \"start\": \"command\", \"repeat\": \"once\" }, \"steps\": [ { \"id\": \"wait\", \"objectives\": [ { \"type\": \"speak\", \"phrase\": \"-\", \"show\": \"-\" } ] }, { \"id\": \"end\", \"terminal\": \"complete\", \"requires\": { \"type\": \"step\", \"step\": \"wait\", \"is\": \"complete\" } } ] }";

    Instance probe(Quest q, String player) {
        return waiting.computeIfAbsent(q.fullId() + "|" + player,
                k -> new Instance(this, host, 0, q, bindings.get(q.fullId()), player, false, null, 0));
    }

    // ---- signals ------------------------------------------------------------------------------------------

    /**
     * Something a player did in the game (7.2): counted by every running instance it matters to, and by the
     * waiting records of {@code trigger} entries (3.2).
     */
    public void event(Event e) {
        for (Instance in : List.copyOf(running)) {
            in.event(e);
            // Where a player stands also says when they've left an area (7.2, leave).
            if ("reach".equals(e.type()) && e.player() != null) {
                for (Event left : in.leaving(e)) in.event(left);
            }
            in.update();
        }
        if (e.player() == null) return;
        for (Quest q : List.copyOf(quests.values())) {
            if (q.isShared()) continue;
            for (Quest.Entry en : q.availability().entries()) {
                if (!"trigger".equals(en.start()) || en.on() == null || !en.on().type().equals(e.type())) continue;
                Instance current = runningFor(q, e.player());
                if (current != null ? current.entered().contains(en.id()) : q.retired()) continue;
                if (current == null && state(q.fullId(), e.player()) != null && "once".equals(q.availability().repeat())) continue;
                Instance probe = probe(q, e.player());
                if (probe.eval(q.availability().requires(), e.player()) != Tri.TRUE || probe.eval(en.requires(), e.player()) != Tri.TRUE) continue;
                if (probe.entryEvent(en, e)) start(q.fullId(), e.player(), false, null, en.id());
            }
        }
    }

    /** Every quest loaded. */
    java.util.Collection<Quest> loaded() {
        return quests.values();
    }

    /** A quest's binding for this game, or null. */
    Binding binding(String fullId) {
        return bindings.get(fullId);
    }

    /** A player picked up an item entity (by hand or by walking over it). */
    public void pickedUp(String player, String ref) {
        for (Instance in : List.copyOf(running)) {
            if (in.ownsSpawn(ref)) {
                in.pickedUp(player, ref);
                in.update();
            }
        }
    }

    /** A player used (interacted with) an entity. */
    public boolean used(String player, String ref) {
        return used(player, ref, null);
    }

    /**
     * A player used an entity of this NPC role (null if it isn't an NPC). An unfilled {@code fill: giver} alias
     * whose thing the role matches is filled by it first: the giver the player went to. True when a {@code turn_in}
     * or {@code contribute} took the use: a hand-over, for which a giver's dialogue doesn't open.
     */
    public boolean used(String player, String ref, String role) {
        boolean handed = false;
        for (Instance in : List.copyOf(running)) {
            if (role != null && in.aliasOf(ref) == null && player.equals(in.starter)) in.claim(ref, role);
            if (in.ownsSpawn(ref) || in.aliasOf(ref) != null) {
                if (in.used(player, ref)) handed = true;
                in.update();
            }
        }
        return handed;
    }

    /** A quest spawn left the world some other way (despawned, destroyed). */
    public void spawnGone(String ref) {
        for (Instance in : List.copyOf(running)) {
            in.forget(Roles.prefix(ref)); // dead or gone: no role to give back
            if (in.ownsSpawn(ref)) {
                in.spawnGone(ref);
                in.update();
            }
        }
    }

    // ---- occasions, by registration (operators.md: registerOccasionSource) ---------------------------------------

    private questgenerator.api.OccasionSource occasions;
    /** The source's latest answer: what's on today. */
    private List<questgenerator.api.Occasion> today = List.of();
    /** The in-game day the source was last asked on. */
    private long occasionDay = Long.MIN_VALUE;
    /** The occurrence each occasion quest last started for, by full id, then owner key. */
    private final Map<String, Map<String, String>> occasionStartedFor = new HashMap<>();

    /**
     * Registers the occasion source and asks it at once. One source: the first; a second is refused (false), with a
     * log line. Null takes the registered one away.
     */
    public boolean registerOccasionSource(questgenerator.api.OccasionSource source) {
        if (source == null) {
            if (occasions != null) host.log(null, "occasion source removed");
            occasions = null;
            today = List.of();
            return true;
        }
        if (occasions != null && occasions != source) {
            host.log(null, "a second occasion source was refused: the first one stands");
            return false;
        }
        if (occasions == null) host.log(null, "occasion source registered");
        occasions = source;
        askOccasions();
        return true;
    }

    /** Whether an occasion source is registered. */
    public boolean hasOccasionSource() {
        return occasions != null;
    }

    /** On a reload: the occasion source and its last answer, from the engine this one replaces (nothing restarts). */
    public void keepOccasions(Engine from) {
        if (from == null) return;
        occasions = from.occasions;
        today = from.today;
        occasionDay = from.occasionDay;
    }

    /** What's on today, as the source last answered. */
    public List<questgenerator.api.Occasion> occasionsToday() {
        return today;
    }

    private static String occKey(questgenerator.api.Occasion o) {
        return Names.localOf(o.id()) + "|" + o.occurrence();
    }

    /**
     * Asks the source what's on today, and acts on the difference: occurrences no longer listed have ended, new ones
     * have started. A source that throws is skipped (logged) and its last answer stands.
     */
    public void askOccasions() {
        questgenerator.api.OccasionSource s = occasions;
        if (s == null) return;
        occasionDay = host.gameNow() / 86400;
        List<questgenerator.api.Occasion> now;
        try {
            List<questgenerator.api.Occasion> got = s.occasionsToday();
            now = got == null ? List.of() : List.copyOf(got);
        } catch (RuntimeException e) {
            host.log(null, "the occasion source failed: " + e);
            return;
        }
        List<questgenerator.api.Occasion> was = today;
        today = now;
        java.util.Set<String> before = new java.util.HashSet<>();
        for (questgenerator.api.Occasion o : was) before.add(occKey(o));
        java.util.Set<String> after = new java.util.HashSet<>();
        for (questgenerator.api.Occasion o : now) after.add(occKey(o));
        java.util.Set<String> endedNames = new java.util.LinkedHashSet<>();
        for (questgenerator.api.Occasion o : was) {
            if (after.contains(occKey(o))) continue;
            host.log(null, "occasion ended: " + o.id() + " (" + o.occurrence() + ")");
            endedNames.add(o.id());
        }
        for (String id : endedNames) occasionEnded(id);
        for (questgenerator.api.Occasion o : now) {
            if (!before.contains(occKey(o))) host.log(null, "occasion started: " + o.id() + " (" + o.occurrence() + ")");
        }
        occasionStarts();
    }

    /** Asks the source again on each new in-game day (from {@link #tick}). */
    private void occasionDay() {
        if (occasions != null && host.gameNow() / 86400 != occasionDay) askOccasions();
    }

    /**
     * Whether an occasion is on, for a player (null: for anyone), as the source last answered: UNKNOWN with none
     * registered. A personal occasion is on only for its people.
     */
    public Tri occasionActive(String occasion, String player) {
        if (occasions == null || occasion == null) return Tri.UNKNOWN;
        return entry(occasion, player) != null ? Tri.TRUE : Tri.FALSE;
    }

    /** As {@link #occasionActive(String, String)}, for anyone. */
    public Tri occasionActive(String occasion) {
        return occasionActive(occasion, null);
    }

    private questgenerator.api.Occasion entry(String occasion, String player) {
        String local = Names.localOf(occasion);
        for (questgenerator.api.Occasion o : today) {
            if (o.id() != null && Names.localOf(o.id()).equals(local) && o.onFor(player)) return o;
        }
        return null;
    }

    /** The occurrence an occasion is in now, for a player (null: anyone), or "?". */
    String occurrence(String occasion, String player) {
        questgenerator.api.Occasion o = occasion == null ? null : entry(occasion, player);
        return o == null || o.occurrence() == null || o.occurrence().isBlank() ? "?" : o.occurrence();
    }

    /**
     * Starts what an active occasion starts (3.2): every loaded, switched-on quest with an {@code occasion} and
     * {@code start: auto} whose occasion is on, for the server (shared) or each player online it's on for, once per
     * occurrence ({@code daily}: once per day of it), within {@code repeat} and {@code requires}.
     */
    private void occasionStarts() {
        if (occasions == null) return;
        for (Quest q : List.copyOf(quests.values())) {
            String o = q.availability().occasion();
            if (o == null || q.retired() || !q.availability().startsBy("auto")) continue;
            if (!dormant(q.fullId()).isEmpty() || !host.questOn(q)) continue;
            if (q.isShared()) {
                if (occasionActive(o, null) == Tri.TRUE) occasionStart(q, null, occurrence(o, null));
            } else {
                for (String p : host.online()) {
                    if (occasionActive(o, p) == Tri.TRUE) occasionStart(q, p, occurrence(o, p));
                }
            }
        }
    }

    private void occasionStart(Quest q, String player, String occ) {
        if (runningFor(q, player) != null) return;
        String repeat = q.availability().repeat() == null ? "once" : q.availability().repeat();
        if ("once".equals(repeat) && state(q.fullId(), player) != null) return;
        String key = q.isShared() ? Owner.SERVER.key() : player;
        String mark = "daily".equals(repeat) ? occ + "@" + host.now() / 86400 : occ;
        Map<String, String> started = occasionStartedFor.computeIfAbsent(q.fullId(), k -> new HashMap<>());
        if (mark.equals(started.get(key)) || !worldsFor(q, player).isEmpty()) return; // in another world: once they come
        Long ended = endedAt.getOrDefault(q.fullId(), Map.of()).get(key);
        if (ended != null && q.availability().cooldown() != null && host.now() - ended < q.availability().cooldown().seconds()) return;
        Instance probe = probe(q, player);
        if (probe.eval(q.availability().requires(), player) != Tri.TRUE) return;
        started.put(key, mark);
        start(q.fullId(), player, true);
    }

    /** An occasion is no longer on: {@code occasion ... is ended} turns TRUE for the instances it started. */
    private void occasionEnded(String occasion) {
        for (Instance in : List.copyOf(running)) {
            String o = in.quest.availability().occasion();
            if (o != null && Names.localOf(o).equals(Names.localOf(occasion))) {
                in.occasionEnded();
                in.update();
            }
        }
    }

    public void playerJoined(String player) {
        for (Instance in : List.copyOf(running)) {
            if (in.quest.isShared() && "all-online".equals(in.quest.scope().join())) in.join(player);
            if (player.equals(in.starter)) in.starterJoined();
            if (in.participants().contains(player)) in.showStanding(player, false); // lights aren't saved: after a restart
            in.update();
        }
        autoStart(player);
    }

    public void playerLeft(String player) {
        for (Instance in : List.copyOf(running)) {
            if (player.equals(in.starter)) {
                in.starterLeft();
                in.update();
            }
        }
    }

    /** Ends an instance by hand ({@code /quest stop}). */
    public void stop(Instance in, Instance.State as) {
        if (as == Instance.State.FAILED && !in.test) {
            for (String p : List.copyOf(in.participants())) Recover.takeBack(this, in, p);
        }
        in.end(as);
    }

    /** Ends every run of a player's own quests, each with its cleanup; which ({@code /quest stop all}). */
    public List<String> stopAll(String player) {
        List<String> out = new ArrayList<>();
        queued.removeIf(w -> w.player().equals(player));
        for (Instance in : List.copyOf(running)) {
            if (in.test || in.quest.isShared() || in.quest.silent() || !player.equals(in.starter)) continue;
            stop(in, Instance.State.FAILED);
            out.add(in.quest.fullId());
        }
        return out;
    }

    /**
     * Forgets every finished run of a player's own quests, as {@link #reset} does for one, and their part in finished
     * shared quests (the server's own record of those stays); running ones carry on.
     */
    public List<String> resetAll(String player) {
        List<String> out = new ArrayList<>();
        for (Quest q : List.copyOf(quests.values())) {
            if (q.isShared() && !q.silent() && runningFor(q, player) == null) {
                Map<String, Instance.State> h = history.get(q.fullId());
                Map<String, Long> at = endedAt.get(q.fullId());
                if (at != null) at.remove(player);
                if (h != null && h.remove(player) != null) out.add(q.fullId());
                continue;
            }
            if (q.isShared() || q.silent() || runningFor(q, player) != null || state(q.fullId(), player) == null) continue;
            if (reset(q.fullId(), player)) out.add(q.fullId());
        }
        return out;
    }

    // ---- offering ---------------------------------------------------------------------------------------------

    /** Why a quest can't start while one it leads to is running ({@link #chainBlocker}): a text key. */
    static final String CHAIN = "questgenerator.talk.chain";

    /**
     * Why a personal quest can't be offered to a player now (a text key), or null when it can (section 9: its
     * {@code requires} holds, it isn't running for them, its repeat and cooldown allow it, and it's switched on).
     */
    public String unavailable(String fullId, String player) {
        return unavailable(fullId, player, false);
    }

    /** @param again whether to test it once more: its switch, {@code repeat} and cooldown don't count (the playtests tab) */
    String unavailable(String fullId, String player, boolean again) {
        Quest q = quests.get(fullId);
        if (q == null || q.isShared()) return "questgenerator.talk.not_offered";
        if (q.retired()) return "questgenerator.talk.retired";
        if (!dormant(fullId).isEmpty()) return "questgenerator.talk.dormant";
        if (!again && !host.questOn(q)) return "questgenerator.talk.switched_off";
        if (runningFor(q, player) != null) return "questgenerator.talk.running";
        if (!again) {
            Instance.State st = state(fullId, player);
            String repeat = repeatOf(q);
            if (st != null && "once".equals(repeat)) return "questgenerator.talk.done";
            Long ended = endedAt.getOrDefault(fullId, Map.of()).get(player);
            if (ended != null && q.availability().cooldown() != null && host.now() - ended < q.availability().cooldown().seconds()) return "questgenerator.talk.cooldown";
            if (ended != null && "daily".equals(repeat) && host.now() / 86400 == ended / 86400) return "questgenerator.talk.cooldown";
        }
        if (q.availability().occasion() != null && occasionActive(q.availability().occasion(), player) != Tri.TRUE) return "questgenerator.talk.not_yet";
        Instance probe = probe(q, player);
        if (probe.eval(q.availability().requires(), player) != Tri.TRUE) return "questgenerator.talk.not_yet";
        if (chainBlocker(fullId, player) != null) return CHAIN;
        if (!worldsFor(q, player).isEmpty()) return OTHER_WORLD;
        return null;
    }

    /**
     * Whether a quest's mode can be offered and started now (3.7): it exists and its {@code requires} is TRUE, for
     * {@code player} (null: in general).
     */
    public boolean modeAvailable(String fullId, String mode, String player) {
        Quest q = quests.get(fullId);
        if (q == null || q.modes() == null) return false;
        Quest.Mode m = q.modes().mode(mode);
        if (m == null || !m.available()) return false;
        if (m.requires() == null) return true;
        String who = q.isShared() ? null : player == null ? "" : player;
        return probe(q, who).eval(m.requires(), who) == Tri.TRUE;
    }

    /**
     * A quest's modes that aren't available now but are shown, greyed, with their note (3.7): mode id to note
     * key, in the quest's order.
     */
    public Map<String, String> greyedModes(String fullId, String player) {
        Quest q = quests.get(fullId);
        Map<String, String> out = new java.util.LinkedHashMap<>();
        if (q == null || q.modes() == null) return out;
        for (Quest.Mode m : q.modes().list()) {
            if (m.note() != null && !modeAvailable(fullId, m.id(), player)) out.put(m.id(), m.note());
        }
        return out;
    }

    /** A quest's modes available now, in its order (empty if it has none, or none is available). */
    public List<String> availableModes(String fullId, String player) {
        Quest q = quests.get(fullId);
        List<String> out = new ArrayList<>();
        if (q == null || q.modes() == null) return out;
        for (Quest.Mode m : q.modes().list()) {
            if (modeAvailable(fullId, m.id(), player)) out.add(m.id());
        }
        return out;
    }

    /**
     * Whether a quest could start for a player now (11.2, {@code available}): loaded, switched on, not dormant, and,
     * for a personal quest, offerable to them ({@link #unavailable}); a shared one isn't running and its
     * {@code requires} holds.
     */
    boolean available(Quest q, String player) {
        if (!q.isShared()) return player != null && unavailable(q.fullId(), player) == null;
        if (q.retired()) return false;
        if (!dormant(q.fullId()).isEmpty() || !host.questOn(q) || runningFor(q, null) != null) return false;
        return probe(q, null).eval(q.availability().requires(), null) == Tri.TRUE;
    }

    /** The partner mods of an {@code integration} showcase quest (3.8) that aren't installed, by id. */
    List<String> missingPartners(Quest q) {
        List<String> out = new ArrayList<>();
        if (q.showcase() == null) return out;
        for (String mod : q.showcase().with()) {
            if (host.installed(mod) == Tri.FALSE) out.add(mod);
        }
        return out;
    }

    /** The mods a quest can't run without that aren't here, by name ("Needs KnowItAll"); empty when none is missing. */
    List<String> needs(Quest q) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (String mod : missingPartners(q)) out.add(Starts.modName(mod));
        out.addAll(questgenerator.check.Dormancy.needs(q, host.engines()));
        if (!ownUseBlocks(q).isEmpty()) out.add(questgenerator.check.Dormancy.NATIVE_USE_MOD);
        return List.copyOf(out);
    }

    /**
     * The blocks with their own Use a quest's perform objectives are on, when CustomAffordances can't bind those yet
     * (no capability bind_native_use); empty when it can, or isn't here (the quest is dormant for that already).
     */
    private java.util.Set<String> ownUseBlocks(Quest q) {
        java.util.Set<String> engines = host.engines();
        if (!engines.contains("affordances") || engines.contains(questgenerator.check.Dormancy.AFFORDANCE_NATIVE_USE)) return java.util.Set.of();
        return questgenerator.check.Dormancy.ownUseBlocks(q, bindings.get(q.fullId()), host::ownUse);
    }

    /** Why a quest is dormant here (section 12): empty when it can run. */
    public List<String> dormant(String fullId) {
        Quest q = quests.get(fullId);
        if (q == null) return List.of("not loaded");
        Map<String, Binding> b = new HashMap<>();
        if (bindings.get(fullId) != null) b.put(game, bindings.get(fullId));
        List<String> out = new ArrayList<>(questgenerator.check.Dormancy.reasons(q, b.isEmpty() && q.things().isEmpty() ? Map.of() : b, game, host.engines()));
        for (String mod : missingPartners(q)) out.add("needs " + Starts.modName(mod) + ", which isn't installed");
        java.util.Set<String> ownUse = ownUseBlocks(q);
        if (!ownUse.isEmpty()) {
            out.add("a perform objective on " + String.join(", ", ownUse) + " (a block with its own Use) needs a newer CustomAffordances (capability bind_native_use)");
        }
        for (String p : neededPlaces(q)) {
            if (!places.containsKey(p)) out.add("waits for the place " + p + " (its mod registers it)");
        }
        for (questgenerator.model.Node n : placeAliases(q)) {
            String w = n.text("world"), p = n.text("place");
            if (w != null && place(p, w) == null) out.add("waits for the place " + p + " in the world " + w + " (its mod registers it)");
        }
        if (q.modes() != null && out.isEmpty() && availableModes(fullId, null).isEmpty()) out.add("none of its modes is available here");
        return out.stream().distinct().toList(); // two aliases may wait for one place
    }

    // ---- places other mods register (6.2, operators.md: registerPlace) ------------------------------------------

    /** A place another mod registered: a world and a position. */
    public record Place(String world, double x, double y, double z) {}

    /** By qualified name, one per world, in the order they were registered. */
    private final Map<String, List<Place>> places = new HashMap<>();

    /**
     * Another mod registers a place by name (the Nativity while it stands); quests use it as
     * {@code { "anchor": "place", "place": "<mod id>/<name>" }}. The same name may stand once in each world;
     * registering it again in a world moves that one. Not saved: a mod registers its places again after a restart.
     */
    public void registerPlace(String modId, String name, String world, double x, double y, double z) {
        if (modId == null || name == null || modId.isBlank() || name.isBlank()) throw new IllegalArgumentException("a place needs a mod id and a name");
        List<Place> all = new ArrayList<>(places.getOrDefault(modId + "/" + name, List.of()));
        all.removeIf(p -> worldName(p.world()).equals(worldName(world)));
        all.add(new Place(world, x, y, z));
        places.put(modId + "/" + name, List.copyOf(all));
        host.log(null, "place registered: " + modId + "/" + name + " at " + (world == null ? "" : world + " ") + Math.round(x) + "," + Math.round(y) + "," + Math.round(z));
    }

    /** A world's name as places are told apart by: the default world has one, given or not. */
    private String worldName(String world) {
        return world != null ? world : String.valueOf(host.homeWorld());
    }

    /** Takes a registered place away in one world (null: the default one). Returns whether it was there. */
    public boolean unregisterPlace(String modId, String name, String world) {
        String key = modId + "/" + name;
        List<Place> left = new ArrayList<>(places.getOrDefault(key, List.of()));
        if (!left.removeIf(p -> worldName(p.world()).equals(worldName(world)))) return false;
        if (left.isEmpty()) places.remove(key);
        else places.put(key, List.copyOf(left));
        host.log(null, "place unregistered: " + key + " in " + worldName(world));
        return true;
    }

    /** Takes a registered place away in every world; aliases already filled from it keep their position. Returns whether it was there. */
    public boolean unregisterPlace(String modId, String name) {
        boolean was = places.remove(modId + "/" + name) != null;
        if (was) host.log(null, "place unregistered: " + modId + "/" + name);
        return was;
    }

    /** On a reload: the places other mods registered with the engine this one replaces. */
    public void keepPlaces(Engine from) {
        if (from != null) places.putAll(from.places);
    }

    /** A registered place by its qualified name when no player's world says which: the default world's, else the first registered; or null. */
    public Place place(String qualified) {
        Place home = place(qualified, null);
        if (home != null) return home;
        List<Place> all = qualified == null ? null : places.get(qualified);
        return all == null ? null : all.get(0);
    }

    /** The registered place of that name in one world (null: the default one), or null when none stands there. */
    public Place place(String qualified, String world) {
        if (qualified == null) return null;
        for (Place p : places.getOrDefault(qualified, List.of())) {
            if (worldName(p.world()).equals(worldName(world))) return p;
        }
        return null;
    }

    /** The registered places a quest can't start without that it wants in its run's own world. */
    private static List<String> neededPlaces(Quest q) {
        List<String> out = new ArrayList<>();
        for (questgenerator.model.Node n : placeAliases(q)) {
            if (n.text("world") == null) out.add(n.text("place"));
        }
        return out;
    }

    /** The aliases on registered places a quest can't start without (an optional one, or one with {@code otherwise}, doesn't count). */
    private static List<questgenerator.model.Node> placeAliases(Quest q) {
        List<questgenerator.model.Node> out = new ArrayList<>();
        for (questgenerator.model.Node n : q.aliases().values()) {
            String p = n.text("place");
            if ("location".equals(n.type()) && "place".equals(n.text("anchor")) && p != null && p.indexOf('/') >= 0
                    && !n.flag("optional") && n.fields().get("otherwise") == null) out.add(n);
        }
        return out;
    }

    /**
     * The worlds a player has to be in to start a personal quest whose places other mods registered: empty when the
     * world they're in has them all, when it isn't known, or when a place stands nowhere (the quest is dormant then).
     */
    List<String> worldsFor(Quest q, String player) {
        List<String> needed = q.isShared() || player == null ? List.of() : neededPlaces(q);
        String here = needed.isEmpty() ? null : host.worldOf(player);
        if (here == null) return List.of();
        java.util.Set<String> worlds = null;
        boolean all = true;
        for (String p : needed) {
            java.util.Set<String> in = new java.util.TreeSet<>();
            for (Place at : places.getOrDefault(p, List.of())) in.add(worldName(at.world()));
            if (in.isEmpty()) return List.of();
            all &= in.contains(here);
            if (worlds == null) worlds = in;
            else worlds.retainAll(in);
        }
        // Places with no world in common: no world would do, so where they stand isn't worth naming.
        return all ? List.of() : worlds.isEmpty() ? List.of("?") : List.copyOf(worlds);
    }

    /** Why a quest can't start in the world the player is in: its places stand in another. */
    static final String OTHER_WORLD = "questgenerator.talk.other_world";

    // ---- offered quests (3.2, start: offer) ----------------------------------------------------------------

    /**
     * The quests listed in a player's Offered tab (2026-11-13): every quest with {@code start: offer} (or an
     * {@code offer} way in) that is available to them now. A personal quest is available when {@link #unavailable}
     * says so; a shared one while it runs and the player isn't in it yet (accepting joins it).
     */
    public List<Quest> offered(String player) {
        List<Quest> out = new ArrayList<>();
        for (Quest q : quests.values()) {
            // A showcase quest is listed in the Showcase tab, never here (3.8); a retired one nowhere (3.9).
            if (!q.availability().startsBy("offer") || q.silent() || q.retired() || q.showcase() != null) continue;
            if (q.isShared()) {
                Instance in = runningFor(q, null);
                if (in != null && !in.test && !in.participants().contains(player) && dormant(q.fullId()).isEmpty() && host.questOn(q)) out.add(q);
            } else if (unavailable(q.fullId(), player) == null) {
                out.add(q);
            }
        }
        out.sort(java.util.Comparator.comparing(Quest::fullId));
        return out;
    }

    /**
     * A player accepts an offered quest (the Offered tab's Accept): a personal one starts for them by its
     * {@code offer} way in, in the mode they chose; a shared one that's running takes them in. Returns why it
     * couldn't (a text key), or null when it did.
     */
    public String accept(String fullId, String player, String mode) {
        Quest q = quests.get(fullId);
        if (q == null || !q.availability().startsBy("offer")) return "questgenerator.talk.not_offered";
        if (q.retired()) return "questgenerator.talk.retired";
        if (q.isShared()) {
            Instance in = runningFor(q, null);
            if (in == null || in.test) return "questgenerator.talk.not_offered";
            in.join(player);
            in.update();
            return null;
        }
        String why = unavailable(fullId, player);
        if (why != null) return why;
        String entry = null;
        for (Quest.Entry e : q.availability().entries()) {
            if ("offer".equals(e.start())) {
                entry = e.id();
                break;
            }
        }
        return start(fullId, player, false, mode, entry) == null ? "questgenerator.talk.running" : null;
    }

    /** Starts a quest a giver offered, by its {@code giver} way in, with its giver aliases filled by that NPC. */
    Instance startFromGiver(String fullId, String player, String npc) {
        return startFromGiver(fullId, player, npc, null);
    }

    /** The same in a mode; a quest with no {@code giver} way in starts by its {@code offer} one. */
    Instance startFromGiver(String fullId, String player, String npc, String mode) {
        Quest q = quests.get(fullId);
        if (q == null) return null;
        String entry = null;
        for (Quest.Entry e : q.availability().entries()) {
            if ("giver".equals(e.start())) {
                entry = e.id();
                break;
            }
            if (entry == null && "offer".equals(e.start())) entry = e.id();
        }
        startingGiver = npc;
        try {
            return start(fullId, player, false, mode, entry);
        } finally {
            startingGiver = null;
        }
    }

    // ---- quest items (the API for Generous Operator) -------------------------------------------------------

    /**
     * What a player's active quests need and the player doesn't hold (operators.md, "For mod authors"). A quest
     * item ({@code given}) counts when an active step's objective names its thing; with {@code includeGathered},
     * so does each item an active {@code collect} or {@code turn_in} objective asks for ({@code gathered}).
     */
    public List<questgenerator.api.MissingItem> missingItems(String player, boolean includeGathered) {
        List<questgenerator.api.MissingItem> out = new ArrayList<>();
        for (Instance in : running) {
            if (!in.participants().contains(player) && !player.equals(in.starter)) continue;
            Quest q = in.quest;
            Map<String, Quest.QuestItem> byThing = new HashMap<>();
            for (Quest.QuestItem qi : q.items().values()) byThing.putIfAbsent(qi.thing(), qi);
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int n = 0; n < q.steps().size(); n++) {
                questgenerator.model.Step s = q.steps().get(n);
                if (in.step(s.id()) != Instance.StepState.ACTIVE) continue;
                for (int k = 0; k < s.objectives().size(); k++) {
                    questgenerator.model.Node o = s.objectives().get(k);
                    String thing = o.text("thing") != null ? o.text("thing") : o.text("holding");
                    if (thing == null || !seen.add(s.id() + "|" + thing)) continue;
                    Quest.QuestItem qi = byThing.get(thing);
                    boolean gathered = qi == null && ("collect".equals(o.type()) || "turn_in".equals(o.type()));
                    if (qi == null && !(gathered && includeGathered)) continue;
                    long need = qi != null && !"collect".equals(o.type()) && !"turn_in".equals(o.type()) ? 1 : in.target(s.id(), k, player);
                    if ("turn_in".equals(o.type()) && in.progress(s.id(), k, player) >= need) continue;
                    long held = host.held(in, player, thing);
                    if (held < 0 || held >= need) continue;
                    String why = held == 0 ? "not in inventory" : "holds " + held + " of " + need;
                    String stepName = s.journal() == null ? s.id() : host.text(player, s.journal());
                    String kit = qi == null ? null : qi.kit().indexOf('/') < 0 ? q.mod() + "/" + qi.kit() : qi.kit();
                    out.add(new questgenerator.api.MissingItem(q.mod(), q.id(), host.text(player, q.title()), n + 1, s.id(), stepName,
                            qi == null ? "gathered" : "given", kit, host.itemOf(in, thing), need - held, why));
                }
            }
        }
        return out;
    }

    /** Generous Operator gave a missing item again: logged against the instance. */
    public void itemReplaced(String player, String questMod, String questId, String stepId, String kind, String kitOrItem,
            long count, String giver) {
        Quest q = quests.get(questMod + "/" + questId);
        Instance in = q == null ? null : runningFor(q, player);
        String line = "quest item replaced for " + player + ": " + kind + " " + kitOrItem + " x" + count + " at step " + stepId
                + (giver == null ? "" : ", by " + giver);
        if (in != null) host.log(in, line);
        else host.log(null, questMod + "/" + questId + " (not running): " + line);
    }

    // ---- saving -------------------------------------------------------------------------------------------

    /** The save format's version. */
    public static final long SAVE_FORMAT = 1;

    /** Everything to carry across a restart, as plain JSON values ({@code Json.write} writes it). */
    public Map<String, Object> save() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("format", SAVE_FORMAT);
        m.put("nextId", nextId);
        Map<String, Object> h = new java.util.TreeMap<>();
        history.forEach((q, byPlayer) -> {
            Map<String, Object> p = new java.util.TreeMap<>();
            byPlayer.forEach((k, v) -> p.put(k, v.name()));
            h.put(q, p);
        });
        m.put("history", h);
        m.put("serverFacts", new java.util.TreeMap<>(serverFacts));
        Map<String, Object> pq = new java.util.TreeMap<>();
        playerQuestFacts.forEach((k, byPlayer) -> pq.put(k, new java.util.TreeMap<>(byPlayer)));
        m.put("playerQuestFacts", pq);
        Map<String, Object> ex = new java.util.TreeMap<>();
        exported.forEach((q, byPlayer) -> {
            Map<String, Object> p = new java.util.TreeMap<>();
            byPlayer.forEach((k, v) -> p.put(k, new java.util.TreeMap<>(v)));
            ex.put(q, p);
        });
        m.put("exported", ex);
        List<Object> ins = new ArrayList<>();
        for (Instance in : running) {
            if (!in.test) ins.add(in.save());
        }
        ins.addAll(onHold);
        m.put("instances", ins);
        // Try it's tests, in a slot of their own (constructor.md 6: a test survives a restart; no rewards, no
        // history), each with when its author last had it.
        List<Object> tests = new ArrayList<>();
        long at = host.now();
        java.util.Set<String> online = new java.util.HashSet<>(host.online());
        for (Instance in : running) {
            if (!in.test) continue;
            if (in.starter == null || online.contains(in.starter) || in.participants().stream().anyMatch(online::contains)) testTouched.put(in.id, at);
            Map<String, Object> t = new LinkedHashMap<>(in.save());
            t.put("touched", testTouched.computeIfAbsent(in.id, k -> at));
            tests.add(t);
        }
        m.put("tests", tests);
        List<Object> silent = new ArrayList<>();
        for (Instance in : silentEnded.values()) silent.add(in.save());
        m.put("silentEnded", silent);
        Map<String, Object> ends = new java.util.TreeMap<>();
        endedAt.forEach((q, byPlayer) -> ends.put(q, new java.util.TreeMap<>(byPlayer)));
        m.put("endedAt", ends);
        Map<String, Object> rs = new java.util.TreeMap<>();
        runs.forEach((q, byOwner) -> rs.put(q, new java.util.TreeMap<>(byOwner)));
        m.put("runs", rs);
        List<Object> qs = new ArrayList<>();
        for (Queued q : queued) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("quest", q.quest());
            one.put("player", q.player());
            if (q.mode() != null) one.put("mode", q.mode());
            qs.add(one);
        }
        m.put("queued", qs);
        Map<String, Object> last = new java.util.TreeMap<>();
        lastSteps.forEach((q, byPlayer) -> {
            Map<String, Object> p = new java.util.TreeMap<>();
            byPlayer.forEach((k, st) -> {
                Map<String, Object> one = new java.util.TreeMap<>();
                st.forEach((s, v) -> one.put(s, v.name()));
                p.put(k, one);
            });
            last.put(q, p);
        });
        m.put("lastSteps", last);
        Map<String, Object> cd = new java.util.TreeMap<>();
        long now = host.now();
        talks.cooldowns.forEach((k, v) -> {
            if (v > now) cd.put(k, v);
        });
        m.put("cooldowns", cd);
        Map<String, Object> js = new java.util.TreeMap<>();
        journals.forEach((p, lines) -> {
            List<Object> l = new ArrayList<>();
            for (JournalLine j : lines) l.add(List.of(j.quest(), j.instance(), j.key(), j.at()));
            js.put(p, l);
        });
        m.put("journals", js);
        Map<String, Object> os = new java.util.TreeMap<>();
        occasionStartedFor.forEach((q, byOwner) -> os.put(q, new java.util.TreeMap<>(byOwner)));
        m.put("occasionStarts", os);
        Map<String, Object> rp = new java.util.TreeMap<>();
        reachedPlaces.forEach((q, byPlayer) -> {
            Map<String, Object> p = new java.util.TreeMap<>();
            byPlayer.forEach((k, l) -> {
                List<Object> pts = new ArrayList<>();
                for (double[] d : l) {
                    pts.add(d.length >= 5 ? List.of(Math.round(d[0]), Math.round(d[1]), Math.round(d[2]), (long) d[3], (long) d[4])
                            : List.of(Math.round(d[0]), Math.round(d[1]), Math.round(d[2])));
                }
                p.put(k, pts);
            });
            rp.put(q, p);
        });
        m.put("reachedPlaces", rp);
        Map<String, Object> days = new java.util.TreeMap<>();
        for (Instance in : running) {
            Long d = instanceDays.get(in.id);
            if (d != null) days.put(String.valueOf(in.id), d);
        }
        m.put("instanceDays", days);
        return m;
    }

    /**
     * Restores a save, after every mod's content is {@link #add added} and before the first tick. Returns notes
     * for {@code quests.log}: instances on hold, definitions that changed, steps dropped.
     */
    @SuppressWarnings("unchecked")
    public List<String> restore(Map<String, Object> m) {
        List<String> notes = new ArrayList<>();
        if (!(m.get("format") instanceof Long f) || f > SAVE_FORMAT) {
            notes.add("the save's format (" + m.get("format") + ") is newer than this QuestGenerator's (" + SAVE_FORMAT + "): not restored");
            return notes;
        }
        if (m.get("history") instanceof Map<?, ?> h) {
            for (Map.Entry<?, ?> e : h.entrySet()) {
                if (!(e.getValue() instanceof Map<?, ?> byPlayer)) continue;
                Map<String, Instance.State> into = history.computeIfAbsent(String.valueOf(e.getKey()), k -> new HashMap<>());
                for (Map.Entry<?, ?> p : byPlayer.entrySet()) into.put(String.valueOf(p.getKey()), Instance.State.valueOf(String.valueOf(p.getValue())));
            }
        }
        if (m.get("serverFacts") instanceof Map<?, ?> sf) serverFacts.putAll((Map<String, Object>) sf);
        if (m.get("playerQuestFacts") instanceof Map<?, ?> pq) {
            for (Map.Entry<?, ?> e : pq.entrySet()) {
                if (e.getValue() instanceof Map<?, ?> byPlayer) playerQuestFacts.put(String.valueOf(e.getKey()), new HashMap<>((Map<String, Object>) byPlayer));
            }
        }
        if (m.get("exported") instanceof Map<?, ?> ex) {
            for (Map.Entry<?, ?> e : ex.entrySet()) {
                if (!(e.getValue() instanceof Map<?, ?> byPlayer)) continue;
                Map<String, Map<String, Object>> into = exported.computeIfAbsent(String.valueOf(e.getKey()), k -> new HashMap<>());
                for (Map.Entry<?, ?> p : byPlayer.entrySet()) {
                    if (p.getValue() instanceof Map<?, ?> facts) into.put(String.valueOf(p.getKey()), new HashMap<>((Map<String, Object>) facts));
                }
            }
        }
        if (m.get("endedAt") instanceof Map<?, ?> ends) {
            for (Map.Entry<?, ?> e : ends.entrySet()) {
                if (!(e.getValue() instanceof Map<?, ?> byPlayer)) continue;
                Map<String, Long> into = endedAt.computeIfAbsent(String.valueOf(e.getKey()), k -> new HashMap<>());
                for (Map.Entry<?, ?> p : byPlayer.entrySet()) {
                    if (p.getValue() instanceof Long l) into.put(String.valueOf(p.getKey()), l);
                }
            }
        }
        if (m.get("runs") instanceof Map<?, ?> rs) {
            for (Map.Entry<?, ?> e : rs.entrySet()) {
                if (!(e.getValue() instanceof Map<?, ?> byOwner)) continue;
                Map<String, Long> into = runs.computeIfAbsent(String.valueOf(e.getKey()), k -> new HashMap<>());
                for (Map.Entry<?, ?> p : byOwner.entrySet()) {
                    if (p.getValue() instanceof Long l) into.put(String.valueOf(p.getKey()), l);
                }
            }
        } else {
            // A save from before runs were numbered: whoever has had a quest has had it once, as far as anyone knows.
            history.forEach((q, byOwner) -> byOwner.keySet().forEach(k -> runs.computeIfAbsent(q, x -> new HashMap<>()).put(k, 1L)));
        }
        if (m.get("queued") instanceof List<?> qs) {
            for (Object o : qs) {
                if (o instanceof Map<?, ?> q) queued.add(new Queued(String.valueOf(q.get("quest")), String.valueOf(q.get("player")), q.get("mode") instanceof String s ? s : null));
            }
        }
        if (m.get("lastSteps") instanceof Map<?, ?> last) {
            for (Map.Entry<?, ?> e : last.entrySet()) {
                if (!(e.getValue() instanceof Map<?, ?> byPlayer)) continue;
                Map<String, Map<String, Instance.StepState>> into = lastSteps.computeIfAbsent(String.valueOf(e.getKey()), k -> new HashMap<>());
                for (Map.Entry<?, ?> p : byPlayer.entrySet()) {
                    if (!(p.getValue() instanceof Map<?, ?> st)) continue;
                    Map<String, Instance.StepState> one = new HashMap<>();
                    st.forEach((s, v) -> one.put(String.valueOf(s), Instance.StepState.valueOf(String.valueOf(v))));
                    into.put(String.valueOf(p.getKey()), Map.copyOf(one));
                }
            }
        }
        if (m.get("reachedPlaces") instanceof Map<?, ?> rp) {
            for (Map.Entry<?, ?> e : rp.entrySet()) {
                if (!(e.getValue() instanceof Map<?, ?> byPlayer)) continue;
                for (Map.Entry<?, ?> p : byPlayer.entrySet()) {
                    if (!(p.getValue() instanceof List<?> pts)) continue;
                    for (Object o : pts) {
                        if (!(o instanceof List<?> v) || v.size() < 3) continue;
                        double[] d = new double[v.size() >= 5 ? 5 : 3];
                        boolean ok = true;
                        for (int k = 0; k < d.length; k++) {
                            if (v.get(k) instanceof Number n) d[k] = n.doubleValue();
                            else ok = false;
                        }
                        if (ok) addReached(String.valueOf(e.getKey()), String.valueOf(p.getKey()), d);
                    }
                }
            }
        }
        if (m.get("instanceDays") instanceof Map<?, ?> days) {
            for (Map.Entry<?, ?> d : days.entrySet()) {
                try {
                    if (d.getValue() instanceof Number n) instanceDays.put(Long.parseLong(String.valueOf(d.getKey())), n.longValue());
                } catch (NumberFormatException ignored) {
                    // Not an instance id.
                }
            }
        }
        if (m.get("occasionStarts") instanceof Map<?, ?> os) {
            for (Map.Entry<?, ?> e : os.entrySet()) {
                if (!(e.getValue() instanceof Map<?, ?> byOwner)) continue;
                Map<String, String> into = occasionStartedFor.computeIfAbsent(String.valueOf(e.getKey()), k -> new HashMap<>());
                byOwner.forEach((k, v) -> into.put(String.valueOf(k), String.valueOf(v)));
            }
        }
        if (m.get("cooldowns") instanceof Map<?, ?> cd) {
            for (Map.Entry<?, ?> e : cd.entrySet()) {
                if (e.getValue() instanceof Long l) talks.cooldowns.put(String.valueOf(e.getKey()), l);
            }
        }
        if (m.get("journals") instanceof Map<?, ?> js) {
            for (Map.Entry<?, ?> e : js.entrySet()) {
                if (!(e.getValue() instanceof List<?> lines)) continue;
                List<JournalLine> into = journals.computeIfAbsent(String.valueOf(e.getKey()), k -> new ArrayList<>());
                for (Object o : lines) {
                    if (o instanceof List<?> j && j.size() == 4 && j.get(1) instanceof Long id && j.get(3) instanceof Long at) {
                        into.add(new JournalLine(String.valueOf(j.get(0)), id, String.valueOf(j.get(2)), at));
                    }
                }
            }
        }
        long maxId = 0;
        for (boolean silent : new boolean[] { false, true }) {
            if (!(m.get(silent ? "silentEnded" : "instances") instanceof List<?> list)) continue;
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> raw)) continue;
                Map<String, Object> im = (Map<String, Object>) raw;
                String full = String.valueOf(im.get("quest"));
                String label = full + " #" + im.get("id") + (im.get("starter") == null ? "" : " for " + im.get("starter"));
                Quest q = quests.get(full);
                if (q == null) {
                    if (!silent) onHold.add(im);
                    notes.add(label + ": the quest isn't loaded; kept on hold, unchanged");
                    continue;
                }
                List<String> mine = new ArrayList<>();
                Instance in;
                try {
                    in = Instance.restore(this, host, q, bindings.get(full), im, mine);
                } catch (RuntimeException bad) {
                    if (!silent) onHold.add(im);
                    notes.add(label + ": can't be restored (" + bad.getMessage() + "); kept on hold, unchanged");
                    continue;
                }
                maxId = Math.max(maxId, in.id);
                if (in.run == 0) in.run = 1; // saved before runs were numbered
                String now = hashes.get(full);
                if (in.definition != null && now != null && !now.equals(in.definition)) {
                    mine.add(0, "its definition changed since it was saved (" + in.definition + " to " + now + ")");
                    in.definition = now;
                }
                for (String n : mine) notes.add(label + ": " + n);
                if (silent) silentEnded.put(full + "|" + in.starter, in);
                else if (in.running() && runningFor(q, in.owner.player()) != null) {
                    // One live run per player per quest: one held since an earlier start, while they began another.
                    onHold.add(im);
                    notes.add(label + ": they're already on this quest (#" + runningFor(q, in.owner.player()).id + "); kept on hold, unchanged");
                } else if (in.running()) {
                    running.add(in);
                    in.askAgain();
                }
            }
        }
        if (m.get("tests") instanceof List<?> tests) {
            for (Object o : tests) {
                if (!(o instanceof Map<?, ?> raw)) continue;
                Map<String, Object> im = (Map<String, Object>) raw;
                String full = String.valueOf(im.get("quest"));
                String label = "test " + full + " #" + im.get("id");
                long touched = im.get("touched") instanceof Long t ? t : 0L;
                Quest q = quests.get(full);
                if (host.now() - touched > TEST_KEPT_SECONDS) {
                    notes.add(label + ": untouched for 7 days, discarded");
                    continue;
                }
                if (q == null) {
                    notes.add(label + ": its test quest isn't loaded, discarded");
                    continue;
                }
                try {
                    List<String> mine = new ArrayList<>();
                    Instance in = Instance.restore(this, host, q, bindings.get(full), im, mine);
                    in.test = true;
                    maxId = Math.max(maxId, in.id);
                    if (in.running()) {
                        running.add(in);
                        testTouched.put(in.id, touched);
                    }
                    for (String n : mine) notes.add(label + ": " + n);
                } catch (RuntimeException bad) {
                    notes.add(label + ": can't be restored (" + bad.getMessage() + "), discarded");
                }
            }
        }
        nextId = Math.max(nextId, Math.max(maxId + 1, m.get("nextId") instanceof Long n ? n : 1));
        for (Quest q : quests.values()) changed(q);
        return notes;
    }

    /** A test (Try it) is kept across restarts until it's untouched this long (constructor.md 6: 7 days). */
    public static final long TEST_KEPT_SECONDS = 7L * 24 * 3600;
    /** When each running test's author last had it (seconds), by instance id. */
    private final Map<Long, Long> testTouched = new HashMap<>();

    /** Saved instances whose quest isn't loaded now. */
    public int onHold() {
        return onHold.size();
    }

    // ---- what instances ask -------------------------------------------------------------------------------

    void ended(Instance in) {
        running.remove(in);
        host.ended(in);
        if (in.test) {
            questNews(in);
            return;
        }
        endedAt.computeIfAbsent(in.quest.fullId(), k -> new HashMap<>()).put(in.owner.key(), host.now());
        if (in.quest.silent()) silentEnded.put(in.quest.fullId() + "|" + in.starter, in);
        history.computeIfAbsent(in.quest.fullId(), k -> new HashMap<>()).put(in.owner.key(), in.state());
        // A shared or group quest is also in each participant's own history, so their Quest Log lists it as done
        // (the finished Turkey Chase didn't show). Conditions still read the owner's entry (state()).
        for (String p : in.participants()) {
            if (p.equals(in.owner.key())) continue;
            history.get(in.quest.fullId()).put(p, in.state());
            endedAt.get(in.quest.fullId()).put(p, host.now());
        }
        keepLastSteps(in);
        for (String f : in.quest.exports()) {
            Quest.Fact fact = in.quest.facts().get(f);
            Map<String, Map<String, Object>> byPlayer = exported.computeIfAbsent(in.quest.fullId(), k -> new HashMap<>());
            if (fact.perPlayer()) {
                for (String p : in.participants()) byPlayer.computeIfAbsent(p, k -> new HashMap<>()).put(f, in.fact(f, p));
            } else {
                byPlayer.computeIfAbsent("", k -> new HashMap<>()).put(f, in.fact(f, null));
            }
        }
        changed(in);
        questNews(in);
    }

    // ---- what other mods hear and ask ----------------------------------------------------------------------------

    /** The step states each player's last finished run of a quest ended with: quest full id, player, step. */
    private final Map<String, Map<String, Map<String, Instance.StepState>>> lastSteps = new HashMap<>();

    private void keepLastSteps(Instance in) {
        Map<String, Instance.StepState> st = new HashMap<>();
        for (questgenerator.model.Step s : in.quest.steps()) {
            Instance.StepState v = in.step(s.id());
            // The terminal step a finished quest ended on is over too.
            if (v == Instance.StepState.ACTIVE) v = in.state() == Instance.State.COMPLETE ? Instance.StepState.COMPLETE : Instance.StepState.FAILED;
            if (v != Instance.StepState.INACTIVE) st.put(s.id(), v);
        }
        Map<String, Map<String, Instance.StepState>> byPlayer = lastSteps.computeIfAbsent(in.quest.fullId(), k -> new HashMap<>());
        byPlayer.put(in.owner.key(), Map.copyOf(st));
        for (String p : in.participants()) byPlayer.put(p, Map.copyOf(st));
    }

    private volatile Standings standings = Standings.NONE;

    /** Where every player stands in every loaded quest: an immutable picture, so any thread may read it. */
    public Standings standings() {
        return standings;
    }

    /** An instance's state, steps or participants changed: the picture other mods read is drawn again for its quest. */
    void changed(Instance in) {
        if (in.id != 0 && !in.test && quests.get(in.quest.fullId()) == in.quest) changed(in.quest);
    }

    private void changed(Quest q) {
        String full = q.fullId();
        Map<String, Standings.Standing> m = new HashMap<>();
        Map<String, Map<String, Instance.StepState>> steps = lastSteps.getOrDefault(full, Map.of());
        history.getOrDefault(full, Map.of()).forEach((p, st) -> m.put(p, new Standings.Standing(st, steps.getOrDefault(p, Map.of()))));
        if (q.silent()) {
            // Records from before the last steps were kept: the ended instances are.
            for (Instance in : silentEnded.values()) {
                if (in.quest == q && in.starter != null && !steps.containsKey(in.starter)) m.put(in.starter, Standings.Standing.of(in));
            }
        }
        for (Instance in : running) {
            if (in.quest != q || in.test) continue;
            Standings.Standing now = Standings.Standing.of(in);
            m.put(in.owner.key(), now);
            for (String p : in.participants()) m.put(p, now);
        }
        standings = standings.with(full, q.isShared() ? Owner.SERVER.key() : null, m);
    }

    /**
     * Whether a quest is {@code available} to a player now ({@code questgenerator.quest}). On the engine's thread
     * only: it checks the quest's {@code requires}. A quest that isn't loaded is FALSE.
     */
    public Tri availableTo(String fullId, String player) {
        Quest q = quests.get(fullId);
        return Tri.of(q != null && available(q, player));
    }

    /** How many quests' availability is worked out a tick, for questions from other threads. */
    static final int AVAILABLE_A_TICK = 60;

    /** What {@link #availableTo} last said, by quest and player, for the players online; a new map at each change. */
    private volatile Map<String, Tri> availableSeen = Map.of();
    /** Where {@link #noteAvailable} goes on at the next tick, in the quests of each player online in turn. */
    private int availableNext;

    /** {@link #availableTo} on any thread, as of the last few seconds; UNKNOWN for a player who only just came. */
    public Tri availableSeen(String fullId, String player) {
        if (!standings.knows(fullId)) return Tri.FALSE;
        return player == null ? Tri.UNKNOWN : availableSeen.getOrDefault(fullId + "|" + player, Tri.UNKNOWN);
    }

    private void noteAvailable() {
        List<String> online = host.online(), ids = List.copyOf(quests.keySet());
        int all = online.size() * ids.size();
        if (all == 0) {
            if (!availableSeen.isEmpty()) availableSeen = Map.of();
            return;
        }
        Map<String, Tri> now = new HashMap<>(availableSeen);
        if (availableNext >= all) {
            availableNext = 0;
            java.util.Set<String> here = new java.util.HashSet<>(online);
            now.keySet().removeIf(k -> !here.contains(k.substring(k.lastIndexOf('|') + 1)));
        }
        for (int k = 0; k < AVAILABLE_A_TICK && availableNext < all; k++, availableNext++) {
            String player = online.get(availableNext / ids.size()), id = ids.get(availableNext % ids.size());
            now.put(id + "|" + player, availableTo(id, player));
        }
        availableSeen = Map.copyOf(now);
    }

    void stepNews(Instance in, String step, boolean complete, List<String> players) {
        if (in.id == 0 || in.quest.silent()) return;
        for (String p : players) {
            Map<String, Object> m = payload(in, p);
            m.put("step", step);
            // An operator advanced it (/quest advance): a playtest plan reads that as skipped, never passed.
            String by = in.advancedBy().get(step);
            if (complete && by != null) m.put("advanced_by", by.isEmpty() ? "operator" : by);
            host.news(new Host.News(complete ? Host.News.STEP_COMPLETED : Host.News.STEP_FAILED, p, m));
        }
    }

    private void questNews(Instance in) {
        if (in.id == 0 || in.quest.silent()) return;
        boolean complete = in.state() == Instance.State.COMPLETE;
        java.util.Set<String> credited = new java.util.LinkedHashSet<>();
        if (in.starter != null) credited.add(in.starter);
        credited.addAll(in.participants());
        for (String p : credited) {
            Map<String, Object> m = payload(in, p);
            if (!complete && in.failedWhy() != null) m.put("reason", in.failedWhy());
            if (!in.advancedBy().isEmpty()) m.put("advanced", true);
            host.news(new Host.News(complete ? Host.News.QUEST_COMPLETED : Host.News.QUEST_FAILED, p, m));
        }
    }

    private static Map<String, Object> payload(Instance in, String player) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("player", player);
        m.put("quest", in.quest.fullId());
        m.put("instance", in.id);
        if (in.run > 0) m.put("run", in.run);
        if (in.mode != null) m.put("mode", in.mode);
        if (in.quest.showcase() != null) {
            m.put("showcase", in.quest.showcase().kind());
            if (!in.quest.showcase().with().isEmpty()) m.put("with", in.quest.showcase().with());
        }
        if (in.test) m.put("test", true);
        return m;
    }

    /** The state of a quest for a player (or, for a shared quest, the server); null: never started. */
    public Instance.State state(String fullId, String player) {
        Map<String, Instance.State> h = history.get(fullId);
        if (h == null) return null;
        Quest q = quests.get(fullId);
        return h.get(q != null && q.isShared() ? Owner.SERVER.key() : player);
    }

    /**
     * An operator's reset (operators.md, "Fixes"; {@code /quest reset}): forgets a player's run of a quest, so it
     * can be taken again. A running instance is stopped first (cleanup runs). Its state, end time, exported facts,
     * kept silent record and journal lines go; facts of other quests and rewards already given stay. For a shared
     * quest, {@code player} is ignored and the server's run is forgotten. Returns whether there was anything to forget.
     */
    public boolean reset(String fullId, String player) {
        Quest q = quests.get(fullId);
        if (q == null) return false;
        boolean any = false;
        Instance in = runningFor(q, player);
        if (in != null && !in.test) {
            in.end(Instance.State.FAILED);
            any = true;
        }
        String key = q.isShared() ? Owner.SERVER.key() : player;
        Map<String, Instance.State> h = history.get(fullId);
        if (h != null && h.remove(key) != null) any = true;
        Map<String, Long> e = endedAt.get(fullId);
        if (e != null) e.remove(key);
        if (runs.containsKey(fullId)) runs.get(fullId).remove(key);
        queued.removeIf(w -> w.quest().equals(fullId) && w.player().equals(player));
        if (q.isShared()) {
            // The participants' own entries go with the server's run.
            if (h != null) h.clear();
            if (e != null) e.clear();
        }
        Map<String, Map<String, Object>> ex = exported.get(fullId);
        if (ex != null) ex.remove(key);
        Map<String, List<double[]>> rp = reachedPlaces.get(fullId);
        if (rp != null) rp.remove(key);
        if (silentEnded.remove(fullId + "|" + (q.isShared() ? null : player)) != null) any = true;
        if (q.isShared()) lastSteps.remove(fullId);
        else if (lastSteps.containsKey(fullId)) lastSteps.get(fullId).remove(player);
        waiting.remove(fullId + "|" + player);
        for (Map.Entry<String, Map<String, Object>> pq : playerQuestFacts.entrySet()) {
            if (!pq.getKey().startsWith(fullId + "#")) continue;
            if (q.isShared()) {
                if (!pq.getValue().isEmpty()) any = true;
                pq.getValue().clear();
            } else if (pq.getValue().remove(player) != null) {
                any = true;
            }
        }
        if (q.isShared()) {
            for (List<JournalLine> lines : journals.values()) lines.removeIf(j -> j.quest().equals(fullId));
        } else {
            List<JournalLine> lines = journals.get(player);
            if (lines != null) lines.removeIf(j -> j.quest().equals(fullId));
        }
        changed(q);
        if (any) host.log(null, fullId + ": reset" + (q.isShared() ? "" : " for " + player));
        return any;
    }

    Object serverFact(Quest q, Quest.Fact f) {
        return serverFacts.getOrDefault(q.fullId() + "#" + f.name(), f.defaultValue());
    }

    void setServerFact(Quest q, Quest.Fact f, Object v) {
        serverFacts.put(q.fullId() + "#" + f.name(), v);
    }

    Object playerQuestFact(Quest q, Quest.Fact f, String player) {
        return playerQuestFacts.getOrDefault(q.fullId() + "#" + f.name(), Map.of()).getOrDefault(player, f.defaultValue());
    }

    void setPlayerQuestFact(Quest q, Quest.Fact f, String player, Object v) {
        playerQuestFacts.computeIfAbsent(q.fullId() + "#" + f.name(), k -> new HashMap<>()).put(player, v);
    }

    /** Ended silent instances, kept so their steps stay readable for good (3.6): quest and player. */
    private final Map<String, Instance> silentEnded = new HashMap<>();

    /**
     * The {@code step} condition with {@code quest} (11.2): a silent quest's step, for the subject. A quest that
     * isn't loaded, or never started for them, reads as never noticed (FALSE).
     */
    Tri silentStep(Instance in, Condition c, String subject) {
        if (subject == null) return Tri.UNKNOWN;
        String id = c.text("quest");
        String full = id.indexOf('/') < 0 ? in.quest.mod() + "/" + id : id;
        Quest other = quests.get(full);
        if (other == null || !other.silent()) return Tri.FALSE;
        Instance it = runningFor(other, subject);
        if (it == null) it = silentEnded.get(full + "|" + subject);
        if (it == null) return Tri.FALSE;
        Instance.StepState st = it.step(c.text("step"));
        return Tri.of(switch (c.text("is")) {
            case "active" -> st == Instance.StepState.ACTIVE;
            case "complete" -> st == Instance.StepState.COMPLETE;
            case "failed" -> st == Instance.StepState.FAILED;
            default -> st == Instance.StepState.COMPLETE || st == Instance.StepState.FAILED;
        });
    }

    Tri questCondition(Instance in, Condition c, String subject) {
        String id = c.text("quest");
        String full = id.indexOf('/') < 0 ? in.quest.mod() + "/" + id : id;
        Quest other = quests.get(full);
        if (other == null) {
            // 11.2: a quest from a mod that isn't installed is FALSE for every state, never UNKNOWN.
            int slash = full.indexOf('/');
            return "quest".equals(c.type()) && host.installed(full.substring(0, slash)) == Tri.FALSE ? Tri.FALSE : Tri.UNKNOWN;
        }
        if ("quest".equals(c.type())) {
            if (!other.isShared() && subject == null) return Tri.UNKNOWN;
            if ("available".equals(c.text("is"))) return Tri.of(available(other, subject));
            Instance.State st = state(full, subject);
            return Tri.of(switch (c.text("is")) {
                case "never" -> st == null;
                case "active" -> st == Instance.State.RUNNING;
                case "complete" -> st == Instance.State.COMPLETE;
                default -> st == Instance.State.FAILED;
            });
        }
        Quest.Fact f = other.facts().get(c.text("fact"));
        if (f == null || !other.exports().contains(f.name())) return Tri.UNKNOWN;
        Object v;
        if ("server".equals(f.scope())) {
            v = serverFact(other, f);
        } else {
            Map<String, Object> m = exported.getOrDefault(full, Map.of()).get(f.perPlayer() ? (subject == null ? "?" : subject) : "");
            v = m == null ? null : m.get(f.name());
            for (Instance r : running) {
                if (r.quest == other && (f.perPlayer() ? r.participants().contains(subject) : true)) v = r.fact(f.name(), subject);
            }
        }
        return Instance.compare(v, c.text("op"), c.fields().get("value"));
    }
}
