package questgenerator.hytale;

import com.hypixel.hytale.builtin.tagset.TagSetPlugin;
import com.hypixel.hytale.builtin.tagset.config.NPCGroup;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.math.vector.Transform;
import com.hypixel.hytale.protocol.packets.interface_.EventTitleStyle;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.modules.entity.DespawnComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.item.ItemComponent;
import com.hypixel.hytale.server.core.modules.entity.item.PreventItemMerging;
import com.hypixel.hytale.server.core.modules.entity.item.PreventPickup;
import com.hypixel.hytale.server.core.modules.time.WorldTimeResource;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.section.EntitySection;
import com.hypixel.hytale.server.core.universe.world.chunk.heightmap.HeightmapColumn;
import com.hypixel.hytale.server.core.universe.world.spawn.ISpawnProvider;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.EventTitleUtil;
import com.hypixel.hytale.server.npc.NPCPlugin;
import hledjolf.conditions.api.Conditions;
import hledjolf.conditions.api.Context;
import hledjolf.conditions.api.Evaluation;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import org.bson.BsonString;
import org.joml.Vector3d;
import questgenerator.run.Game;
import questgenerator.run.Mapper;
import questgenerator.run.Pos;
import questgenerator.run.Tri;

/**
 * The core's {@link Game} on Hytale: it reads the game and acts on it, and decides nothing about quests (the core's
 * {@code Director} does). Every call comes on the default world's thread: the plugin ticks there, and hands game
 * events and commands there first. NPCs and spawns are their entity UUIDs (hytale.md, "Entities by UUID").
 */
final class HytaleHost implements Game {
    /** The metadata key on a quest spawn's item stack: its entity UUID, for matching a pickup (hytale.md). */
    static final String SPAWN_KEY = "QG_Spawn";
    /** The metadata key on an owner-only quest spawn's item stack: the player id of the one who may pick it up. */
    static final String OWNER_KEY = "QG_Owner";

    private final QuestGeneratorPlugin plugin;
    private final Rewards rewards;
    /** Spawns to remove, by UUID, that weren't loaded when asked: tried again each tick and as chunks load. */
    final Set<String> pendingRemoval = ConcurrentHashMap.newKeySet();
    private final long created = System.currentTimeMillis();

    HytaleHost(QuestGeneratorPlugin plugin, Rewards rewards) {
        this.plugin = plugin;
        this.rewards = rewards;
    }

    // ---- time and players ---------------------------------------------------------------------------------

    @Override
    public long now() {
        return System.currentTimeMillis() / 1000;
    }

    @Override
    public long gameNow() {
        World w = world();
        try {
            WorldTimeResource t = w == null ? null : w.getEntityStore().getStore().getResource(WorldTimeResource.getResourceType());
            return t == null ? now() : t.getGameTime().getEpochSecond();
        } catch (RuntimeException e) {
            return now();
        }
    }

    @Override
    public List<String> online() {
        List<String> out = new ArrayList<>();
        Universe u = Universe.get();
        if (u != null) {
            for (PlayerRef p : u.getPlayers()) out.add(p.getUuid().toString());
        }
        return out;
    }

    @Override
    public String name(String player) {
        return nameOf(player);
    }

    @Override
    public String onlineName(String player) {
        return onlineNameOf(player);
    }

    /** A player's name while they're online; null otherwise (so {@code {players}} leaves them out). */
    static String onlineNameOf(String player) {
        PlayerRef p = player(player);
        return p == null ? null : p.getUsername();
    }

    /** A world by name: the default one for null or its own name. */
    static World worldNamed(String name) {
        World home = world();
        if (name == null || home != null && home.getName().equals(name)) return home;
        Universe u = Universe.get();
        return u == null ? null : u.getWorld(name);
    }

    /** Whether a player is online in a world whose thread this isn't (their items are read from {@link Elsewhere}). */
    static boolean elsewhere(String player) {
        PlayerRef p = player(player);
        Ref<EntityStore> ref = p == null ? null : p.getReference();
        return ref != null && ref.isValid() && !Elsewhere.here(ref);
    }

    static World world() {
        Universe u = Universe.get();
        return u == null ? null : u.getDefaultWorld();
    }

