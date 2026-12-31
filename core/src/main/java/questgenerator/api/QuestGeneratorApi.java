package questgenerator.api;

import java.util.List;
import java.util.function.Supplier;
import questgenerator.run.Engine;

/**
 * QuestGenerator's API for other mods (operators.md, "For mod authors"). Optional for them: find it through
 * QuestGenerator's class loader, call {@link #get()} (null until QuestGenerator has started), and check
 * {@link #apiVersion()}. Safe to call from any thread: the work runs where the quests live.
 *
 * <p>1.0: {@link #missingQuestItems} and {@link #questItemReplaced}, for Generous Operator.
 * <p>1.1: {@link #registerPlace} and {@link #unregisterPlace}, for places other mods own (the Nativity).
 * <p>1.2: {@link #registerOccasionSource} and {@link #occasionsChanged}: a calendar mod above QuestGenerator registers
 * an {@link OccasionSource} that QuestGenerator asks what's on today (2026-11-14, the same shape as Generous Operator's
 * slot); QuestGenerator never names such a mod.
 * <p>1.3: {@link #activeQuests} and {@link #advanceStep}, for an operator's window that moves a stuck player on
 * (Generous Operator's Quests tab).
 * <p>1.4: a place may be registered once in each world, and {@link #unregisterPlace(String, String, String)} takes one
 * world's away.
 */
public final class QuestGeneratorApi {
    /** The version of these calls. */
    public static final String API_VERSION = "1.4";

    /** Runs a call on the game thread that owns the quests and waits for it (the adapter's). */
    public interface Runner {
        <T> T call(Supplier<T> work);

        /** Runs a call whose caller needn't wait for it (it changes something and answers nothing). */
        default void post(Runnable work) {
            call(() -> {
                work.run();
                return null;
            });
        }
    }

    private static volatile QuestGeneratorApi instance;

    private final Supplier<Engine> engine;
    private final Runner runner;
    private volatile OccasionSource occasionSource;

    private QuestGeneratorApi(Supplier<Engine> engine, Runner runner) {
        this.engine = engine;
        this.runner = runner;
    }

    /** The API, or null before QuestGenerator has started (or after it stopped). */
    public static QuestGeneratorApi get() {
        return instance;
    }

    /** Called by QuestGenerator's adapter once quests are loaded. */
    public static void publish(Supplier<Engine> engine, Runner runner) {
        QuestGeneratorApi was = instance;
        instance = new QuestGeneratorApi(engine, runner);
        if (was != null) instance.occasionSource = was.occasionSource;
    }

    /** Called at shutdown. */
    public static void withdraw() {
        instance = null;
    }

    public String apiVersion() {
        return API_VERSION;
    }

    /**
     * The quest items a player's active quests still need and the player doesn't hold: {@code given} ones (from a
     * kit) always, {@code gathered} ones (items the player was meant to get) when {@code includeGathered}.
     */
    public List<MissingItem> missingQuestItems(String playerId, boolean includeGathered) {
        return runner.call(() -> {
            Engine e = engine.get();
            return e == null ? List.of() : e.missingItems(playerId, includeGathered);
        });
    }

    /** A player's active quests and their active steps, in the player's language (API 1.3). Never null. */
    public List<ActiveQuest> activeQuests(String playerId) {
        List<ActiveQuest> out = runner.call(() -> {
            Engine e = engine.get();
            return e == null ? List.of() : questgenerator.run.Progress.worded(e, playerId);
        });
        return out == null ? List.of() : out;
    }

    /**
     * Completes a player's active step as if its objectives were met, as {@code /quest advance} does (API 1.3): its
     * completion runs as it would for the player, objectives that take items take nothing, and a shared quest moves on
     * for everyone in it. The step's event carries {@code advanced_by}. Check the caller is an operator first.
     *
     * @param stepId       the step, or null for the one active step
     * @param operatorName who advanced it, for the log and events
     */
    public AdvanceResult advanceStep(String playerId, String questMod, String questId, String stepId, String operatorName) {
        return advanceStep(playerId, questMod, questId, stepId, null, operatorName);
    }

