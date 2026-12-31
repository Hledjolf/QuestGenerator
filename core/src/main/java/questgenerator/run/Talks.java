package questgenerator.run;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import questgenerator.model.Dialogue;
import questgenerator.model.Giver;
import questgenerator.model.Quest;

/**
 * Questgivers and dialogue at run time (quest-format.md, sections 9 and 10; dialogue.md): a player uses a giver's
 * NPC, its dialogue opens at the first entry that holds, and the player picks a choice by number or by saying its
 * keyword nearby. What the player sees is a {@link View}; the host shows it (a window, or chat).
 *
 * <p>Conditions and actions run for the talking player: in their instance of the dialogue's quest when it's
 * running, otherwise in a stand-in for it that never starts (so quest conditions read "not started").
 */
public final class Talks {

    /**
     * One choice as the player sees it.
     *
     * @param number  what to pick it by, from 1
     * @param line    the player's line (a text key)
     * @param keyword the keyword that picks it (a text key), or null
     * @param open    false: shown greyed, with {@code hint}
     * @param waitSeconds seconds left on its cooldown, or 0
     */
    public record Option(int number, String line, String keyword, boolean open, String hint, long waitSeconds) {}

    /**
     * What the NPC says and offers now.
     *
     * @param npc   the NPC's entity id
     * @param line  the NPC's line (a text key), or null when nothing more is said
     * @param ended true when the conversation is over (after this line, if any)
     * @param note  for the host: why a pick did nothing (a text key or plain words), or null
     * @param list  for the host: a list of quests to open now ({@code server} or {@code offered}, 10), or null
     * @param about the instance the dialogue is about for this player (its facts fill {@code {fact:<name>}} in the
     *              lines), or null
     */
    public record View(String player, String npc, String role, String mod, String line, List<Option> options, boolean ended, String note,
            String list, Instance about) {
        public View(String player, String npc, String role, String mod, String line, List<Option> options, boolean ended, String note) {
            this(player, npc, role, mod, line, options, ended, note, null, null);
        }

        public View(String player, String npc, String role, String mod, String line, List<Option> options, boolean ended, String note,
                String list) {
            this(player, npc, role, mod, line, options, ended, note, list, null);
        }

        /** The same view with another line, note and list (a pick that did nothing keeps the last line). */
        public View withLine(String line, String note, String list) {
            return new View(player, npc, role, mod, line, options, ended, note, list, about);
        }
    }

    /**
     * @param shown what's shown, in order: a choice's index in its node, or below 0 one of ours ({@link #OVER} and down:
     *              start over the quest offered at that place; {@link #YES}, {@link #NO}: the answer when asked to be sure)
     * @param sure  the quest the player is being asked about, or null
     */
    private record Open(Giver giver, Dialogue dialogue, String node, String npc, String role, long since, List<Integer> shown, String sure) {
        Open(Giver giver, Dialogue dialogue, String node, String npc, String role, long since, List<Integer> shown) {
            this(giver, dialogue, node, npc, role, since, shown, null);
        }
    }

    private static final int YES = -1, NO = -2, OVER = -10;

    private final Engine engine;
    private final Host host;
    private final Map<String, Giver> givers = new HashMap<>();
    private final Map<String, Dialogue> dialogues = new HashMap<>();
    /** By player. */
    private final Map<String, Open> open = new HashMap<>();
    /** Choice cooldowns: "mod/dialogue/node#index|player" to the time it's free again. */
    final Map<String, Long> cooldowns = new HashMap<>();

    /** A conversation left alone this long ends by itself. */
    public static final long IDLE_SECONDS = 120;

    Talks(Engine engine, Host host) {
        this.engine = engine;
        this.host = host;
    }

    void add(String mod, Map<String, Giver> g, Map<String, Dialogue> d) {
        for (Giver giver : g.values()) givers.put(mod + "/" + giver.id(), giver);
        for (Dialogue dialogue : d.values()) dialogues.put(mod + "/" + dialogue.id(), dialogue);
    }

    /** Every loaded giver, by full id, in id order. */
    public java.util.SortedMap<String, Giver> givers() {
        return new java.util.TreeMap<>(givers);
    }

    /** A giver by full id, or by its local id when only one mod has it; null otherwise. */
    public Giver giver(String given) {
        if (given == null) return null;
        if (givers.containsKey(given)) return givers.get(given);
        Giver found = null;
        for (Giver g : givers.values()) {
            if (g.id().equals(given)) {
                if (found != null) return null;
                found = g;
            }
        }
        return found;
    }

