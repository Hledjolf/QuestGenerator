package questgenerator.run;

import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * What a game adapter does for the {@link Director}, and nothing more: it reads the game and acts on it. Every
 * choice (which alias fills how, what's cleaned up, who's told what, when to try again) is the Director's; the
 * adapter only answers "where is it", "what's there", and carries out "spawn this here", "set this block",
 * "say these words". A second game implements this and gets the same quests.
 *
 * <p>Positions are {@link Pos}; players, NPCs and spawns are their entity ids, as strings. Every call comes on the
 * game's world thread.
 */
public interface Game {

    // ---- time and players ----------------------------------------------------------------------------------

    /** Real time, in seconds. */
    long now();

    /** Real time, in milliseconds (the Director's timers). */
    default long millis() {
        return System.currentTimeMillis();
    }

    /** In-game time, in game seconds. */
    long gameNow();

    /** The players online, by id. */
    List<String> online();

    /** A player's name, online or not; their id when it isn't known. */
    String name(String player);

    /** A player's name while they're online; null otherwise. */
    String onlineName(String player);

    // ---- what's installed, and the operator's switches -------------------------------------------------------

    /**
     * The engines installed (quest-format.md section 12): {@code rewards}, {@code effects}, {@code places}, {@code spells},
     * {@code affordances}, {@code deck_events}, {@code loot}.
     */
    Set<String> engines();

    /** An operator's switch: {@code hints}, {@code markers}. */
    boolean setting(String name); // "hints", "markers", "playtests"

    /** Whether a mod's showcase quests are switched on ("Showcase quests", with its per-mod override). */
    boolean showcase(String mod);

    /** Whether a mod is loaded here, by its manifest id. */
    Tri installed(String mod);

    /** A shared condition, as its JSON, about {@code subject} (null: the server): CommandDeck's library on Hytale. */
    Tri condition(String json, String subject);

    /** The same, asked about a place ({@code here}; null: none). */
    default Tri condition(String json, String subject, Pos here) {
        return condition(json, subject);
    }

    /** Whether a game id (an item, a block, an NPC role) has a tag, by the game's own tags and registries. */
    boolean hasTag(String gameId, String tag);

    // ---- inventories -----------------------------------------------------------------------------------------

    /** How many items whose id passes {@code item} a player holds; -1 when it can't tell (offline). */
    long count(String player, Predicate<String> item);

    /** Takes up to {@code want} items whose id passes {@code item}; how many were taken, -1 when offline. */
    long take(String player, Predicate<String> item, long want);

    /** The id of the item in a player's hand; null when there's none, or it can't tell. */
    default String inHand(String player) {
        return null;
    }

    /** Whether a block type has its own Use (a chest, door, coffin, bench or fire); false when it can't tell. */
    default boolean ownUse(String block) {
        return false;
    }

    /** An item's name in a player's language. */
    default String itemName(String player, String item) {
        return item;
    }

    // ---- where things are ------------------------------------------------------------------------------------

    /** Where a lost item is: the block it lies in, and the container block's id if it's in one (null: on the ground). */
    record ItemSpot(Pos at, String container) {}

    /**
     * The nearest of an item within {@code within} blocks of a place, lying on the ground or in a container; null when
     * there's none in the loaded world there. World thread.
     */
    default ItemSpot findItem(String item, Pos near, double within) {
        return null;
    }

    /** Where an entity (a player, an NPC, a spawn) is now; null when it isn't loaded or isn't one. */
    Pos entityPos(String entity);

    /** Where players spawn in the default world; null when there's no world yet. */
    Pos worldSpawn();

    /** The default world's name; null when there's none yet. */
    String defaultWorld();

    /** A world's own spawn point (null: the default world's); null while it isn't known yet, or when there's no such world. */
    default Pos worldSpawn(String world) {
        return world == null || world.equals(defaultWorld()) ? worldSpawn() : null;
    }

