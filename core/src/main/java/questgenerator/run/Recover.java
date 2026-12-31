package questgenerator.run;

import java.util.List;
import java.util.Map;
import questgenerator.model.Node;
import questgenerator.model.Quest;

/**
 * Getting a stuck run going again: starting it over (a personal quest's run is stopped with its cleanup, and the next
 * begins), and which answers typed in chat are for the quest alone.
 */
public final class Recover {
    private Recover() {}

    /** Whether a player may start this run over: their own, of a quest that allows it ({@code restart}) and could start. */
    public static boolean canStartOver(Engine e, Instance in, String player) {
        Quest q = in.quest;
        return in.running() && !in.test && !q.isShared() && player.equals(in.starter) && q.restart() && !q.silent() && !q.retired()
                && e.quest(q.fullId()) != null && e.dormant(q.fullId()).isEmpty();
    }

    /** A player's own live run of a quest, or null. */
    static Instance live(Engine e, String fullId, String player) {
        Quest q = e.quest(fullId);
        return q == null || q.isShared() ? null : e.runningFor(q, player);
    }

    /**
     * Stops a player's run with its cleanup, takes its quest items back, and begins the next, in the same mode and by the
     * same way in. What the first paid out isn't paid again. Quests before it in a chain, and the facts they recorded,
     * aren't touched. Null when it's done, else why not (a text key, or plain words).
     */
    public static String startOver(Engine e, String fullId, String player) {
        Instance in = live(e, fullId, player);
        if (in == null) return "questgenerator.log.not_running";
        if (!canStartOver(e, in, player)) return "questgenerator.log.no_restart";
        if (!e.worldsFor(e.quest(fullId), player).isEmpty()) return Engine.OTHER_WORLD; // before the run under way ends
        String mode = in.mode != null && e.modeAvailable(fullId, in.mode, player) ? in.mode : null;
        if (in.mode != null && mode == null && e.availableModes(fullId, player).isEmpty()) return "questgenerator.log.no_restart";
        String way = null;
        for (Quest.Entry en : in.quest.availability().entries()) {
            if (way == null && in.entered().contains(en.id())) way = en.id();
        }
        String giver = null;
        for (Map.Entry<String, Node> a : in.quest.aliases().entrySet()) {
            if ("npc".equals(a.getValue().type()) && "giver".equals(a.getValue().text("fill"))) giver = in.alias(a.getKey());
        }
        e.host().log(in, "started over by " + player);
        takeBack(e, in, player);
        in.end(Instance.State.FAILED);
        e.startingFrom = in;
        e.startingGiver = giver;
        try {
            return e.start(fullId, player, false, mode, way) == null ? "questgenerator.talk.running" : null;
        } finally {
            e.startingFrom = null;
            e.startingGiver = null;
        }
    }

    /** The run's quest items, as many as it still asks for: an ordinary item the player has more of stays theirs. */
    static void takeBack(Engine e, Instance in, String player) {
        in.noteItems();
        for (Quest.QuestItem q : in.quest.items().values()) {
            if (!in.hadItems.contains(q.name() + "|" + player)) continue;
            long n = Math.min(Math.max(1, in.stillNeeds(q.thing(), player)), e.host().held(in, player, q.thing()));
            if (n <= 0) continue;
            Node take = new Node("take_items", Map.of("thing", q.thing(), "from", "inventory", "count", n, "into", "destroy"), q.pointer());
            e.host().act(new Host.Action(in, take, player, List.of(player), null, 0, null));
        }
    }

    /** Whether a chat line is an answer one of the player's runs is waiting for: then it's between them and the quest. */
    public static boolean awaits(Engine e, Event said) {
        for (Instance in : e.running()) {
            if (in.awaits(said)) return true;
        }
        return false;
    }
}
