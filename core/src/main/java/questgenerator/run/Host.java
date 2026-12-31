package questgenerator.run;

import java.util.List;
import questgenerator.model.Condition;
import questgenerator.model.Node;
import questgenerator.model.Quest;
import questgenerator.model.Step;

/**
 * What the game adapter does for the runtime. The core decides what happens; the host does it in the world and
 * reports back through {@link Engine}'s signal methods.
 */
public interface Host {

    /** Real time, in seconds. */
    long now();

    /** In-game time, in game seconds, for {@code game:} durations. */
    default long gameNow() {
        return now();
    }

    /**
     * An instance is about to start (before its setup runs): fill its aliases now ({@link Instance#fillAlias}),
     * the ones it can. Not called for a restored instance, whose aliases were saved.
     */
    default void starting(Instance in) {}

    /** The players online, by id. */
    List<String> online();

    /** A shared or namespaced condition (CommandDeck's library), about {@code subject} (null: the server). */
    default Tri condition(Condition c, String subject) {
        return Tri.UNKNOWN;
    }

    /** A shared or namespaced condition asked about a place ({@code here}) as well. */
    default Tri condition(Condition c, String subject, Pos here) {
        return condition(c, subject);
    }

    /** Where an alias is now, with its world; null when it isn't filled or the host can't tell. */
    default Pos aliasPlace(Instance in, String alias) {
        return null;
    }

    /** The name of the world a player is in now, or null when it isn't known (they're offline or between worlds). */
    default String worldOf(String player) {
        return null;
    }

    /** Whether a world is gone for good: it isn't running, and there's nothing to load it from (an instance that was removed). */
    default boolean worldGone(String world) {
        return false;
    }

    /** The name of the world players start in, which positions are in when they don't say. */
    default String homeWorld() {
        return "default";
    }

    /** A search for an alias gave up: fills it from its {@code otherwise}, or begins to. False when that can't be done. */
    default boolean otherwise(Instance in, String alias) {
        return false;
    }

    /** Whether a trigger's event on the server's event bus starts the quest (1.2, {@code event}). */
    default boolean busEvent(Node on, Event e) {
        return BusEvents.starts(on, e);
    }

    /**
     * How many nodes a filled route alias has (6.4), so each can be reached and shown on its own ({@code <route>.0}
     * is the first, for {@link #near} and {@link #position}); 0 when it isn't known yet.
     */
    default int routeNodes(Instance in, String route) {
        return 0;
    }

    /** Whether a mod is loaded on this server (11.2, {@code installed}); UNKNOWN if the host can't tell. */
    default Tri installed(String mod) {
        return Tri.UNKNOWN;
    }

    /** How many of a thing a player holds; -1 if it can't tell. */
    default long held(Instance in, String player, String thing) {
        return -1;
    }

    /** The one game item id a thing is bound to, or null when it's a set or unknown. */
    default String itemOf(Instance in, String thing) {
        return null;
    }

    /** Whether a game id (a block, item or NPC role) is one of the quest's thing, by its binding (ids and tags). */
    default boolean thingMatches(Instance in, String thing, String gameId) {
        return false;
    }

    /** Where an alias is now ({@code x, y, z}), or null when it isn't filled or the host can't tell. */
    default double[] position(Instance in, String alias) {
        return null;
    }

    /**
     * A {@code location} alias's value for a position in the player's world (what {@link Instance#fillAlias} takes),
     * or null when the host can't make one. Used by {@code as} on a {@code place} objective.
     */
    default String placeOf(String player, double[] pos) {
        return null;
    }

    /** Where a player is now, as alias position text ({@link Pos#text}); null when they're offline or it can't be told. */
    default String placeOf(String player) {
        return null;
    }

    /** Where a player is now ({@code x, y, z}), or null when they're offline or the host can't tell. */
    default double[] playerPosition(String player) {
        return null;
    }

    /**
     * The {@code near} condition (11.2): whether an entity is within {@code within} blocks of a location alias or of a
     * place another mod registered, in the same world. FALSE while the alias is unfilled or the place unregistered.
     */
    default Tri nearPlace(Instance in, String at, String entity, long within) {
        return Tri.UNKNOWN;
    }

    /** Whether a position is within {@code within} blocks of an alias (a location, an NPC, or a route node). */
    default Tri near(Instance in, String alias, double[] pos, long within) {
        return Tri.UNKNOWN;
    }

    /** The same for where an event happened: never near a place in another world. */
    default Tri near(Instance in, String alias, Event e, long within) {
        return near(in, alias, e.pos(), within);
    }

    /** Whether an event happened inside an {@code area} alias: never in one in another world. */
    default Tri inArea(Instance in, String area, Event e) {
        return inArea(in, area, e.pos());
    }

    /** Whether a position is inside an {@code area} alias. */
    default Tri inArea(Instance in, String area, double[] pos) {
        return Tri.UNKNOWN;
    }

    /**
     * The texts a phrase key stands for, for {@code speak} and dialogue keywords: in the player's language and in
     * the content mod's default language. By default, the key itself.
     */
    default List<String> phrases(Instance in, String player, String textKey) {
        return List.of(textKey);
    }

    /** A text key in a player's language (null: the server's); by default the key itself. */
    default String text(String player, String textKey) {
        return textKey;
    }

