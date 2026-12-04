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
 */
public final class QuestGeneratorApi {
    /** The version of these calls. */
    public static final String API_VERSION = "1.2";

    /** Runs a call on the game thread that owns the quests and waits for it (the adapter's). */
    public interface Runner {
        <T> T call(Supplier<T> work);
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

    /**
     * Registers a place by name (API 1.1): quests use it as {@code { "anchor": "place", "place": "<modId>/<name>" }}.
     * Registering the same name again moves it. Quests that need it wait (dormant) until it's registered. Not
     * kept across a restart: register again when your mod starts.
     *
     * @param world the world's name, or null for the default world
     */
    public void registerPlace(String modId, String name, String world, double x, double y, double z) {
        runner.call(() -> {
            Engine e = engine.get();
            if (e != null) e.registerPlace(modId, name, world, x, y, z);
            return null;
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
        runner.call(() -> {
            Engine e = engine.get();
            if (e != null) e.askOccasions();
            return null;
        });
    }

    /** Takes a place away again (API 1.1); quests already running keep the position they had. */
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
        runner.call(() -> {
            Engine e = engine.get();
            if (e != null) e.itemReplaced(playerId, questMod, questId, stepId, kind, kitOrItemId, count, giverName);
            return null;
        });
    }
}
