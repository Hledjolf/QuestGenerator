package questgenerator.run;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import questgenerator.model.Binding;
import questgenerator.model.Condition;
import questgenerator.model.Count;
import questgenerator.model.Duration;
import questgenerator.model.Node;
import questgenerator.model.Quest;
import questgenerator.model.Step;

/**
 * One running quest (quest-format.md, section 7): the step states, facts, objective progress, choices, spawn
 * ledger and timers. Steps are the instance's: in a shared quest every participant sees the same step states, and
 * objective progress and player-scope facts are each participant's own.
 *
 * <p>How a shared step's objectives complete it depends on {@code finish}: {@code first}, when any participant
 * meets them; {@code collective}, when the participants' progress added together does; {@code each}, for each
 * participant as they meet them (recorded in {@link #met}); {@code top}, never by itself: meeting them qualifies
 * a participant, and the step completes through {@code completes_on} or its timer.
 *
 * <p>Options (7.4) count progress like objectives, but only while open. With {@code choose_for: player} on a
 * shared quest, each participant's choice is recorded for them, and completes the step only under
 * {@code finish: first}.
 */
public final class Instance {

    public enum State { RUNNING, COMPLETE, FAILED }

    public enum StepState { INACTIVE, ACTIVE, COMPLETE, FAILED }

    private static final String ALL = "";

    private final Engine engine;
    private final Host host;
    public final long id;
    public final Quest quest;
    public final Binding binding;
    /** The player it started for, or null for a shared quest. */
    public final String starter;
    /** Who it belongs to: a scope key; its participants are the players taking part. */
    public final Owner owner;
    /** Whether its occasion started it (so {@code manual_time_limit} doesn't apply). */
    public final boolean byOccasion;
    /** A constructor test instance ("Try it"): rewards are only logged, and it's never saved or kept in history. */
    public boolean test;

    /** The chosen mode (3.7), or null when the quest has none. */
    public final String mode;
    public final long startedAt;
    final Rng rng;
    /** The hash of the definition it runs (quest-model.md, "by content"), or null when unknown. */
    String definition;

    private State state = State.RUNNING;
    private boolean occasionEnded;
    final Set<String> participants = new LinkedHashSet<>();
    /** The ways in, in the order they were taken (3.2). */
    private final List<String> entered = new ArrayList<>();
    private final Map<String, StepState> steps = new LinkedHashMap<>();
    private final Map<String, Long> activatedAt = new HashMap<>();
    private final Map<String, Long> pausedFor = new HashMap<>();
    private Long pausedSince;
    /** Seconds the starter has been away in all, for a test's own time limit (constructor.md 6: a test is paused while its author is away). */
    private long awayTotal;
    /** The world its player was in when it began (null: shared, or not known): which of a place's worlds its aliases mean. */
    String world;
    /** Rolled targets, by slot key ("step#index" for objectives, "step/option" for options). */
    private final Map<String, Long> targets = new HashMap<>();
    /** Progress: slot key to player to count. */
    private final Map<String, Map<String, Long>> progress = new HashMap<>();
    /** Damage dealt toward a {@code damage} objective: slot key and target to player to amount. */
    private final Map<String, Map<String, Long>> damage = new HashMap<>();
    /** Participants who met a shared step's objectives (finish each and top). */
    private final Map<String, Set<String>> met = new HashMap<>();
    /** Options chosen: "step/option" to who chose it ({@code ""} when chosen for the instance), in order. */
    private final Map<String, Set<String>> chosen = new LinkedHashMap<>();
    /** Options closed for good, by {@code closes} or {@code close}. */
    private final Set<String> closed = new HashSet<>();
    private final Map<String, Object> instanceFacts = new HashMap<>();
    private final Map<String, Map<String, Object>> playerFacts = new HashMap<>();
    /** Spawn ref to its group, for spawns still in the world. */
    private final Map<String, String> ledger = new LinkedHashMap<>();
    /** Spawn groups that have spawned (or rolled none) at least once: until then their spawns_left is UNKNOWN. */
    private final Set<String> spawnedGroups = new HashSet<>();
    /** Spawns and targets already counted: slot key to refs. */
    private final Map<String, Set<String>> counted = new HashMap<>();
    /** Alias name to the entity filling it. */
    private final Map<String, String> aliases = new HashMap<>();
    /** Aliases filled from their {@code otherwise}. */
    private final Set<String> byOtherwise = new HashSet<>();
    /** Objectives dropped from their step, by slot key: their block was lost ({@code if_lost: skip}). */
    private final Set<String> dropped = new HashSet<>();
    /**
     * Objectives waiting for an operator, by slot key: their block was lost ({@code if_lost: complete}). Nothing counts
     * for them; an operator carries the step on ({@link #operatorStep}).
     */
    private final Set<String> handedOff = new HashSet<>();
    /** Steps an operator advanced, to the operator's name ("" when unknown), in order (saved). */
    private final Map<String, String> advancedBy = new LinkedHashMap<>();
    /** When a {@code held} condition's run began, by condition pointer and subject. */
    private final Map<String, Long> heldSince = new HashMap<>();
    /** Steps whose requirement was true when last looked at. */
    private final Set<String> reqWasTrue = new HashSet<>();
    /** Steps held back while an alias they name is still filling (logged once each); shown as "Generating...". */
    private final Set<String> waitingToFill = new LinkedHashSet<>();
    /** When each alias was first seen still filling (host seconds), for the 60 s bound; not saved. */
    private final Map<String, Long> fillingSince = new HashMap<>();
    /** Optional aliases whose filling gave up: what names them goes ahead without them. */
    private final Set<String> gaveUp = new HashSet<>();

    /** How long filling may take before it gives up (quest-format.md 6, opening), in seconds. */
    public static final long FILL_GIVES_UP_SECONDS = 60;
    /** What the player is told when a required alias couldn't be filled. */
    public static final String GAVE_UP_LINE = "questgenerator.log.no_place";
    /** Actions held back, in order, while an alias they name is still filling (6, opening; not saved). */
    private final List<Held> held = new ArrayList<>();

    private record Held(List<Node> actions, String step, String player, String self) {}

    Instance(Engine engine, Host host, long id, Quest quest, Binding binding, String starter, boolean byOccasion,
            String mode, long seed) {
        this(engine, host, id, quest, binding, starter, byOccasion, mode, seed, host.now());
    }

    /** Which of its owner's runs of this quest it is, from 1; 0 for a test. */
    long run;

    /** What this run has paid out: "pointer|player" for rewards, "fill pointer" for a chest that's been opened. */
    final Set<String> paid = new HashSet<>();
    /** What the runs that were started over to get here had paid out: not paid again. */
    final Set<String> paidBefore = new HashSet<>();
    /** The quest items each player has been seen holding: "item|player". Only those can be lost. */
    final Set<String> hadItems = new HashSet<>();
    /** Where each quest item was last seen leaving its player's bag: "item|player" to the player's place then. */
    final Map<String, String> lostAt = new HashMap<>();
    /** Where {@code perform} has put a broken block back: newer than the quest, so bound with no age limit. */
    final Set<String> putBack = new HashSet<>();
    /** The losses the player has been shown a place for ("Have you checked this chest?"): "item|player". Not saved. */
    final Set<String> pointed = new HashSet<>();

    /** Notes a payment; false when a run that was started over made it already, so it isn't to be made again. */
    boolean pay(String what) {
        paid.add(what);
        return !paidBefore.contains(what);
    }

    /** Notes the quest items its players hold now. */
    void noteItems() {
        if (quest.items().isEmpty()) return;
        for (Quest.QuestItem q : quest.items().values()) {
            for (String p : participants) {
                String k = q.name() + "|" + p;
                boolean has = host.held(this, p, q.thing()) > 0;
                if (has) {
                    hadItems.add(k);
                    lostAt.remove(k);
                    pointed.remove(k);
                } else if (hadItems.contains(k) && !lostAt.containsKey(k)) {
                    String at = host.placeOf(p);
                    if (at != null) lostAt.put(k, at);
                }
            }
        }
    }

    /** How many of a thing an active or later step still asks a player for; 0 when none does. */
    long stillNeeds(String thing, String player) {
        long most = 0;
        for (Step s : quest.steps()) {
            StepState st = steps.get(s.id());
            if (st != StepState.ACTIVE && st != StepState.INACTIVE) continue;
            for (Slot slot : slots(s)) {
                Node o = slot.objective;
                if ("craft".equals(o.type()) || !thing.equals(o.text("thing")) && !thing.equals(o.text("holding"))) continue;
                boolean counts = "collect".equals(o.type()) || "turn_in".equals(o.type());
                if (st == StepState.ACTIVE && !"collect".equals(o.type()) && slotMet(slot, player)) continue;
                most = Math.max(most, counts && st == StepState.ACTIVE ? Math.max(1, target(slot.key, o, player)) : 1);
            }
        }
        return most;
    }

    /** Whether a chat line is an answer this run is waiting for from the player ({@code speak}, as an objective or an option). */
    boolean awaits(Event said) {
        if (!running() || !participants.contains(said.player())) return false;
        for (Step s : quest.steps()) {
            if (steps.get(s.id()) != StepState.ACTIVE) continue;
            for (Slot slot : slots(s)) {
                if (!"speak".equals(slot.objective.type()) || slotMet(slot, said.player())) continue;
                if (slot.option != null && !optionOpen(s, slot.option, said.player())) continue;
                if (units(slot, said, said.player()) > 0) return true;
            }
        }
        return false;
    }

    /**
     * The NPC alias a player meant, when they used {@code ref} with {@code inHand} in their hand: one an active step wants
     * that handed to, and which isn't {@code ref}. Null when there's none.
     */
    String meantFor(String player, String ref, String inHand) {
        if (!running() || !participants.contains(player)) return null;
        for (Step s : quest.steps()) {
            if (steps.get(s.id()) != StepState.ACTIVE) continue;
            for (Slot slot : slots(s)) {
                Node o = slot.objective;
                if (!"turn_in".equals(o.type()) && !"contribute".equals(o.type())) continue;
                if (slot.option != null && !optionOpen(s, slot.option, player)) continue;
                if (!thing(o.text("thing"), inHand) || "turn_in".equals(o.type()) && slotMet(slot, player)) continue;
                if (!ref.equals(aliases.get(o.text("to")))) return o.text("to");
            }
        }
        return null;
    }

    /** Which of its owner's runs of this quest this is, from 1; 0 for a test. */
    public long run() {
        return run;
    }

    private Instance(Engine engine, Host host, long id, Quest quest, Binding binding, String starter, boolean byOccasion,
            String mode, long seed, long startedAt) {
        this.engine = engine;
        this.host = host;
        this.id = id;
        this.quest = quest;
        this.binding = binding;
        this.starter = starter;
        this.owner = Owner.of(quest, starter);
        this.byOccasion = byOccasion;
        this.mode = quest.modes() == null ? null : mode == null || !quest.modes().has(mode) ? quest.modes().defaultMode() : mode;
        this.startedAt = startedAt;
        this.rng = new Rng(seed);
        for (Step s : quest.steps()) steps.put(s.id(), StepState.INACTIVE);
        for (Quest.Fact f : quest.facts().values()) {
            if ("instance".equals(f.scope())) instanceFacts.put(f.name(), f.defaultValue());
        }
        if (starter != null) participants.add(starter);
    }

    // ---- state --------------------------------------------------------------------------------------------

    public State state() {
        return state;
    }

    public boolean running() {
        return state == State.RUNNING;
    }

    public StepState step(String stepId) {
        return steps.get(stepId);
    }

    /** In the order they joined. */
    public Set<String> participants() {
        return java.util.Collections.unmodifiableSet(new LinkedHashSet<>(participants));
    }

    /** The ways in, in the order they were taken. */
    public List<String> entered() {
        return List.copyOf(entered);
    }

    /** The options chosen, as {@code <step>/<option>}, in the order they were chosen. */
    public List<String> chosen() {
        return List.copyOf(chosen.keySet());
    }

    public Object fact(String name, String player) {
        if (Quest.MODE_FACT.equals(name) && quest.modes() != null && !quest.facts().containsKey(name)) return mode;
        Quest.Fact f = quest.facts().get(name);
        if (f == null) return null;
        return switch (f.scope()) {
            case "instance" -> instanceFacts.get(name);
            case "server" -> engine.serverFact(quest, f);
            case "player_quest" -> player == null ? null : engine.playerQuestFact(quest, f, player);
            default -> player == null ? null : playerFacts.computeIfAbsent(player, p -> new HashMap<>()).getOrDefault(name, f.defaultValue());
        };
    }

