package questgenerator.hytale;

import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import hledjolf.conditions.api.Answer;
import hledjolf.conditions.api.Conditions;
import hledjolf.conditions.api.Context;
import hledjolf.conditions.api.Evaluation;
import hledjolf.conditions.api.JsonObjectView;
import hledjolf.conditions.api.Registered;
import hledjolf.conditions.api.TypeRegistration;
import java.util.function.Consumer;
import questgenerator.run.Engine;
import questgenerator.run.Tri;

/**
 * Where a player stands in a quest, as conditions in CommandDeck's library that any mod's rules can use:
 * {@code questgenerator.quest} and {@code questgenerator.step}. They're asked on any world's thread, so they read the
 * engine's {@link questgenerator.run.Standings}. Only {@code is: available}, which checks the quest's own
 * {@code requires}, needs the thread the quests run on (the default world's); on another it's what the engine last
 * worked out, a few seconds ago at most ({@link Engine#availableSeen}).
 */
final class QuestConditions {
    static final String QUEST = "questgenerator.quest";
    static final String STEP = "questgenerator.step";
    private static final String OWNER = "Hledjolf:QuestGenerator";
    private static final String HEAD = "\"subject\":{\"type\":\"string\"},\"quest\":{\"type\":\"string\"},";

    static final String QUEST_SCHEMA = "{\"type\":\"object\",\"required\":[\"type\",\"quest\",\"is\"],\"properties\":{\"type\":{\"const\":\"" + QUEST + "\"}," + HEAD
            + "\"is\":{\"enum\":[\"active\",\"complete\",\"failed\",\"never\",\"available\"]}},\"additionalProperties\":false}";
    static final String STEP_SCHEMA = "{\"type\":\"object\",\"required\":[\"type\",\"quest\",\"step\"],\"properties\":{\"type\":{\"const\":\"" + STEP + "\"}," + HEAD
            + "\"step\":{\"type\":\"string\"},\"is\":{\"enum\":[\"active\",\"complete\",\"failed\",\"ended\"]}},\"additionalProperties\":false}";

    private final QuestGeneratorPlugin plugin;
    /** Set while {@code available} is worked out: a quest whose {@code requires} asks about itself ends there. */
    private boolean asking;

    private QuestConditions(QuestGeneratorPlugin plugin) {
        this.plugin = plugin;
    }

    static void register(QuestGeneratorPlugin plugin, Consumer<String> warn) {
        Conditions lib = Conditions.lookup();
        if (lib == null) {
            warn.accept("CommandDeck's condition library isn't there: other mods can't ask about quests.");
            return;
        }
        QuestConditions q = new QuestConditions(plugin);
        report(lib.registerType(new TypeRegistration(QUEST, OWNER, QUEST_SCHEMA, q::quest,
                "Where the player stands in a quest (its full id): active, complete, failed, never, or available to them now")), QUEST, warn);
        report(lib.registerType(new TypeRegistration(STEP, OWNER, STEP_SCHEMA, q::step,
                "A step of the player's run of a quest (its full id) is active, complete, failed or ended; of their last run when none is under way")), STEP, warn);
    }

    private static void report(Registered r, String type, Consumer<String> warn) {
        if (!r.ok()) warn.accept("CommandDeck refused the condition type " + type + ": " + r.reason());
    }

    private Evaluation quest(JsonObjectView c, Context ctx) {
        Engine e = plugin.engine();
        String who = subject(c, ctx);
        if (e == null || who == null) return Evaluation.unknown(e == null ? "QuestGenerator is still starting" : "no player to ask about");
        if (!"available".equals(c.string("is"))) return answer(e.standings().quest(c.string("quest"), c.string("is"), who));
        World w = HytaleHost.world();
        if (w == null || !w.isInThread()) return answer(e.availableSeen(c.string("quest"), who));
        if (asking) return Evaluation.unknown("a quest's requires asks whether a quest is available");
        asking = true;
        try {
            return answer(e.availableTo(c.string("quest"), who));
        } finally {
            asking = false;
        }
    }

    private Evaluation step(JsonObjectView c, Context ctx) {
        Engine e = plugin.engine();
        String who = subject(c, ctx);
        if (e == null || who == null) return Evaluation.unknown(e == null ? "QuestGenerator is still starting" : "no player to ask about");
        String is = c.string("is");
        return answer(e.standings().step(c.string("quest"), c.string("step"), is == null ? "active" : is, who));
    }

    private static Evaluation answer(Tri t) {
        return switch (t) {
            case TRUE -> Evaluation.of(Answer.TRUE);
            case FALSE -> Evaluation.of(Answer.FALSE);
            default -> Evaluation.unknown("QuestGenerator can't tell");
        };
    }

    /** The player asked about: the context's actor unless {@code subject} says otherwise (conditions-api, "Evaluating"). */
    private static String subject(JsonObjectView c, Context ctx) {
        String s = c.string("subject");
        if (s == null || s.equals("{self}")) return ctx.actor();
        if (s.equals("{target}")) return ctx.target();
        if (s.startsWith("{") && s.endsWith("}")) return ctx.placeholders() == null ? null : ctx.placeholders().get(s.substring(1, s.length() - 1));
        for (PlayerRef p : Universe.get().getPlayers()) {
            if (p.getUsername().equalsIgnoreCase(s) || p.getUuid().toString().equalsIgnoreCase(s)) return p.getUuid().toString();
        }
        return null;
    }
}