    /**
     * {@link #advanceStep(String, String, String, String, String)} with the option to take when the step is a choice
     * (one of its {@link ActiveStep#options}), as though the player had chosen it. A choice with no option is refused.
     *
     * @param optionId the option, or null for a plain step
     */
    public AdvanceResult advanceStep(String playerId, String questMod, String questId, String stepId, String optionId, String operatorName) {
        AdvanceResult r = runner.call(() -> {
            Engine e = engine.get();
            return e == null ? new AdvanceResult(false, List.of(), false, "QuestGenerator is still starting")
                    : questgenerator.run.Progress.advanceFor(e, playerId, questMod, questId, stepId, optionId, operatorName);
        });
        return r == null ? new AdvanceResult(false, List.of(), false, "QuestGenerator didn't answer") : r;
    }

    /**
     * Registers a place by name (API 1.1): quests use it as {@code { "anchor": "place", "place": "<modId>/<name>" }}.
     * Since 1.4 the same name may stand once in each world, as separate places: registering it again in a world moves
     * that world's (before 1.4, registering it anywhere moved the one). A personal quest means the one in the world its
     * player is in when it starts, and can't start in a world with none. A shared quest means the default world's, else
     * the first registered. Quests that need it wait (dormant) until it's registered. Not
     * kept across a restart: register again when your mod starts.
     *
     * @param world the world's name, or null for the default world
     */
    public void registerPlace(String modId, String name, String world, double x, double y, double z) {
        runner.post(() -> {
            Engine e = engine.get();
            if (e != null) e.registerPlace(modId, name, world, x, y, z);
        });
    }

    /**
     * Registers the occasion source (API 1.2), when your mod starts: QuestGenerator asks it at once, at each in-game
     * day change and after {@link #occasionsChanged()}. One source: the first to register; a second from another
     * caller is refused (false, with a log line). Registering the same source again is fine; null takes yours away.
     * Not kept across a restart (register again when your mod starts); a {@code /quest reload} keeps it. With none,
     * {@code occasion} reads UNKNOWN and occasion-started quests don't start. A source that throws is skipped for
     * that ask, and its last answer stands.
     */
    public boolean registerOccasionSource(OccasionSource source) {
        OccasionSource was = occasionSource;
        if (source != null && was != null && was != source) {
            runner.call(() -> {
                Engine e = engine.get();
                if (e != null) e.registerOccasionSource(source);
                return null;
            });
            return false;
        }
        occasionSource = source;
        Boolean ok = runner.call(() -> {
            Engine e = engine.get();
            return e == null || e.registerOccasionSource(source);
        });
        return !Boolean.FALSE.equals(ok);
    }

    /** The source registered, or null: QuestGenerator's adapter hands it to a new engine on reload. */
    public OccasionSource occasionSource() {
        return occasionSource;
    }

    /** Asks the occasion source again at once (an operator changed the calendar). */
    public void occasionsChanged() {
        runner.post(() -> {
            Engine e = engine.get();
            if (e != null) e.askOccasions();
        });
    }

    /**
     * Takes one world's place away again (API 1.4); the same name in other worlds stays.
     *
     * @param world the world's name, or null for the default world
     */
    public boolean unregisterPlace(String modId, String name, String world) {
        Boolean was = runner.call(() -> {
            Engine e = engine.get();
            return e != null && e.unregisterPlace(modId, name, world);
        });
        return Boolean.TRUE.equals(was);
    }

    /** Takes a place away again, in every world it stands in (API 1.1); quests already running keep the position they had. */
    public boolean unregisterPlace(String modId, String name) {
        Boolean was = runner.call(() -> {
            Engine e = engine.get();
            return e != null && e.unregisterPlace(modId, name);
        });
        return Boolean.TRUE.equals(was);
    }

    /**
     * Generous Operator gave a missing item again: logged in {@code quests.log}; the item counts as the original
     * (a {@code bound} one is still taken back at cleanup).
     */
    public void questItemReplaced(String playerId, String questMod, String questId, String stepId, String kind,
            String kitOrItemId, long count, String giverName) {
        runner.post(() -> {
            Engine e = engine.get();
            if (e != null) e.itemReplaced(playerId, questMod, questId, stepId, kind, kitOrItemId, count, giverName);
        });
    }
}