    /** Whether a world of this name is running. */
    default boolean hasWorld(String world) {
        return world == null || world.equals(defaultWorld());
    }

    /** Whether a world isn't running and can't be loaded again: an instance that was removed. */
    default boolean worldGone(String world) {
        return false;
    }

    /** The ground's height at a column, if it's loaded; otherwise {@code fallback}. */
    double groundY(String world, double x, double z, double fallback);

    /**
     * Where something set at {@code (tx, tz)}, within {@code within} blocks of {@code from}, stands: the nearest spot with
     * solid ground and two clear blocks, reachable on foot; the surface there when there's none. Null with no world.
     */
    Pos standing(Pos from, double tx, double tz, double within);

    /** The floor a block stands on near {@code (x, y, z)} (within 4 of its height), or null. */
    int[] floorNear(String world, int x, int y, int z);

    // ---- spawning --------------------------------------------------------------------------------------------

    /** Whether NPCs of this role can be spawned here. */
    boolean roleLoaded(String role);

    /**
     * Spawns an NPC of a role near {@code (tx, tz)}, standing on ground reachable from {@code at} within
     * {@code within} blocks, else on the surface there; its entity id, or null.
     */
    String spawnNpc(String role, Pos at, double tx, double tz, double within);

    /** Whether {@link #spawnNpc} finds ground there that's reachable on foot (else it uses the surface); for the log. */
    default boolean onFoot(Pos at, double tx, double tz, double within) {
        return true;
    }

    /**
     * Drops one item on the ground at {@code (x, z)} in {@code at}'s world (no despawn, no merging); its entity id, or null.
     * With an {@code owner} (a player id), only that player can pick it up.
     */
    String spawnItem(String item, Pos at, double x, double z, String owner);

    /** The NPCs within {@code within} of a position, nearest first, as {id, role}; null when it can't look there. */
    List<String[]> npcsNear(Pos at, long within);

    /** Removes an entity now, or as soon as it loads. */
    void remove(String entity);

    /** Names an NPC (its nameplate): the text key, or with null the role's own name. */
    void nameplate(String entity, String nameKey);

    /** A quest spawned an NPC of this role (a giver's role makes it a giver too). */
    default void spawned(String entity, String role) {}

    /** An NPC's role; null when it isn't loaded or isn't an NPC. */
    default String role(String entity) {
        return null;
    }

    /** Makes an NPC one of another role, where it stands; its entity id from now on, or null when it isn't loaded. */
    default String swapRole(String entity, String role) {
        return null;
    }

    /** Gives an NPC a role back now, or as soon as it loads. */
    default void restoreRole(String entity, String role) {}

    /** How many creatures of the spawner at a position are in the world; -1 when it isn't loaded or there's none there. */
    default int creaturesOf(Pos spawner) {
        return -1;
    }

    // ---- blocks ----------------------------------------------------------------------------------------------

    /** The block at a position; null when its chunk isn't loaded. */
    String block(String world, int x, int y, int z);

    /** Sets a block; false when it couldn't (an unknown block). */
    boolean setBlock(String world, int x, int y, int z, String block);

    /** Sets a block facing a way ({@link #facing}); false when it couldn't. */
    default boolean setBlock(String world, int x, int y, int z, String block, int facing) {
        return setBlock(world, x, y, z, block);
    }

    /** Which way the block at a position faces, as the game numbers it; 0 when that can't be told. */
    default int facing(String world, int x, int y, int z) {
        return 0;
    }

    /**
     * {@code place_block}'s {@code facing} as the game numbers it, for this block: a compass name, up or down (its front
     * turned that way), or the game's own number as digits. -1 when the block can't face that way.
     */
    default int facingOf(String block, String facing) {
        return -1;
    }

    /** The block a state of it belongs to (an open chest is the chest); the id itself for any other. */
    default String baseBlock(String block) {
        return block;
    }

    /** Whether a block is no block: air. */
    default boolean air(String block) {
        return "Empty".equals(block);
    }