    /** The giver for an NPC role in this game, or null. */
    public Giver giverFor(String role) {
        if (role == null) return null;
        for (Giver g : givers.values()) {
            if (role.equals(g.npc().get(engine.game()))) return g;
        }
        return null;
    }

    /** Whether some giver uses this role. */
    public boolean isGiver(String role) {
        return giverFor(role) != null;
    }

    /** The NPC a player is talking to now, or null. */
    public String talkingTo(String player) {
        Open o = open.get(player);
        if (o == null) return null;
        if (host.now() - o.since() > IDLE_SECONDS) {
            open.remove(player);
            return null;
        }
        return o.npc();
    }

    public void close(String player) {
        open.remove(player);
    }

    /**
     * A player used (or hailed) an NPC of a giver's role: its dialogue opens, or with {@code pick: random} one
     * available quest starts. Null when the role isn't a giver's, or the giver has nothing to say.
     */
    public View use(String player, String npc, String role) {
        Giver g = giverFor(role);
        if (g == null) return null;
        if ("random".equals(g.pick())) {
            String q = randomOffer(g, player);
            if (q == null) return new View(player, npc, role, g.mod(), null, List.of(), true, "questgenerator.talk.nothing");
            engine.startFromGiver(q, player, npc);
            return new View(player, npc, role, g.mod(), null, List.of(), true, null);
        }
        Dialogue d = g.dialogue() == null ? null : dialogues.get(g.mod() + "/" + g.dialogue());
        if (d == null) return null;
        Instance ctx = context(g, d, player);
        String node = null;
        for (Dialogue.Entry e : d.entries()) {
            if (e.requires() == null || (ctx != null && ctx.eval(e.requires(), player) == Tri.TRUE)) {
                node = e.node();
                break;
            }
        }
        if (node == null) return null;
        host.log(null, "talk: " + player + " with " + g.mod() + "/" + g.id() + ", node " + node);
        return show(player, new Open(g, d, node, npc, role, host.now(), List.of()), true);
    }

    /** "Start Errand over", for each running quest of this giver's that allows it. */
    private List<Integer> overs(Giver g, String player) {
        List<Integer> out = new ArrayList<>();
        for (int k = 0; k < g.offers().size(); k++) {
            Instance in = Recover.live(engine, full(g.mod(), g.offers().get(k)), player);
            if (in != null && Recover.canStartOver(engine, in, player)) out.add(OVER - k);
        }
        return out;
    }

    private Option own(Open o, int number, int what, String player) {
        if (what == YES || what == NO) return new Option(number, what == YES ? "questgenerator.talk.over_yes" : "questgenerator.talk.over_no", null, true, null, 0);
        return new Option(number, named("questgenerator.talk.start_over", full(o.giver().mod(), o.giver().offers().get(OVER - what)), player), null, true, null, 0);
    }

    private String named(String key, String quest, String player) {
        return Text.fill(host.text(player, key), n -> "quest".equals(n) ? host.text(player, engine.titleKey(quest)) : null);
    }

    /** One of our own answers was picked: start over asks once, in the same window. */
    private View chooseOwn(String player, Open o, int what) {
        if (what == NO) return show(player, new Open(o.giver(), o.dialogue(), o.node(), o.npc(), o.role(), host.now(), List.of()), true);
        if (what == YES) {
            open.remove(player);
            String why = Recover.startOver(engine, o.sure(), player);
            return new View(player, o.npc(), o.role(), o.giver().mod(), null, List.of(), true, why);
        }
        String quest = full(o.giver().mod(), o.giver().offers().get(OVER - what));
        Open asked = new Open(o.giver(), o.dialogue(), o.node(), o.npc(), o.role(), host.now(), List.of(YES, NO), quest);
        open.put(player, asked);
        return new View(player, o.npc(), o.role(), o.giver().mod(), null, List.of(own(asked, 1, YES, player), own(asked, 2, NO, player)), false,
                named("questgenerator.log.over_sure", quest, player));
    }

    /**
     * A player came within a giver's {@code radius} ({@code trigger: approach}, section 9): as if they used it, unless
     * a quest from this giver is running for them. The host calls it when the player comes in range, not every
     * second they stay there. Null when the role isn't an approach giver's, or nothing happens.
     */
    public View approach(String player, String npc, String role) {
        Giver g = giverFor(role);
        if (g == null || !"approach".equals(g.trigger())) return null;
        for (String q : g.offers()) {
            Quest quest = engine.quest(full(g.mod(), q));
            if (quest != null && !quest.isShared() && engine.runningFor(quest, player) != null) return null;
        }
        return use(player, npc, role);
    }

