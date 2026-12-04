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

    /** The engines installed (quest-format.md section 12): {@code rewards}, {@code effects}, {@code places}, {@code spells}. */
    Set<String> engines();

    /** An operator's switch: {@code hints}, {@code markers}. */
    boolean setting(String name);

    /** Whether a mod's showcase quests are switched on ("Showcase quests", with its per-mod override). */
    boolean showcase(String mod);

    /** Whether a mod is loaded here, by its manifest id. */
    Tri installed(String mod);

    /** A shared condition, as its JSON, about {@code subject} (null: the server): CommandDeck's library on Hytale. */
    Tri condition(String json, String subject);

    /** Whether a game id (an item, a block, an NPC role) has a tag, by the game's own tags and registries. */
    boolean hasTag(String gameId, String tag);

    // ---- inventories -----------------------------------------------------------------------------------------

    /** How many items whose id passes {@code item} a player holds; -1 when it can't tell (offline). */
    long count(String player, Predicate<String> item);

    /** Takes up to {@code want} items whose id passes {@code item}; how many were taken, -1 when offline. */
    long take(String player, Predicate<String> item, long want);

    // ---- where things are ------------------------------------------------------------------------------------

    /** Where an entity (a player, an NPC, a spawn) is now; null when it isn't loaded or isn't one. */
    Pos entityPos(String entity);

    /** Where players spawn in the default world; null when there's no world yet. */
    Pos worldSpawn();

    /** The default world's name; null when there's none yet. */
    String defaultWorld();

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

    /** Drops one item on the ground at {@code (x, z)} in {@code at}'s world (no despawn, no merging); its entity id, or null. */
    String spawnItem(String item, Pos at, double x, double z, boolean ownerOnly);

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

    /** Giving kits. {@code done} hears null when it went, else the problem. */
    interface Gifts {
        void give(List<String> kits, String player, String why, String forMod, java.util.function.Consumer<String> done);

        /** Whether kits can be put into a placed container. */
        boolean canFill();

        void fill(List<String> kits, String world, int x, int y, int z, String why, String forMod, java.util.function.Consumer<String> done);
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