    /** Whether hints are shown to this player (1.6, {@code QuestHints}); by default, yes. */
    default boolean hintsOn(String player) {
        return true;
    }

    /** The engines installed (section 12, dormancy): {@code rewards}, {@code effects}, {@code places}. */
    default java.util.Set<String> engines() {
        return java.util.Set.of("rewards", "effects");
    }

    /** Whether the Quest Log has the playtests tab ({@code playtest_tab}); by default, no. */
    default boolean playtests() {
        return false;
    }

    /** Whether an operator has this quest switched on; by default, yes. */
    default boolean questOn(Quest q) {
        return true;
    }

    /** A journal line for a player's quest history (a step's or option's {@code journal}). */
    default void journal(Instance in, String player, String textKey) {}

    /** The quest items a player has lost and could have again ({@code reobtain: reissue}). */
    default List<Director.Lost> lost(Instance in, String player) {
        return List.of();
    }

    /** Whether a block has its own Use here (a chest, door, coffin, bench or fire), which a bound verb can't share yet. */
    default boolean ownUse(String block) {
        return false;
    }

    /** Gives a lost quest item again; what to tell the player. */
    default String giveLost(Instance in, String player, String item) {
        return giveLost(in, player, item, true);
    }

    /** As {@link #giveLost(Instance, String, String)}; {@code look}: whether it may look for the item first (an operator's doesn't). */
    default String giveLost(Instance in, String player, String item, boolean look) {
        return "";
    }

    /** Whether an optional alias could be filled (Hal's Mapper found it); by default, if it has been. */
    default boolean filled(Instance in, String alias) {
        return in.alias(alias) != null;
    }

    /**
     * The {@code filled} condition: TRUE once the alias has a value, FALSE when it can't get one, UNKNOWN while
     * the host is still looking (Hal's Mapper answers later, `halsmapper.places` 1.2), so a step that waits on
     * "not found" doesn't start before the search is over.
     */
    default Tri fillState(Instance in, String alias) {
        return Tri.of(filled(in, alias));
    }

    /**
     * Asks again for an alias a waiting step names, on a restored instance (the search under way when the server
     * stopped is gone). By default nothing: the host fills what it can when an instance starts.
     */
    default void refill(Instance in, String alias) {}

    /**
     * The line (a text key) to tell players when a required search gave up, if the host knows why (Hal's Mapper's
     * {@code notMappedYet}: explore and try again); null for the general {@link Instance#GAVE_UP_LINE}.
     */
    default String gaveUpLine(Instance in, String alias) {
        return null;
    }

    /**
     * Carries out an action the core doesn't do itself (everything but {@code set}, {@code add},
     * {@code end_quest}, {@code choose}, {@code close} and {@code start_quest}), after its {@code if} held. A
     * {@code spawn_items} or {@code spawn_npcs} reports each spawn with {@link Instance#recordSpawn}.
     */
    void act(Action a);

    /** Gives a reward's kit to these players, through Generous Operator. */
    void reward(Instance in, Step.Reward reward, List<String> players);

    /** A line for {@code quests.log}. */
    default void log(Instance in, String line) {}

    /** A test instance's reward, not given ("Try it", constructor.md section 6): the host may tell the author. */
    default void wouldReward(Instance in, Step.Reward r, List<String> players) {}

    /** An instance has ended and its cleanup has run (blocks it placed can be put back now). */
    default void ended(Instance in) {}

    /**
     * An instance has just started, before its setup runs: QuestGenerator's "New Quest" banner (release-1.0.md,
     * "Banners"). Silent quests, tests and {@code banners} other than {@code all} are the host's to skip.
     */
    default void started(Instance in) {}

    /**
     * A step stopped being active (completed, failed, or cut short by the quest's end): what was applied for it
     * alone ({@code apply_effect} with {@code ends_with_step}) comes off.
     */
    default void stepEnded(Instance in, String step) {}

    /**
     * News for other mods: a step or a quest ended for a player, after the state changed. Quests that are silent
     * give none; a test's say {@code test}. The host puts it on the server's event bus, if there is one.
     */
    default void news(News n) {}

    /**
     * One piece of news, for one credited player.
     *
     * @param type    {@link #STEP_COMPLETED}, {@link #STEP_FAILED}, {@link #QUEST_COMPLETED} or {@link #QUEST_FAILED}
     * @param player  the player it's about
     * @param payload the event's fields, as JSON values ({@code player} among them)
     */
    record News(String type, String player, java.util.Map<String, Object> payload) {
        public static final String STEP_COMPLETED = "questgenerator.step_completed";
        public static final String STEP_FAILED = "questgenerator.step_failed";
        public static final String QUEST_COMPLETED = "questgenerator.quest_completed";
        public static final String QUEST_FAILED = "questgenerator.quest_failed";
    }

    /**
     * One action to carry out.
     *
     * @param player the player it's for ({@code to: player}), or null when it's for no one player
     * @param to     the players it's for, after {@code to} and {@code who}
     * @param self   in {@code on_each} and {@code on_pickup}: the spawn involved
     * @param count  for {@code spawn_items} and {@code spawn_npcs}: the rolled count
     * @param step   the step it belongs to, or null for setup and cleanup
     */
    record Action(Instance instance, Node action, String player, List<String> to, String self, long count, String step) {}
}