    /** Whether a giver's {@code cooldown} still runs for a player: a quest it offers ended for them less than that long ago. */
    boolean coolingDown(Giver g, String player) {
        if (g.cooldown() == null) return false;
        for (String q : g.offers()) {
            Long ended = engine.endedAt(full(g.mod(), q), player);
            if (ended != null && host.now() - ended < g.cooldown().seconds()) return true;
        }
        return false;
    }

    /** Picks the choice shown with this number. */
    public View pick(String player, int number) {
        Open o = open.get(player);
        if (o == null || talkingTo(player) == null) return null;
        if (number < 1 || number > o.shown().size()) return view(o, player, "questgenerator.talk.no_such_choice");
        return choose(player, o, o.shown().get(number - 1));
    }

    /**
     * Something a player said: if it's the keyword of a choice shown to them now (in their language or the
     * mod's), that choice is picked. Null when it isn't (an ordinary chat line).
     */
    public View said(String player, String text) {
        Open o = open.get(player);
        if (o == null || talkingTo(player) == null || text == null) return null;
        Dialogue.DialogueNode n = o.dialogue().nodes().get(o.node());
        for (int index : o.shown()) {
            if (index < 0) continue;
            Dialogue.Choice c = n.choices().get(index);
            if (c.keyword() == null) continue;
            for (String phrase : host.phrases(null, player, c.keyword())) {
                if (Phrases.heard(text, phrase, true)) return choose(player, o, index);
            }
        }
        return null;
    }

    /** Whether a chat line is one of the keywords this player could say now (shown or not). */
    public boolean isKeyword(String player, String text) {
        Open o = open.get(player);
        if (o == null || text == null) return false;
        for (Dialogue.Choice c : o.dialogue().nodes().get(o.node()).choices()) {
            if (c.keyword() == null) continue;
            for (String phrase : host.phrases(null, player, c.keyword())) {
                if (Phrases.heard(text, phrase, true)) return true;
            }
        }
        return false;
    }

    // ---- inside -------------------------------------------------------------------------------------------

    private View choose(String player, Open o, int index) {
        if (index < 0) return chooseOwn(player, o, index);
        Dialogue.Choice c = o.dialogue().nodes().get(o.node()).choices().get(index);
        Instance ctx = context(o.giver(), o.dialogue(), player);
        String blocked = blocked(o, c, index, player, ctx);
        if (blocked != null) return view(o, player, blocked);
        if (c.cooldown() != null) cooldowns.put(cooldownKey(o, index, player), host.now() + c.cooldown().seconds());
        host.log(ctx != null && ctx.running() && ctx.id != 0 ? ctx : null,
                "talk: " + player + " chose \"" + c.line() + "\" at " + o.dialogue().id() + "/" + o.node() + " (" + c.pointer() + ")");
        if (ctx != null && !c.actions().isEmpty()) ctx.dialogueActions(c.actions(), player, o.dialogue().quest() == null);
        if (c.offer() != null) engine.startFromGiver(full(o.giver().mod(), c.offer()), player, o.npc());
        if (c.gotoNode() == null) {
            open.remove(player);
            return new View(player, o.npc(), o.role(), o.giver().mod(), null, List.of(), true, null, c.list());
        }
        View next = show(player, new Open(o.giver(), o.dialogue(), c.gotoNode(), o.npc(), o.role(), host.now(), List.of()));
        return c.list() == null ? next : next.withLine(next.line(), next.note(), c.list());
    }

    private View show(String player, Open at) {
        return show(player, at, false);
    }

    /**
     * Opens a node: records what's shown, and tells quests the player reached it ({@code talk}).
     *
     * @param first whether the conversation opens here: then a running quest can be started over from it
     */
    private View show(String player, Open at, boolean first) {
        Dialogue.DialogueNode n = at.dialogue().nodes().get(at.node());
        // First the talk (it may finish a step, which opens choices here), then what's shown.
        engine.event(Event.of("talk", player).withRef(at.npc()).withId(at.role()).saying(at.node()));
        Instance ctx = context(at.giver(), at.dialogue(), player);
        List<Integer> shown = new ArrayList<>();
        List<Option> options = new ArrayList<>();
        for (int k = 0; k < n.choices().size(); k++) {
            Dialogue.Choice c = n.choices().get(k);
            String why = blocked(at, c, k, player, ctx);
            if (why != null && (c.hint() == null || !host.hintsOn(player))) continue;
            shown.add(k);
            long wait = Math.max(0, cooldowns.getOrDefault(cooldownKey(at, k, player), 0L) - host.now());
            options.add(new Option(shown.size(), c.line(), c.keyword(), why == null, why == null ? null : reason(c, why), wait));
        }
        if (first) {
            for (int own : overs(at.giver(), player)) {
                shown.add(own);
                options.add(own(at, shown.size(), own, player));
            }
        }
        boolean ends = n.choices().isEmpty() && options.isEmpty();
        Open now = new Open(at.giver(), at.dialogue(), at.node(), at.npc(), at.role(), host.now(), shown);
        if (ends) open.remove(player);
        else open.put(player, now);
        return new View(player, at.npc(), at.role(), at.giver().mod(), n.line(), options, ends, null, null, ctx);
    }