    /** Whether the block there holds items, so that using it opens it. */
    default boolean isContainer(String world, int x, int y, int z) {
        return true;
    }

    /** Empties a container there; how many stacks it held. */
    int emptyContainer(String world, int x, int y, int z);

    /** Asks for the chunk holding a position to load. */
    void loadChunk(String world, int x, int y, int z);

    // ---- words -----------------------------------------------------------------------------------------------

    /** How a banner is shown: in chat only, or as the game's lighter or major event title as well. */
    enum Banner { CHAT, LIGHT, MAJOR }

    /**
     * A text key to a player, in their language; with a speaker, as "[Speaker] line". {@code fill} fills the
     * placeholders of the translated text; text without any is sent as the game's own translation.
     */
    void say(String player, String speaker, String key, Function<String, String> fill);

    /** A banner: the line in chat first, then the event title with {@code subtitleKey} under it (unless chat only). */
    void banner(String player, String titleKey, String subtitleKey, Banner style, Function<String, String> fill);

    /** A plain line of text to a player. */
    void chat(String player, String text);

    /** A text key in a player's language (null: the server's); the key itself when it's unknown. */
    String text(String player, String key);

    /** The texts a phrase key stands for: in the player's language, then the content mod's default. */
    List<String> phrases(String player, String key);

    /** An NPC role's name, for "[Speaker]". */
    String roleName(String role);

    // ---- lights ----------------------------------------------------------------------------------------------

    /** A white beam in a block, seen by this player alone. */
    void beam(String player, int x, int y, int z);

    /** One puff of a particle effect at a position, seen by this player alone. */
    void glow(String player, double x, double y, double z, String effect);

    // ---- the game's own flags --------------------------------------------------------------------------------

    /**
     * Sets a server-wide game flag to a level, or raises it to at least that level (it never goes down); what it did, or
     * null on a game without them.
     */
    default String gameFlag(String flag, long level, boolean raise) {
        return null;
    }

    // ---- other mods ------------------------------------------------------------------------------------------

    /** Rewards: Generous Operator on Hytale; null when it isn't installed. */
    Gifts gifts();

    /** Effects and boons: BuffEffects on Hytale; null when it isn't installed. */
    Effects effects();

    /** Places: Hal's Mapper on Hytale; null when it isn't installed (or hasn't published its calls yet). */
    Mapper mapper();

    /** Puts an event on the server's event bus, in the player's world; does nothing without one. */
    void event(String type, String payloadJson, String player);

    /** Listens to these event types on the server's event bus, and to no others; each is told to {@link Director#heard}. */
    default void listen(Set<String> types) {}

    /** What {@link #command} says when the runner has too much to do: ask again soon. */
    String BUSY = "busy";

    /**
     * Runs a command, or a macro by its id, as a player or (null) as the console. Null when it started, {@link #BUSY}, or why
     * it can't run.
     */
    default String command(String line, boolean macro, String as) {
        return "this game has no command runner";
    }

    /** Rules about what creatures and blocks drop: CommandDeck's on Hytale; null without them. */
    default Loot loot() {
        return null;
    }

    /** The blocks, or with {@code mobs} the creatures, that have a tag, by the game's own look-up; empty when it can't tell. */
    default List<String> tagged(boolean mobs, String tag) {
        return List.of();
    }

    /** Whether an item comes from a mod, not the game. */
    default boolean modItem(String item) {
        return false;
    }

    /** Verbs on blocks: CustomAffordances on Hytale; null when it isn't installed. */
    default Affordances affordances() {
        return null;
    }

    /** Rules about drops, by owner ({@code a/b/c} is under {@code a/b}) and name. */
    interface Loot {
        /** Registers a rule, replacing the owner's one of that name; null when it's taken, else why not. */
        String rule(String owner, String name, String json);

        /** Takes out an owner's rules, and those of every owner under it. */
        void removeAll(String owner);
    }