    void setFact(String name, String player, Object value) {
        Quest.Fact f = quest.facts().get(name);
        if (f == null) return;
        switch (f.scope()) {
            case "instance" -> instanceFacts.put(name, value);
            case "server" -> engine.setServerFact(quest, f, value);
            case "player_quest" -> {
                if (player != null) engine.setPlayerQuestFact(quest, f, player, value);
            }
            default -> {
                if (player != null) playerFacts.computeIfAbsent(player, p -> new HashMap<>()).put(name, value);
            }
        }
    }

    /** The progress a player has made on a step's objective. */
    public long progress(String stepId, int objective, String player) {
        return progress.getOrDefault(stepId + "#" + objective, Map.of()).getOrDefault(player, 0L);
    }

    /** How many a step's objective needs from a player: its rolled count, or its fact's value. */
    public long target(String stepId, int objective, String player) {
        Step s = quest.step(stepId);
        if (s == null || objective < 0 || objective >= s.objectives().size()) return 0;
        return target(stepId + "#" + objective, s.objectives().get(objective), player);
    }

    /** The progress a player has made toward an option ({@code <step>/<option>}). */
    public long optionProgress(String option, String player) {
        return progress.getOrDefault(option, Map.of()).getOrDefault(player, 0L);
    }

    /** The participants who met a shared step's objectives. */
    public Set<String> met(String stepId) {
        return Set.copyOf(met.getOrDefault(stepId, Set.of()));
    }

    /**
     * {@code spawns_left}: UNKNOWN until every named group has spawned at least once, so a group that failed to
     * spawn isn't "none left" (the turkeys never came, and the chase ended and paid out at once).
     */
    private Tri spawnsLeftIs(List<String> groups, String op, Object value) {
        if (!spawnedGroups.containsAll(groups)) return Tri.UNKNOWN;
        return compare(spawnsLeft(groups), op, value);
    }

    /** The spawns still in the world in these groups. */
    public long spawnsLeft(List<String> groups) {
        long n = 0;
        for (String g : ledger.values()) {
            if (groups.contains(g)) n++;
        }
        return n;
    }

    /** Records one spawn, as the host makes it. */
    public void recordSpawn(String group, String ref) {
        ledger.put(ref, group);
        spawnedGroups.add(group);
    }

    public Map<String, String> ledger() {
        return Map.copyOf(ledger);
    }

    /** Records which entity fills an alias. */
    public void fillAlias(String alias, String ref) {
        aliases.put(alias, ref);
    }

    public String alias(String alias) {
        return aliases.get(alias);
    }

    /** The definition an alias is filled from: its own, or its {@code otherwise}. */
    Node aliasNode(String alias) {
        Node a = quest.aliases().get(alias);
        return a != null && byOtherwise.contains(alias) && a.fields().get("otherwise") instanceof Node o ? o : a;
    }

    void useOtherwise(String alias, boolean on) {
        if (on) byOtherwise.add(alias);
        else byOtherwise.remove(alias);
    }

    /** Forgets what fills an alias, so it's filled again. */
    void emptyAlias(String alias) {
        aliases.remove(alias);
        byOtherwise.remove(alias);
        fillingSince.remove(alias);
        gaveUp.remove(alias);
    }

    /**
     * The player went to an NPC of this role: an unfilled {@code fill: giver} alias whose thing matches it is
     * filled by that NPC. Returns the alias, or null.
     */
    String claim(String ref, String role) {
        for (Map.Entry<String, Node> e : quest.aliases().entrySet()) {
            Node a = e.getValue();
            if (!"npc".equals(a.type()) || !"giver".equals(a.text("fill")) || aliases.containsKey(e.getKey())) continue;
            if (host.thingMatches(this, a.text("thing"), role)) {
                fillAlias(e.getKey(), ref);
                host.log(this, "alias " + e.getKey() + " = " + ref + " (the " + role + " the player went to)");
                return e.getKey();
            }
        }
        return null;
    }

    /** A dialogue choice's actions, for the talking player, then the graph (section 10). */
    void dialogueActions(List<Node> actions, String player, boolean questless) {
        // A dialogue that names no quest may only have actions that need none (the loader checks), so in a stand-in,
        // which never runs, they're done one by one here. A quest's dialogue with no run of it does nothing.
        if (id == 0 && questless) {
            for (Node a : actions) act(a, null, player, null);
            return;
        }
        run(actions, null, player, null);
        if (id != 0) update();
    }

    public String aliasOf(String ref) {
        for (Map.Entry<String, String> e : aliases.entrySet()) {
            if (e.getValue().equals(ref)) return e.getKey();
        }
        return null;
    }

    boolean ownsSpawn(String ref) {
        return ledger.containsKey(ref);
    }

    // ---- saving -------------------------------------------------------------------------------------------