    private View view(Open o, String player, String note) {
        Dialogue.DialogueNode n = o.dialogue().nodes().get(o.node());
        Instance ctx = context(o.giver(), o.dialogue(), player);
        List<Option> options = new ArrayList<>();
        for (int i = 0; i < o.shown().size(); i++) {
            int k = o.shown().get(i);
            if (k < 0) {
                options.add(own(o, i + 1, k, player));
                continue;
            }
            Dialogue.Choice c = n.choices().get(k);
            String why = blocked(o, c, k, player, ctx);
            long wait = Math.max(0, cooldowns.getOrDefault(cooldownKey(o, k, player), 0L) - host.now());
            options.add(new Option(i + 1, c.line(), c.keyword(), why == null, why == null ? null : reason(c, why), wait));
        }
        return new View(player, o.npc(), o.role(), o.giver().mod(), null, options, false, note, null, ctx);
    }

    /**
     * What a greyed choice says: for an offer that's running, done, on cooldown, switched off or dormant, that
     * reason; otherwise the author's hint (what to do first).
     */
    private static String reason(Dialogue.Choice c, String why) {
        if (c.offer() != null && !"questgenerator.talk.not_yet".equals(why)) return why;
        return c.hint() != null ? c.hint() : why;
    }

    /** Why a choice can't be picked now (a text key or plain words), or null when it can. */
    private String blocked(Open o, Dialogue.Choice c, int index, String player, Instance ctx) {
        if (c.offer() != null) {
            String full = full(o.giver().mod(), c.offer());
            if (!o.giver().offers().contains(c.offer()) && !o.giver().offers().contains(full)) return "questgenerator.talk.not_offered";
            String why = engine.unavailable(full, player);
            if (why != null) return why;
            if (coolingDown(o.giver(), player)) return "questgenerator.talk.cooldown";
        }
        if (c.requires() != null && (ctx == null || ctx.eval(c.requires(), player) != Tri.TRUE)) return c.hint() != null ? c.hint() : "questgenerator.talk.not_yet";
        long until = cooldowns.getOrDefault(cooldownKey(o, index, player), 0L);
        if (until > host.now()) return c.hint() != null ? c.hint() : "questgenerator.talk.not_yet";
        return null;
    }

    private String randomOffer(Giver g, String player) {
        List<String> ok = new ArrayList<>();
        if (coolingDown(g, player)) return null;
        long total = 0;
        for (String q : g.offers()) {
            String full = full(g.mod(), q);
            if (engine.unavailable(full, player) != null) continue;
            ok.add(full);
            total += Math.max(1, engine.quest(full).availability().offerWeight());
        }
        if (ok.isEmpty()) return null;
        long r = engine.rng().die(total);
        for (String q : ok) {
            r -= Math.max(1, engine.quest(q).availability().offerWeight());
            if (r <= 0) return q;
        }
        return ok.get(ok.size() - 1);
    }

    /** The instance a dialogue's conditions and actions are about, for this player. */
    private Instance context(Giver g, Dialogue d, String player) {
        String q = d.quest() != null ? d.quest() : g.offers().isEmpty() ? null : g.offers().get(0);
        Quest quest = q == null ? engine.anyQuestOf(g.mod()) : engine.quest(full(g.mod(), q));
        if (quest == null) return q == null ? engine.talkStandIn(g.mod(), player) : null;
        if (d.quest() != null) {
            Instance running = engine.runningFor(quest, quest.isShared() ? null : player);
            if (running != null) return running;
        }
        return quest.isShared() ? null : engine.probe(quest, player);
    }

    private static String cooldownKey(Open o, int index, String player) {
        return o.giver().mod() + "/" + o.dialogue().id() + "/" + o.node() + "#" + index + "|" + player;
    }

    static String full(String mod, String id) {
        return id.indexOf('/') < 0 ? mod + "/" + id : id;
    }
}