    static PlayerRef player(String id) {
        Universe u = Universe.get();
        if (u == null || id == null) return null;
        try {
            return u.getPlayer(UUID.fromString(id));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** A player's name, or their id when they aren't online. */
    static String nameOf(String id) {
        PlayerRef p = player(id);
        return p == null ? id : p.getUsername();
    }

    // ---- what's installed ---------------------------------------------------------------------------------

    /** The engines found once: {@code rewards} with Generous Operator's API, {@code effects} with BuffEffects. */
    private volatile Set<String> engines;

    @Override
    public Set<String> engines() {
        Set<String> e = engines;
        if (e == null) engines = e = findEngines();
        // The rest: asked each time, since those mods publish their APIs as they start.
        Set<String> more = new java.util.HashSet<>(e);
        if (halsMapper() != null) {
            more.add("places");
            if (halsMapper().can("spawners")) more.add(questgenerator.check.Dormancy.LIVE_SPAWNERS);
        }
        if (spellCrafter() != null) more.add("spells");
        if (affordances() != null) {
            more.add("affordances");
            if (affordances().areas()) more.add(questgenerator.check.Dormancy.AFFORDANCE_AREAS);
            if (affordances().nativeUse()) more.add(questgenerator.check.Dormancy.AFFORDANCE_NATIVE_USE);
        }
        if (plugin.bus() != null) more.add("deck_events");
        if (loot() != null) more.add("loot");
        return Set.copyOf(more);
    }

    private Set<String> findEngines() {
        Set<String> out = new java.util.HashSet<>();
        if (rewards != null) out.add("rewards");
        for (com.hypixel.hytale.server.core.plugin.PluginBase p : com.hypixel.hytale.server.core.plugin.PluginManager.get().getPlugins()) {
            if ("Hledjolf:BuffEffects".equals(p.getIdentifier().toString())) out.add("effects");
        }
        return Set.copyOf(out);
    }

    @Override
    public boolean setting(String name) {
        Settings s = plugin.settings();
        return switch (name) {
            case "hints" -> s.hints;
            case "markers" -> s.markers;
            case "playtests" -> s.playtests;
            default -> false;
        };
    }

    @Override
    public boolean showcase(String mod) {
        return plugin.settings().showcase(mod);
    }

    @Override
    public void event(String type, String payloadJson, String player) {
        EventBus bus = plugin.bus();
        if (bus == null) return;
        Pos at = posOf(player);
        bus.emit(type, payloadJson, at == null ? null : at.world());
    }

    @Override
    public Tri installed(String mod) {
        try {
            for (com.hypixel.hytale.server.core.plugin.PluginBase p : com.hypixel.hytale.server.core.plugin.PluginManager.get().getPlugins()) {
                if (mod.equalsIgnoreCase(p.getIdentifier().toString())) return Tri.TRUE;
            }
            return Tri.FALSE;
        } catch (RuntimeException e) {
            return Tri.UNKNOWN;
        }
    }

    @Override
    public Tri condition(String json, String subject) {
        return condition(json, subject, null);
    }

    @Override
    public Tri condition(String json, String subject, Pos here) {
        Conditions lib = Conditions.lookup();
        if (lib == null) return Tri.UNKNOWN;
        Context about = new Context(subject, null, Map.of(), Map.of(), 0);
        if (here != null) about = about.at(new hledjolf.conditions.api.Position(here.world(), here.x(), here.y(), here.z()));
        Tri now = answer(lib, json, about);
        if (now != Tri.UNKNOWN) return now;
        // Another mod may only be able to answer about a block or a creature on its own world's thread: asked there then.
        Pos spot = here != null ? here : subject == null ? null : posOf(subject);
        World there = spot == null ? null : worldNamed(spot.world());
        if (there == null || there.isInThread()) return now;
        Context asked = about;
        return Afar.ask(there, "condition " + json + " " + subject + (here == null ? "" : " " + here.text()), Tri.UNKNOWN, () -> answer(lib, json, asked));
    }

    private static Tri answer(Conditions lib, String json, Context about) {
        Evaluation e = lib.evaluate(json, about);
        return switch (e.answer()) {
            case TRUE -> Tri.TRUE;
            case FALSE -> Tri.FALSE;
            default -> Tri.UNKNOWN;
        };
    }

    // ---- other mods ---------------------------------------------------------------------------------------

    @Override
    public Gifts gifts() {
        return rewards == null ? null : gifts;
    }

    /**
     * Generous Operator, with each answer handed back on the world thread (it may answer on its own). Every call of
     * {@link Gifts} is passed on: one left to its default does nothing (a lost item was never given again).
     */
    final Gifts gifts = new Gifts() {
        @Override
        public void give(List<String> kits, String player, String why, String forMod, java.util.function.Consumer<String> done) {
            rewards.give(kits, player, why, forMod, problem -> plugin.onWorld(() -> done.accept(problem)));
        }

        @Override
        public void give(List<String> kits, String player, String why, String forMod, Size size, java.util.function.Consumer<String> done) {
            rewards.give(kits, player, why, forMod, size, problem -> plugin.onWorld(() -> done.accept(problem)));
        }

        @Override
        public void reissue(String kit, String player, String why, String forMod, java.util.function.Consumer<String> done) {
            rewards.reissue(kit, player, why, forMod, problem -> plugin.onWorld(() -> done.accept(problem)));
        }

        @Override
        public void fill(List<String> kits, String world, int x, int y, int z, String why, String forMod, Size size,
                java.util.function.Consumer<String> done) {
            inWorld(world, () -> rewards.fill(kits, world, x, y, z, why, forMod, size, problem -> plugin.onWorld(() -> done.accept(problem))));
        }

        @Override
        public boolean canFill() {
            return rewards.canFill();
        }

        @Override
        public void fill(List<String> kits, String world, int x, int y, int z, String why, String forMod, java.util.function.Consumer<String> done) {
            inWorld(world, () -> rewards.fill(kits, world, x, y, z, why, forMod, problem -> plugin.onWorld(() -> done.accept(problem))));
        }

        /** A container is filled on its own world's thread: from another, the filling would wait for it. */
        private void inWorld(String world, Runnable fill) {
            World w = worldNamed(world);
            if (w == null || w.isInThread() || !Afar.send(w, fill)) fill.run();
        }
    };

    @Override
    public Effects effects() {
        return boons();
    }

    @Override
    public Mapper mapper() {
        return halsMapper();
    }

    @Override
    public void listen(Set<String> types) {
        EventBus bus = plugin.bus();
        if (bus == null) return;
        // Told after the bus has finished: an event may start a quest, which does a lot.
        bus.listen(types, (type, world, json) -> plugin.afterwards(() -> plugin.director().heard(type, world, questgenerator.json.Json.parseObject(json))));
    }

    @Override
    public String command(String line, boolean macro, String as) {
        return DeckRunner.run(line, macro, as, plugin::questLog);
    }

    private DeckLoot loot;

    @Override
    public Loot loot() {
        if (loot == null) loot = DeckLoot.find();
        return loot;
    }

    @Override
    public List<String> tagged(boolean mobs, String tag) {
        List<String> out = new ArrayList<>();
        try {
            if (mobs) {
                for (String role : NPCPlugin.get().getRoleTemplateNames(true)) {
                    if (tagged(role, tag)) out.add(role);
                }
            } else {
                for (String block : BlockType.getAssetMap().getAssetMap().keySet()) {
                    if (tagged(block, tag)) out.add(block);
                }
            }
        } catch (RuntimeException e) {
            return List.of();
        }
        return out;
    }

    @Override
    public boolean modItem(String item) {
        try {
            String pack = Item.getAssetMap().getAssetPack(item);
            return pack != null && !pack.startsWith("Hytale:");
        } catch (RuntimeException e) {
            return false;
        }
    }

    private CustomAffordancesVerbs verbs;
    private boolean verbsLooked;
    private final Set<String> verbsTold = ConcurrentHashMap.newKeySet();

    /** CustomAffordances' bindings, or null when it isn't installed. Looked up until it has had time to start. */
    @Override
    public CustomAffordancesVerbs affordances() {
        if (!verbsLooked) {
            // Its events come while it holds its own lock: they're acted on once it's done.
            verbs = CustomAffordancesVerbs.find(new CustomAffordancesVerbs.Heard() {
                @Override
                public void completed(String handle, String player) {
                    plugin.afterwards(() -> plugin.director().performed(handle, player));
                }

                @Override
                public void lost(String handle, String player, String reason, String type, int facing) {
                    plugin.afterwards(() -> plugin.director().blockLost(handle, player, reason, type, facing));
                }
            }, line -> {
                if (verbsTold.add(line)) plugin.questLog(line);
            });
            verbsLooked = verbs != null || System.currentTimeMillis() - created > 120_000;
        }
        return verbs;
    }

    private SpellCrafterCasts spellCrafter;
    private boolean spellCrafterLooked;
    private final Set<String> spellCrafterTold = ConcurrentHashMap.newKeySet();

    /**
     * SpellCrafter's casts, or null when it isn't installed or can't report them. Looked up, and our listener added,
     * once it has had time to publish its API (at its setup); every cast then comes to the engine as a cast event.
     */
    SpellCrafterCasts spellCrafter() {
        if (!spellCrafterLooked) {
            SpellCrafterCasts found;
            // Asked again while SpellCrafter may still be publishing: each reason is logged once.
            java.util.function.Consumer<String> once = line -> {
                if (spellCrafterTold.add(line)) plugin.questLog(line);
            };
            try {
                found = SpellCrafterCasts.find(once);
            } catch (LinkageError ex) {
                found = null;
            }
            if (found != null && !found.listen(plugin::signal, once)) found = null;
            spellCrafter = found;
            spellCrafterLooked = found != null || System.currentTimeMillis() - created > 120_000;
        }
        return spellCrafter;
    }

    private HalsMapperPlaces halsMapper;
    private boolean halsMapperLooked;

    /** Hal's Mapper's calls, or null when it isn't installed. Looked up until it has had time to publish them. */
    HalsMapperPlaces halsMapper() {
        if (!halsMapperLooked) {
            try {
                HalsMapperPlaces.worlds = HytaleHost::worldNamed;
                halsMapper = HalsMapperPlaces.find();
            } catch (LinkageError e) {
                halsMapper = null;
            }
            halsMapperLooked = halsMapper != null || System.currentTimeMillis() - created > 120_000;
        }
        return halsMapper;
    }

    private Boons boons;
    private boolean boonsLooked;

    /** BuffEffects' calls, or null when it isn't installed. Looked up once, after every plugin has loaded. */
    Boons boons() {
        if (!boonsLooked) {
            boonsLooked = true;
            try {
                boons = Boons.find();
            } catch (LinkageError e) {
                boons = null;
            }
        }
        return boons;
    }

    // ---- tags ---------------------------------------------------------------------------------------------

    /**
     * A tag on an item or block, from Hytale's own asset tags: {@code hytale:<Key>=<Value>}, or {@code <Value>}
     * with any namespace; {@code hytale:group=<Group>} is an NPC group.
     */
    @Override
    public boolean hasTag(String gameId, String tag) {
        return tagged(gameId, tag);
    }

    /** This game's name in bindings and data files. */
    static final String GAME = "hytale";

    /** Which roles are wild creatures, from every mod's creature files; read at boot and on reload. */
    static volatile questgenerator.load.Creatures creatures = questgenerator.load.Creatures.none(GAME);

    /** The tag for any wild creature: {@code hytale:creature}. */
    static final String CREATURE = GAME + ":" + questgenerator.load.Creatures.TAG;

    static boolean tagged(String gameId, String tag) {
        if (tag.equals(CREATURE)) return creatures.covers(gameId, HytaleHost::inNpcGroup);
        if (tag.startsWith("hytale:group=")) return inNpcGroup(gameId, tag.substring("hytale:group=".length()));
        // CommandDeck's item and block tag registries first, asked when matching: another mod's tags
        // (calendarseasons:harvest_crops) are registered at its BootEvent, after our quests load.
        if (Boolean.TRUE.equals(registryTag("item_tag", gameId, tag)) || Boolean.TRUE.equals(registryTag("block_tag", gameId, tag))) return true;
        Map<String, String[]> raw = null;
        try {
            Item it = Item.getAssetMap() == null ? null : Item.getAssetMap().getAsset(gameId);
            if (it != null && it.getData() != null) raw = it.getData().getRawTags();
            if (raw == null) {
                BlockType bt = BlockType.getAssetMap() == null ? null : BlockType.getAssetMap().getAsset(gameId);
                if (bt != null && bt.getData() != null) raw = bt.getData().getRawTags();
            }
        } catch (RuntimeException e) {
            return false;
        }
        if (raw == null) return false;
        String want = tag.indexOf(':') >= 0 ? tag.substring(tag.indexOf(':') + 1) : tag;
        for (Map.Entry<String, String[]> e : raw.entrySet()) {
            for (String v : e.getValue()) {
                if (want.equalsIgnoreCase(v) || want.equalsIgnoreCase(e.getKey() + "=" + v)) return true;
            }
        }
        return false;
    }

    private static volatile java.lang.reflect.Method registriesOf, registryMatches;
    private static volatile boolean registryWarned;

    /**
     * Whether CommandDeck's registry lists a game id under a tag: TRUE, FALSE, or null when it can't tell (no entry,
     * no CommandDeck). Its library's {@code registries()} isn't on the published {@code Conditions} interface yet, so
     * it's reached by reflection; entries are keyed {@code hytale:<id>}.
     */
    static Boolean registryTag(String registry, String gameId, String tag) {
        if (gameId == null || tag == null) return null;
        try {
            Conditions lib = Conditions.lookup();
            if (lib == null) return null;
            if (registriesOf == null) registriesOf = lib.getClass().getMethod("registries");
            Object regs = registriesOf.invoke(lib);
            if (regs == null) return null;
            if (registryMatches == null) registryMatches = regs.getClass().getMethod("matches", String.class, String.class, String.class);
            String id = gameId.indexOf(':') >= 0 ? gameId : "hytale:" + gameId;
            Object b = registryMatches.invoke(regs, registry, id, tag);
            return b instanceof Boolean x ? x : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            if (!registryWarned) {
                registryWarned = true;
                System.getLogger("QuestGenerator").log(System.Logger.Level.WARNING, "CommandDeck's tag registries can't be asked: " + e);
            }
            return null;
        }
    }

    /** Whether an NPC role is in one of Hytale's NPC groups ({@code Undead}, {@code Vermin}...). */
    static boolean inNpcGroup(String role, String group) {
        try {
            NPCPlugin np = NPCPlugin.get();
            int r = np == null ? -1 : np.getIndex(role);
            int g = NPCGroup.getAssetMap() == null ? -1 : NPCGroup.getAssetMap().getIndexOrDefault(group, -1);
            if (r < 0 || g < 0) return false;
            return TagSetPlugin.get(NPCGroup.class).tagInSet(g, r);
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ---- inventories --------------------------------------------------------------------------------------

    @Override
    public long count(String player, Predicate<String> item) {
        ItemContainer inv = inventory(player);
        if (inv == null) return elsewhere(player) ? Elsewhere.count(player, item) : -1;
        long n = 0;
        for (short s = 0; s < inv.getCapacity(); s++) {
            ItemStack st = inv.getItemStack(s);
            if (st != null && !st.isEmpty() && item.test(st.getItemId())) n += st.getQuantity();
        }
        return n;
    }

    @Override
    public long take(String player, Predicate<String> item, long want) {
        ItemContainer inv = inventory(player);
        if (inv == null) return elsewhere(player) ? Elsewhere.take(player(player), item, want) : -1;
        long left = want;
        for (short s = 0; s < inv.getCapacity() && left > 0; s++) {
            ItemStack st = inv.getItemStack(s);
            if (st == null || st.isEmpty() || !item.test(st.getItemId())) continue;
            int n = (int) Math.min(left, st.getQuantity());
            inv.removeItemStack(new ItemStack(st.getItemId(), n));
            left -= n;
        }
        return want - left;
    }

    /**
     * Takes the spawn tag off a player's picked-up quest items, so they stack with the same items (a tagged stack
     * differs from every other by its UUID). The pickup has already counted by then; nothing reads the tag after.
     */
    static void untag(String player) {
        ItemContainer inv = inventory(player);
        if (inv == null) {
            if (elsewhere(player)) Elsewhere.on(player(player), () -> untag(player));
            return;
        }
        for (short s = 0; s < inv.getCapacity(); s++) {
            ItemStack st = inv.getItemStack(s);
            if (st == null || st.isEmpty() || st.getFromMetadataOrNull(SPAWN_KEY, Codec.STRING) == null) continue;
            // spawnItem made it as a plain stack plus the tag, so the plain stack is all it was.
            ItemStack plain = new ItemStack(st.getItemId(), st.getQuantity(), st.getDurability(), st.getMaxDurability(), null);
            try {
                inv.removeItemStackFromSlot(s);
                ItemStack left = inv.addItemStack(plain).getRemainder();
                if (left != null && !left.isEmpty()) inv.setItemStackForSlot(s, left);
            } catch (RuntimeException e) {
                // leave it tagged: it still counts, it just won't stack
            }
        }
    }

    /** A player's whole inventory, on their own world's thread only; null on any other (see {@link Elsewhere}). */
    static ItemContainer inventory(String player) {
        PlayerRef p = player(player);
        Ref<EntityStore> ref = p == null ? null : p.getReference();
        if (ref == null || !ref.isValid() || !Elsewhere.here(ref)) return null;
        try {
            return InventoryComponent.getCombined(ref.getStore(), ref, InventoryComponent.EVERYTHING);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---- where things are ---------------------------------------------------------------------------------

    @Override
    public Pos entityPos(String entity) {
        return posOf(entity);
    }

    static Pos posOf(String uuid) {
        World w = world();
        if (w == null || uuid == null) return null;
        try {
            Ref<EntityStore> ref = w.getEntityRef(UUID.fromString(uuid));
            PlayerRef p = null;
            if (ref == null || !ref.isValid()) {
                p = player(uuid);
                ref = p == null ? null : p.getReference();
            }
            if (ref == null || !ref.isValid()) {
                if (p != null) return null;
                Elsewhere.watch(uuid); // it may be in another world, which looks for it from now on
                return Elsewhere.npc(uuid);
            }
            // A player in another world: from what Hytale keeps on the player, as their store is that world's.
            if (!Elsewhere.here(ref)) return p != null ? Elsewhere.where(p) : Elsewhere.npc(uuid);
            TransformComponent t = ref.getStore().getComponent(ref, TransformComponent.getComponentType());
            if (t == null) return null;
            Vector3d v = t.getPosition();
            return new Pos(ref.getStore().getExternalData().getWorld().getName(), v.x, v.y, v.z);
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public Pos worldSpawn() {
        return spawnPoint();
    }

    @Override
    public String defaultWorld() {
        World w = world();
        return w == null ? null : w.getName();
    }

    /** The other worlds' spawn points, by name and id, each read once when a quest first asks. */
    private static final Map<String, Pos> spawns = new ConcurrentHashMap<>();
    private static final Set<String> spawnsAsked = ConcurrentHashMap.newKeySet();

    @Override
    public Pos worldSpawn(String world) {
        World w = worldNamed(world);
        if (w == null) return null;
        if (w == world()) return spawnPoint();
        String key = w.getName() + " " + w.getWorldConfig().getUuid();
        Pos p = spawns.get(key);
        if (p == null && spawnsAsked.add(key)) {
            java.util.concurrent.CompletableFuture.runAsync(() -> {
                Pos read = readSpawn(w, this::log);
                spawns.put(key, read != null ? read : new Pos(w.getName(), 0, groundY(w, 0, 0, 100), 0));
            });
        }
        return p;
    }

    @Override
    public boolean hasWorld(String world) {
        return worldNamed(world) != null;
    }

    @Override
    public boolean worldGone(String world) {
        Universe u = Universe.get();
        if (u == null || worldNamed(world) != null) return false;
        try {
            return !u.isWorldLoadable(world);
        } catch (RuntimeException e) {
            return false; // a name the game can't look up: it isn't known to be gone
        }
    }

    /** The default world's spawn point, read once at boot ({@link #readWorldSpawn}). */
    private static volatile Pos spawn;

    static Pos spawnPoint() {
        if (spawn != null) return spawn;
        World w = world();
        return w == null ? null : new Pos(w.getName(), 0, groundY(w, 0, 0, 100), 0);
    }

    /** Asks the world's spawn provider where players spawn. Not on the world thread: it may wait for it. */
    static void readWorldSpawn(java.util.function.Consumer<String> log) {
        World w = world();
        Pos p = w == null ? null : readSpawn(w, log);
        if (p != null) {
            spawn = p;
            log.accept("World spawn at " + p.text());
        }
    }

    private static Pos readSpawn(World w, java.util.function.Consumer<String> log) {
        try {
            ISpawnProvider sp = w.getWorldConfig().getSpawnProvider();
            Transform t = sp == null ? null : sp.getSpawnPointAsync(w, new UUID(0, 0)).get(30, java.util.concurrent.TimeUnit.SECONDS);
            if (t != null) {
                Vector3d v = t.getPosition();
                return new Pos(w.getName(), v.x, v.y, v.z);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | RuntimeException e) {
            log.accept("Can't read the spawn point of the world " + w.getName() + " (" + e + "): quests anchored to it use 0, ground, 0");
        }
        return null;
    }

    @Override
    public double groundY(String world, double x, double z, double fallback) {
        World w = worldNamed(world);
        return w == null ? fallback : groundY(w, x, z, fallback);
    }

    /** The ground's height at a column, if its chunk is loaded; otherwise {@code fallback}. */
    static double groundY(World w, double x, double z, double fallback) {
        try {
            long idx = ChunkUtil.indexChunkFromBlock((int) Math.floor(x), (int) Math.floor(z));
            HeightmapColumn col = w.isInThread() ? w.getChunkStore().getChunkComponent(idx, HeightmapColumn.getComponentType())
                    : Afar.heights(w, (int) Math.floor(x), (int) Math.floor(z));
            if (col == null) return fallback;
            int h = col.getCollisionHeight((int) Math.floor(x) & 31, (int) Math.floor(z) & 31);
            return h > 0 ? h + 1 : fallback;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    @Override
    public Pos standing(Pos from, double tx, double tz, double within) {
        World w = worldNamed(from.world());
        if (w == null) return null;
        Vector3d p = stand(w, from, tx, tz, within);
        return new Pos(from.world(), p.x(), p.y(), p.z());
    }

    @Override
    public int[] floorNear(String world, int x, int y, int z) {
        World w = worldNamed(world);
        if (w == null) return null;
        try {
            return Standing.nearestStand((bx, by, bz) -> Blocks.solid(w, bx, by, bz), x, y, z);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---- spawning -----------------------------------------------------------------------------------------

    @Override
    public boolean roleLoaded(String role) {
        NPCPlugin np = NPCPlugin.get();
        return world() != null && np != null && np.hasRoleName(role);
    }

    @Override
    public String spawnNpc(String role, Pos at, double tx, double tz, double within) {
        World w = worldNamed(at.world());
        if (w == null) return null;
        if (w.isInThread()) return spawnAt(role, w, stand(w, at, tx, tz, within), null);
        // Another world's: made on its own thread, under an id given now.
        UUID id = UUID.randomUUID();
        Elsewhere.expect(id.toString(), role, new Pos(w.getName(), tx, at.y(), tz));
        Afar.whenLoaded(w, tx, at.y(), tz, () -> sent(id, role, w, spawnAt(role, w, stand(w, at, tx, tz, within), id)));
        return id.toString();
    }

    /** On another world's thread: a spawn sent there was made, or wasn't (the quest is told it's gone). */
    private void sent(UUID id, String what, World w, String made) {
        Elsewhere.came(id.toString(), made != null);
        if (made != null) return;
        log("couldn't spawn " + what + " in the world " + w.getName());
        plugin.later(() -> {
            if (plugin.engine() != null) plugin.engine().spawnGone(id.toString());
        });
    }

    @Override
    public boolean onFoot(Pos at, double tx, double tz, double within) {
        World w = worldNamed(at.world());
        return w != null && onFoot(w, at, tx, tz, within) != null;
    }

    @Override
    public String inHand(String player) {
        PlayerRef p = player(player);
        Ref<EntityStore> ref = p == null ? null : p.getReference();
        if (ref == null || !ref.isValid()) return null;
        if (!Elsewhere.here(ref)) return Elsewhere.hand(player);
        ItemStack hand = com.hypixel.hytale.server.core.inventory.InventoryComponent.getItemInHand(ref.getStore(), ref);
        return hand == null || hand.isEmpty() ? null : hand.getItemId();
    }

    @Override
    public String itemName(String player, String item) {
        com.hypixel.hytale.server.core.asset.type.item.config.Item i = com.hypixel.hytale.server.core.asset.type.item.config.Item.getAssetMap().getAsset(item);
        String key = i == null ? null : i.getTranslationKey();
        String name = key == null ? null : translateFor(player, key);
        return name == null || name.equals(key) ? item.replace('_', ' ') : name;
    }

    @Override
    public String spawnItem(String item, Pos at, double x, double z, String owner) {
        World w = worldNamed(at.world());
        if (w == null) return null;
        if (w.isInThread()) return dropItem(w, item, at, x, z, owner, null);
        UUID id = UUID.randomUUID();
        Elsewhere.expect(id.toString(), null, new Pos(w.getName(), x, at.y(), z));
        Afar.whenLoaded(w, x, at.y(), z, () -> sent(id, item, w, dropItem(w, item, at, x, z, owner, id)));
        return id.toString();
    }

    /** Drops a quest item on its world's thread, under this id if one is given; its id, or null. */
    private static String dropItem(World w, String item, Pos at, double x, double z, String owner, UUID as) {
        Store<EntityStore> s = w.getEntityStore().getStore();
        Vector3d p = new Vector3d(x, groundY(w, x, z, at.y()) + 0.25, z);
        Holder<EntityStore> h = ItemComponent.generateItemDrop(s, new ItemStack(item, 1), p, Rotation3f.IDENTITY, 0f, 0f, 0f);
        if (h == null) return null;
        if (as != null) h.putComponent(UUIDComponent.getComponentType(), new UUIDComponent(as));
        UUID id = h.getComponent(UUIDComponent.getComponentType()).getUuid();
        ItemComponent ic = h.getComponent(ItemComponent.getComponentType());
        ItemStack st = ic.getItemStack().withMetadata(SPAWN_KEY, new BsonString(id.toString()));
        if (owner != null) st = st.withMetadata(OWNER_KEY, new BsonString(owner));
        ic.setItemStack(st);
        h.removeComponent(DespawnComponent.getComponentType());
        h.ensureComponent(PreventItemMerging.getComponentType());
        // The game's own pickup would give it to whoever walks over it; ownerPickups gives it to its owner alone.
        if (owner != null) h.addComponent(PreventPickup.getComponentType(), PreventPickup.INSTANCE);
        return s.addEntity(h, AddReason.SPAWN) == null ? null : id.toString();
    }

    /** How near (blocks, from the player's feet) an owner must come to pick up an owner-only item. */
    static final double OWNER_REACH = 1.6;

    /**
     * Gives each owner-only quest item to its owner once they stand by it, as the game's own pickup would: the stack
     * keeps its spawn tag, so the inventory change counts it. Run on the world thread, a few times a second.
     */
    void ownerPickups(World w) {
        if (w == null || !w.isInThread()) return;
        Store<EntityStore> s = w.getEntityStore().getStore();
        if (s.isShutdown()) return; // the server is stopping
        List<Ref<EntityStore>> owned = new ArrayList<>();
        try {
            s.forEachChunk(com.hypixel.hytale.component.query.Query.and(ItemComponent.getComponentType(), PreventPickup.getComponentType()), (chunk, buffer) -> {
                for (int i = 0; i < chunk.size(); i++) {
                    ItemComponent ic = chunk.getComponent(i, ItemComponent.getComponentType());
                    ItemStack st = ic == null ? null : ic.getItemStack();
                    if (st != null && !st.isEmpty() && st.getFromMetadataOrNull(OWNER_KEY, Codec.STRING) != null) owned.add(chunk.getReferenceTo(i));
                }
            });
            for (Ref<EntityStore> ref : owned) {
                if (ref == null || !ref.isValid()) continue;
                ItemComponent ic = s.getComponent(ref, ItemComponent.getComponentType());
                TransformComponent t = s.getComponent(ref, TransformComponent.getComponentType());
                ItemStack st = ic == null ? null : ic.getItemStack();
                PlayerRef owner = st == null ? null : player(st.getFromMetadataOrNull(OWNER_KEY, Codec.STRING));
                Ref<EntityStore> me = owner == null ? null : owner.getReference();
                if (t == null || me == null || !me.isValid() || me.getStore() != s) continue;
                TransformComponent mine = s.getComponent(me, TransformComponent.getComponentType());
                if (mine == null) continue;
                Vector3d a = t.getPosition(), b = mine.getPosition();
                double dx = a.x - b.x, dy = a.y - b.y, dz = a.z - b.z;
                if (dx * dx + dz * dz > OWNER_REACH * OWNER_REACH || dy < -1 || dy > 2.2) continue;
                var given = com.hypixel.hytale.server.core.entity.entities.Player.giveItem(st, me, s);
                if (given == null || !given.succeeded()) continue;
                ItemStack left = given.getRemainder();
                if (left != null && !left.isEmpty()) {
                    ic.setItemStack(left);
                    continue;
                }
                ic.setRemovedByPlayerPickup(true);
                com.hypixel.hytale.server.core.entity.entities.Player.notifyPickupItem(me, st, new Vector3d(a.x, a.y, a.z), s);
                s.removeEntity(ref, com.hypixel.hytale.component.RemoveReason.REMOVE);
            }
        } catch (RuntimeException | LinkageError e) {
            log("couldn't hand owner-only items over: " + e);
        }
    }

    @Override
    public List<String[]> npcsNear(Pos at, long within) {
        World w = worldNamed(at.world());
        NPCPlugin np = NPCPlugin.get();
        if (w == null || np == null) return null;
        if (!w.isInThread()) return Afar.ask(w, "npcs " + within + " " + at.text(), null, () -> npcsNear(at, within));
        Store<EntityStore> store = w.getEntityStore().getStore();
        var index = store.getResource(np.getNpcSpatialResource());
        List<Ref<EntityStore>> found = new ArrayList<>();
        index.getSpatialStructure().ordered(new Vector3d(at.x(), at.y(), at.z()), within, found);
        List<String[]> out = new ArrayList<>();
        for (Ref<EntityStore> ref : found) {
            if (ref == null || !ref.isValid()) continue;
            com.hypixel.hytale.server.npc.components.NPCComponent npc = store.getComponent(ref, com.hypixel.hytale.server.npc.components.NPCComponent.getComponentType());
            UUIDComponent u = store.getComponent(ref, UUIDComponent.getComponentType());
            if (npc == null || u == null) continue;
            out.add(new String[] {u.getUuid().toString(), npc.getRoleName()});
        }
        return out;
    }

    @Override
    public void spawned(String entity, String role) {
        plugin.knownNpc(entity, role);
    }

    /** NPCs to give a role back to once they're loaded: entity id to role. */
    final Map<String, String> pendingRoles = new ConcurrentHashMap<>();

    private static com.hypixel.hytale.server.npc.components.NPCComponent npc(Ref<EntityStore> ref) {
        return ref == null || !ref.isValid() ? null
                : ref.getStore().getComponent(ref, com.hypixel.hytale.server.npc.components.NPCComponent.getComponentType());
    }

    /** An entity of the world whose thread this is (the default world's on any other). */
    private static Ref<EntityStore> loaded(String uuid) {
        World c = Elsewhere.current();
        World w = c != null ? c : world();
        try {
            return w == null || uuid == null ? null : w.getEntityRef(UUID.fromString(uuid));
        } catch (RuntimeException e) {
            return null; // not an entity id
        }
    }

    @Override
    public String role(String entity) {
        com.hypixel.hytale.server.npc.components.NPCComponent e = npc(loaded(entity));
        return e == null ? Elsewhere.role(entity) : e.getRoleName();
    }

    /** The game's own role change, as taming uses it: the same entity, where it stands, with the new role's looks. */
    @Override
    public String swapRole(String entity, String role) {
        Pos there = loaded(entity) == null && Elsewhere.role(entity) != null ? Elsewhere.npc(entity) : null;
        World far = there == null ? null : worldNamed(there.world());
        if (far != null && !far.isInThread()) {
            NPCPlugin known = NPCPlugin.get();
            return known != null && known.hasRoleName(role) && Afar.send(far, () -> swapRole(entity, role)) ? entity : null;
        }
        Ref<EntityStore> ref = loaded(entity);
        com.hypixel.hytale.server.npc.components.NPCComponent e = npc(ref);
        NPCPlugin np = NPCPlugin.get();
        if (e == null || e.getRole() == null || np == null || !np.hasRoleName(role)) return null;
        com.hypixel.hytale.server.npc.systems.RoleChangeSystem.requestRoleChange(ref, e.getRole(), np.getIndex(role), true, ref.getStore());
        return entity;
    }

    @Override
    public void restoreRole(String entity, String role) {
        if (swapRole(entity, role) == null) pendingRoles.put(entity, role);
    }

    /**
     * A lost item near a place: the nearest dropped stack of it on the ground, else the nearest container holding it.
     * Only what's loaded can be seen; a dropped item is gone once the game despawns it.
     */
    @Override
    public ItemSpot findItem(String item, Pos near, double within) {
        World w = worldNamed(near.world());
        if (w == null || item == null) return null;
        if (!w.isInThread()) return Afar.ask(w, "item " + item + " " + within + " " + near.text(), null, () -> findItem(item, near, within));
        double[] best = {within * within};
        ItemSpot[] out = {null};
        try {
            w.getEntityStore().getStore().forEachChunk(ItemComponent.getComponentType(), (chunk, buffer) -> {
                for (int i = 0; i < chunk.size(); i++) {
                    ItemComponent ic = chunk.getComponent(i, ItemComponent.getComponentType());
                    TransformComponent t = chunk.getComponent(i, TransformComponent.getComponentType());
                    ItemStack st = ic == null ? null : ic.getItemStack();
                    if (st == null || st.isEmpty() || t == null || !item.equals(st.getItemId())) continue;
                    Vector3d p = t.getPosition();
                    double dx = p.x - near.x(), dy = p.y - near.y(), dz = p.z - near.z(), d2 = dx * dx + dy * dy + dz * dz;
                    if (d2 > best[0]) continue;
                    best[0] = d2;
                    out[0] = new ItemSpot(new Pos(near.world(), Math.floor(p.x), Math.floor(p.y), Math.floor(p.z)), null);
                }
            });
            if (out[0] != null) return out[0];
            var cs = w.getChunkStore().getStore();
            var boxType = com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock.getComponentType();
            cs.forEachChunk(boxType, (chunk, buffer) -> {
                for (int i = 0; i < chunk.size(); i++) {
                    var info = chunk.getComponent(i, com.hypixel.hytale.server.core.modules.block.BlockModule.BlockStateInfo.getComponentType());
                    var box = chunk.getComponent(i, boxType);
                    org.joml.Vector3i at = new org.joml.Vector3i();
                    if (info == null || box == null || !info.fillWorldPos(cs, at)) continue;
                    double dx = at.x + 0.5 - near.x(), dy = at.y - near.y(), dz = at.z + 0.5 - near.z(), d2 = dx * dx + dy * dy + dz * dz;
                    if (d2 > best[0] || !holds(box.getItemContainer(), item)) continue;
                    best[0] = d2;
                    String block = Blocks.get(w, at.x, at.y, at.z);
                    out[0] = new ItemSpot(new Pos(near.world(), at.x, at.y, at.z), block == null ? "container" : block);
                }
            });
        } catch (RuntimeException | LinkageError e) {
            log("couldn't look for a lost " + item + ": " + e);
        }
        return out[0];
    }

    private static boolean holds(com.hypixel.hytale.server.core.inventory.container.ItemContainer c, String item) {
        if (c == null) return false;
        for (short i = 0; i < c.getCapacity(); i++) {
            ItemStack st = c.getItemStack(i);
            if (st != null && !st.isEmpty() && item.equals(st.getItemId())) return true;
        }
        return false;
    }

    /** How near a spawn marker must be to the spot a quest names: a found spawner is the floor beside its marker. */
    private static final double MARKER_WITHIN = 4;

    /**
     * The creatures of the spawn marker at a position. Hal's Mapper's {@code spawner} finder answers with spawn markers,
     * which are entities; one whose chunk isn't loaded can't be asked.
     */
    @Override
    public int creaturesOf(Pos at) {
        World w = worldNamed(at.world());
        if (w == null) return -1;
        if (!w.isInThread()) return Afar.ask(w, "creatures " + at.text(), -1, () -> creaturesOf(at));
        int[] out = {-1};
        double[] best = {MARKER_WITHIN};
        w.getEntityStore().getStore().forEachChunk(com.hypixel.hytale.server.spawning.spawnmarkers.SpawnMarkerEntity.getComponentType(), (chunk, buffer) -> {
            for (int i = 0; i < chunk.size(); i++) {
                var m = chunk.getComponent(i, com.hypixel.hytale.server.spawning.spawnmarkers.SpawnMarkerEntity.getComponentType());
                TransformComponent t = chunk.getComponent(i, TransformComponent.getComponentType());
                if (m == null || t == null) continue;
                Vector3d p = t.getPosition();
                double d = at.distance(new double[] {p.x, p.y, p.z});
                if (d > best[0]) continue;
                best[0] = d;
                out[0] = m.getSpawnCount();
            }
        });
        return out[0];
    }

    @Override
    public String gameFlag(String flag, long level, boolean raise) {
        try {
            var flags = com.hypixel.hytale.builtin.gameflags.GameFlagsResource.get();
            if (flags == null) return null;
            int by = (int) Math.min(Integer.MAX_VALUE, level);
            int was = flags.getLevel(flag);
            if (raise) flags.raise(flag, by);
            else flags.set(flag, by);
            return "was " + was + ", now " + flags.getLevel(flag);
        } catch (RuntimeException | LinkageError e) {
            return "couldn't be set: " + e;
        }
    }

    /** Removes an entity by UUID now, or as soon as its chunk is loaded. */
    @Override
    public void remove(String uuid) {
        if (!removeNow(uuid)) pendingRemoval.add(uuid);
        Elsewhere.unwatch(uuid);
    }

    static boolean removeNow(String uuid) {
        World c = Elsewhere.current();
        World w = c != null ? c : world();
        if (w == null) return false;
        try {
            Ref<EntityStore> ref = w.getEntityRef(UUID.fromString(uuid));
            if (ref == null || !ref.isValid()) return false;
            ref.getStore().removeEntity(ref, RemoveReason.REMOVE);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Each tick: spawns and nameplates waiting for their chunk to load. */
    void sweep() {
        sweepHere();
    }

    /** The same for the world whose thread this is. */
    void sweepHere() {
        pendingRemoval.removeIf(HytaleHost::removeNow);
        pendingRoles.entrySet().removeIf(e -> pendingRemoval.contains(e.getKey()) || swapRole(e.getKey(), e.getValue()) != null);
        pendingNameplates.entrySet().removeIf(e -> nameplateNow(e.getKey(), e.getValue()));
    }

    /** How far from its spot a placed giver may stand, to find ground reachable on foot (quest-format.md 9, place). */
    static final double GIVER_WITHIN = questgenerator.run.Director.GIVER_WITHIN;

    /** Spawns an NPC of a role at a spot (with {@code ground}, standing on reachable ground near it); its id, or null. */
    static String spawnRole(String role, Pos at, boolean ground) {
        // In the world the spot names, from that world's own thread (a giver placed in another world).
        World w = worldNamed(at.world());
        if (w == null || !w.isInThread()) return null;
        return spawnAt(role, w, ground ? stand(w, at, at.x(), at.z(), GIVER_WITHIN) : new Vector3d(at.x(), at.y(), at.z()), null);
    }

    /**
     * Where something spawned near {@code at} stands: the spot nearest {@code (tx, tz)} with solid ground and two
     * clear blocks over it, at about {@code at}'s height and reachable on foot from it ({@link Standing}); if there's
     * none within {@code within}, the surface at {@code (tx, tz)}.
     */
    static Vector3d stand(World w, Pos at, double tx, double tz, double within) {
        int[] c = onFoot(w, at, tx, tz, within);
        if (c != null) return new Vector3d(c[0] + 0.5, c[1], c[2] + 0.5);
        return new Vector3d(tx, groundY(w, tx, tz, at.y()), tz);
    }

    /** The nearest ground reachable on foot from {@code at}, or null. */
    private static int[] onFoot(World w, Pos at, double tx, double tz, double within) {
        try {
            return Standing.find((x, y, z) -> Blocks.solid(w, x, y, z), at.x(), at.y(), at.z(), tx, tz, within);
        } catch (RuntimeException e) {
            return null; // the surface, then
        }
    }

    static boolean hasRole(String role) {
        NPCPlugin np = NPCPlugin.get();
        return np != null && np.hasRoleName(role);
    }

    /** Spawns an NPC on its world's thread, under this id if one is given; its id, or null. */
    private static String spawnAt(String role, World w, Vector3d p, UUID as) {
        NPCPlugin np = NPCPlugin.get();
        if (w == null || np == null || !np.hasRoleName(role)) return null;
        Store<EntityStore> s = w.getEntityStore().getStore();
        UUID id = as != null ? as : UUID.randomUUID();
        var pair = np.spawnEntity(s, np.getIndex(role), p, Rotation3f.IDENTITY, null,
                (npc, holder, store) -> holder.putComponent(UUIDComponent.getComponentType(), new UUIDComponent(id)), null);
        Ref<EntityStore> ref = pair == null ? null : pair.first();
        return ref != null && ref.isValid() || stored(w, p, id) ? id.toString() : null;
    }

    /**
     * Whether a spawn went straight into its chunk's store. Where nobody is near, a chunk is loaded but not running, and the game
     * puts a new NPC away with it, answering as if there were none; it stands there when somebody comes.
     */
    private static boolean stored(World w, Vector3d p, UUID id) {
        var chunks = w.getChunkStore();
        int x = (int) Math.floor(p.x), y = (int) Math.floor(p.y), z = (int) Math.floor(p.z);
        for (int at = Math.max(0, y - 32); at <= Math.min(319, y + 32); at += 32) { // it may have been put a little higher or lower
            var ref = chunks.getChunkSectionReferenceAtBlock(x, at, z);
            var away = ref == null || !ref.isValid() ? null : chunks.getStore().getComponent(ref, EntitySection.getComponentType());
            if (away == null) continue;
            for (var h : away.getEntityHolders()) {
                UUIDComponent u = h.getComponent(UUIDComponent.getComponentType());
                if (u != null && id.equals(u.getUuid())) return true;
            }
        }
        return false;
    }

    // ---- nameplates ---------------------------------------------------------------------------------------

    /** Nameplates waiting for their NPC's chunk to load: entity id to name key ("" for the role's own). */
    private static final Map<String, String> pendingNameplates = new ConcurrentHashMap<>();

    @Override
    public void nameplate(String entity, String nameKey) {
        nameplateLater(entity, nameKey);
    }

    /** Sets the NPC's nameplate now if it's loaded, else when it is (each tick's sweep). World thread. */
    static void nameplateLater(String uuid, String nameKey) {
        if (uuid == null) return;
        if (!nameplateNow(uuid, nameKey)) pendingNameplates.put(uuid, nameKey == null ? "" : nameKey);
    }

    /** True when the NPC was found (named, or left alone because no name applies); false when it isn't loaded. */
    static boolean nameplateNow(String uuid, String nameKey) {
        World c = Elsewhere.current();
        World w = c != null ? c : world();
        if (w == null) return false;
        try {
            Ref<EntityStore> ref = w.getEntityRef(UUID.fromString(uuid));
            if (ref == null || !ref.isValid()) return false;
            nameplate(ref.getStore(), ref, nameKey == null || nameKey.isEmpty() ? null : nameKey);
            return true;
        } catch (RuntimeException e) {
            return true; // not an id we can use: don't keep trying
        }
    }

    /** Each role's {@code NameTranslationKey}, as seen on its NPCs. */
    private static final Map<String, String> ROLE_NAME_KEYS = new ConcurrentHashMap<>();

    /**
     * A role's {@code NameTranslationKey}, or null: read from the NPC {@code npc} (an entity id) if it's loaded, else
     * as last seen on an NPC of that role.
     */
    static String roleNameKey(String roleName, String npc) {
        if (roleName == null) return null;
        World w = npc == null ? null : world();
        if (w != null) {
            try {
                Ref<EntityStore> ref = w.getEntityRef(UUID.fromString(npc));
                if (ref != null && ref.isValid()) {
                    com.hypixel.hytale.server.npc.components.NPCComponent e = ref.getStore().getComponent(ref,
                            com.hypixel.hytale.server.npc.components.NPCComponent.getComponentType());
                    com.hypixel.hytale.server.npc.role.Role role = e == null ? null : e.getRole();
                    String key = role == null ? null : role.getNameTranslationKey();
                    if (key != null && !key.isBlank()) {
                        ROLE_NAME_KEYS.put(roleName, key);
                        return key;
                    }
                }
            } catch (RuntimeException e) {
                // not an entity id, or not on the world thread: use what was seen before
            }
        }
        return ROLE_NAME_KEYS.get(roleName);
    }

    /**
     * Hytale shows a name over an NPC only through its {@code Nameplate} component. The text is {@code nameKey}, or
     * else the role's {@code NameTranslationKey}, in the server's language; with neither, the NPC is left alone.
     */
    static void nameplate(Store<EntityStore> s, Ref<EntityStore> ref, String nameKey) {
        String key = nameKey;
        if (key == null) {
            com.hypixel.hytale.server.npc.components.NPCComponent npc = s.getComponent(ref, com.hypixel.hytale.server.npc.components.NPCComponent.getComponentType());
            com.hypixel.hytale.server.npc.role.Role role = npc == null ? null : npc.getRole();
            key = role == null ? null : role.getNameTranslationKey();
            if (role != null && key != null && !key.isBlank()) ROLE_NAME_KEYS.put(role.getRoleName(), key);
        }
        if (key == null || key.isBlank()) return;
        String text = DefaultPack.text(key);
        if (text == null) text = QuestFiles.translate(null, key);
        if (text == null || text.isBlank()) return;
        s.ensureAndGetComponent(ref, com.hypixel.hytale.server.core.entity.nameplate.Nameplate.getComponentType()).setText(text);
    }

    // ---- blocks -------------------------------------------------------------------------------------------

    @Override
    public String block(String world, int x, int y, int z) {
        World w = worldNamed(world);
        return w == null ? null : Blocks.get(w, x, y, z);
    }

    @Override
    public boolean setBlock(String world, int x, int y, int z, String block) {
        World w = worldNamed(world);
        return w != null && Blocks.set(w, x, y, z, block);
    }

    @Override
    public boolean setBlock(String world, int x, int y, int z, String block, int facing) {
        World w = worldNamed(world);
        return w != null && Blocks.set(w, x, y, z, block, facing);
    }

    @Override
    public int facingOf(String block, String facing) {
        return Blocks.facingOf(block, facing);
    }

    @Override
    public String baseBlock(String block) {
        try {
            BlockType t = BlockType.getAssetMap().getAsset(block);
            String base = t != null && t.isState() ? t.getDefaultStateKey() : null;
            return base == null ? block : base;
        } catch (RuntimeException e) {
            return block;
        }
    }

    @Override
    public int facing(String world, int x, int y, int z) {
        World w = worldNamed(world);
        return w == null ? 0 : Blocks.facing(w, x, y, z);
    }

    /**
     * As CustomAffordances tells it: a bench, or a type with a Use interaction of its own. A type CustomAffordances gave
     * a Use for its verbs (its interaction hint is one of its own) isn't one: that's the block a verb is bound to.
     */
    @Override
    public boolean ownUse(String block) {
        try {
            com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType bt =
                    com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType.getAssetMap().getAsset(block);
            if (bt == null) return false;
            if (bt.getBench() != null) return true;
            var pk = bt.toPacket();
            if (pk.interactions == null || String.valueOf(pk.interactionHint).startsWith("customaffordances.")) return false;
            for (var k : pk.interactions.keySet()) {
                if (k.name().equals("Use")) return true;
            }
            return false;
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    @Override
    public boolean isContainer(String world, int x, int y, int z) {
        World w = worldNamed(world);
        return w != null && Blocks.isContainer(w, x, y, z);
    }

    @Override
    public int emptyContainer(String world, int x, int y, int z) {
        World w = worldNamed(world);
        return w == null ? 0 : Blocks.emptyContainer(w, x, y, z);
    }

    @Override
    public void loadChunk(String world, int x, int y, int z) {
        World w = worldNamed(world);
        if (w != null) Blocks.load(w, x, y, z);
    }

    // ---- words --------------------------------------------------------------------------------------------

    /** A text key as a chat message: the server's own words for the default pack's keys, the game's for the rest. */
    static Message words(String key) {
        String own = DefaultPack.text(key);
        return own != null ? Message.raw(own) : Message.translation(key);
    }

    /**
     * A text key for one recipient, its placeholders filled by {@code fill}. Text with no placeholders stays the
     * game's translation, so the client shows it in its own language.
     */
    static Message words(String key, String recipient, Function<String, String> fill) {
        String own = DefaultPack.text(key);
        String t = own != null ? own : QuestFiles.translate(languageOf(recipient), key);
        if (t == null && own == null) t = QuestFiles.translate(null, key);
        if (t == null || t.indexOf('{') < 0) return words(key);
        return Message.raw(fill.apply(t));
    }

    private static String languageOf(String player) {
        PlayerRef p = player == null ? null : player(player);
        return p == null ? null : p.getLanguage();
    }

    @Override
    public void say(String player, String speaker, String key, Function<String, String> fill) {
        PlayerRef p = player(player);
        if (p == null || key == null) return;
        Message m = words(key, player, fill);
        p.sendMessage(speaker == null ? m : Message.raw("[" + speaker + "] ").insert(m));
    }

    @Override
    public void chat(String player, String text) {
        PlayerRef p = player(player);
        if (p != null) p.sendMessage(Message.raw(text));
    }

    /** Banners that failed once (a warning each, not one per player). */
    private final Set<String> bannerWarned = ConcurrentHashMap.newKeySet();

    /**
     * A banner, as PlaytestGamified shows one: the line in chat first, then the event title (with the subtitle under
     * it), the call wrapped so a failure is a warning and nothing more. Chat only for {@link Banner#CHAT}, or while
     * one of QuestGenerator's own windows is open for the player (the client hides HUD under a page).
     */
    @Override
    public void banner(String player, String titleKey, String subtitleKey, Banner style, Function<String, String> fill) {
        PlayerRef p = player(player);
        if (p == null || titleKey == null) return;
        Message title = words(titleKey, player, fill);
        Message sub = subtitleKey == null ? null : words(subtitleKey, player, fill);
        Message chat = sub == null ? words(titleKey, player, fill) : words(titleKey, player, fill).insert(Message.raw(": ")).insert(sub);
        p.sendMessage(chat);
        if (style == Banner.CHAT || ownWindowOpen(p)) return;
        try {
            EventTitleUtil.showEventTitleToPlayer(p, title, sub == null ? Message.raw("") : words(subtitleKey, player, fill),
                    style == Banner.MAJOR ? EventTitleStyle.Major : EventTitleStyle.Default);
        } catch (RuntimeException e) {
            if (bannerWarned.add(titleKey)) plugin.warn("Could not show the banner \"" + titleKey + "\": " + e);
        }
    }

    /** Whether the Quest Log, the dialogue window or the constructor is open for the player (world thread). */
    private static boolean ownWindowOpen(PlayerRef p) {
        try {
            Ref<EntityStore> ref = p.getReference();
            if (ref == null || !ref.isValid()) return false;
            com.hypixel.hytale.server.core.entity.entities.Player pl = ref.getStore().getComponent(ref, com.hypixel.hytale.server.core.entity.entities.Player.getComponentType());
            if (pl == null) return false;
            Object page = pl.getPageManager().getCustomPage();
            return page instanceof QuestLogPage q && !q.isClosed() || page instanceof TalkPage t && !t.isClosed()
                    || page instanceof ConstructorPage c && !c.isClosed();
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public String text(String player, String key) {
        return translateFor(player, key);
    }

    static String translateFor(String player, String key) {
        if (key == null) return "";
        PlayerRef p = player(player);
        String t = QuestFiles.translate(p == null ? null : p.getLanguage(), key);
        if (t == null) t = QuestFiles.translate(null, key);
        return t == null ? key : t;
    }

    @Override
    public List<String> phrases(String player, String key) {
        List<String> out = new ArrayList<>();
        PlayerRef p = player(player);
        String mine = QuestFiles.translate(p == null ? null : p.getLanguage(), key);
        String base = QuestFiles.translate(null, key);
        if (mine != null) out.add(mine);
        if (base != null && !base.equals(mine)) out.add(base);
        if (out.isEmpty()) out.add(key);
        return out;
    }

    @Override
    public String roleName(String role) {
        String t = QuestFiles.translate(null, "server.npcRoles." + role + ".name");
        return t != null ? t : role.replace('_', ' ');
    }

    // ---- lights -------------------------------------------------------------------------------------------

    @Override
    public void beam(String player, int x, int y, int z) {
        Glows.beam(player, x, y, z);
    }

    @Override
    public void glow(String player, double x, double y, double z, String effect) {
        Glows.at(player, x, y, z, effect);
    }

    @Override
    public void log(String line) {
        plugin.questLog(line);
    }
}
