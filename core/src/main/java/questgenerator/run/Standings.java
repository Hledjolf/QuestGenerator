package questgenerator.run;

import java.util.HashMap;
import java.util.Map;

/**
 * Where every player stands in every loaded quest, for other mods' questions ({@code questgenerator.quest} and
 * {@code questgenerator.step} in the shared condition library). Immutable: the engine makes a new one as things
 * change, so a question on any thread reads a whole picture.
 */
public final class Standings {
    /** One player's (or a shared quest's server's) run of a quest: the running one, else the last. */
    record Standing(Instance.State state, Map<String, Instance.StepState> steps) {
        static Standing of(Instance in) {
            Map<String, Instance.StepState> st = new HashMap<>();
            for (questgenerator.model.Step s : in.quest.steps()) {
                if (in.step(s.id()) != Instance.StepState.INACTIVE) st.put(s.id(), in.step(s.id()));
            }
            return new Standing(in.state(), Map.copyOf(st));
        }
    }

    /** A quest's standings by player; {@code server} is a shared quest's own key, else null. */
    private record OfQuest(String server, Map<String, Standing> by) {}

    static final Standings NONE = new Standings(Map.of());

    private final Map<String, OfQuest> quests;

    private Standings(Map<String, OfQuest> quests) {
        this.quests = quests;
    }

    Standings with(String quest, String server, Map<String, Standing> by) {
        Map<String, OfQuest> m = new HashMap<>(quests);
        m.put(quest, new OfQuest(server, Map.copyOf(by)));
        return new Standings(m);
    }

    /** Whether this quest is loaded. */
    boolean knows(String quest) {
        return quests.containsKey(quest);
    }

    Standings without(String quest) {
        Map<String, OfQuest> m = new HashMap<>(quests);
        m.remove(quest);
        return new Standings(m);
    }

    /**
     * The format's {@code quest} condition for a player (11.2), but {@code available}: {@code active}, {@code complete},
     * {@code failed} or {@code never}. A shared quest's state is the server's. A quest that isn't loaded is FALSE.
     */
    public Tri quest(String quest, String is, String player) {
        OfQuest q = quests.get(quest);
        if (q == null) return Tri.FALSE;
        if (player == null && q.server() == null) return Tri.UNKNOWN;
        Standing s = q.by().get(q.server() != null ? q.server() : player);
        Instance.State st = s == null ? null : s.state();
        return switch (is) {
            case "active" -> Tri.of(st == Instance.State.RUNNING);
            case "complete" -> Tri.of(st == Instance.State.COMPLETE);
            case "failed" -> Tri.of(st == Instance.State.FAILED);
            case "never" -> Tri.of(st == null);
            default -> Tri.UNKNOWN;
        };
    }

    /**
     * Whether a step of the player's run of a quest is {@code active}, {@code complete}, {@code failed} or
     * {@code ended} (either of those two): of the run under way, else of their last one. A quest that isn't loaded,
     * or that they've never been in, is FALSE.
     */
    public Tri step(String quest, String step, String is, String player) {
        if (player == null) return Tri.UNKNOWN;
        OfQuest q = quests.get(quest);
        Standing s = q == null ? null : q.by().get(player);
        Instance.StepState st = s == null ? null : s.steps().get(step);
        return Tri.of(switch (is) {
            case "active" -> st == Instance.StepState.ACTIVE;
            case "complete" -> st == Instance.StepState.COMPLETE;
            case "failed" -> st == Instance.StepState.FAILED;
            default -> st == Instance.StepState.COMPLETE || st == Instance.StepState.FAILED;
        });
    }
}