    /** Everything needed to carry on after a restart, as plain JSON values (maps, lists, text, numbers). */
    Map<String, Object> save() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("quest", quest.fullId());
        m.put("definition", definition);
        m.put("starter", starter);
        m.put("byOccasion", byOccasion);
        m.put("mode", mode);
        m.put("startedAt", startedAt);
        if (run > 0) m.put("run", run);
        if (world != null) m.put("world", world);
        m.put("rng", rng.state());
        m.put("state", state.name());
        m.put("occasionEnded", occasionEnded);
        m.put("participants", List.copyOf(participants));
        m.put("entered", List.copyOf(entered));
        Map<String, Object> st = new LinkedHashMap<>();
        steps.forEach((k, v) -> {
            if (v != StepState.INACTIVE) st.put(k, v.name());
        });
        m.put("steps", st);
        m.put("activatedAt", plain(activatedAt));
        m.put("pausedFor", plain(pausedFor));
        m.put("pausedSince", pausedSince);
        if (awayTotal > 0) m.put("awayTotal", awayTotal);
        m.put("targets", plain(targets));
        m.put("progress", plain(progress));
        if (!routeReached.isEmpty()) m.put("routeReached", plain(routeReached));
        m.put("damage", plain(damage));
        m.put("met", plain(met));
        Map<String, Object> ch = new LinkedHashMap<>(); // in the order chosen
        chosen.forEach((k, v) -> ch.put(k, plain(v)));
        m.put("chosen", ch);
        m.put("closed", plain(closed));
        m.put("instanceFacts", plain(instanceFacts));
        m.put("playerFacts", plain(playerFacts));
        m.put("ledger", plain(ledger));
        m.put("spawnedGroups", plain(spawnedGroups));
        m.put("counted", plain(counted));
        m.put("aliases", plain(aliases));
        if (!byOtherwise.isEmpty()) m.put("otherwise", plain(byOtherwise));
        if (!dropped.isEmpty()) m.put("dropped", plain(dropped));
        if (!handedOff.isEmpty()) m.put("handedOff", plain(handedOff));
        if (!advancedBy.isEmpty()) m.put("advancedBy", plain(advancedBy));
        if (!paid.isEmpty()) m.put("paid", plain(paid));
        if (!paidBefore.isEmpty()) m.put("paidBefore", plain(paidBefore));
        if (!hadItems.isEmpty()) m.put("hadItems", plain(hadItems));
        if (!lostAt.isEmpty()) m.put("lostAt", plain(lostAt));
        if (!putBack.isEmpty()) m.put("putBack", plain(putBack));
        m.put("heldSince", plain(heldSince));
        m.put("reqWasTrue", plain(reqWasTrue));
        return m;
    }

    /** A copy with no null keys (JSON has none) and sets as lists, in a stable order. */
    private static Object plain(Object v) {
        if (v instanceof Map<?, ?> map) {
            Map<String, Object> out = new java.util.TreeMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getKey() != null) out.put(String.valueOf(e.getKey()), plain(e.getValue()));
            }
            return out;
        }
        if (v instanceof Set<?> set) {
            List<Object> out = new ArrayList<>();
            for (Object o : set) {
                if (o != null) out.add(plain(o));
            }
            if (!(set instanceof LinkedHashSet)) out.sort((a, b) -> String.valueOf(a).compareTo(String.valueOf(b)));
            return out;
        }
        return v;
    }

    /**
     * An instance from {@link #save()}, under the definition loaded now. Steps the definition no longer has are
     * dropped (each noted); new ones start inactive. Nothing runs: the next update carries on from here.
     */
    static Instance restore(Engine engine, Host host, Quest quest, Binding binding, Map<String, Object> m, List<String> notes) {
        Instance in = new Instance(engine, host, num(m, "id"), quest, binding, str(m, "starter"),
                Boolean.TRUE.equals(m.get("byOccasion")), str(m, "mode"), num(m, "rng"), num(m, "startedAt"));
        in.definition = str(m, "definition");
        in.run = m.get("run") instanceof Long n ? n : 0;
        in.world = m.get("world") instanceof String w ? w : null;
        in.state = State.valueOf(str(m, "state"));
        in.occasionEnded = Boolean.TRUE.equals(m.get("occasionEnded"));
        in.participants.addAll(texts(m.get("participants")));
        in.entered.addAll(texts(m.get("entered")));
        // A step gone from the definition moves to the step that replaces it; with none, the instance is held
        // (quest-model.md, "Quest instances": an operator decides, nothing guesses).
        for (Map.Entry<String, Object> e : map(m, "steps").entrySet()) {
            StepState was = StepState.valueOf(String.valueOf(e.getValue()));
            if (in.steps.containsKey(e.getKey())) {
                in.steps.put(e.getKey(), was);
                continue;
            }
            Step by = null;
            for (Step s : quest.steps()) {
                if (s.replaces().contains(e.getKey())) by = s;
            }
            if (by == null) throw new IllegalStateException("step \"" + e.getKey() + "\" (" + was + ") was removed, and no step replaces it");
            notes.add("step \"" + e.getKey() + "\" is now \"" + by.id() + "\" (replaces)");
            if (in.steps.get(by.id()) == StepState.INACTIVE) in.steps.put(by.id(), was);
            Object at = map(m, "activatedAt").get(e.getKey());
            if (at instanceof Long l) in.activatedAt.putIfAbsent(by.id(), l);
        }
        longs(map(m, "activatedAt"), in.activatedAt);
        longs(map(m, "pausedFor"), in.pausedFor);
        in.pausedSince = m.get("pausedSince") instanceof Long l ? l : null;
        in.awayTotal = m.get("awayTotal") instanceof Number n ? n.longValue() : 0;
        longs(map(m, "targets"), in.targets);
        nested(map(m, "progress"), in.progress);
        nested(map(m, "routeReached"), in.routeReached);
        nested(map(m, "damage"), in.damage);
        sets(map(m, "met"), in.met, false);
        sets(map(m, "chosen"), in.chosen, true);
        in.closed.addAll(texts(m.get("closed")));
        in.instanceFacts.putAll(map(m, "instanceFacts"));
        for (Map.Entry<String, Object> e : map(m, "playerFacts").entrySet()) {
            if (e.getValue() instanceof Map<?, ?> f) in.playerFacts.put(e.getKey(), new HashMap<>(asMap(f)));
        }
        for (Map.Entry<String, Object> e : map(m, "ledger").entrySet()) in.ledger.put(e.getKey(), String.valueOf(e.getValue()));
        if (m.containsKey("spawnedGroups")) in.spawnedGroups.addAll(texts(m.get("spawnedGroups")));
        else in.spawnedGroups.addAll(in.allSpawnGroups()); // saved before spawns were recorded: as before, a missing group is none left
        in.paid.addAll(texts(m.get("paid")));
        in.paidBefore.addAll(texts(m.get("paidBefore")));
        in.hadItems.addAll(texts(m.get("hadItems")));
        for (Map.Entry<String, Object> e : map(m, "lostAt").entrySet()) in.lostAt.put(e.getKey(), String.valueOf(e.getValue()));
        in.putBack.addAll(texts(m.get("putBack")));
        sets(map(m, "counted"), in.counted, false);
        for (Map.Entry<String, Object> e : map(m, "aliases").entrySet()) in.aliases.put(e.getKey(), String.valueOf(e.getValue()));
        in.byOtherwise.addAll(texts(m.get("otherwise")));
        in.dropped.addAll(texts(m.get("dropped")));
        in.handedOff.addAll(texts(m.get("handedOff")));
        for (Map.Entry<String, Object> e : map(m, "advancedBy").entrySet()) in.advancedBy.put(e.getKey(), String.valueOf(e.getValue()));
        longs(map(m, "heldSince"), in.heldSince);
        in.reqWasTrue.addAll(texts(m.get("reqWasTrue")));
        // An active step with no activation time (an older save, or a step that's new): start its clock now.
        for (Map.Entry<String, StepState> e : in.steps.entrySet()) {
            if (e.getValue() == StepState.ACTIVE && !in.activatedAt.containsKey(e.getKey())) in.activatedAt.put(e.getKey(), host.now());
        }
        return in;
    }

    private static String str(Map<String, Object> m, String k) {
        return m.get(k) instanceof String s ? s : null;
    }

    private static long num(Map<String, Object> m, String k) {
        if (m.get(k) instanceof Long l) return l;
        throw new IllegalArgumentException("a saved instance needs a whole number \"" + k + "\"");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }

    private static Map<String, Object> map(Map<String, Object> m, String k) {
        return m.get(k) instanceof Map<?, ?> x ? asMap(x) : Map.of();
    }

    private static List<String> texts(Object v) {
        List<String> out = new ArrayList<>();
        if (v instanceof List<?> l) {
            for (Object o : l) out.add(String.valueOf(o));
        }
        return out;
    }

    private static void longs(Map<String, Object> from, Map<String, Long> into) {
        for (Map.Entry<String, Object> e : from.entrySet()) {
            if (e.getValue() instanceof Long l) into.put(e.getKey(), l);
        }
    }

    private static void nested(Map<String, Object> from, Map<String, Map<String, Long>> into) {
        for (Map.Entry<String, Object> e : from.entrySet()) {
            if (!(e.getValue() instanceof Map<?, ?> inner)) continue;
            Map<String, Long> to = new HashMap<>();
            longs(asMap(inner), to);
            into.put(e.getKey(), to);
        }
    }

    private static void sets(Map<String, Object> from, Map<String, Set<String>> into, boolean ordered) {
        for (Map.Entry<String, Object> e : from.entrySet()) {
            Set<String> to = ordered ? new LinkedHashSet<>() : new HashSet<>();
            to.addAll(texts(e.getValue()));
            into.put(e.getKey(), to);
        }
    }

    /**
     * 1 to {@code sides}, from the instance's own random numbers (1.5), for the host's choices (where a spawn
     * lands, which item of a pick), so a run can be replayed from its seed.
     */
    public long roll(long sides) {
        return sides <= 1 ? 1 : rng.die(sides);
    }

    /** The hash of the definition this instance runs. */
    public String definition() {
        return definition;
    }

    // ---- life ---------------------------------------------------------------------------------------------

    /** Runs setup, then the first way in's actions (3.2), then the graph. */
    void start(String entry) {
        if (engine.startingGiver != null) {
            for (Map.Entry<String, Node> e : quest.aliases().entrySet()) {
                if ("npc".equals(e.getValue().type()) && "giver".equals(e.getValue().text("fill"))) fillAlias(e.getKey(), engine.startingGiver);
            }
        }
        host.starting(this);
        run(quest.setup(), null, null, null);
        if (entry != null) enter(entry);
        update();
    }

    /** Records a way in, and runs its actions; a way already taken does nothing. */
    void enter(String entry) {
        if (entered.contains(entry)) return;
        entered.add(entry);
        host.log(this, "entered by: " + entry);
        for (Quest.Entry e : quest.availability().entries()) {
            if (e.id().equals(entry)) run(e.actions(), null, starter, null);
        }
    }

    void join(String player) {
        if (!participants.add(player)) return;
        host.log(this, "joined: " + player);
        engine.changed(this);
        showStanding(player, true);
    }

    /**
     * Shows a player the lights, and with {@code markers} the map markers, that stand for everyone in the quest now:
     * the setup's, the active steps', and the ended steps' that last until the quest ends. For one who joins after they
     * were shown, and (lights only, since the map provider keeps its markers) for one who comes back after a restart.
     */
    void showStanding(String player, boolean markers) {
        boolean begun = false;
        for (StepState s : steps.values()) begun |= s != StepState.INACTIVE;
        if (!begun) return; // the setup hasn't run: it shows them to everyone itself
        showStanding(quest.setup(), null, true, true, player, markers);
        for (Step s : quest.steps()) {
            StepState st = steps.get(s.id());
            if (st == StepState.INACTIVE) continue;
            showStanding(s.onStart(), s.id(), true, st == StepState.ACTIVE, player, markers);
            // How a step ended is one player's doing, unless its action says who it's for.
            if (st == StepState.COMPLETE) showStanding(s.onComplete(), s.id(), false, false, player, markers);
            if (st == StepState.FAILED) showStanding(s.onFail(), s.id(), false, false, player, markers);
        }
    }

    private void showStanding(List<Node> actions, String step, boolean forAll, boolean active, String player, boolean markers) {
        for (Node a : actions) {
            if (!"highlight".equals(a.type()) && !(markers && "marker".equals(a.type()))) continue;
            if (!active && !"quest_end".equals(a.text("until"))) continue;
            if (!forAll && !"participants".equals(a.text("to")) && !"everyone".equals(a.text("to"))) continue;
            Condition cond = a.condition("if"), who = a.condition("who");
            if (cond != null && eval(cond, owner.player()) != Tri.TRUE) continue;
            if (who != null && eval(who, player) != Tri.TRUE) continue;
            host.act(new Host.Action(this, a, null, List.of(player), null, 0, step));
        }
    }

    void occasionEnded() {
        occasionEnded = true;
    }

    /** Personal timers with {@code offline: pause} stop while the player is away. */
    void starterLeft() {
        if (pausedSince == null) pausedSince = host.now();
        for (Step s : quest.steps()) {
            if (steps.get(s.id()) == StepState.ACTIVE && s.timer() != null && "fail".equals(s.timer().offline())) {
                failStep(s, starter);
            }
        }
    }

    void starterJoined() {
        if (pausedSince == null) return;
        long away = host.now() - pausedSince;
        pausedSince = null;
        awayTotal += away;
        for (Step s : quest.steps()) {
            if (steps.get(s.id()) == StepState.ACTIVE && s.timer() != null && "pause".equals(s.timer().offline())) {
                pausedFor.merge(s.id(), away, Long::sum);
            }
        }
    }

    /** Runs the graph until nothing changes: activations, completions, failures, endings. */
    void update() {
        for (int round = 0; round < 1000 && running(); round++) {
            if (!pass()) return;
        }
    }

    private boolean pass() {
        if (flushHeld()) return true;
        if (searchGaveUp()) return false;
        if (quest.silent() && silentDone()) {
            end(State.COMPLETE);
            return false;
        }
        for (Step s : quest.steps()) {
            StepState st = steps.get(s.id());
            boolean again = s.repeatable() && (st == StepState.COMPLETE || st == StepState.FAILED);
            if (st == StepState.INACTIVE || again) {
                // A repeatable step activates again only when its requirement turns true, not while it stays true.
                boolean wasTrue = reqWasTrue.contains(s.id());
                Tri req = s.requires() == null ? Tri.TRUE : eval(s.requires(), starter);
                if (req != Tri.TRUE) {
                    reqWasTrue.remove(s.id());
                    continue;
                }
                if (again && wasTrue) continue;
                // 6, opening: a step whose actions or objectives name an alias still being filled waits for it.
                String filling = stillFilling(s.onStart(), s.objectives());
                if (!running()) return false;
                if (filling != null) {
                    if (waitingToFill.add(s.id())) host.log(this, "step " + s.id() + " waits for alias " + filling + " to fill");
                    continue;
                }
                waitingToFill.remove(s.id());
                activate(s);
                return true;
            }
            if (st != StepState.ACTIVE) continue;
            if (s.failsIf() != null && eval(s.failsIf(), owner.player()) == Tri.TRUE) {
                failStep(s, null);
                return true;
            }
            Step.Timer t = s.timer();
            if (t != null && timerLeft(s) <= 0) {
                if ("fail".equals(t.onExpire())) failStep(s, null);
                else completeStep(s, null);
                return true;
            }
            if (s.completesOn() != null && eval(s.completesOn(), owner.player()) == Tri.TRUE) {
                completeStep(s, null);
                return true;
            }
            if (!s.objectives().isEmpty() && objectivesComplete(s)) {
                completeStep(s, starter);
                return true;
            }
            // Waits and held conditions met with time, rather than by an event.
            if (s.hasChoices() && checkOptionsByTime(s)) return true;
        }
        return false;
    }

    /** A silent quest with no terminal ends complete once every step is complete (3.6). */
    private boolean silentDone() {
        for (Step s : quest.steps()) {
            if (s.isTerminal()) return false;
        }
        for (StepState st : steps.values()) {
            if (st != StepState.COMPLETE) return false;
        }
        return true;
    }

    /** Why the quest failed (a text key), when there's a line for it; or null. */
    private String failedWhy;

    String failedWhy() {
        return failedWhy;
    }

    /** The players a step's end counts for: whoever finished it where each finishes for themselves, else everyone in it. */
    private List<String> credited(String player) {
        if (owner.single()) return List.of(owner.player());
        if (player != null && "each".equals(quest.scope().finish())) return List.of(player);
        return List.copyOf(participants);
    }

    private void activate(Step s) {
        steps.put(s.id(), StepState.ACTIVE);
        engine.changed(this);
        reqWasTrue.add(s.id());
        activatedAt.put(s.id(), s.timer() != null && s.timer().duration().gameTime() ? host.gameNow() : host.now());
        pausedFor.remove(s.id());
        progress.keySet().removeIf(k -> k.startsWith(s.id() + "#") || k.startsWith(s.id() + "/"));
        counted.keySet().removeIf(k -> k.startsWith(s.id() + "#") || k.startsWith(s.id() + "/"));
        damage.keySet().removeIf(k -> k.startsWith(s.id() + "#") || k.startsWith(s.id() + "/"));
        dropped.removeIf(k -> k.startsWith(s.id() + "#") || k.startsWith(s.id() + "/"));
        handedOff.removeIf(k -> k.startsWith(s.id() + "#") || k.startsWith(s.id() + "/"));
        met.remove(s.id());
        if (s.repeatable()) {
            chosen.keySet().removeIf(k -> k.startsWith(s.id() + "/"));
        }
        for (Slot slot : slots(s)) {
            Object c = slot.objective.fields().get("count");
            if (c instanceof Count cnt && !(cnt instanceof Count.OfFact)) targets.put(slot.key, rng.roll(cnt, host.online().size()));
        }
        host.log(this, "step active: " + s.id());
        if (s.journal() != null) {
            for (String p : participants) engine.journal(this, p, s.journal());
        }
        run(s.onStart(), s.id(), null, null);
        if (s.isTerminal()) {
            giveRewards(s.rewards(), null);
            end("complete".equals(s.terminal()) ? State.COMPLETE : State.FAILED);
        }
    }

    private void completeStep(Step s, String player) {
        steps.put(s.id(), StepState.COMPLETE);
        engine.changed(this);
        host.log(this, "step complete: " + s.id());
        engine.stepNews(this, s.id(), true, credited(player));
        run(s.onComplete(), s.id(), player, null);
        giveRewards(s.rewards(), player);
        host.stepEnded(this, s.id());
    }

    private void failStep(Step s, String player) {
        steps.put(s.id(), StepState.FAILED);
        engine.changed(this);
        host.log(this, "step failed: " + s.id());
        engine.stepNews(this, s.id(), false, credited(player));
        run(s.onFail(), s.id(), player, null);
        host.stepEnded(this, s.id());
    }

    /** Ends the instance: every active step stops, then cleanup runs. */
    void end(State how) {
        if (!running()) return;
        state = how;
        for (Map.Entry<String, StepState> e : steps.entrySet()) {
            if (e.getValue() == StepState.ACTIVE && !quest.step(e.getKey()).isTerminal()) {
                e.setValue(StepState.INACTIVE);
                host.stepEnded(this, e.getKey());
            }
        }
        host.log(this, "ended: " + how.name().toLowerCase());
        run(quest.cleanup(), null, null, null);
        for (Map.Entry<String, Node> a : quest.aliases().entrySet()) {
            if (a.getValue().flag("despawn") && aliases.containsKey(a.getKey())) {
                Node despawn = new Node("despawn", Map.of("alias", a.getKey()), a.getValue().pointer());
                host.act(new Host.Action(this, despawn, null, List.of(), null, 0, null));
            }
        }
        // Spawned NPCs are removed at cleanup (spawn_npcs); spawned items stay unless the quest despawns them.
        List<String> npcGroups = new ArrayList<>();
        for (String g : npcSpawnGroups()) {
            if (ledger.containsValue(g)) npcGroups.add(g);
        }
        if (!npcGroups.isEmpty()) {
            Node despawn = new Node("despawn", Map.of("spawns", List.copyOf(npcGroups)), "/cleanup");
            host.act(new Host.Action(this, despawn, null, List.of(), null, 0, null));
        }
        engine.ended(this);
    }

    // ---- timers -------------------------------------------------------------------------------------------

    /** Seconds left on a step's timer, or Long.MAX_VALUE if it has none or isn't active. */
    public long timerLeft(Step s) {
        if (s.timer() == null || steps.get(s.id()) != StepState.ACTIVE) return Long.MAX_VALUE;
        Duration d = s.timer().duration();
        long now = d.gameTime() ? host.gameNow() : host.now();
        long paused = pausedFor.getOrDefault(s.id(), 0L);
        if (pausedSince != null && "pause".equals(s.timer().offline()) && owner.single()) paused += host.now() - pausedSince;
        return d.seconds() - (now - activatedAt.get(s.id()) - paused);
    }

    /** Seconds left on the quest's own time limit (its {@code time_limit}, or {@code manual_time_limit}), or -1 if it has none. */
    public long questTimeLeft() {
        long limit = timeLimit();
        if (limit == Long.MAX_VALUE) return -1;
        return Math.max(0, limit - elapsed());
    }

    /** Seconds since it started; a test doesn't count the time its author was away (constructor.md 6). */
    private long elapsed() {
        long e = host.now() - startedAt;
        if (test) e -= awayTotal + (pausedSince == null ? 0 : host.now() - pausedSince);
        return e;
    }

    private long timeLimit() {
        Duration d = quest.timeLimit();
        if (d == null && !byOccasion) d = quest.availability().manualTimeLimit();
        return d == null ? Long.MAX_VALUE : d.seconds();
    }

    // ---- objectives and options ---------------------------------------------------------------------------

    /** Something that counts progress: an objective, or an option's {@code on}. */
    private record Slot(Step step, String key, Node objective, Step.Option option) {}

    private static List<Slot> slots(Step s) {
        List<Slot> out = new ArrayList<>();
        for (int k = 0; k < s.objectives().size(); k++) out.add(new Slot(s, s.id() + "#" + k, s.objectives().get(k), null));
        for (Step.Option o : s.choices()) {
            if (!o.picked()) out.add(new Slot(s, s.id() + "/" + o.id(), o.on(), o));
        }
        return out;
    }

    /** How many objectives a step needs met: its {@code need}, or all; fewer when some were dropped. */
    private int need(Step s) {
        int left = 0;
        for (int k = 0; k < s.objectives().size(); k++) {
            if (!dropped.contains(s.id() + "#" + k)) left++;
        }
        return s.need() == 0 ? left : (int) Math.min(s.need(), left);
    }

    /** Whether an objective was dropped from its step: its block was lost, and the step goes on without it. */
    public boolean dropped(String stepId, int objective) {
        return dropped.contains(stepId + "#" + objective);
    }

    private boolean objectivesComplete(Step s) {
        // contribute (7.2) qualifies a participant ("handed over at least min"); it never completes a step by itself:
        // a step of contributions ends by its completes_on or timer (the Turkey Chase).
        for (Node o : s.objectives()) {
            if ("contribute".equals(o.type())) return false;
        }
        int need = need(s);
        String finish = owner.finish(quest);
        if ("first".equals(finish)) {
            for (String p : participants) {
                if (countMet(s, p) >= need) return true;
            }
            return false;
        }
        if ("collective".equals(finish)) {
            int n = 0;
            for (int k = 0; k < s.objectives().size(); k++) {
                if (dropped(s.id(), k)) continue;
                long sum = 0;
                for (long v : progress.getOrDefault(s.id() + "#" + k, Map.of()).values()) sum += v;
                if (sum >= target(s.id() + "#" + k, s.objectives().get(k), null)) n++;
            }
            return n >= need;
        }
        return false;
    }

    private int countMet(Step s, String player) {
        int n = 0;
        for (int k = 0; k < s.objectives().size(); k++) {
            if (!dropped(s.id(), k) && slotMet(new Slot(s, s.id() + "#" + k, s.objectives().get(k), null), player)) n++;
        }
        return n;
    }

    private boolean slotMet(Slot slot, String player) {
        Node o = slot.objective;
        long target = target(slot.key, o, player);
        return switch (o.type()) {
            case "collect" -> {
                long held = host.held(this, player, o.text("thing"));
                yield held >= 0 ? held >= target : progress(slot.key, player) >= target;
            }
            case "wait" -> {
                if (o.fields().get("for") instanceof Duration d) yield host.now() - activatedAt.get(slot.step.id()) >= d.seconds();
                yield eval(o.condition("until"), player) == Tri.TRUE;
            }
            case "reach", "leave", "discover", "clear" -> progress(slot.key, player) >= 1;
            default -> progress(slot.key, player) >= target;
        };
    }

    private long progress(String key, String player) {
        return progress.getOrDefault(key, Map.of()).getOrDefault(player, 0L);
    }

    private long target(String key, Node o, String player) {
        Object c = o.fields().get("count");
        if (c instanceof Count.OfFact f) {
            Object v = fact(f.fact(), player);
            return v instanceof Long n ? n : Long.MAX_VALUE;
        }
        return targets.getOrDefault(key, 1L);
    }

    /** Options whose {@code on} is met by time or by the world (a {@code wait}, a {@code collect}). */
    private boolean checkOptionsByTime(Step s) {
        for (Slot slot : slots(s)) {
            String type = slot.objective.type();
            if (!"wait".equals(type) && !"collect".equals(type)) continue;
            for (String p : chooserCandidates()) {
                if (optionOpen(s, slot.option, p) && slotMet(slot, p)) {
                    choose(s, slot.option, p, null);
                    return true;
                }
            }
        }
        return false;
    }

    private List<String> chooserCandidates() {
        List<String> out = new ArrayList<>(participants);
        if (out.isEmpty() && starter != null) out.add(starter);
        return out;
    }

    /** Whether an option is open for a player now: its step active, not closed or already taken, requires TRUE. */
    public boolean optionOpen(Step s, Step.Option o, String player) {
        if (steps.get(s.id()) != StepState.ACTIVE) return false;
        String ref = s.id() + "/" + o.id();
        if (closed.contains(ref)) return false;
        Set<String> by = chosen.get(ref);
        if (by != null && (by.contains(ALL) || by.contains(player))) return false;
        if (!s.pickAny()) {
            for (Step.Option other : s.choices()) {
                Set<String> ob = chosen.get(s.id() + "/" + other.id());
                if (ob != null && (ob.contains(ALL) || ob.contains(player))) return false;
            }
        }
        return o.requires() == null || eval(o.requires(), player == null ? starter : player) == Tri.TRUE;
    }

    /** Records a choice and runs what follows from it (7.4). */
    private void choose(Step s, Step.Option o, String player, String self) {
        String ref = s.id() + "/" + o.id();
        boolean perPlayer = !owner.single() && "player".equals(s.chooseFor());
        chosen.computeIfAbsent(ref, k -> new LinkedHashSet<>()).add(perPlayer && player != null ? player : ALL);
        host.log(this, "chosen: " + ref + (player == null ? "" : " by " + player));
        if (o.journal() != null) {
            for (String p : perPlayer ? List.of(player) : List.copyOf(participants)) engine.journal(this, p, o.journal());
        }
        if (!perPlayer) closed.addAll(o.closes());
        run(o.actions(), s.id(), player, self);
        giveRewards(o.rewards(), player);
        if (!running() || steps.get(s.id()) != StepState.ACTIVE) return;
        if (perPlayer && !"first".equals(quest.scope().finish())) return;
        if (!s.pickAny()) {
            for (Step.Option other : s.choices()) {
                if (other != o) closed.add(s.id() + "/" + other.id());
            }
            completeStep(s, player);
            return;
        }
        long need = s.need() == 0 ? s.choices().size() : s.need();
        int n = 0;
        for (Step.Option other : s.choices()) {
            if (chosen.containsKey(s.id() + "/" + other.id())) n++;
        }
        if (n >= need) completeStep(s, player);
    }

    /** Something happened in the game: count it for every open objective and option it matches. */
    void event(Event e) {
        if (!running()) return;
        boolean participant = participants.contains(e.player());
        String credit = participant ? e.player() : starter != null ? starter : e.player();
        for (Step s : quest.steps()) {
            if (steps.get(s.id()) != StepState.ACTIVE) continue;
            boolean choseHere = false;
            for (Slot slot : slots(s)) {
                if (!slot.objective.type().equals(e.type())) continue;
                if (!byMatches(slot.objective, participant)) continue;
                if (slot.option != null && (choseHere || !optionOpen(s, slot.option, credit))) continue;
                long units = units(slot, e, credit);
                if (units <= 0) continue;
                progress.computeIfAbsent(slot.key, x -> new HashMap<>()).merge(credit, units, Long::sum);
                recordWhere(slot.objective, e);
                if ("reach".equals(slot.objective.type()) && slot.objective.text("route") == null && id != 0 && !test) engine.reachedPlace(quest.fullId(), credit, e.pos(), id);
                String into = slot.objective.text("count_into");
                if (into != null) addTo(into, credit, units);
                run(slot.objective.actions("on_each"), s.id(), credit, e.ref());
                if (slot.option != null) {
                    if (slotMet(slot, credit)) {
                        choose(s, slot.option, credit, e.ref());
                        choseHere = true;
                    }
                } else if (!owner.single()) {
                    recordMet(s, credit);
                }
                if (!running()) return;
            }
        }
    }

    /**
     * {@code leave} (7.2): the areas an active objective is about that this player was in and has now left. They have to
     * have been in it while the step was active.
     */
    List<Event> leaving(Event at) {
        List<Event> out = new ArrayList<>();
        if (!running() || !participants.contains(at.player())) return out;
        for (Step s : quest.steps()) {
            if (steps.get(s.id()) != StepState.ACTIVE) continue;
            for (Slot slot : slots(s)) {
                if (!"leave".equals(slot.objective.type())) continue;
                String area = slot.objective.text("area");
                Tri in = host.inArea(this, area, at);
                Set<String> inside = counted.computeIfAbsent(slot.key, x -> new HashSet<>());
                if (in == Tri.TRUE) inside.add(at.player());
                else if (in == Tri.FALSE && inside.remove(at.player())) out.add(Event.of("leave", at.player()).at(at.pos()).in(at.world()).forInstance(id, area));
            }
        }
        return out;
    }

    /** Whether an alias is where one of the quest's {@code place} objectives says a player put a block ({@code as}). */
    boolean placedByPlayer(String alias) {
        for (Step s : quest.steps()) {
            for (Slot slot : slots(s)) {
                if ("place".equals(slot.objective.type()) && alias.equals(slot.objective.text("as"))) return true;
            }
        }
        for (Quest.Entry e : quest.availability().entries()) {
            if (e.on() != null && "place".equals(e.on().type()) && alias.equals(e.on().text("as"))) return true;
        }
        return false;
    }

    /** {@code as} on a {@code place} objective (7.2): the alias is set to where the last one went. */
    private void recordWhere(Node o, Event e) {
        String as = o.text("as");
        if (as == null || e.pos() == null) return;
        String v = e.world() != null && e.pos().length >= 3 ? new Pos(e.world(), e.pos()[0], e.pos()[1], e.pos()[2]).text() : host.placeOf(e.player(), e.pos());
        if (v == null) return;
        aliases.put(as, v);
        host.log(this, "alias " + as + " = " + v + " (where it was placed)");
    }

    /**
     * For a waiting record (this instance is a stand-in that never started): counts an event toward a
     * {@code trigger} entry's {@code on}, and says whether it's now met.
     */
    boolean entryEvent(Quest.Entry entry, Event e) {
        Slot slot = new Slot(null, "entry/" + entry.id(), entry.on(), null);
        if (!entry.on().type().equals(e.type()) || !byMatches(entry.on(), starter.equals(e.player()))) return false;
        Object c = entry.on().fields().get("count");
        if (c instanceof Count cnt && !(cnt instanceof Count.OfFact)) targets.computeIfAbsent(slot.key, k -> rng.roll(cnt, host.online().size()));
        long units = units(slot, e, starter);
        if (units <= 0) return false;
        progress.computeIfAbsent(slot.key, x -> new HashMap<>()).merge(starter, units, Long::sum);
        return progress(slot.key, starter) >= target(slot.key, entry.on(), starter);
    }

    /** {@code by} on {@code use}, {@code break} and {@code affect}: whose doing counts. */
    private static boolean byMatches(Node o, boolean participant) {
        String by = o.text("by");
        if (by == null || "die".equals(o.type())) return participant;
        return switch (by) {
            case "other" -> !participant;
            case "anyone" -> true;
            default -> participant;
        };
    }

    /** How many units of progress an event makes toward a slot's objective; 0 if it doesn't match. */
    private long units(Slot slot, Event e, String player) {
        Node o = slot.objective;
        switch (o.type()) {
            case "break", "place" -> {
                if (!block(o.text("block"), e) || !where(o, e)) return 0;
                return e.count();
            }
            case "use" -> {
                // Using an NPC or a spawn comes through used(); here, using a block.
                if (!block(o.text("block"), e)) return 0;
                if (o.text("at") != null && host.near(this, o.text("at"), e, o.whole("within")) != Tri.TRUE) return 0;
                if (o.text("holding") != null && host.held(this, player, o.text("holding")) == 0) return 0;
                return 1;
            }
            case "craft", "shoot" -> {
                String what = "craft".equals(o.type()) ? o.text("thing") : o.text("holding");
                if (what != null && !thing(what, e.id())) return 0;
                return e.count();
            }
            case "die" -> {
                if (!causes(o, e)) return 0;
                if (o.text("by") != null && !thing(o.text("by"), e.id())) return 0;
                return 1;
            }
            case "discover" -> {
                List<String> want = o.ids("zone").isEmpty() ? o.ids("instance") : o.ids("zone");
                return anyIn(want, e.names()) ? 1 : 0;
            }
            case "enter" -> {
                List<String> want = o.ids("instance").isEmpty() ? o.ids("portal") : o.ids("instance");
                return want.isEmpty() || anyIn(want, e.names()) ? 1 : 0;
            }
            case "leave" -> {
                return e.instance() == id && o.text("area") != null && o.text("area").equals(e.text()) ? 1 : 0;
            }
            case "perform" -> {
                return e.instance() == id && slot.key.equals(e.text()) ? e.count() : 0;
            }
            case "event" -> {
                if (slot.step != null) return e.instance() == id && slot.key.equals(e.text()) ? 1 : 0;
                return e.instance() == 0 && host.busEvent(o, e) ? 1 : 0;
            }
            case "clear" -> {
                return e.instance() == id && o.text("at") != null && o.text("at").equals(e.text()) ? 1 : 0;
            }
            case "reach" -> {
                if (o.text("route") != null) return routeUnits(slot, o, e, player);
                return reached(o, e) ? 1 : 0;
            }
            case "kill" -> {
                if (!causes(o, e) || !target(o, e)) {
                    // Said in quests.log, so a creature that doesn't count can be told from one the game never reported.
                    host.log(this, "kill of " + (e.id() == null ? "a creature with no role (gone before it was reported)" : e.id()) + " by " + player
                            + " not counted for " + slot.key + ": " + (!causes(o, e) ? "not by " + String.join(" or ", o.ids("cause")) : "not the objective's target"));
                    return 0;
                }
                return once(slot, e.ref()) ? 1 : 0;
            }
            case "damage" -> {
                if (!causes(o, e) || !target(o, e)) return 0;
                if (e.ref() == null) return 0;
                long done = damage.computeIfAbsent(slot.key + "|" + e.ref(), k -> new HashMap<>()).merge(player, e.count(), Long::sum);
                long amount = o.whole("amount") == null ? 1 : o.whole("amount");
                return done >= amount && once(slot, e.ref() + "|" + player) ? 1 : 0;
            }
            case "speak" -> {
                if (o.text("near") != null && host.near(this, o.text("near"), e, o.whole("within")) != Tri.TRUE) return 0;
                return spoke(o, e, player) ? 1 : 0;
            }
            case "cast" -> {
                return cast(o, e) ? 1 : 0;
            }
            case "talk" -> {
                if (o.text("to") != null && aliases.get(o.text("to")) == null && e.ref() != null && e.id() != null && e.player().equals(starter)) claim(e.ref(), e.id());
                if (o.text("to") == null || !o.text("to").equals(aliasOf(e.ref() == null ? "" : e.ref()))) return 0;
                return o.text("node") == null || o.text("node").equals(e.text()) ? 1 : 0;
            }
            default -> {
                return 0;
            }
        }
    }

    /** Whether an event is about this block: by its id, or by the id of the state it was in ({@link Event#names}). */
    private boolean block(String thing, Event e) {
        if (thing(thing, e.id())) return true;
        for (String state : e.names()) {
            if (thing(thing, state)) return true;
        }
        return false;
    }

    private boolean thing(String thing, String gameId) {
        return thing != null && gameId != null && host.thingMatches(this, thing, gameId);
    }

    /** {@code at} + {@code within}, or {@code area}, when given. */
    private boolean where(Node o, Event e) {
        if (o.text("at") != null) return host.near(this, o.text("at"), e, o.whole("within") == null ? 4 : o.whole("within")) == Tri.TRUE;
        if (o.text("area") != null) return host.inArea(this, o.text("area"), e) == Tri.TRUE;
        return true;
    }

    private static boolean causes(Node o, Event e) {
        List<String> want = o.ids("cause");
        return want.isEmpty() || anyIn(want, e.names());
    }

    private static boolean anyIn(List<String> want, List<String> have) {
        for (String w : want) {
            if (have.contains(w)) return true;
        }
        return false;
    }

    /** The target of {@code kill}, {@code damage} and {@code affect}: an alias, spawns, a thing, or {@code self}. */
    private boolean target(Node o, Event e) {
        String alias = o.text("alias") != null ? o.text("alias") : o.text("target");
        if ("self".equals(alias)) return e.ref() == null || e.ref().equals(e.player());
        if (alias != null) return e.ref() != null && e.ref().equals(aliases.get(alias));
        if (!o.ids("spawns").isEmpty()) return e.ref() != null && o.ids("spawns").contains(ledger.get(e.ref()));
        return thing(o.text("thing"), e.id());
    }

    /**
     * {@code cast} (1.1): the spell, category or group; the vessel; the result ({@code cast} unless it says);
     * with {@code target}, only a cast that affected it; with {@code at}, only from within {@code within} of it.
     */
    private boolean cast(Node o, Event e) {
        if (!o.ids("spell").isEmpty() && !o.ids("spell").contains(e.id())) return false;
        if (!o.ids("category").isEmpty() && !anyIn(o.ids("category"), e.tagged(Event.CATEGORY))) return false;
        if (!o.ids("group").isEmpty() && !anyIn(o.ids("group"), e.tagged(Event.GROUP))) return false;
        if (o.text("vessel") != null && !e.tagged(Event.VESSEL).contains(o.text("vessel"))) return false;
        String result = o.text("result") == null ? "cast" : o.text("result");
        if (!"any".equals(result) && !e.tagged(Event.RESULT).contains(result)) return false;
        if (o.text("at") != null && host.near(this, o.text("at"), e, o.whole("within") == null ? 8 : o.whole("within")) != Tri.TRUE) return false;
        String alias = o.text("target");
        boolean anyTarget = alias == null && o.ids("spawns").isEmpty() && o.text("thing") == null;
        if (anyTarget) return true;
        for (String a : e.tagged(Event.AFFECTED)) {
            int bar = a.indexOf('|');
            String ref = bar < 0 ? a : a.substring(0, bar);
            String role = bar < 0 ? "" : a.substring(bar + 1);
            if ("self".equals(alias)) {
                if (ref.equals(e.player())) return true;
            } else if (alias != null) {
                if (ref.equals(aliases.get(alias))) return true;
            } else if (!o.ids("spawns").isEmpty()) {
                if (o.ids("spawns").contains(ledger.get(ref))) return true;
            } else if (!role.isEmpty() && thing(o.text("thing"), role)) {
                return true;
            }
        }
        return false;
    }

    private boolean once(Slot slot, String ref) {
        if (ref == null) return true;
        return counted.computeIfAbsent(slot.key, x -> new HashSet<>()).add(ref);
    }

    /** The most nodes a route objective tracks one by one. */
    public static final int ROUTE_MOST = 62;

    /** Each route objective's reached nodes: slot key to player to a bit per node (node 1 is bit 0). */
    private final Map<String, Map<String, Long>> routeReached = new HashMap<>();

    /** The nodes of a step's route objective a player has reached, a bit each (node 1 is bit 0). */
    public long routeReached(String step, int objective, String player) {
        return routeReached.getOrDefault(step + "#" + objective, Map.of()).getOrDefault(player, 0L);
    }

    /**
     * {@code reach} with {@code route} (7.2): each node within {@code within} counts; under {@code in_order}, reaching
     * one also ticks off every earlier one, so a shortcut never strands the player. The objective is met when every
     * node is. A host that can't count the route's nodes falls back on its last node.
     */
    private long routeUnits(Slot slot, Node o, Event e, String player) {
        String route = o.text("route");
        int n = Math.min(host.routeNodes(this, route), ROUTE_MOST);
        if (n <= 0) return host.near(this, route + ".last", e, o.whole("within")) == Tri.TRUE ? 1 : 0;
        long all = (1L << n) - 1;
        long before = routeReached.getOrDefault(slot.key, Map.of()).getOrDefault(player, 0L);
        if ((before & all) == all) return 0;
        long mask = before;
        boolean inOrder = !"any".equals(o.text("order"));
        for (int k = n - 1; k >= 0; k--) {
            if ((mask & (1L << k)) != 0) continue;
            if (host.near(this, route + "." + k, e, o.whole("within")) != Tri.TRUE) continue;
            mask |= inOrder ? (1L << (k + 1)) - 1 : 1L << k;
        }
        if (mask == before) return 0;
        routeReached.computeIfAbsent(slot.key, x -> new HashMap<>()).put(player, mask);
        if (id != 0 && !test) engine.reachedPlace(quest.fullId(), player, e.pos(), id);
        host.log(this, "route " + route + ": " + player + " reached " + Long.bitCount(mask & all) + " of " + n);
        return (mask & all) == all ? 1 : 0;
    }

    private boolean reached(Node o, Event e) {
        if (o.text("area") != null) return host.inArea(this, o.text("area"), e) == Tri.TRUE;
        if (o.text("at") != null) return host.near(this, o.text("at"), e, o.whole("within")) == Tri.TRUE;
        if (o.text("route") != null) return host.near(this, o.text("route") + ".last", e, o.whole("within")) == Tri.TRUE;
        return false;
    }

    /** {@code speak}: the phrase in either language, ignoring case, punctuation and spacing; or contained. */
    private boolean spoke(Node o, Event e, String player) {
        if (e.text() == null) return false;
        String said = Phrases.normal(e.text());
        List<String> keys = o.fields().get("phrase") instanceof List<?> ? o.ids("phrase") : List.of(o.text("phrase"));
        for (String key : keys) {
            for (String phrase : host.phrases(this, player, key)) {
                String p = Phrases.normal(phrase);
                if (p.isEmpty()) continue;
                if (o.flag("contains") ? said.contains(p) : said.equals(p)) return true;
            }
        }
        return false;
    }

    private void recordMet(Step s, String player) {
        if (countMet(s, player) < need(s)) return;
        if (!met.computeIfAbsent(s.id(), x -> new LinkedHashSet<>()).add(player)) return;
        host.log(this, "met " + s.id() + ": " + player);
        if ("each".equals(quest.scope().finish())) giveRewards(s.rewards(), player);
    }

    /** One unit of progress on every active objective of this type that the check accepts. */
    void progressOn(String type, String player, String self, Predicate<Node> accepts) {
        if (!running() || (!participants.contains(player))) return;
        for (Step s : quest.steps()) {
            if (steps.get(s.id()) != StepState.ACTIVE) continue;
            boolean choseHere = false;
            for (Slot slot : slots(s)) {
                Node o = slot.objective;
                if (!o.type().equals(type) || !accepts.test(o)) continue;
                if (slot.option != null && (choseHere || !optionOpen(s, slot.option, player))) continue;
                if (self != null && !counted.computeIfAbsent(slot.key, x -> new HashSet<>()).add(self)) continue;
                progress.computeIfAbsent(slot.key, x -> new HashMap<>()).merge(player, 1L, Long::sum);
                String into = o.text("count_into");
                if (into != null) addTo(into, player, 1);
                run(o.actions("on_each"), s.id(), player, self);
                if (slot.option != null) {
                    if (slotMet(slot, player)) {
                        choose(s, slot.option, player, self);
                        choseHere = true;
                    }
                } else if (!owner.single()) {
                    recordMet(s, player);
                }
                if (!running()) return;
            }
        }
    }

    void pickedUp(String player, String ref) {
        String group = ledger.remove(ref);
        if (group == null) return;
        for (Node a : spawnActions()) {
            if (group.equals(a.text("id"))) run(a.actions("on_pickup"), null, player, ref);
        }
        progressOn("find", player, ref, o -> o.ids("spawns").contains(group));
    }

    /** A use of one of this instance's entities; true when a {@code turn_in} or {@code contribute} took it (a hand-over). */
    boolean used(String player, String ref) {
        String alias = aliasOf(ref);
        String group = ledger.get(ref);
        progressOn("use", player, group == null ? null : ref, o ->
                ((alias != null && alias.equals(o.text("target"))) || (group != null && o.ids("spawns").contains(group)))
                && (o.text("holding") == null || host.held(this, player, o.text("holding")) != 0));
        return alias != null && turnIn(player, alias);
    }

    /**
     * Using the NPC while holding enough meets a turn_in at once; the items are taken unless {@code keep}. True when
     * a {@code turn_in} or {@code contribute} accepted the use (quest-format.md 7.2: then a giver's dialogue doesn't
     * open for it).
     */
    private boolean turnIn(String player, String alias) {
        if (!running() || !participants.contains(player)) return false;
        boolean took = false;
        for (Step s : quest.steps()) {
            if (steps.get(s.id()) != StepState.ACTIVE) continue;
            for (Slot slot : slots(s)) {
                Node o = slot.objective;
                if ("contribute".equals(o.type()) && alias.equals(o.text("to"))) {
                    if (contribute(s, slot, player, alias)) took = true;
                    if (!running()) return took;
                    continue;
                }
                if (!"turn_in".equals(o.type()) || !alias.equals(o.text("to")) || slotMet(slot, player)) continue;
                if (slot.option != null && !optionOpen(s, slot.option, player)) continue;
                long target = target(slot.key, o, player);
                long held = host.held(this, player, o.text("thing"));
                if (held >= 0 && held < target) continue;
                progress.computeIfAbsent(slot.key, x -> new HashMap<>()).put(player, target);
                took = true;
                if (!o.flag("keep")) {
                    Node take = new Node("take_items", Map.of("thing", o.text("thing"), "from", "inventory", "count", target, "into", alias), o.pointer());
                    host.act(new Host.Action(this, take, player, List.of(player), null, 0, s.id()));
                }
                String into = o.text("count_into");
                if (into != null) addTo(into, player, target);
                if (slot.option != null) {
                    choose(s, slot.option, player, null);
                    break;
                }
            }
        }
        return took;
    }

    /**
     * {@code contribute} (7.2): using the {@code to} NPC hands over everything the participant holds of the thing.
     * Every unit adds to the instance fact {@code into} and to the participant's progress (and {@code count_into});
     * the participant has met it once they've handed over {@code min}. It keeps counting after that: the step ends
     * by its {@code completes_on}.
     */
    private boolean contribute(Step s, Slot slot, String player, String alias) {
        Node o = slot.objective;
        Long min = o.whole("min");
        targets.putIfAbsent(slot.key, min == null ? 1L : min);
        long held = host.held(this, player, o.text("thing"));
        if (held <= 0) return false;
        Node take = new Node("take_items", Map.of("thing", o.text("thing"), "from", "inventory", "count", held, "into", alias), o.pointer());
        host.act(new Host.Action(this, take, player, List.of(player), null, 0, s.id()));
        progress.computeIfAbsent(slot.key, x -> new HashMap<>()).merge(player, held, Long::sum);
        addTo(o.text("into"), player, held);
        String count = o.text("count_into");
        if (count != null) addTo(count, player, held);
        host.log(this, "contributed: " + player + " handed over " + held + " to " + alias);
        run(o.actions("on_each"), s.id(), player, null);
        if (!owner.single()) recordMet(s, player);
        return true;
    }

    /** The active objectives and options of a type that some participant hasn't met yet. */
    List<Node> unmet(String type) {
        List<Node> out = new ArrayList<>();
        if (!running()) return out;
        for (Step s : quest.steps()) {
            if (steps.get(s.id()) != StepState.ACTIVE) continue;
            for (Slot slot : slots(s)) {
                if (slot.objective.type().equals(type) && participants.stream().anyMatch(p -> !slotMet(slot, p))) out.add(slot.objective);
            }
        }
        return out;
    }

    /** An active objective, or an open option's {@code on}; {@code key} names it in an {@link Event#forInstance}. */
    record Open(String step, String key, Node objective) {}

    /** The active objectives and options of a type, met or not, without the dropped ones. */
    List<Open> open(String type) {
        List<Open> out = new ArrayList<>();
        if (!running()) return out;
        for (Step s : quest.steps()) {
            if (steps.get(s.id()) != StepState.ACTIVE) continue;
            for (Slot slot : slots(s)) {
                if (slot.objective.type().equals(type) && !dropped.contains(slot.key) && !closed.contains(slot.key) && !handedOff.contains(slot.key)) {
                    out.add(new Open(s.id(), slot.key, slot.objective));
                }
            }
        }
        return out;
    }

    private Slot slot(String key) {
        for (Step s : quest.steps()) {
            for (Slot slot : slots(s)) {
                if (slot.key.equals(key)) return slot;
            }
        }
        return null;
    }

    boolean isOpen(String key) {
        Slot s = slot(key);
        return running() && s != null && steps.get(s.step.id()) == StepState.ACTIVE && !dropped.contains(key) && !closed.contains(key) && !handedOff.contains(key);
    }

    /** Whether an objective waits for an operator: its block was lost ({@code if_lost: complete}). */
    public boolean handedOff(String stepId, int objective) {
        return handedOff.contains(stepId + "#" + objective);
    }

    /**
     * An operator carries a run on ({@code /quest step}): an active step completes as if its objectives were met, with
     * its own {@code on_complete} and rewards. Null when done, else why not, in words for the operator.
     */
    public String operatorStep(String stepId) {
        return advance(stepId, null);
    }

    /**
     * An operator completes an active step as if its objectives were met ({@code /quest advance}): its
     * {@code on_complete} and rewards run, objectives that take items take nothing, a step waiting for an operator is
     * carried on, and the steps that require it start. A shared quest moves on for everyone in it. The run remembers
     * who advanced which step, and the step's news says so. Null when done, else why not.
     *
     * @param operator the operator's name, or null when it isn't known
     */
    public String advance(String given, String operator) {
        String why = cantAdvance(given);
        if (why != null) return why;
        int slash = given.indexOf('/');
        String stepId = slash < 0 ? given : given.substring(0, slash);
        Step s = quest.step(stepId);
        handedOff.removeIf(k -> k.startsWith(stepId + "#") || k.startsWith(stepId + "/"));
        advancedBy.put(stepId, operator == null ? "" : operator);
        host.log(this, (operator == null ? "an operator" : "operator " + operator) + " advances step " + given);
        if (slash < 0) {
            completeStep(s, starter);
        } else {
            Step.Option o = option(s, given.substring(slash + 1));
            String ref = s.id() + "/" + o.id();
            // The operator's option is taken for everyone in the run, and the step completes, as though it were met.
            chosen.computeIfAbsent(ref, k -> new LinkedHashSet<>()).add(ALL);
            host.log(this, "chosen: " + ref + " by " + (operator == null ? "an operator" : "operator " + operator));
            if (o.journal() != null) {
                for (String p : List.copyOf(participants)) engine.journal(this, p, o.journal());
            }
            closed.addAll(o.closes());
            run(o.actions(), s.id(), starter, null);
            giveRewards(o.rewards(), starter);
            if (running() && steps.get(s.id()) == StepState.ACTIVE) {
                for (Step.Option other : s.choices()) {
                    if (other != o) closed.add(s.id() + "/" + other.id());
                }
                completeStep(s, starter);
            }
        }
        update();
        return null;
    }

    private static Step.Option option(Step s, String id) {
        for (Step.Option o : s.choices()) {
            if (o.id().equals(id)) return o;
        }
        return null;
    }

    /** The ids of a step's options, joined for an operator. */
    private static String optionIds(Step s) {
        List<String> ids = new ArrayList<>();
        for (Step.Option o : s.choices()) ids.add(o.id());
        return String.join(", ", ids);
    }

    /**
     * Why an operator can't advance this step now, or null when they can. A choice step is named with the option to
     * take, as {@code step/option}; without one it's refused, naming its options.
     */
    public String cantAdvance(String given) {
        int slash = given.indexOf('/');
        String stepId = slash < 0 ? given : given.substring(0, slash);
        String optionId = slash < 0 ? null : given.substring(slash + 1);
        Step s = quest.step(stepId);
        if (!running()) return "the run has ended";
        if (quest.retired()) return "the quest is retired";
        List<String> dormant = engine.dormant(quest.fullId());
        if (!dormant.isEmpty()) return "the quest is dormant (" + String.join(", ", dormant) + ")";
        if (s == null) return "it has no step \"" + stepId + "\"" + activeNamed();
        if (steps.get(stepId) == StepState.FAILED) return "step \"" + stepId + "\" has failed" + activeNamed();
        if (s.isTerminal()) return "step \"" + stepId + "\" ends the quest" + activeNamed();
        if (steps.get(stepId) != StepState.ACTIVE) return "step \"" + stepId + "\" isn't active; only an active step can be advanced" + activeNamed();
        if (s.choices().isEmpty()) {
            return optionId == null ? null : "step \"" + stepId + "\" isn't a choice; name it without an option";
        }
        // What comes after a choice asks which option was taken: completing it with none would leave the quest stuck.
        if (optionId == null) {
            return "step \"" + stepId + "\" is a choice (" + optionIds(s) + "): name the option, as " + stepId + "/" + s.choices().get(0).id();
        }
        Step.Option o = option(s, optionId);
        if (o == null) return "step \"" + stepId + "\" has no option \"" + optionId + "\" (options: " + optionIds(s) + ")";
        if (closed.contains(stepId + "/" + optionId)) return "option \"" + optionId + "\" of step \"" + stepId + "\" is closed";
        return null;
    }

    /** The active steps an operator could advance, in the quest's order. */
    public List<String> advanceable() {
        List<String> out = new ArrayList<>();
        for (Step x : quest.steps()) {
            if (steps.get(x.id()) == StepState.ACTIVE && !x.isTerminal()) out.add(x.id());
        }
        return out;
    }

    private String activeNamed() {
        List<String> active = advanceable();
        return active.isEmpty() ? "" : " (active: " + String.join(", ", active) + ")";
    }

    /** Who advanced each step of this run ({@code /quest advance}): step id to the operator's name ("" when unknown). */
    public Map<String, String> advancedBy() {
        return Collections.unmodifiableMap(advancedBy);
    }

    /** Whether some participant hasn't met this objective yet. */
    boolean needs(String key) {
        Slot s = slot(key);
        return s != null && participants.stream().anyMatch(p -> !slotMet(s, p));
    }

    /**
     * A {@code perform}'s block is gone for good ({@code if_lost}): {@code fail} fails its step, telling the participants
     * {@code line}; {@code complete} hands it to an operator (nothing counts, the step waits, and the Quest Log says so);
     * {@code skip} drops the objective, or closes the option.
     */
    void lostBlock(String key, String how, String line) {
        Slot slot = slot(key);
        if (slot == null || !isOpen(key)) return;
        switch (String.valueOf(how)) {
            case "complete" -> {
                handedOff.add(key);
                host.log(this, "waits for an operator: " + key + " (its block is gone)");
                engine.changed(this);
            }
            case "skip" -> {
                if (slot.option != null) {
                    closed.add(key);
                } else {
                    dropped.add(key);
                    if (!owner.single()) {
                        for (String p : List.copyOf(participants)) recordMet(slot.step, p);
                    }
                }
                engine.changed(this);
            }
            default -> {
                host.act(new Host.Action(this, new Node("message", Map.of("line", line), "/if_lost"), starter, new ArrayList<>(participants), null, 1, null));
                failStep(slot.step, starter);
            }
        }
        update();
    }

    /** Forgets every recorded spawn whose reference starts like this. */
    void forget(String prefix) {
        ledger.keySet().removeIf(k -> k.startsWith(prefix));
    }

    /** Forgets one recorded spawn (gone, or for a fill, paid out); nothing else runs. */
    public void spawnGone(String ref) {
        ledger.remove(ref);
    }

    /** Every spawn group this quest's actions name. */
    private Set<String> allSpawnGroups() {
        Set<String> out = new HashSet<>();
        for (Node a : questgenerator.model.Walk.actions(quest)) {
            if (("spawn_items".equals(a.type()) || "spawn_npcs".equals(a.type())) && a.text("id") != null) out.add(a.text("id"));
        }
        return out;
    }

    private Set<String> npcSpawnGroups() {
        Set<String> out = new java.util.TreeSet<>();
        for (Node a : questgenerator.model.Walk.actions(quest)) {
            if ("spawn_npcs".equals(a.type()) && a.text("id") != null) out.add(a.text("id"));
        }
        return out;
    }

    private List<Node> spawnActions() {
        List<Node> out = new ArrayList<>();
        for (Node a : questgenerator.model.Walk.actions(quest)) {
            if ("spawn_items".equals(a.type())) out.add(a);
        }
        return out;
    }

    // ---- actions ------------------------------------------------------------------------------------------

    private void run(List<Node> actions, String step, String player, String self) {
        for (int i = 0; i < actions.size(); i++) {
            Node a = actions.get(i);
            if (!running() && !quest.cleanup().contains(a)) return;
            String filling = running() ? stillFilling(List.of(a)) : null;
            if (!running() && !quest.cleanup().contains(a)) return;
            if (filling != null) {
                // 6, opening: held, with the actions after it, until the alias has filled or filling gives up.
                held.add(new Held(List.copyOf(actions.subList(i, actions.size())), step, player, self));
                host.log(this, a.type() + " at " + a.pointer() + " waits for alias " + filling + " to fill");
                return;
            }
            act(a, step, player, self);
        }
    }

    /** Runs held actions whose aliases have filled (or given up); true when any ran. */
    private boolean flushHeld() {
        if (held.isEmpty()) return false;
        boolean any = false;
        for (Held h : List.copyOf(held)) {
            if (!running()) break;
            if (stillFilling(h.actions().subList(0, 1)) != null) continue;
            held.remove(h);
            if (!running()) break;
            run(h.actions(), h.step(), h.player(), h.self());
            any = true;
        }
        return any;
    }

    /**
     * A required search (a site, prefab or nearest place, or a Hal's Mapper route) that has given up fails the
     * instance at once, as 6.1 says, even when no step names it yet: a step that only {@code requires} it filled
     * would otherwise wait for ever (2026-11-17 playtest, s6.1: Hal's Mapper's hunt sat at "Nothing to do here").
     */
    private boolean searchGaveUp() {
        for (Map.Entry<String, Node> e : quest.aliases().entrySet()) {
            Node a = e.getValue();
            boolean search = "location".equals(a.type()) && List.of("site", "prefab", "nearest").contains(String.valueOf(a.text("anchor")))
                    || "route".equals(a.type()) && "halsmapper".equals(a.text("fill"));
            if (!search || a.flag("optional") || alias(e.getKey()) != null) continue; // one with "otherwise" falls back in filling()
            if (filling(e.getKey()) == Filling.FAILED) return true;
        }
        return false;
    }

    /** Said when what's left of a quest was in a world that's gone. */
    public static final String WORLD_GONE_LINE = "questgenerator.log.world_gone";

    /**
     * Fails the run when nothing it asks for now can be done, because it's all in a world that's gone (an instance that was
     * removed): it would stay in the Quest Log for ever. A step that something else may still end (a timer, a condition, a
     * choice) is left alone, and so is a run with one step that can still be done.
     */
    void endIfWorldGone() {
        if (!running()) return;
        boolean any = false;
        for (Step s : quest.steps()) {
            if (steps.get(s.id()) != StepState.ACTIVE || s.isTerminal()) continue;
            if (!lostWithItsWorld(s)) return;
            any = true;
        }
        if (!any) return;
        host.log(this, "what's left of it is in a world that's gone: it fails");
        // A journal line is said in chat too.
        for (String p : participants) engine.journal(this, p, WORLD_GONE_LINE);
        failedWhy = WORLD_GONE_LINE;
        engine.stop(this, State.FAILED);
    }

    private boolean lostWithItsWorld(Step s) {
        if (s.objectives().isEmpty() || s.hasChoices() || s.timer() != null || s.completesOn() != null || s.failsIf() != null) return false;
        int can = 0;
        boolean lost = false;
        for (int k = 0; k < s.objectives().size(); k++) {
            Node o = s.objectives().get(k);
            if (dropped(s.id(), k)) continue;
            Slot slot = new Slot(s, s.id() + "#" + k, o, null);
            if (gone(o) && participants.stream().noneMatch(p -> slotMet(slot, p))) lost = true;
            else can++;
        }
        return lost && can < need(s);
    }

    /** Whether an objective is about somewhere, or someone, in a world that's gone. */
    private boolean gone(Node objective) {
        for (String name : placesNamed(objective)) if (aliasGone(name, 0)) return true;
        List<String> groups = objective.ids("spawns");
        if (groups.isEmpty()) return false;
        for (Node a : questgenerator.model.Walk.actions(quest)) {
            if (a.text("id") == null || !groups.contains(a.text("id"))) continue;
            Set<String> at = placesNamed(a);
            if (at.isEmpty() ? !host.worldGone(world) : at.stream().noneMatch(n -> aliasGone(n, 0))) return false;
        }
        return true;
    }

    /** The aliases a node names; a thing of the same name is the thing. */
    private Set<String> placesNamed(Node n) {
        Set<String> names = named(List.of(n));
        names.removeAll(quest.things().keySet());
        return names;
    }

    private boolean aliasGone(String name, int deep) {
        Node def = quest.aliases().get(name);
        if (def == null || deep > 4) return false;
        String v = alias(name);
        Pos p = Pos.parse(v);
        if (p != null) return host.worldGone(p.world());
        if (v != null && host.worldOf(v) != null) return false; // someone who's standing somewhere now
        Set<String> from = placesNamed(def); // an area's centre, the spot an NPC is put at
        from.remove(name);
        if (!from.isEmpty()) return from.stream().anyMatch(n -> aliasGone(n, deep + 1));
        return !def.flag("optional") && host.worldGone(world);
    }

    private enum Filling { DONE, WAITING, FAILED }

    /**
     * The first alias these actions or objectives name that is still being filled (the host is looking: {@link
     * Host#fillState} UNKNOWN), or null. An alias is named by a field holding its name, or {@code <alias>.<part>}.
     */
    @SafeVarargs
    private String stillFilling(List<Node>... lists) {
        for (String name : named(lists)) {
            Filling f = filling(name);
            if (f != Filling.DONE) return name;
        }
        return null;
    }

    /** Whether an alias is filled or given up (DONE), still being looked for, or gave up and failed the instance. */
    private Filling filling(String name) {
        {
            if (alias(name) != null || gaveUp.contains(name)) return Filling.DONE;
            Tri st = host.fillState(this, name);
            Long since = fillingSince.get(name);
            if (st == Tri.UNKNOWN && since == null) fillingSince.put(name, since = host.now());
            boolean late = st == Tri.UNKNOWN && host.now() - since >= FILL_GIVES_UP_SECONDS;
            if (st == Tri.UNKNOWN && !late) return Filling.WAITING;
            if (since == null) return Filling.DONE; // never looked for (a giver, an NPC): the usual rules
            // Filling gave up: 60 s went by, or the host stopped looking without an answer.
            Node a = quest.aliases().get(name);
            if (a != null && a.fields().get("otherwise") != null && !byOtherwise.contains(name) && host.otherwise(this, name)) {
                fillingSince.remove(name);
                return alias(name) != null ? Filling.DONE : Filling.WAITING;
            }
            String after = late ? " after " + FILL_GIVES_UP_SECONDS + " s" : "";
            if (a != null && a.flag("optional")) {
                gaveUp.add(name);
                host.log(this, "alias " + name + " gave up" + after + "; what names it goes ahead without it");
                return Filling.DONE;
            }
            host.log(this, "alias " + name + " gave up" + after + ": no place for this quest, it fails");
            String why = host.gaveUpLine(this, name);
            if (why == null) why = GAVE_UP_LINE;
            // A journal line is said in chat too.
            for (String p : participants) engine.journal(this, p, why);
            waitingToFill.clear();
            held.clear();
            failedWhy = why;
            end(State.FAILED);
            return Filling.FAILED;
        }
    }

    @SafeVarargs
    private Set<String> named(List<Node>... lists) {
        Set<String> names = new LinkedHashSet<>();
        for (List<Node> l : lists) {
            for (Node n : l) aliasesIn(n.fields(), names);
        }
        return names;
    }

    /** The steps waiting for an alias to fill ("Generating..." in the Quest Log and the tracker). */
    public Set<String> waitingToFill() {
        return java.util.Collections.unmodifiableSet(waitingToFill);
    }

    /**
     * After a restore: a step that would start but names an alias that never filled asks the host again,
     * since a search under way when the server stopped is gone.
     */
    void askAgain() {
        for (Step s : quest.steps()) {
            if (steps.get(s.id()) != StepState.INACTIVE) continue;
            Tri req = s.requires() == null ? Tri.TRUE : eval(s.requires(), starter);
            if (req != Tri.TRUE) continue;
            for (String name : named(s.onStart(), s.objectives())) {
                if (alias(name) == null) host.refill(this, name);
            }
        }
    }

    private void aliasesIn(Object o, Set<String> out) {
        if (o instanceof String s) {
            for (int k = s.indexOf("{alias:"); k >= 0; k = s.indexOf("{alias:", k + 1)) { // a command's line
                int end = s.indexOf('}', k);
                if (end > 0) aliasesIn(s.substring(k + 7, end), out);
            }
            int dot = s.indexOf('.');
            String name = dot < 0 ? s : s.substring(0, dot);
            if (quest.aliases().containsKey(name)) out.add(name);
        } else if (o instanceof Node n) {
            aliasesIn(n.fields(), out);
        } else if (o instanceof Map<?, ?> m) {
            for (Object v : m.values()) aliasesIn(v, out);
        } else if (o instanceof List<?> l) {
            for (Object v : l) aliasesIn(v, out);
        }
    }

    private void act(Node a, String step, String player, String self) {
        Condition cond = a.condition("if");
        if (cond != null && eval(cond, owner.player()) != Tri.TRUE) {
            host.log(this, "skipped (if): " + a.type() + " at " + a.pointer());
            return;
        }
        List<String> to = recipients(a, player);
        if (to.isEmpty() && a.condition("who") != null && !owner.single() && !"player".equals(a.text("to")) && !"set".equals(a.type()) && !"add".equals(a.type())) {
            // Without this, an action for nobody would read as one for everyone in the quest.
            host.log(this, "skipped (who): " + a.type() + " at " + a.pointer() + " is for nobody now");
            return;
        }
        switch (a.type()) {
            case "set" -> {
                Object v = a.fields().containsKey("roll") ? (Object) rng.roll((Count) a.fields().get("roll"), host.online().size()) : a.fields().get("value");
                for (String p : factTargets(a.text("fact"), to)) setFact(a.text("fact"), p, v);
            }
            case "add" -> {
                for (String p : factTargets(a.text("fact"), to)) addTo(a.text("fact"), p, a.whole("by"));
            }
            case "end_quest" -> end("complete".equals(a.text("as")) ? State.COMPLETE : State.FAILED);
            case "choose" -> {
                String ref = a.text("option");
                Step s = quest.step(ref.substring(0, ref.indexOf('/')));
                Step.Option o = s == null ? null : s.option(ref.substring(ref.indexOf('/') + 1));
                String who = player != null ? player : starter;
                if (o != null && optionOpen(s, o, who)) choose(s, o, who, self);
                else host.log(this, "choose " + ref + ": not open, nothing chosen");
            }
            case "close" -> {
                closed.addAll(a.ids("options"));
                host.log(this, "closed: " + String.join(", ", a.ids("options")));
            }
            case "start_quest" -> {
                String q = a.text("quest");
                String full = q.indexOf('/') < 0 ? quest.mod() + "/" + q : q;
                Quest target = engine.quest(full);
                if (target == null) {
                    host.log(this, "start_quest " + full + ": not loaded");
                } else if (target.retired()) {
                    host.log(this, "start_quest " + full + ": retired, so it doesn't start");
                } else if (!engine.missingPartners(target).isEmpty()) {
                    host.log(this, "start_quest " + full + ": needs " + String.join(", ", engine.missingPartners(target)) + ", so it doesn't start");
                } else if (target.isShared()) {
                    engine.start(full, null, false, a.text("mode"), null);
                } else {
                    for (String p : to) engine.startNext(this, target, p, a.text("mode"));
                }
            }
            case "spawn_items", "spawn_npcs" -> {
                long count = rng.roll((Count) a.fields().get("count"), host.online().size());
                if (count <= 0) spawnedGroups.add(a.text("id")); // none asked for: none left is true
                host.act(new Host.Action(this, a, player, to, self, count, step));
            }
            default -> host.act(new Host.Action(this, a, player, to, self, 0, step));
        }
    }

    /** The players an action is for: {@code to}, narrowed by {@code who}. */
    private List<String> recipients(Node a, String player) {
        String to = a.text("to");
        List<String> out = new ArrayList<>();
        if (to == null) return out;
        if (owner.single()) {
            out.add(owner.player());
            return out;
        }
        switch (to) {
            case "participants" -> out.addAll(participants);
            case "everyone" -> out.addAll(host.online());
            default -> {
                if (player != null) out.add(player);
            }
        }
        Condition who = a.condition("who");
        if (who != null) out.removeIf(p -> eval(who, p) != Tri.TRUE);
        return out;
    }

    private List<String> factTargets(String fact, List<String> to) {
        Quest.Fact f = quest.facts().get(fact);
        if (f != null && !f.perPlayer()) {
            List<String> one = new ArrayList<>();
            one.add(null);
            return one;
        }
        return to;
    }

    private void addTo(String fact, String player, long by) {
        Object v = fact(fact, player);
        setFact(fact, player, (v instanceof Long n ? n : 0L) + by);
    }

    // ---- rewards ------------------------------------------------------------------------------------------

    private void giveRewards(List<Step.Reward> rewards, String player) {
        for (Step.Reward r : rewards) {
            List<String> pool = new ArrayList<>();
            if (owner.single()) {
                pool.add(owner.player());
            } else if (player != null && "each".equals(quest.scope().finish())) {
                pool.add(player);
            } else {
                pool.addAll(participants);
            }
            List<String> to = switch (r.to()) {
                case "top" -> top(pool, r);
                case "who" -> {
                    List<String> l = new ArrayList<>();
                    for (String p : pool) {
                        if (eval(r.who(), p) == Tri.TRUE) l.add(p);
                    }
                    yield l;
                }
                default -> pool;
            };
            if (to.isEmpty()) continue;
            if (test) {
                host.log(this, "test: would give " + r.gives() + " to " + to);
                host.wouldReward(this, r, List.copyOf(to));
            } else {
                host.reward(this, r, List.copyOf(to));
            }
        }
    }

    /** The top {@code n} by the tally; players with nothing are never "top". Ties at the cut-off: all or none. */
    private List<String> top(List<String> pool, Step.Reward r) {
        List<String> ranked = new ArrayList<>();
        for (String p : pool) {
            if (tally(p, r) > 0) ranked.add(p);
        }
        ranked.sort((a, b) -> Long.compare(tally(b, r), tally(a, r)));
        if (ranked.size() <= r.n()) return ranked;
        long cut = tally(ranked.get((int) r.n() - 1), r);
        List<String> out = new ArrayList<>();
        for (String p : ranked) {
            long t = tally(p, r);
            if (t > cut) out.add(p);
            else if (t == cut && "all".equals(r.ties())) out.add(p);
        }
        if ("none".equals(r.ties()) && tally(ranked.get((int) r.n()), r) == cut) out.removeIf(p -> tally(p, r) == cut);
        return out;
    }

    private long tally(String player, Step.Reward r) {
        Object v = fact(r.tally(), player);
        return v instanceof Long n ? n : 0;
    }

    // ---- conditions ---------------------------------------------------------------------------------------

    /** Evaluates a condition for a subject (null: the server). */
    public Tri eval(Condition c, String subject) {
        if (c == null) return Tri.TRUE;
        switch (c.type()) {
            case "all" -> {
                Tri out = Tri.TRUE;
                for (Condition ch : c.of()) {
                    Tri t = eval(ch, subject);
                    if (t == Tri.FALSE) return Tri.FALSE;
                    if (t == Tri.UNKNOWN) out = Tri.UNKNOWN;
                }
                return out;
            }
            case "any" -> {
                Tri out = Tri.FALSE;
                for (Condition ch : c.of()) {
                    Tri t = eval(ch, subject);
                    if (t == Tri.TRUE) return Tri.TRUE;
                    if (t == Tri.UNKNOWN) out = Tri.UNKNOWN;
                }
                return out;
            }
            case "not" -> {
                return eval(c.of().get(0), subject).not();
            }
            case "step" -> {
                if (c.text("quest") != null) return engine.silentStep(this, c, subject);
                StepState st = steps.get(c.text("step"));
                return Tri.of(switch (c.text("is")) {
                    case "active" -> st == StepState.ACTIVE;
                    case "complete" -> st == StepState.COMPLETE;
                    case "failed" -> st == StepState.FAILED;
                    default -> st == StepState.COMPLETE || st == StepState.FAILED;
                });
            }
            case "chosen" -> {
                String ref = c.text("option");
                Step s = quest.step(ref.substring(0, ref.indexOf('/')));
                Step.Option o = s == null ? null : s.option(ref.substring(ref.indexOf('/') + 1));
                if (o == null) return Tri.UNKNOWN;
                Set<String> by = chosen.getOrDefault(ref, Set.of());
                boolean isChosen = by.contains(ALL) || (subject != null && by.contains(subject));
                return Tri.of(switch (c.text("is")) {
                    case "chosen" -> isChosen;
                    case "open" -> optionOpen(s, o, subject);
                    default -> !isChosen && (closed.contains(ref)
                            || steps.get(s.id()) == StepState.COMPLETE || steps.get(s.id()) == StepState.FAILED);
                });
            }
            case "entered" -> {
                String entry = c.text("entry");
                if (Boolean.TRUE.equals(c.fields().get("first"))) return Tri.of(!entered.isEmpty() && entered.get(0).equals(entry));
                return Tri.of(entered.contains(entry));
            }
            case "filled" -> {
                Tri f = host.fillState(this, c.text("alias"));
                if (f != Tri.TRUE || c.text("by") == null) return f;
                return Tri.of(byOtherwise.contains(c.text("alias")) == "otherwise".equals(c.text("by")));
            }
            case "near" -> {
                String who = subject;
                String named = c.text("subject");
                if (named != null) {
                    if ("this".equals(named)) return Tri.UNKNOWN;
                    who = quest.aliases().containsKey(named) ? aliases.get(named) : named;
                }
                return who == null ? Tri.UNKNOWN : host.nearPlace(this, c.text("at"), who, (Long) c.fields().get("within"));
            }
            case "installed" -> {
                return host.installed(c.text("mod"));
            }
            case "fact" -> {
                String name = c.text("fact");
                Quest.Fact f = quest.facts().get(name);
                if (f != null && f.perPlayer() && subject == null) return Tri.UNKNOWN;
                Object v = fact(name, subject);
                Object w = c.fields().containsKey("value_fact") ? fact(c.text("value_fact"), subject) : c.fields().get("value");
                return compare(v, c.text("op"), w);
            }
            case "occasion" -> {
                if ("ended".equals(c.text("is"))) return occasionEnded ? Tri.TRUE : engine.occasionActive(c.text("occasion")) == Tri.UNKNOWN ? Tri.UNKNOWN : Tri.FALSE;
                return engine.occasionActive(c.text("occasion"), subject);
            }
            case "spawns_left" -> {
                return spawnsLeftIs(c.ids("spawns"), c.text("op"), c.fields().get("value"));
            }
            case "time_up" -> {
                long limit = timeLimit();
                return Tri.of(limit != Long.MAX_VALUE && elapsed() >= limit);
            }
            case "timer_left" -> {
                Step s = quest.step(c.text("step"));
                long left = timerLeft(s);
                if (left == Long.MAX_VALUE) return Tri.FALSE;
                return compare(Math.max(0, left), c.text("op"), ((Duration) c.fields().get("value")).seconds());
            }
            case "objective" -> {
                if (subject == null) return Tri.UNKNOWN;
                for (Step s : quest.steps()) {
                    for (int k = 0; k < s.objectives().size(); k++) {
                        if (c.text("objective").equals(s.objectives().get(k).text("id"))) {
                            return compare(progress(s.id(), k, subject), c.text("op"), c.fields().get("value"));
                        }
                    }
                    for (Step.Option o : s.choices()) {
                        if (c.text("objective").equals(o.on().text("id"))) {
                            return compare(optionProgress(s.id() + "/" + o.id(), subject), c.text("op"), c.fields().get("value"));
                        }
                    }
                }
                return Tri.UNKNOWN;
            }
            case "held" -> {
                String key = c.pointer() + "|" + subject;
                Tri t = eval(c.of().get(0), subject);
                if (t != Tri.TRUE) {
                    heldSince.remove(key);
                    return t == Tri.UNKNOWN ? Tri.UNKNOWN : Tri.FALSE;
                }
                long since = heldSince.computeIfAbsent(key, k -> host.now());
                return Tri.of(host.now() - since >= ((Duration) c.fields().get("for")).seconds());
            }
            case "quest", "export" -> {
                return engine.questCondition(this, c, subject);
            }
            default -> {
                // A shared or namespaced type: the host asks CommandDeck. An alias as subject names its entity.
                String about = subject;
                if (holdsPlace(c.fields())) return placed(c, subject);
                // 11.1: an npc or player alias names its entity, which the host gets as the subject
                // (the field is dropped); anything else (a placeholder, a UUID) passes through to CommandDeck.
                Object named = c.fields().get("subject");
                if (named instanceof String s) {
                    if (quest.aliases().containsKey(s)) {
                        about = aliases.get(s);
                        if (about == null) return Tri.UNKNOWN;
                        Map<String, Object> rest = new LinkedHashMap<>(c.fields());
                        rest.remove("subject");
                        return host.condition(new Condition(c.type(), c.of(), rest, c.hint(), c.pointer()), about);
                    } else if ("this".equals(s)) {
                        return Tri.UNKNOWN; // "this" is only known while an action runs; not yet passed through
                    }
                }
                return host.condition(c, about);
            }
        }
    }

    private static boolean holdsPlace(Object v) {
        if (v instanceof Map<?, ?> m) return m.size() == 1 && m.get("alias") instanceof String || m.values().stream().anyMatch(Instance::holdsPlace);
        return v instanceof List<?> l && l.stream().anyMatch(Instance::holdsPlace);
    }

    /**
     * Another mod's condition with an alias's position in it (1.2): {@code { "alias": name }} becomes the block's
     * {@code [x, y, z]}; as the {@code subject}, the condition is asked about that place ({@code {here}}). UNKNOWN while the
     * alias isn't filled. {@code world} is added for a place in another world, unless the condition says one.
     */
    private Tri placed(Condition c, String subject) {
        Pos[] here = new Pos[1];
        Map<String, Object> f = new LinkedHashMap<>(c.fields());
        Object s = f.get("subject");
        if (s instanceof Map<?, ?> m) {
            here[0] = host.aliasPlace(this, String.valueOf(m.get("alias")));
            if (here[0] == null) return Tri.UNKNOWN;
            f.put("subject", "{here}");
        } else if (s instanceof String name && quest.aliases().containsKey(name)) {
            subject = aliases.get(name);
            if (subject == null) return Tri.UNKNOWN;
            f.remove("subject");
        }
        for (Map.Entry<String, Object> e : f.entrySet()) {
            Object v = place(e.getValue(), here);
            if (v == null) return Tri.UNKNOWN;
            e.setValue(v);
        }
        if (here[0] != null && !here[0].world().equals(host.homeWorld()) && !(s instanceof Map)) f.putIfAbsent("world", here[0].world());
        return host.condition(new Condition(c.type(), c.of(), f, c.hint(), c.pointer()), subject, here[0]);
    }

    /** A value with its aliases' positions in it, or null when one isn't filled; the first place found is {@code here}. */
    private Object place(Object v, Pos[] here) {
        if (v instanceof Map<?, ?> m) {
            if (m.size() == 1 && m.get("alias") instanceof String name) {
                Pos p = host.aliasPlace(this, name);
                if (p == null) return null;
                if (here[0] == null) here[0] = p;
                return List.of((long) Math.floor(p.x()), (long) Math.floor(p.y()), (long) Math.floor(p.z()));
            }
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                Object x = place(e.getValue(), here);
                if (x == null) return null;
                out.put(String.valueOf(e.getKey()), x);
            }
            return out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object o : l) {
                Object x = place(o, here);
                if (x == null) return null;
                out.add(x);
            }
            return out;
        }
        return v;
    }

    static Tri compare(Object a, String op, Object b) {
        if (a == null || b == null) return Tri.UNKNOWN;
        if (a instanceof Long x && b instanceof Long y) {
            return Tri.of(switch (op) {
                case "eq" -> x.longValue() == y.longValue();
                case "ne" -> x.longValue() != y.longValue();
                case "lt" -> x < y;
                case "le" -> x <= y;
                case "gt" -> x > y;
                default -> x >= y;
            });
        }
        boolean eq = a.equals(b);
        return switch (op) {
            case "eq" -> Tri.of(eq);
            case "ne" -> Tri.of(!eq);
            default -> Tri.UNKNOWN;
        };
    }
}