    /**
     * A verb to bind to one block.
     *
     * @param verb     the verb, for a rule written here, or null with {@code rule}
     * @param rule     a rule another mod ships, or null
     * @param seconds  how long the key is held, or null for the verb's own
     * @param message  the line when it completes, or null
     * @param alone    whether the block's own rules wait
     * @param type     hold only while the block is this; null: whatever is there
     * @param policy   what a lost block means: {@code restore}, {@code spill}, {@code rebind}, {@code protect}
     * @param audience the players it's there for
     * @param notAfter a block a player placed after this (milliseconds since 1970) isn't the one meant; Long.MAX_VALUE: any is
     * @param area     null for the one block at {@code at}; else any block it describes within its radius of {@code at}, and
     *                 {@code type} and {@code policy} are null
     */
    record Deed(String verb, String rule, Double seconds, String message, boolean alone, Pos at, String type, String policy, List<String> audience,
            long notAfter, Area area) {
        Deed(String verb, String rule, Double seconds, String message, boolean alone, Pos at, String type, String policy, List<String> audience,
                long notAfter) {
            this(verb, rule, seconds, message, alone, at, type, policy, audience, notAfter, null);
        }
    }

    /**
     * Which blocks count in an area ({@code perform} with {@code area}): within {@code radius} of the centre, measured
     * straight; of one of the {@code families} if any are given, and one of the {@code ids} if any are.
     */
    record Area(double radius, List<String> families, List<String> ids) {}

    /** Verbs on blocks. What happens to a binding is told to {@link Director#performed} and {@link Director#blockLost}. */
    interface Affordances {
        /** Its handle, or null while the mod is still starting. */
        String bind(Deed deed) throws IllegalArgumentException;

        void audience(String handle, List<String> players);

        void release(String handle);

        /** Why a binding matches nothing though it was taken (an area's needs a newer CustomAffordances); null for nothing to say. */
        default String note(String handle) {
            return null;
        }

        /** Whether it binds by area ({@code perform} with {@code area}). */
        default boolean areas() {
            return false;
        }

        /** Whether it can bind a block with its own Use, a chest or a door; before, such a binding answers nothing. */
        default boolean nativeUse() {
            return false;
        }
    }

    /** Giving kits. {@code done} hears null when it went, else the problem. */
    interface Gifts {
        /** The quest a gift is for, by zone and difficulty band ({@code errand}, {@code standard}, {@code hard}, {@code boss}). */
        record Size(long zone, String band) {}

        void give(List<String> kits, String player, String why, String forMod, java.util.function.Consumer<String> done);

        /** A gift sized for its quest: a drawn kit fills up to the band, and one over it is reported. */
        default void give(List<String> kits, String player, String why, String forMod, Size size, java.util.function.Consumer<String> done) {
            give(kits, player, why, forMod, done);
        }

        /** Gives a lost quest item's kit again, within the rewards mod's own limits. */
        default void reissue(String kit, String player, String why, String forMod, java.util.function.Consumer<String> done) {
            done.accept("it can't be given again here");
        }

        /** Whether kits can be put into a placed container. */
        boolean canFill();

        void fill(List<String> kits, String world, int x, int y, int z, String why, String forMod, java.util.function.Consumer<String> done);

        /** A container fill sized for its quest. */
        default void fill(List<String> kits, String world, int x, int y, int z, String why, String forMod, Size size,
                java.util.function.Consumer<String> done) {
            fill(kits, world, x, y, z, why, forMod, done);
        }
    }

    /** Applying, removing and curing effects. */
    interface Effects {
        /** Null when it was applied, else why not. */
        String apply(String player, String effect, Double seconds, Double strength, String source);

        /** Removes what was applied under a source prefix (and of one effect, unless null); how many. */
        int remove(String player, String sourcePrefix, String effect);

        /** Cures effects by tag or id; how many. */
        int cure(String player, List<String> tags, List<String> effects);
    }

    /** A line for {@code quests.log}. */
    void log(String line);
}
