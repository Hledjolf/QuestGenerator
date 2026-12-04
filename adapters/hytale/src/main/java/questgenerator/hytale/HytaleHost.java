package questgenerator.hytale;

import com.hypixel.hytale.builtin.tagset.TagSetPlugin;
import com.hypixel.hytale.builtin.tagset.config.NPCGroup;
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
import com.hypixel.hytale.server.core.util.EventTitleUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.codec.Codec;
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
import com.hypixel.hytale.server.core.universe.world.chunk.heightmap.HeightmapColumn;
import com.hypixel.hytale.server.core.universe.world.spawn.ISpawnProvider;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.NPCPlugin;
import hledjolf.conditions.api.Conditions;
import hledjolf.conditions.api.Context;
import hledjolf.conditions.api.Evaluation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bson.BsonString;
import org.joml.Vector3d;
import questgenerator.json.Json;
import questgenerator.model.Binding;
import questgenerator.model.Condition;
import questgenerator.model.Count;
import questgenerator.model.Node;
import questgenerator.model.Quest;
import questgenerator.model.Step;
import questgenerator.run.Host;
import questgenerator.run.Instance;
import questgenerator.run.Tri;

/**
 * The core's {@link Host} on Hytale. Every call comes on the default world's thread: the plugin ticks there, and
 * hands game events and commands there first. Positions live in alias values as {@code @<world>:<x>,<y>,<z>};
 * NPCs and spawns by their entity UUID (hytale.md, "Entities by UUID").
 */
final class HytaleHost implements Host {
    /** The metadata key on a quest spawn's item stack: its entity UUID, for matching a pickup (hytale.md). */
    static final String SPAWN_KEY = "QG_Spawn";

    private final QuestGeneratorPlugin plugin;
    private final Rewards rewards;
    /** Spawns to remove, by UUID, that weren't loaded when asked: tried again each tick and as chunks load. */
    final Set<String> pendingRemoval = ConcurrentHashMap.newKeySet();
    private final Map<String, String> fullMessages = new ConcurrentHashMap<>();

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

    static String name(String id) {
        PlayerRef p = player(id);
        return p == null ? id : p.getUsername();
    }

    /** A player's name while they're online; null otherwise (so {@code {players}} leaves them out). */
    static String onlineName(String id) {
        PlayerRef p = player(id);
        return p == null ? null : p.getUsername();
    }

    /**
     * The engines installed (section 12): {@code rewards} with Generous Operator's API, {@code effects} with
     * BuffEffects, {@code places} with Hal's Mapper's places answering.
     */
    private volatile Set<String> engines;

    @Override
    public Set<String> engines() {
        Set<String> e = engines;
        if (e == null) engines = e = findEngines();
        // places: asked each time, since Hal's Mapper publishes its API as it starts (2026-11-16 playtest, s7.2:
        // without this every site, prefab, nearest or halsmapper-route quest read as dormant with Hal's Mapper there).
        if (halsMapper() == null) return e;
        Set<String> withPlaces = new java.util.HashSet<>(e);
        withPlaces.add("places");
        return Set.copyOf(withPlaces);
    }

    private Set<String> findEngines() {
        Set<String> out = new java.util.HashSet<>();
        if (rewards != null) out.add("rewards");
        for (com.hypixel.hytale.server.core.plugin.PluginBase p : com.hypixel.hytale.server.core.plugin.PluginManager.get().getPlugins()) {
            if ("Hledjolf:BuffEffects".equals(p.getIdentifier().toString())) out.add("effects");
        }
        return Set.copyOf(out);
    }

    // ---- the operator's switches (Settings) -------------------------------------------------------------------------

    /** QuestHints (quest-format.md 1.6): the server's switch. */
    @Override
    public boolean hintsOn(String player) {
        return plugin.settings().hints;
    }

    /** QuestSamples: QuestGenerator's own samples are switched off together. */
    @Override
    public boolean questOn(Quest q) {
        if (QuestGeneratorPlugin.SAMPLES_MOD.equals(q.mod()) && q.id().startsWith("sample-")) return plugin.settings().samples;
        return true;
    }

    // ---- conditions ---------------------------------------------------------------------------------------

    /** Whether a mod is loaded here (11.2, {@code installed}), by its manifest id ("Hledjolf:HalsMapper"). */
    @Override
    public Tri installed(String mod) {
        if (mod == null) return Tri.UNKNOWN;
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
    public Tri condition(Condition c, String subject) {
        Conditions lib = Conditions.lookup();
        if (lib == null) return Tri.UNKNOWN;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("type", c.type());
        json.putAll(c.fields());
        // The core resolved an alias subject into "subject" (the actor here) and dropped the field; a subject left
        // in the condition (a placeholder, a UUID) is CommandDeck's to resolve (quest-format.md 11.1).
        try {
            Evaluation e = lib.evaluate(Json.write(json), new Context(subject, null, Map.of(), Map.of(), 0));
            return switch (e.answer()) {
                case TRUE -> Tri.TRUE;
                case FALSE -> Tri.FALSE;
                default -> Tri.UNKNOWN;
            };
        } catch (RuntimeException e) {
            return Tri.UNKNOWN;
        }
    }

    // ---- things -------------------------------------------------------------------------------------------

    private static Binding.ThingBinding thingOf(Instance in, String thing) {
        return in.binding == null ? null : in.binding.things().get(thing);
    }

    @Override
    public boolean thingMatches(Instance in, String thing, String gameId) {
        return matches(thingOf(in, thing), gameId);
    }

    static boolean matches(Binding.ThingBinding b, String gameId) {
        return matches(b, gameId, HytaleHost::hasTag);
    }

    /** {@code tagged} answers whether a game id has a tag (Hytale's asset tags in game; a stand-in in tests). */
    static boolean matches(Binding.ThingBinding b, String gameId, java.util.function.BiPredicate<String, String> tagged) {
        if (b == null || gameId == null) return false;
        if (gameId.equals(b.item()) || gameId.equals(b.block()) || gameId.equals(b.npc())) return true;
        if (b.pick() != null) {
            for (Binding.Pick p : b.pick()) {
                if (gameId.equals(p.item())) return true;
            }
        }
        if (b.match() != null) {
            for (Binding.Match m : b.match()) {
                if (gameId.equals(m.item()) || gameId.equals(m.block()) || gameId.equals(m.npc())) return true;
                if (m.tag() != null && tagged.test(gameId, m.tag())) return true;
            }
        }
        return false;
    }

    /**
     * A tag on an item or block, from Hytale's own asset tags: {@code hytale:<Key>=<Value>}, or {@code <Value>}
     * with any namespace (best effort until CommandDeck's item and block tag registries answer membership).
     */
    static boolean hasTag(String gameId, String tag) {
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

    /**
     * Whether an NPC role is in one of Hytale's NPC groups ({@code Undead}, {@code Vermin}...), as the game's own
     * NPC filters ask it (unstable: {@code builtin.tagset}).
     */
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

    @Override
    public long held(Instance in, String player, String thing) {
        Binding.ThingBinding b = thingOf(in, thing);
        ItemContainer inv = inventory(player);
        if (b == null || inv == null) return -1;
        long n = 0;
        for (short s = 0; s < inv.getCapacity(); s++) {
            ItemStack st = inv.getItemStack(s);
            if (st != null && !st.isEmpty() && matches(b, st.getItemId())) n += st.getQuantity();
        }
        return n;
    }

    /**
     * Takes the spawn tag off a player's picked-up quest items, so they stack with the same items (a tagged stack
     * differs from every other by its UUID). The pickup has already counted by then; nothing reads the tag after.
     */
    static void untag(String player) {
        ItemContainer inv = inventory(player);
        if (inv == null) return;
        for (short s = 0; s < inv.getCapacity(); s++) {
            ItemStack st = inv.getItemStack(s);
            if (st == null || st.isEmpty() || st.getFromMetadataOrNull(SPAWN_KEY, Codec.STRING) == null) continue;
            // spawnItems made it as a plain stack plus the tag, so the plain stack is all it was.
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

    static ItemContainer inventory(String player) {
        PlayerRef p = player(player);
        Ref<EntityStore> ref = p == null ? null : p.getReference();
        if (ref == null || !ref.isValid()) return null;
        try {
            return InventoryComponent.getCombined(ref.getStore(), ref, InventoryComponent.EVERYTHING);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---- places -------------------------------------------------------------------------------------------

    /** A position in a world. */
    record Pos(String world, double x, double y, double z) {
        String text() {
            return String.format(Locale.ROOT, "@%s:%.2f,%.2f,%.2f", world, x, y, z);
        }

        static Pos parse(String s) {
            if (s == null || !s.startsWith("@")) return null;
            int colon = s.lastIndexOf(':');
            String[] c = s.substring(colon + 1).split(",");
            if (colon < 1 || c.length != 3) return null;
            try {
                return new Pos(s.substring(1, colon), Double.parseDouble(c[0]), Double.parseDouble(c[1]), Double.parseDouble(c[2]));
            } catch (NumberFormatException e) {
                return null;
            }
        }

        double distance(double[] p) {
            double dx = x - p[0], dy = y - p[1], dz = z - p[2];
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }

    /** Where an alias is now: a stored position, or its entity's position (an NPC, a player). Null if unknown. */
    Pos where(Instance in, String alias) {
        String v = in.alias(alias);
        int dot = alias.lastIndexOf('.');
        if (v == null && dot > 0 && in.alias(alias.substring(0, dot)) instanceof String r && r.startsWith(ROUTE)) {
            return routeNode(in, alias.substring(0, dot), r, alias.substring(dot + 1));
        }
        if (v != null && v.startsWith(ROUTE)) return routeNode(in, alias, v, "last");
        if (v == null) return null;
        Pos p = Pos.parse(v);
        return p != null ? p : entityPos(v);
    }

    static Pos entityPos(String uuid) {
        World w = world();
        if (w == null) return null;
        try {
            Ref<EntityStore> ref = w.getEntityRef(UUID.fromString(uuid));
            if (ref == null || !ref.isValid()) {
                PlayerRef p = player(uuid);
                ref = p == null ? null : p.getReference();
            }
            if (ref == null || !ref.isValid()) return null;
            TransformComponent t = ref.getStore().getComponent(ref, TransformComponent.getComponentType());
            if (t == null) return null;
            Vector3d v = t.getPosition();
            return new Pos(ref.getStore().getExternalData().getWorld().getName(), v.x, v.y, v.z);
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public double[] position(Instance in, String alias) {
        Pos p = where(in, alias);
        return p == null ? null : new double[] {p.x(), p.y(), p.z()};
    }

    @Override
    public String placeOf(String player, double[] pos) {
        if (pos == null || pos.length < 3) return null;
        Pos me = entityPos(player);
        World w = world();
        String worldName = me != null ? me.world() : w == null ? null : w.getName();
        return worldName == null ? null : new Pos(worldName, pos[0], pos[1], pos[2]).text();
    }

    @Override
    public double[] playerPosition(String player) {
        Pos p = entityPos(player);
        return p == null ? null : new double[] {p.x(), p.y(), p.z()};
    }

    @Override
    public Tri near(Instance in, String alias, double[] pos, long within) {
        if (pos == null) return Tri.UNKNOWN;
        Pos p = where(in, alias);
        if (p == null) return Tri.UNKNOWN;
        return Tri.of(p.distance(pos) <= within);
    }

    @Override
    public Tri inArea(Instance in, String area, double[] pos) {
        Node a = in.quest.aliases().get(area);
        Pos c = a == null ? null : where(in, area);
        if (c == null || pos == null) return Tri.UNKNOWN;
        double dx = pos[0] - c.x(), dy = pos[1] - c.y(), dz = pos[2] - c.z();
        return Tri.of(switch (String.valueOf(a.text("shape"))) {
            case "sphere" -> Math.sqrt(dx * dx + dy * dy + dz * dz) <= num(a.fields().get("radius"));
            case "cylinder" -> Math.sqrt(dx * dx + dz * dz) <= num(a.fields().get("radius")) && dy >= 0 && dy <= num(a.fields().get("height"));
            default -> {
                List<Double> size = sizes(a.fields().get("size"));
                yield Math.abs(dx) <= size.get(0) / 2 && Math.abs(dy) <= size.get(1) / 2 && Math.abs(dz) <= size.get(2) / 2;
            }
        });
    }

    private static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    private static List<Double> sizes(Object o) {
        List<Double> out = new ArrayList<>();
        if (o instanceof List<?> l) {
            for (Object e : l) out.add(num(e));
        }
        while (out.size() < 3) out.add(out.isEmpty() ? 0 : out.get(out.size() - 1));
        return out;
    }

    /** Fills the aliases a new instance can fill now: locations, areas, the starter, NPCs it spawns. */
    @Override
    public void starting(Instance in) {
        Map<String, Node> aliases = in.quest.aliases();
        for (int pass = 0; pass < 3; pass++) {
            for (Map.Entry<String, Node> e : aliases.entrySet()) {
                if (in.alias(e.getKey()) != null) continue;
                String v = fill(in, e.getKey(), e.getValue());
                if (v != null) {
                    in.fillAlias(e.getKey(), v);
                    log(in, "alias " + e.getKey() + " = " + v);
                }
            }
        }
        for (Map.Entry<String, Node> e : aliases.entrySet()) {
            Node n = e.getValue();
            // A giver alias fills when the player reaches the giver; an optional one may stay empty.
            if (in.alias(e.getKey()) == null && !n.flag("optional") && !"giver".equals(n.text("fill"))) {
                log(in, "alias " + e.getKey() + " couldn't be filled (" + n.type() + ")");
            }
        }
    }

    private String fill(Instance in, String name, Node a) {
        switch (a.type()) {
            case "player" -> {
                return in.starter;
            }
            case "location" -> {
                Pos base = switch (String.valueOf(a.text("anchor"))) {
                    case "player" -> in.starter == null ? null : entityPos(in.starter);
                    case "alias" -> where(in, a.text("of"));
                    case "place" -> place(in, a.text("place"), plugin.engine());
                    case "site", "prefab", "nearest" -> {
                        startFind(in, name, a);
                        yield null; // filled when Hal's Mapper answers (sweep)
                    }
                    default -> worldSpawn();
                };
                if (base == null) return null;
                List<Double> off = sizes(a.fields().get("offset"));
                return new Pos(base.world(), base.x() + off.get(0), base.y() + off.get(1), base.z() + off.get(2)).text();
            }
            case "area" -> {
                Pos c = where(in, a.text("centre"));
                return c == null ? null : c.text();
            }
            case "route" -> {
                if ("halsmapper".equals(a.text("fill"))) startRoute(in, name, a);
                return null;
            }
            case "npc" -> {
                if ("nearest".equals(a.text("fill"))) return nearestNpc(in, name, a);
                if (!"spawn".equals(a.text("fill"))) return null; // giver: when the player reaches the giver
                String at = a.text("at");
                Pos p = at == null || "world-spawn".equals(at) ? worldSpawn() : where(in, at);
                if (p == null) return null;
                Binding.ThingBinding b = thingOf(in, a.text("thing"));
                String role = b == null ? null : b.npc() != null ? b.npc() : b.spawn();
                String id = role == null ? null : spawnNpc(role, p, a.whole("within") == null ? 0 : a.whole("within"), in);
                if (id == null) log(in, "alias " + name + ": no NPC spawned (role " + role + ")");
                // fill: spawn gets a nameplate if its role has a name key, or a giver of its role a name.
                else nameplateLater(id, giverName(role));
                return id;
            }
            default -> {
                return null;
            }
        }
    }

    /**
     * {@code fill: nearest} on an {@code npc} alias (quest-format.md 6.3): the nearest existing NPC within
     * {@code within} (default 16) of {@code at} whose role fits the thing (a role, or a description's roles and tags),
     * from the game's own NPC index. With {@code exclusive} (the default), one already cast in another running
     * instance is passed over. Null when none is found.
     */
    private String nearestNpc(Instance in, String name, Node a) {
        String at = a.text("at");
        Pos p = at == null || "world-spawn".equals(at) ? worldSpawn() : where(in, at);
        World w = world();
        NPCPlugin np = NPCPlugin.get();
        if (p == null || w == null || np == null || !w.getName().equals(p.world())) return null;
        long within = a.whole("within") == null ? 16 : a.whole("within");
        boolean exclusive = !Boolean.FALSE.equals(a.fields().get("exclusive"));
        List<questgenerator.run.Instance> others = plugin.engine() == null ? List.of() : plugin.engine().running();
        try {
            Store<EntityStore> store = w.getEntityStore().getStore();
            var index = store.getResource(np.getNpcSpatialResource());
            List<Ref<EntityStore>> found = new ArrayList<>();
            index.getSpatialStructure().ordered(new Vector3d(p.x(), p.y(), p.z()), within, found);
            for (Ref<EntityStore> ref : found) {
                if (ref == null || !ref.isValid()) continue;
                com.hypixel.hytale.server.npc.entities.NPCEntity npc = store.getComponent(ref, com.hypixel.hytale.server.npc.entities.NPCEntity.getComponentType());
                UUIDComponent u = store.getComponent(ref, UUIDComponent.getComponentType());
                if (npc == null || u == null || npc.getRoleName() == null) continue;
                if (!thingMatches(in, a.text("thing"), npc.getRoleName())) continue;
                String id = u.getUuid().toString();
                if (exclusive && others.stream().anyMatch(o -> o != in && o.aliasOf(id) != null)) continue;
                log(in, "alias " + name + ": the nearest " + npc.getRoleName() + ", " + id);
                return id;
            }
        } catch (RuntimeException e) {
            log(in, "alias " + name + ": the NPC search failed: " + e);
        }
        return null;
    }

    /** A place: another mod's registered one (a qualified name), or one from the quest's binding. */
    private static Pos place(Instance in, String place, questgenerator.run.Engine engine) {
        if (place != null && place.indexOf('/') >= 0) {
            questgenerator.run.Engine.Place r = engine == null ? null : engine.place(place);
            World w = world();
            return r == null ? null : new Pos(r.world() != null ? r.world() : w == null ? "default" : w.getName(), r.x(), r.y(), r.z());
        }
        Binding.Place p = in.binding == null || place == null ? null : in.binding.places().get(place);
        if (p == null || p.at().size() != 3) return null;
        World w = world();
        return new Pos(p.world() != null ? p.world() : w == null ? "default" : w.getName(), p.at().get(0), p.at().get(1), p.at().get(2));
    }

    /** The default world's spawn point, read once at boot ({@link #readWorldSpawn}). */
    private static volatile Pos spawn;

    static Pos worldSpawn() {
        if (spawn != null) return spawn;
        World w = world();
        return w == null ? null : new Pos(w.getName(), 0, groundY(w, 0, 0, 100), 0);
    }

    /** Asks the world's spawn provider where players spawn. Not on the world thread: it may wait for it. */
    static void readWorldSpawn(java.util.function.Consumer<String> log) {
        World w = world();
        if (w == null) return;
        try {
            ISpawnProvider sp = w.getWorldConfig().getSpawnProvider();
            Transform t = sp == null ? null : sp.getSpawnPointAsync(w, new UUID(0, 0)).get(30, java.util.concurrent.TimeUnit.SECONDS);
            if (t != null) {
                Vector3d v = t.getPosition();
                spawn = new Pos(w.getName(), v.x, v.y, v.z);
                log.accept("World spawn at " + spawn.text());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | RuntimeException e) {
            log.accept("Can't read the world's spawn point (" + e + "): quests anchored to it use 0, ground, 0");
        }
    }

    /** The ground's height at a column, if its chunk is loaded; otherwise {@code fallback}. */
    static double groundY(World w, double x, double z, double fallback) {
        try {
            long idx = ChunkUtil.indexChunkFromBlock((int) Math.floor(x), (int) Math.floor(z));
            HeightmapColumn col = w.getChunkStore().getChunkComponent(idx, HeightmapColumn.getComponentType());
            if (col == null) return fallback;
            int h = col.getCollisionHeight((int) Math.floor(x) & 31, (int) Math.floor(z) & 31);
            return h > 0 ? h + 1 : fallback;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    // ---- spawning -----------------------------------------------------------------------------------------

    private String spawnNpc(String role, Pos at, long within, Instance in) {
        World w = world();
        NPCPlugin np = NPCPlugin.get();
        if (w == null || np == null || !np.hasRoleName(role)) {
            log(in, "NPC role " + role + " isn't loaded");
            return null;
        }
        double[] xz = scatter(in, at, within);
        String id = spawnAt(role, w, stand(w, at, xz[0], xz[1], within));
        // A quest-spawned NPC of a giver's role is a giver too: keywords near it, and trigger: approach.
        if (id != null) plugin.knownNpc(id, role);
        return id;
    }

    /** How far from its spot a placed giver may stand, to find ground reachable on foot (quest-format.md 9, place). */
    static final double GIVER_WITHIN = 8;

    // ---- nameplates (quest-format.md 9, name) -----------------------------------------------------

    /** Nameplates waiting for their NPC's chunk to load: entity id to name key ("" for the role's own). */
    private static final Map<String, String> pendingNameplates = new ConcurrentHashMap<>();

    /** The {@code name} of a giver whose NPC is this role, or null (then the role's own name key is used). */
    private String giverName(String role) {
        questgenerator.run.Engine e = plugin.engine();
        if (e == null || role == null) return null;
        for (questgenerator.model.Giver g : e.talks().givers().values()) {
            if (role.equals(g.npc().get("hytale")) && g.name() != null) return g.name();
        }
        return null;
    }

    /** Sets the NPC's nameplate now if it's loaded, else when it is (each tick's sweep). World thread. */
    static void nameplateLater(String uuid, String nameKey) {
        if (uuid == null) return;
        if (!nameplateNow(uuid, nameKey)) pendingNameplates.put(uuid, nameKey == null ? "" : nameKey);
    }

    /** True when the NPC was found (named, or left alone because no name applies); false when it isn't loaded. */
    static boolean nameplateNow(String uuid, String nameKey) {
        World w = world();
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

    /**
     * Hytale shows a name over an NPC only through its {@code Nameplate} component. The text is {@code nameKey}, or
     * else the role's {@code NameTranslationKey}, in the server's language; with neither, the NPC is left alone.
     */
    static void nameplate(Store<EntityStore> s, Ref<EntityStore> ref, String nameKey) {
        String key = nameKey;
        if (key == null) {
            com.hypixel.hytale.server.npc.entities.NPCEntity npc = s.getComponent(ref, com.hypixel.hytale.server.npc.entities.NPCEntity.getComponentType());
            com.hypixel.hytale.server.npc.role.Role role = npc == null ? null : npc.getRole();
            key = role == null ? null : role.getNameTranslationKey();
        }
        if (key == null || key.isBlank()) return;
        String text = DefaultPack.text(key);
        if (text == null) text = QuestFiles.translate(null, key);
        if (text == null || text.isBlank()) return;
        s.ensureAndGetComponent(ref, com.hypixel.hytale.server.core.entity.nameplate.Nameplate.getComponentType()).setText(text);
    }

    /**
     * Spawns an NPC of a role at a spot (with {@code ground}, standing as the {@code within} rule says, near it);
     * its entity id, or null.
     */
    static String spawnRole(String role, Pos at, boolean ground) {
        World w = world();
        if (w == null) return null;
        return spawnAt(role, w, ground ? stand(w, at, at.x(), at.z(), GIVER_WITHIN) : new Vector3d(at.x(), at.y(), at.z()));
    }

    /**
     * Where something spawned near {@code at} stands (quest-format.md, the npc alias's {@code within}): the
     * spot nearest {@code (tx, tz)} with solid ground and two clear blocks over it, at about {@code at}'s height and
     * reachable on foot from it ({@link Standing}); if there's none within {@code within}, the surface at
     * {@code (tx, tz)}. So an NPC spawned by the world-spawn cave stands in front of it, not on its roof.
     */
    static Vector3d stand(World w, Pos at, double tx, double tz, double within) {
        int[] c = null;
        try {
            c = Standing.find((x, y, z) -> Blocks.solid(w, x, y, z), at.x(), at.y(), at.z(), tx, tz, within);
        } catch (RuntimeException e) {
            // fall back to the surface
        }
        if (c != null) return new Vector3d(c[0] + 0.5, c[1], c[2] + 0.5);
        return new Vector3d(tx, groundY(w, tx, tz, at.y()), tz);
    }

    private static String spawnAt(String role, World w, Vector3d p) {
        NPCPlugin np = NPCPlugin.get();
        if (w == null || np == null || !np.hasRoleName(role)) return null;
        Store<EntityStore> s = w.getEntityStore().getStore();
        var pair = np.spawnNPC(s, role, null, p, Rotation3f.IDENTITY);
        Ref<EntityStore> ref = pair == null ? null : pair.first();
        if (ref == null || !ref.isValid()) return null;
        UUIDComponent u = s.getComponent(ref, UUIDComponent.getComponentType());
        return u == null ? null : u.getUuid().toString();
    }

    /** A spot within {@code within} blocks of a centre, from the instance's own random numbers. */
    private static double[] scatter(Instance in, Pos c, double within) {
        if (within <= 0) return new double[] { c.x(), c.z() };
        double a = (in.roll(1_000_000) / 1_000_000.0) * 2 * Math.PI;
        double r = Math.sqrt(in.roll(1_000_000) / 1_000_000.0) * within;
        return new double[] { c.x() + r * Math.cos(a), c.z() + r * Math.sin(a) };
    }

    private void spawnItems(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        World w = world();
        Binding.ThingBinding b = thingOf(in, n.text("thing"));
        String area = n.text("in");
        Pos c = area == null ? worldSpawn() : where(in, area);
        if (w == null || b == null || c == null) {
            log(in, "spawn_items " + n.text("id") + ": nothing spawned (" + (b == null ? "no binding for " + n.text("thing") : "no place") + ")");
            return;
        }
        Node areaNode = area == null ? null : in.quest.aliases().get(area);
        double radius = areaNode == null ? 8 : areaNode.fields().get("radius") instanceof Number r ? r.doubleValue()
                : sizes(areaNode.fields().get("size")).get(0) / 2;
        Store<EntityStore> s = w.getEntityStore().getStore();
        int made = 0;
        for (long k = 0; k < a.count(); k++) {
            String item = pickItem(in, b);
            if (item == null) break;
            double[] xz = scatter(in, c, radius);
            Vector3d p = new Vector3d(xz[0], groundY(w, xz[0], xz[1], c.y()) + 0.25, xz[1]);
            Holder<EntityStore> h = ItemComponent.generateItemDrop(s, new ItemStack(item, 1), p, Rotation3f.IDENTITY, 0f, 0f, 0f);
            if (h == null) continue;
            UUID id = h.getComponent(UUIDComponent.getComponentType()).getUuid();
            ItemComponent ic = h.getComponent(ItemComponent.getComponentType());
            ic.setItemStack(ic.getItemStack().withMetadata(SPAWN_KEY, new BsonString(id.toString())));
            h.removeComponent(DespawnComponent.getComponentType());
            h.ensureComponent(PreventItemMerging.getComponentType());
            if ("owner".equals(n.text("protect"))) h.addComponent(PreventPickup.getComponentType(), PreventPickup.INSTANCE);
            if (s.addEntity(h, AddReason.SPAWN) == null) continue;
            in.recordSpawn(n.text("id"), id.toString());
            made++;
        }
        log(in, "spawn_items " + n.text("id") + ": " + made + " of " + a.count() + " near " + c.text());
    }

    private static String pickItem(Instance in, Binding.ThingBinding b) {
        if (b.item() != null) return b.item();
        if (b.pick() != null && !b.pick().isEmpty()) {
            long total = 0;
            for (Binding.Pick p : b.pick()) total += p.weight();
            long r = in.roll(total);
            for (Binding.Pick p : b.pick()) {
                r -= p.weight();
                if (r <= 0) return p.item();
            }
            return b.pick().get(0).item();
        }
        if (b.match() != null) {
            for (Binding.Match m : b.match()) {
                if (m.item() != null) return m.item();
            }
        }
        return null;
    }

    private void spawnNpcs(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        Binding.ThingBinding b = thingOf(in, n.text("thing"));
        String role = b == null ? null : b.npc() != null ? b.npc() : b.spawn();
        String at = n.text("at");
        if (at == null) {
            for (Map.Entry<String, Node> e : in.quest.aliases().entrySet()) {
                if ("location".equals(e.getValue().type())) {
                    at = e.getKey();
                    break;
                }
            }
        }
        Pos p = at == null ? worldSpawn() : where(in, at);
        if (role == null || p == null) {
            log(in, "spawn_npcs " + n.text("id") + ": nothing spawned (" + (role == null ? "no role for " + n.text("thing") : "no place") + ")");
            return;
        }
        long within = n.whole("within") == null ? 8 : n.whole("within");
        int made = 0;
        for (long k = 0; k < a.count(); k++) {
            String id = spawnNpc(role, p, within, in);
            if (id == null) continue;
            in.recordSpawn(n.text("id"), id);
            made++;
        }
        log(in, "spawn_npcs " + n.text("id") + ": " + made + " of " + a.count() + " " + role + " near " + p.text());
    }

    /** Removes an entity by UUID now, or as soon as its chunk is loaded. */
    void remove(String uuid) {
        if (!removeNow(uuid)) pendingRemoval.add(uuid);
    }

    static boolean removeNow(String uuid) {
        World w = world();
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

    /** Each tick: spawns waiting to be removed whose chunk has loaded since. */
    void sweep() {
        sweepBlocks();
        sweepCleanups();
        retryRewards();
        retryEffects();
        pollPlaces();
        tellWords();
        glow();
        pendingRemoval.removeIf(HytaleHost::removeNow);
        pendingNameplates.entrySet().removeIf(e -> nameplateNow(e.getKey(), e.getValue()));
    }

    // ---- actions ------------------------------------------------------------------------------------------

    @Override
    public void act(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        switch (n.type()) {
            case "say" -> {
                String who = n.text("npc");
                String speaker = who == null || "this".equals(who) ? null : roleName(in, who);
                tell(a.to().isEmpty() ? in.participants() : a.to(), speaker, n.text("line"), in, a.player());
            }
            case "message" -> {
                // style title or popup (quest-format.md 8, 2026-11-13): a banner with an optional subtitle, and the line in chat.
                String style = n.text("style");
                Iterable<String> to = a.to().isEmpty() ? in.participants() : a.to();
                if ("title".equals(style) || "popup".equals(style)) {
                    for (String p : to) banner(p, n.text("line"), n.text("subtitle"), "title".equals(style) ? EventTitleStyle.Major : EventTitleStyle.Default, in, a.player());
                } else {
                    tell(to, null, n.text("line"), in, a.player());
                }
            }
            case "announce" -> tell(a.to().isEmpty() ? online() : a.to(), null, n.text("line"), in, a.player());
            case "spawn_items" -> spawnItems(a);
            case "spawn_npcs" -> spawnNpcs(a);
            case "despawn" -> despawn(a);
            case "take_items" -> take(a);
            case "give" -> give(a);
            case "place_block" -> placeBlock(a);
            case "marker" -> marker(a);
            case "highlight" -> {
                List<String> to = a.to().isEmpty() ? new ArrayList<>(in.participants()) : a.to();
                highlights.add(new Highlight(in, n.text("alias"), List.copyOf(to), n.text("effect"),
                        "quest_end".equals(n.text("until")) ? null : a.step()));
                log(in, "highlight " + n.text("alias") + " for " + to.size() + " player(s)");
            }
            case "describe" -> describe(a);
            case "apply_effect" -> applyEffect(a);
            case "remove_effect" -> removeEffect(a);
            case "cure_effects" -> cureEffects(a);
            default -> log(in, n.type() + " at " + n.pointer() + ": not in this build yet, skipped");
        }
    }

    /** The ledger group of blocks a quest placed: {@code block@<pos>|<what was there>|<what it placed>}. */
    static final String BLOCK_GROUP = "~blocks";

    /**
     * {@code place_block} (quest-format.md, section 8; in 1.0.0 without {@code mark_for}): one block
     * at the alias, on the ground there. With {@code bury}, one block below the floor, so the floor still shows.
     * The ledger keeps what was there, and {@link #ended} puts it back if the placed block is untouched.
     */
    private void placeBlock(Action a) {
        if (!placeBlock(a.instance(), a.action())) {
            pendingBlocks.add(new PendingBlock(a.instance(), a.action(), System.currentTimeMillis()));
            log(a.instance(), "place_block at " + a.action().pointer() + ": its chunk isn't loaded yet; placed when it is");
        }
    }

    /** A block waiting for its chunk to load (no player near yet). */
    private record PendingBlock(Instance in, Node n, long since) {}

    private final List<PendingBlock> pendingBlocks = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Each tick: blocks whose chunk has loaded since; given up after ten minutes, or when the quest ends. */
    private void sweepBlocks() {
        long now = System.currentTimeMillis();
        for (PendingBlock p : pendingBlocks) {
            if (!p.in().running()) {
                pendingBlocks.remove(p);
            } else if (placeBlock(p.in(), p.n())) {
                pendingBlocks.remove(p);
            } else if (now - p.since() > 600_000) {
                pendingBlocks.remove(p);
                log(p.in(), "place_block at " + p.n().pointer() + ": its chunk didn't load within ten minutes; not placed");
            }
        }
    }

    /** Places it; false only when its chunk isn't loaded (try again later). Other failures are logged and done. */
    private boolean placeBlock(Instance in, Node n) {
        Pos at = where(in, n.text("at"));
        Binding.ThingBinding b = thingOf(in, n.text("block"));
        String id = b == null ? null : b.block();
        World w = world();
        if (at == null || id == null || w == null) {
            log(in, "place_block at " + n.pointer() + ": " + (at == null ? "alias " + n.text("at") + " isn't filled" : "no block bound"));
            return true;
        }
        if (!w.getName().equals(at.world())) {
            log(in, "place_block in world " + at.world() + ": only the default world in this build, skipped");
            return true;
        }
        int x = (int) Math.floor(at.x());
        int z = (int) Math.floor(at.z());
        // Where it stands (quest-format.md 6, opening). A place found by Hal's Mapper (a site, a prefab, a route's
        // end) or a fixed one is used as it is, on the floor at its own height: the heightmap is the top of the
        // column, which over a cave is its roof (build K: S4's chamber at y 120 got its chest at 129). A spot set a
        // distance from somewhere follows the spawn rule: solid ground at about its own height, so a chest set by a
        // cave mouth stands by the cave mouth (s4.4), else the surface. A buried one goes under the ground there.
        double ground = groundY(w, at.x(), at.z(), at.y());
        Node alias = in.quest.aliases().get(n.text("at"));
        String anchor = alias == null ? null : alias.text("anchor");
        boolean found = alias == null || "route".equals(alias.type()) || anchor != null && List.of("site", "prefab", "nearest", "place").contains(anchor);
        int[] floor = n.flag("bury") && !found ? null
                : Standing.nearestStand((bx, by, bz) -> Blocks.solid(w, bx, by, bz), x, (int) Math.floor(at.y()), z);
        int y;
        if (floor != null) y = floor[1];
        else if (found) y = (int) Math.floor(at.y());
        else y = (int) Math.floor(!n.flag("bury") || Math.abs(ground - at.y()) <= 24 ? ground : at.y());
        if (n.flag("bury")) y -= 2;
        String old = Blocks.get(w, x, y, z);
        if (old == null) {
            // Not loaded: ask for it (every 30 s at most per chunk), and place it once it is.
            String chunk = (x >> 5) + "," + (z >> 5);
            long now = System.currentTimeMillis();
            Long asked = LOAD_ASKED.get(chunk);
            if (asked == null || now - asked > 30_000) {
                LOAD_ASKED.put(chunk, now);
                Blocks.load(w, x, y, z);
            }
            return false;
        }
        if (!Blocks.set(w, x, y, z, id)) {
            log(in, "place_block " + id + " at " + x + "," + y + "," + z + ": couldn't (unknown block?)");
            return true;
        }
        in.recordSpawn(BLOCK_GROUP, "block@" + new Pos(w.getName(), x, y, z).text() + "|" + old + "|" + id);
        // The alias is where the block really went (on the ground, or under it), so "use it at" counts there.
        in.fillAlias(n.text("at"), new Pos(w.getName(), x + 0.5, y, z + 0.5).text());
        log(in, "place_block " + id + (n.flag("bury") ? " (buried)" : "") + " at " + x + "," + y + "," + z + ", was " + old);
        if (n.text("fill") != null) fillChest(in, n.text("fill"), w, x, y, z);
        return true;
    }

    // ---- fill (quest-format.md 8, place_block) ------------------------------------------------------------

    /**
     * Fills a placed container from the kit through Generous Operator's {@code intoContainer}. Until it's filled, the
     * kit is owed to the first player to open the container ({@link #opened}): if the call isn't there, or it's
     * refused, that's how the treasure comes, once. Try it never fills; it says what would be in it.
     */
    private void fillChest(Instance in, String kit, World w, int x, int y, int z) {
        if (in.test) {
            for (String p : in.participants()) {
                PlayerRef r = player(p);
                if (r != null) r.sendMessage(Message.raw("[Try it] The chest would be filled with " + kit + " (not in a test)."));
            }
            log(in, "place_block fill " + kit + ": not in a test");
            return;
        }
        String qualified = kit.indexOf('/') < 0 ? in.quest.mod() + "/" + kit : kit;
        String ref = ChestFills.owe(in, w.getName(), x, y, z, qualified);
        if (rewards == null || !rewards.canFill() || !plugin.rewardsOn(in.quest)) {
            log(in, "place_block fill " + qualified + ": " + (rewards == null ? "Generous Operator isn't installed"
                    : !rewards.canFill() ? "Generous Operator can't fill containers" : "rewards are off for this quest")
                    + "; the kit goes to whoever opens it first");
            return;
        }
        String why = translateFor(in.starter, in.quest.title());
        rewards.fill(List.of(qualified), w.getName(), x, y, z, why, in.quest.mod(), problem -> {
            if (problem == null) {
                boolean owed = ChestFills.filled(in, ref);
                log(in, "place_block fill " + qualified + " at " + x + "," + y + "," + z + ": filled"
                        + (owed ? "" : " (it had already been opened and paid out)"));
            } else {
                log(in, "place_block fill " + qualified + " at " + x + "," + y + "," + z + ": " + problem + "; the kit goes to whoever opens it first");
            }
        });
    }

    /**
     * A player used a block. If it's a container a quest placed whose fill didn't happen, the kit goes to them, once
     * (quest-format.md 8: the fill's own fallback; any use of the placed block counts, not only an objective's).
     */
    void opened(String player, int x, int y, int z) {
        World w = world();
        questgenerator.run.Engine e = plugin.engine();
        if (w == null || e == null || player == null) return;
        for (ChestFills.Owed o : ChestFills.opened(e.running(), w.getName(), x, y, z)) {
            log(o.in(), "place_block fill " + o.kit() + ": the chest wasn't filled, so " + name(player) + " gets it for opening it");
            giveKits(o.in(), List.of(o.kit()), player, o.in().quest.title());
        }
    }

    /** Chunks asked to load for a pending block, and when. */
    private static final Map<String, Long> LOAD_ASKED = new ConcurrentHashMap<>();

    /** Blocks players have used (opened) since the server started, by "x,y,z" in the default world. */
    private static final Set<String> TOUCHED = ConcurrentHashMap.newKeySet();

    /** A player used a block: a placed chest that's been opened is left as it is at cleanup. */
    static void touched(int x, int y, int z) {
        TOUCHED.add(x + "," + y + "," + z);
    }

    /** Opened chests from an author's finished test, by author: {"x,y,z", old block, placed block}. */
    private static final Map<String, List<String[]>> LEFTOVERS = new ConcurrentHashMap<>();

    /** Puts back what an author's finished tests left (opened chests); the number put back. World thread. */
    static int clearLeftovers(String player) {
        List<String[]> l = LEFTOVERS.remove(player);
        World w = world();
        if (l == null || w == null) return 0;
        int n = 0;
        for (String[] b : l) {
            String[] xyz = b[0].split(",");
            int x = Integer.parseInt(xyz[0]), y = Integer.parseInt(xyz[1]), z = Integer.parseInt(xyz[2]);
            if (!b[2].equals(Blocks.get(w, x, y, z))) continue;
            Blocks.emptyContainer(w, x, y, z);
            if (Blocks.set(w, x, y, z, b[1])) n++;
        }
        return n;
    }

    // ---- banners (release-1.0.md, "The Quest Log": Banners) ----------------------------------------------

    static final String BANNER_STARTED = "questgenerator.banner.started";
    static final String BANNER_COMPLETED = "questgenerator.banner.completed";
    static final String BANNER_FAILED = "questgenerator.banner.failed";
    static final String TRY_COMPLETE = "questgenerator.banner.try_complete";

    /** Chat lines for credited players who were offline when a quest completed: {banner key, title key}, by player. */
    final Map<String, List<String[]>> laterLines = new ConcurrentHashMap<>();
    /** Banners that failed once (a warning each, not one per player). */
    private final Set<String> bannerWarned = ConcurrentHashMap.newKeySet();

    /**
     * A banner, as PlaytestGamified shows one: the line in chat first, then the event title (with {@code subtitle}
     * under it), the call wrapped so a failure is a warning and nothing more. With {@code style} null, or while one
     * of QuestGenerator's own windows is open for the player (the client hides HUD under a page), chat only.
     */
    void banner(String playerId, String titleKey, String subtitleKey, EventTitleStyle style) {
        banner(playerId, titleKey, subtitleKey, style, null, null);
    }

    /** A banner whose words may hold the instance's placeholders ({@code {player}}, {@code {fact:<name>}}...). */
    void banner(String playerId, String titleKey, String subtitleKey, EventTitleStyle style, Instance in, String about) {
        PlayerRef p = player(playerId);
        if (p == null || titleKey == null) return;
        Message title = words(titleKey, playerId, in, about);
        Message sub = subtitleKey == null ? null : words(subtitleKey, playerId, in, about);
        Message chat = sub == null ? words(titleKey, playerId, in, about) : words(titleKey, playerId, in, about).insert(Message.raw(": ")).insert(sub);
        p.sendMessage(chat);
        if (style == null || ownWindowOpen(p)) return;
        try {
            EventTitleUtil.showEventTitleToPlayer(p, title, sub == null ? Message.raw("") : words(subtitleKey, playerId, in, about), style);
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

    /** "New Quest", in the game's lighter style, when an instance starts (not for silent quests, tests, or banners end/none). */
    @Override
    public void started(Instance in) {
        if (in.test || in.quest.silent() || !"all".equals(in.quest.banners())) return;
        Set<String> online = new java.util.HashSet<>(online());
        for (String p : in.participants()) {
            if (online.contains(p)) banner(p, BANNER_STARTED, in.quest.title(), EventTitleStyle.Default);
        }
    }

    /**
     * The end of a quest, told: "Quest Complete" to every credited player (a shared quest's participants), with a
     * banner for those online and a chat line at the next login for the rest; a failed or abandoned quest gets a chat
     * line only. Tests say "[Try it] Quest complete"; silent quests and {@code banners: none} say nothing.
     */
    private void tellEnd(Instance in) {
        if (in.quest.silent()) return;
        List<String> credited = new ArrayList<>(in.participants());
        if (in.starter != null && !credited.contains(in.starter)) credited.add(0, in.starter);
        if (in.test) {
            if (in.state() == Instance.State.COMPLETE) tell(credited, null, TRY_COMPLETE);
            return;
        }
        if ("none".equals(in.quest.banners())) return;
        Set<String> online = new java.util.HashSet<>(online());
        for (String p : credited) {
            if (in.state() == Instance.State.COMPLETE) {
                if (online.contains(p)) banner(p, BANNER_COMPLETED, in.quest.title(), EventTitleStyle.Major);
                else laterLines.computeIfAbsent(p, k -> new java.util.concurrent.CopyOnWriteArrayList<>()).add(new String[] {BANNER_COMPLETED, in.quest.title()});
            } else if (online.contains(p)) {
                banner(p, BANNER_FAILED, in.quest.title(), null);
            }
        }
    }

    /** A player is back: the completions they missed, in chat. */
    void tellMissed(String playerId) {
        List<String[]> lines = laterLines.remove(playerId);
        if (lines == null) return;
        for (String[] l : lines) banner(playerId, l[0], l[1], null);
    }

    /** The lines still waiting, for the save: player to [[banner, title], ...]. */
    Map<String, Object> saveLater() {
        Map<String, Object> out = new java.util.TreeMap<>();
        laterLines.forEach((p, l) -> {
            List<Object> keep = new ArrayList<>();
            for (String[] x : l) keep.add(List.of(x[0], x[1]));
            out.put(p, keep);
        });
        return out;
    }

    void restoreLater(Object saved) {
        if (!(saved instanceof Map<?, ?> m)) return;
        m.forEach((p, l) -> {
            if (!(l instanceof List<?> list)) return;
            for (Object o : list) {
                if (o instanceof List<?> x && x.size() == 2) {
                    laterLines.computeIfAbsent(String.valueOf(p), k -> new java.util.concurrent.CopyOnWriteArrayList<>())
                            .add(new String[] {String.valueOf(x.get(0)), String.valueOf(x.get(1))});
                }
            }
        });
    }

    @Override
    public void ended(Instance in) {
        tellEnd(in);
        // What was applied for a step or for the quest comes off (quest-format.md 8, apply_effect).
        takeOff(in, source(in) + "step:", null);
        takeOff(in, source(in) + "quest", null);
        endPlaces(in);
        World w = world();
        if (w == null) return;
        for (Map.Entry<String, String> e : in.ledger().entrySet()) {
            if (!BLOCK_GROUP.equals(e.getValue()) || !e.getKey().startsWith("block@")) continue;
            String rest = e.getKey().substring("block".length());
            int b1 = rest.indexOf('|');
            int b2 = b1 < 0 ? -1 : rest.indexOf('|', b1 + 1);
            String[] parts = b2 < 0 ? new String[0] : new String[] {rest.substring(0, b1), rest.substring(b1 + 1, b2), rest.substring(b2 + 1)};
            Pos p = parts.length == 3 ? Pos.parse(parts[0]) : null;
            if (p == null) continue;
            int x = (int) p.x(), y = (int) p.y(), z = (int) p.z();
            if (!cleanBlock(in, w, x, y, z, parts[1], parts[2])) {
                // Its chunk has unloaded (a chest set where no one is): loaded on purpose and put back then.
                pendingCleanups.add(new PendingCleanup(in, x, y, z, parts[1], parts[2], System.currentTimeMillis()));
                Blocks.load(w, x, y, z);
                log(in, "cleanup: " + parts[2] + " at " + x + "," + y + "," + z + ": its chunk isn't loaded; put back when it is");
            }
        }
    }

    /** A placed block to put back once its chunk loads again. */
    private record PendingCleanup(Instance in, int x, int y, int z, String old, String placed, long since) {}

    private final List<PendingCleanup> pendingCleanups = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Each tick, with {@link #sweepBlocks}: cleanups whose chunk has loaded; given up after ten minutes. */
    private void sweepCleanups() {
        World w = world();
        if (w == null || pendingCleanups.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (PendingCleanup c : pendingCleanups) {
            if (cleanBlock(c.in(), w, c.x(), c.y(), c.z(), c.old(), c.placed())) {
                pendingCleanups.remove(c);
            } else if (now - c.since() > 600_000) {
                pendingCleanups.remove(c);
                log(c.in(), "cleanup: " + c.placed() + " at " + c.x() + "," + c.y() + "," + c.z() + ": its chunk didn't load within ten minutes; left");
            } else if ((now - c.since()) % 30_000 < 1_000) {
                Blocks.load(w, c.x(), c.y(), c.z());
            }
        }
    }

    /** Puts one placed block back unless players changed or opened it; false when its chunk isn't loaded. */
    private boolean cleanBlock(Instance in, World w, int x, int y, int z, String old, String placed) {
        String[] parts = {null, old, placed};
        {
            String now = Blocks.get(w, x, y, z);
            if (now == null) return false;
            boolean opened = TOUCHED.remove(x + "," + y + "," + z);
            // quest-format.md 8: an opened chest is left as the players made it. A test's opened chest stays until
            // the author presses Stop, tries again or leaves (playtest 2026-11-12: it vanished as it was opened).
            if (opened && !in.test && parts[2].equals(now)) {
                log(in, "cleanup: " + parts[2] + " at " + x + "," + y + "," + z + " was opened, left as it is");
            } else if (opened && in.test && parts[2].equals(now) && in.starter != null) {
                LEFTOVERS.computeIfAbsent(in.starter, k -> new java.util.concurrent.CopyOnWriteArrayList<>()).add(new String[] {x + "," + y + "," + z, parts[1], parts[2]});
                log(in, "cleanup: " + parts[2] + " at " + x + "," + y + "," + z + " was opened in a test, left until Stop");
            } else if (parts[2].equals(now)) {
                // An untouched chest's contents (a fill) go with it, not onto the ground.
                int emptied = Blocks.emptyContainer(w, x, y, z);
                boolean back = Blocks.set(w, x, y, z, parts[1]);
                log(in, "cleanup: " + parts[2] + " at " + x + "," + y + "," + z + (emptied > 0 ? " emptied (" + emptied + " stacks) and" : "")
                        + (back ? " put back to " + parts[1] : " couldn't be put back"));
            } else {
                log(in, "cleanup: " + parts[2] + " at " + x + "," + y + "," + z + " was changed by players (" + now + "), left as it is");
            }
        }
        return true;
    }

    @Override
    public void wouldReward(Instance in, Step.Reward r, List<String> players) {
        for (String id : players) {
            PlayerRef p = player(id);
            if (p != null) p.sendMessage(Message.raw("[Try it] The reward would be " + String.join(", ", r.kits()) + " (not given in a test)."));
        }
    }

    /** A text key as a chat message: the server's own words for the default pack's keys, the game's for the rest. */
    static Message words(String key) {
        String own = DefaultPack.text(key);
        return own != null ? Message.raw(own) : Message.translation(key);
    }

    /**
     * A text key for one recipient with the instance's placeholders filled (quest-format.md, "Placeholders"):
     * {@code {player}} is {@code about} (the player the action is for) or else the recipient, {@code {players}} the
     * participants, {@code {fact:<name>}} that player's fact. Text with no placeholders stays the game's translation.
     */
    static Message words(String key, String recipient, Instance in, String about) {
        String own = DefaultPack.text(key);
        String t = own != null ? own : QuestFiles.translate(languageOf(recipient), key);
        if (t == null && own == null) t = QuestFiles.translate(null, key);
        if (t == null || t.indexOf('{') < 0) return words(key);
        String who = about != null ? about : recipient;
        return Message.raw(questgenerator.run.Text.fill(t, questgenerator.run.Text.of(in, who, who == null ? null : name(who), HytaleHost::onlineName)));
    }

    private static String languageOf(String player) {
        PlayerRef p = player == null ? null : player(player);
        return p == null ? null : p.getLanguage();
    }

    private String roleName(Instance in, String alias) {
        Node a = in.quest.aliases().get(alias);
        Binding.ThingBinding b = a == null ? null : thingOf(in, a.text("thing"));
        String role = b == null ? alias : b.npc() != null ? b.npc() : alias;
        String t = QuestFiles.translate(null, "server.npcRoles." + role + ".name");
        return t != null ? t : role.replace('_', ' ');
    }

    /** A text key to players, translated by their game; with a speaker, as "[Speaker] line". */
    void tell(Iterable<String> players, String speaker, String key) {
        tell(players, speaker, key, null, null);
    }

    /** As {@link #tell(Iterable, String, String)}, with the instance's placeholders filled for each recipient. */
    void tell(Iterable<String> players, String speaker, String key, Instance in, String about) {
        if (key == null) return;
        for (String id : players) {
            PlayerRef p = player(id);
            if (p == null) continue;
            Message m = words(key, id, in, about);
            p.sendMessage(speaker == null ? m : Message.raw("[" + speaker + "] ").insert(m));
        }
    }

    private void despawn(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        List<String> refs = new ArrayList<>();
        if (n.flag("this") && a.self() != null) refs.add(a.self());
        if (n.text("alias") != null && in.alias(n.text("alias")) != null) refs.add(in.alias(n.text("alias")));
        List<String> groups = n.ids("spawns");
        for (Map.Entry<String, String> e : in.ledger().entrySet()) {
            if (groups.contains(e.getValue())) refs.add(e.getKey());
        }
        for (String r : refs) {
            remove(r);
            plugin.engine().spawnGone(r);
        }
        log(in, "despawn: " + refs.size());
    }

    private void take(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        Binding.ThingBinding b = thingOf(in, n.text("thing"));
        long want = n.fields().get("count") instanceof Long l ? l : n.fields().get("count") instanceof Count.Whole w ? w.value() : Long.MAX_VALUE;
        for (String player : a.to()) {
            ItemContainer inv = inventory(player);
            if (inv == null || b == null) continue;
            long left = want;
            for (short s = 0; s < inv.getCapacity() && left > 0; s++) {
                ItemStack st = inv.getItemStack(s);
                if (st == null || st.isEmpty() || !matches(b, st.getItemId())) continue;
                int n2 = (int) Math.min(left, st.getQuantity());
                inv.removeItemStack(new ItemStack(st.getItemId(), n2));
                left -= n2;
            }
            log(in, "take_items " + n.text("thing") + " from " + name(player) + ": " + (want == Long.MAX_VALUE ? "all" : want - left + " of " + want));
        }
    }

    private void give(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        String kit = n.text("kit");
        if (kit == null && n.text("item") != null) {
            Quest.QuestItem qi = in.quest.items().get(n.text("item"));
            kit = qi == null ? null : qi.kit();
        }
        if (kit == null) {
            log(in, "give at " + n.pointer() + ": no kit");
            return;
        }
        for (String p : a.to()) giveKits(in, List.of(kit), p, in.quest.title());
    }

    @Override
    public void reward(Instance in, Step.Reward r, List<String> players) {
        if (r.effect() != null) {
            Double seconds = r.duration() == null ? null : (double) r.duration().seconds();
            for (String p : players) boon(in, p, r.effect(), seconds, r.strength(), source(in) + "reward", 0L, true);
            return;
        }
        for (String p : players) giveKits(in, r.kits(), p, r.reason() != null ? r.reason() : in.quest.title());
    }

    private void giveKits(Instance in, List<String> kits, String player, String reasonKey) {
        giveKits(in, kits, player, reasonKey, 0L);
    }

    /** {@code until} is 0 on the first try, or when a retried reward stops being tried. */
    private void giveKits(Instance in, List<String> kits, String player, String reasonKey, long until) {
        if (!plugin.rewardsOn(in.quest)) {
            log(in, "reward " + kits + " for " + name(player) + ": rewards are off for this quest");
            return;
        }
        if (rewards == null) {
            log(in, "reward " + kits + " for " + name(player) + ": skipped, Generous Operator isn't installed");
            String key = in.quest.fullId() + "|" + player;
            if (fullMessages.putIfAbsent(key, "told") == null) {
                PlayerRef p = player(player);
                if (p != null) p.sendMessage(Message.raw("[Quest] Rewards are off on this server (Generous Operator isn't installed)."));
            }
            return;
        }
        String reason = translateFor(player, reasonKey);
        String title = translateFor(player, in.quest.title());
        String why = reason.equals(title) ? title : title + ": " + reason;
        List<String> qualified = new ArrayList<>();
        for (String k : kits) qualified.add(k.indexOf('/') < 0 ? in.quest.mod() + "/" + k : k);
        rewards.give(qualified, player, why, in.quest.mod(), null, problem -> {
            if (problem == null) {
                log(in, "reward " + kits + " given to " + name(player));
            } else if (problem.startsWith("none") && problem.contains("world")) {
                // In another world (a dungeon, a portal on the way): tried again every few seconds, for 30 minutes
                // (playtest 2026-11-12: Beyond the Map's reward was lost this way).
                if (until == 0L) log(in, "reward " + kits + " for " + name(player) + ": " + problem + "; tried again when they're back in a world");
                laterRewards.add(new LaterReward(in, kits, player, reasonKey, until == 0L ? System.currentTimeMillis() + 30 * 60_000L : until));
            } else {
                log(in, "reward " + kits + " for " + name(player) + ": " + problem);
                PlayerRef p = player(player);
                if (p != null) p.sendMessage(Message.raw("[" + translateFor(player, in.quest.title()) + "] The reward couldn't be given: " + problem));
            }
        });
    }

    private record LaterReward(Instance in, List<String> kits, String player, String reasonKey, long until) {}

    private final List<LaterReward> laterRewards = new java.util.concurrent.CopyOnWriteArrayList<>();
    private long nextRewardTry;

    private void retryRewards() {
        if (laterRewards.isEmpty() || System.currentTimeMillis() < nextRewardTry) return;
        nextRewardTry = System.currentTimeMillis() + 5_000;
        for (LaterReward r : laterRewards) {
            if (System.currentTimeMillis() > r.until()) {
                laterRewards.remove(r);
                log(r.in(), "reward " + r.kits() + " for " + name(r.player()) + ": given up after 30 minutes");
                continue;
            }
            Pos at = entityPos(r.player());
            if (at == null) continue; // not back yet
            laterRewards.remove(r);
            giveKits(r.in(), r.kits(), r.player(), r.reasonKey(), r.until());
        }
    }

    // ---- places, routes, markers and words (Hal's Mapper's halsmapper.places) --------------------------------

    private HalsMapperPlaces halsMapper;
    private boolean halsMapperLooked;

    /** Hal's Mapper's calls, or null when it isn't installed. Looked up once it has had time to publish them. */
    HalsMapperPlaces halsMapper() {
        if (!halsMapperLooked) {
            try {
                halsMapper = HalsMapperPlaces.find();
            } catch (LinkageError e) {
                halsMapper = null;
            }
            // Asked again until it answers: Hal's Mapper publishes its API as it starts.
            halsMapperLooked = halsMapper != null || System.currentTimeMillis() - created > 120_000;
        }
        return halsMapper;
    }

    private final long created = System.currentTimeMillis();

    /** A route alias's value: {@code route:} and its nodes' positions, {@code |}-separated, in order. */
    static final String ROUTE = "route:";

    /** A search Hal's Mapper is answering for one alias. */
    private record Job(Instance in, String alias, Node node, Object handle, long since) {}

    private final List<Job> jobs = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** How many results to ask for when some may be excluded (quest-format.md 6.2, exclude). */
    static final int EXCLUDE_ASK = 8;
    static final double EXCLUDE_WITHIN = 16;
    /** The widest {@code awayFrom} radius Hal's Mapper takes (contract-places.md, section 4). */
    static final long AWAY_RADIUS_MAX = 256;

    /** Aliases already asked about ({@code <instance>|<alias>}): each is asked once, found or not. */
    private final java.util.Set<String> asked = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** QuestGenerator's own keys in a Hal's Mapper query, read here and never sent on. */
    static final String BY_MODE = "by_mode", AWAY_FROM_SPAWN = "away_from_spawn";

    /**
     * A Hal's Mapper query as this instance asks it: {@code by_mode.<mode>} merged over the rest (Easy nearer than
     * Medium), and QuestGenerator's own keys taken out.
     */
    static Map<String, Object> queryFor(Object query, String mode) {
        Map<String, Object> q = new java.util.LinkedHashMap<>();
        if (query instanceof Map<?, ?> m) m.forEach((k, v) -> q.put(String.valueOf(k), v));
        Object byMode = q.remove(BY_MODE);
        if (mode != null && byMode instanceof Map<?, ?> bm && bm.get(mode) instanceof Map<?, ?> over) over.forEach((k, v) -> q.put(String.valueOf(k), v));
        return q;
    }

    /**
     * Turns our {@code away_from_spawn} in a site query into Hal's Mapper's {@code awayFrom}:
     * applied before the limit, so the answers are the nearest outside it, where filtering afterwards could leave
     * none in a new world. Only for a search in spawn's world.
     */
    static void awayFrom(Map<String, Object> site, String world, java.util.function.Supplier<Pos> spawnOf) {
        Object away = site.remove(AWAY_FROM_SPAWN);
        if (!(away instanceof Number n) || n.doubleValue() <= 0) return;
        Pos spawn = spawnOf.get();
        if (spawn == null || !spawn.world().equals(world)) return;
        long r = Math.min(AWAY_RADIUS_MAX, Math.round(n.doubleValue()));
        Map<String, Object> pos = new java.util.LinkedHashMap<>();
        pos.put("world", spawn.world());
        pos.put("x", (long) Math.floor(spawn.x()));
        pos.put("y", (long) Math.floor(spawn.y()));
        pos.put("z", (long) Math.floor(spawn.z()));
        Map<String, Object> entry = new java.util.LinkedHashMap<>();
        entry.put("pos", pos);
        entry.put("radius", r);
        site.put("awayFrom", List.of(entry));
    }

    /** How far from the world's spawn a found site must be ({@code away_from_spawn}), or 0. */
    static double awayFromSpawn(Object query, String mode) {
        return queryFor(query, mode).get(AWAY_FROM_SPAWN) instanceof Number n ? n.doubleValue() : 0;
    }

    private void startFind(Instance in, String name, Node a) {
        HalsMapperPlaces hm = halsMapper();
        if (hm == null || !asked.add(in.id + "|" + name)) return;
        Pos from = in.starter != null ? entityPos(in.starter) : worldSpawn();
        if (from == null) from = worldSpawn();
        if (from == null) return;
        boolean excludes = a.fields().get("exclude") instanceof List<?> l && !l.isEmpty() || a.fields().get("exclude_reached") != null;
        // A site a route goes to asks for a few answers, for the next-site retry. Each one Hal's Mapper
        // checks is reachable costs a path search, and a wide search for eight ran the game out of memory
        // (2026-11-17 playtest, 23:38).
        boolean routed = in.quest.aliases().values().stream().anyMatch(r -> "route".equals(r.type()) && name.equals(r.text("to")));
        int limit = excludes ? EXCLUDE_ASK : routed ? SITE_TRIES : 1;
        Map<String, Object> site = queryFor(a.fields().get("site"), in.mode);
        // away_from_spawn goes to Hal's Mapper as awayFrom: applied before the limit, so the
        // answers are the nearest outside it, where filtering afterwards could leave none in a new world.
        awayFrom(site, from.world(), HytaleHost::worldSpawn);
        Object h;
        try {
            h = switch (String.valueOf(a.text("anchor"))) {
                case "site" -> hm.can("sites") ? hm.findSites(from.world(), from.x(), from.y(), from.z(), site, limit) : null;
                case "prefab" -> hm.can("prefabs") ? hm.findPrefabs(from.world(), from.x(), from.y(), from.z(), strings(a.fields().get("prefab")), limit) : null;
                default -> hm.can("nearest") ? hm.findNearest(from.world(), from.x(), from.y(), from.z(), map(a.fields().get("nearest")), limit) : null;
            };
        } catch (RuntimeException e) {
            log(in, "alias " + name + ": Hal's Mapper refused the search: " + e.getMessage());
            return;
        }
        if (h == null) {
            log(in, "alias " + name + ": Hal's Mapper can't answer " + a.text("anchor") + " here");
            return;
        }
        jobs.add(new Job(in, name, a, h, System.currentTimeMillis()));
        log(in, "alias " + name + ": asked Hal's Mapper (" + a.text("anchor") + ")");
    }

    private void startRoute(Instance in, String name, Node a) {
        HalsMapperPlaces hm = halsMapper();
        if (hm == null || !hm.can("route")) return;
        Pos from = where(in, a.text("from"));
        Pos to = where(in, a.text("to"));
        if (from == null || to == null) return; // tried again once both ends are known (refill)
        if (!asked.add(in.id + "|" + name)) return;
        // The alias's query, as Hal's Mapper's own hunt asks it (it was never sent before build N). A placement end
        // follows the instance's mode (easy: in sight of the arrival), unless the query says.
        Map<String, Object> query = queryFor(a.fields().get("query"), in.mode);
        if ("placement".equals(query.get("end")) && in.mode != null && List.of("easy", "medium", "hard").contains(in.mode)) query.putIfAbsent("mode", in.mode);
        Object h;
        try {
            h = hm.findRoute(from.world(), from.x(), from.y(), from.z(), to.world(), to.x(), to.y(), to.z(), query);
        } catch (RuntimeException e) {
            log(in, "alias " + name + ": Hal's Mapper refused the route: " + e.getMessage());
            return;
        }
        jobs.add(new Job(in, name, a, h, System.currentTimeMillis()));
        log(in, "alias " + name + ": asked Hal's Mapper for a route");
    }

    @Override
    public Tri fillState(Instance in, String alias) {
        return fillState(in, alias, 0);
    }

    /** A restored instance's waiting step asks Hal's Mapper again: the search before the restart is gone. */
    @Override
    public void refill(Instance in, String alias) {
        Node a = in.quest.aliases().get(alias);
        if (a == null || in.alias(alias) != null) return;
        if ("route".equals(a.type()) && "halsmapper".equals(a.text("fill"))) {
            for (String end : new String[] {a.text("from"), a.text("to")}) {
                if (end != null && !end.equals(alias)) refill(in, end);
            }
            startRoute(in, alias, a);
        } else if ("location".equals(a.type()) && List.of("site", "prefab", "nearest").contains(String.valueOf(a.text("anchor")))) {
            startFind(in, alias, a);
        } else if ("location".equals(a.type()) && "alias".equals(a.text("anchor")) && ofAlias(a) != null && !ofAlias(a).equals(alias)) {
            refill(in, ofAlias(a));
        }
    }

    /**
     * The alias an {@code anchor: alias} location is filled from: its {@code of} without a route's node
     * ({@code path.last} is {@code path}). Null when it has none.
     */
    static String ofAlias(Node a) {
        String of = a.text("of");
        if (of == null) return null;
        int dot = of.indexOf('.');
        return dot > 0 ? of.substring(0, dot) : of;
    }

    /** UNKNOWN while Hal's Mapper is asked, or while what the alias is filled from (a route's ends, its anchor) is. */
    private Tri fillState(Instance in, String alias, int depth) {
        if (in.alias(alias) != null) return Tri.TRUE;
        for (Job j : jobs) {
            if (j.in() == in && j.alias().equals(alias)) return Tri.UNKNOWN;
        }
        Node a = in.quest.aliases().get(alias);
        if (a == null || depth > 4) return Tri.FALSE;
        List<String> from = "route".equals(a.type()) && "halsmapper".equals(a.text("fill")) ? java.util.Arrays.asList(a.text("from"), a.text("to"))
                : "alias".equals(a.text("anchor")) ? java.util.Collections.singletonList(ofAlias(a)) : List.of();
        for (String f : from) {
            if (f != null && !f.equals(alias) && fillState(in, f, depth + 1) == Tri.UNKNOWN) return Tri.UNKNOWN;
        }
        return Tri.FALSE;
    }

    /** Each tick: Hal's Mapper's answers fill their aliases (and aliases anchored on them). */
    private void pollPlaces() {
        HalsMapperPlaces hm = halsMapper;
        if (hm == null || jobs.isEmpty()) return;
        for (Job j : jobs) {
            if (!j.in().running()) {
                jobs.remove(j);
                hm.cancel(j.handle());
                continue;
            }
            HalsMapperPlaces.Answer r;
            try {
                r = hm.poll(j.handle());
            } catch (RuntimeException e) {
                r = new HalsMapperPlaces.Answer("failed", List.of(), null, String.valueOf(e.getMessage()));
            }
            if (!r.done()) continue;
            jobs.remove(j);
            String value = null;
            if ("ok".equals(r.status()) && !r.found().isEmpty()) {
                if ("route".equals(j.node().type())) {
                    StringBuilder b = new StringBuilder(ROUTE);
                    for (HalsMapperPlaces.Found f : r.found()) {
                        if (b.length() > ROUTE.length()) b.append('|');
                        b.append(new Pos(f.world(), f.x(), f.y(), f.z()).text());
                    }
                    value = b.toString();
                } else {
                    List<double[]> excluded = new ArrayList<>();
                    if (j.node().fields().get("exclude") instanceof List<?> l) {
                        for (Object o : l) {
                            Pos p = where(j.in(), String.valueOf(o));
                            if (p != null) excluded.add(new double[] {p.x(), p.y(), p.z()});
                        }
                    }
                    // exclude: reached (6.2): where this player has reached places, in this instance, today or ever.
                    Object scope = j.node().fields().get("exclude_reached");
                    if (scope != null && j.in().starter != null && plugin.engine() != null) {
                        excluded.addAll(plugin.engine().reachedPlaces(j.in().quest.fullId(), j.in().starter, String.valueOf(scope), j.in().id));
                    }
                    // away_from_spawn is Hal's Mapper's awayFrom now (startFind): its answers are already outside it.
                    List<HalsMapperPlaces.Found> found = r.found();
                    HalsMapperPlaces.Found f = HalsMapperPlaces.pick(found, excluded, EXCLUDE_WITHIN);
                    if (f != null) {
                        value = siteValue(j.node(), f);
                        if (f.site() != null) sites.put(j.in().id + "|" + j.alias(), f);
                        // The next answers, for a route to this site that comes back none (as /hm hunt does).
                        List<HalsMapperPlaces.Found> rest = new ArrayList<>();
                        for (HalsMapperPlaces.Found o : found) {
                            if (o != f && rest.size() < SITE_TRIES - 1 && HalsMapperPlaces.pick(List.of(o), excluded, EXCLUDE_WITHIN) != null) rest.add(o);
                        }
                        if (!rest.isEmpty()) spares.put(j.in().id + "|" + j.alias(), rest);
                    }
                }
            }
            if (value == null) {
                log(j.in(), "alias " + j.alias() + ": Hal's Mapper found nothing (" + r.status() + (r.reason() == null ? "" : ", " + r.reason())
                        + (r.why() == null ? "" : ", " + r.why()) + ")");
                if (r.why() != null) whys.put(j.in().id + "|" + j.alias(), r.why());
                if ("route".equals(j.node().type())) nextSite(j.in(), j.alias(), j.node());
                continue;
            }
            j.in().fillAlias(j.alias(), value);
            log(j.in(), "alias " + j.alias() + " = " + value + " (Hal's Mapper)");
            starting(j.in()); // aliases anchored on it, and routes to it, can fill now
        }
    }

    /** How many sites a route tries in turn, the first included (Hal's Mapper's own hunt tries three). */
    static final int SITE_TRIES = 3;

    /** A site alias's answers not used yet ({@code <instance>|<alias>}), best first. */
    private final Map<String, List<HalsMapperPlaces.Found>> spares = new java.util.concurrent.ConcurrentHashMap<>();

    /** Hal's Mapper's {@code why} for a search that answered none ({@code <instance>|<alias>}). */
    private final Map<String, String> whys = new java.util.concurrent.ConcurrentHashMap<>();

    /** A found place as a location alias's value, its {@code offset} added. */
    private static String siteValue(Node a, HalsMapperPlaces.Found f) {
        List<Double> off = sizes(a.fields().get("offset"));
        return new Pos(f.world(), f.x() + off.get(0), f.y() + off.get(1), f.z() + off.get(2)).text();
    }

    /**
     * A route to a site came back none: its {@code to} alias takes the site search's next answer, and the route is
     * asked again. False when there's no answer left.
     */
    boolean nextSite(Instance in, String route, Node a) {
        String to = a.text("to");
        List<HalsMapperPlaces.Found> rest = to == null ? null : spares.get(in.id + "|" + to);
        Node site = to == null ? null : in.quest.aliases().get(to);
        if (rest == null || rest.isEmpty() || site == null) return false;
        HalsMapperPlaces.Found f = rest.remove(0);
        String value = siteValue(site, f);
        in.fillAlias(to, value);
        if (f.site() != null) sites.put(in.id + "|" + to, f);
        else sites.remove(in.id + "|" + to);
        log(in, "alias " + to + " = " + value + " (Hal's Mapper's next site: no route to the one before)");
        asked.remove(in.id + "|" + route);
        startRoute(in, route, a);
        return true;
    }

    /** Hal's Mapper said nothing near is mapped yet, for this alias or what it's filled from. */
    @Override
    public String gaveUpLine(Instance in, String alias) {
        return notMapped(in, alias, 0) ? NOT_MAPPED_LINE : null;
    }

    static final String NOT_MAPPED_LINE = "questgenerator.log.not_mapped";

    private boolean notMapped(Instance in, String alias, int depth) {
        if (HalsMapperPlaces.NOT_MAPPED_YET.equals(whys.get(in.id + "|" + alias))) return true;
        Node a = in.quest.aliases().get(alias);
        if (a == null || depth > 4) return false;
        List<String> from = "route".equals(a.type()) && "halsmapper".equals(a.text("fill")) ? java.util.Arrays.asList(a.text("from"), a.text("to"))
                : "alias".equals(a.text("anchor")) ? java.util.Collections.singletonList(ofAlias(a)) : List.of();
        for (String f : from) {
            if (f != null && !f.equals(alias) && notMapped(in, f, depth + 1)) return true;
        }
        return false;
    }

    /** What Hal's Mapper said about a filled alias (its site reference, for words). */
    private final Map<String, HalsMapperPlaces.Found> sites = new java.util.concurrent.ConcurrentHashMap<>();

    /** One node of a route alias: {@code first}, {@code last}, {@code next} (the first not reached yet) or a number. */
    private Pos routeNode(Instance in, String route, String value, String which) {
        String[] nodes = value.substring(ROUTE.length()).split("\\|");
        if (nodes.length == 0) return null;
        int k = switch (which) {
            case "first" -> 0;
            case "last" -> nodes.length - 1;
            case "next" -> {
                int n = 0;
                Pos me = in.starter == null ? null : entityPos(in.starter);
                for (int i = 0; i < nodes.length; i++) {
                    Pos p = Pos.parse(nodes[i]);
                    if (me != null && p != null && p.distance(new double[] {me.x(), me.y(), me.z()}) <= 6) n = Math.min(nodes.length - 1, i + 1);
                }
                int counted = coreNext(in, route);
                yield counted >= 0 ? Math.min(counted, nodes.length - 1) : Math.max(n, reachedNode.getOrDefault(in.id + "|" + route, 0));
            }
            default -> {
                try {
                    yield Math.max(0, Math.min(nodes.length - 1, Integer.parseInt(which)));
                } catch (NumberFormatException e) {
                    yield nodes.length - 1;
                }
            }
        };
        if ("next".equals(which)) reachedNode.put(in.id + "|" + route, k);
        return Pos.parse(nodes[k]);
    }

    private final Map<String, Integer> reachedNode = new java.util.concurrent.ConcurrentHashMap<>();

    /** The first node the core hasn't counted as reached on an active step's route objective, or -1 with none. */
    private static int coreNext(Instance in, String route) {
        String who = in.starter != null ? in.starter : in.participants().stream().findFirst().orElse(null);
        if (who == null) return -1;
        for (questgenerator.model.Step s : in.quest.steps()) {
            if (in.step(s.id()) != Instance.StepState.ACTIVE) continue;
            for (int k = 0; k < s.objectives().size(); k++) {
                Node o = s.objectives().get(k);
                if (!"reach".equals(o.type()) || !route.equals(o.text("route"))) continue;
                return Long.numberOfTrailingZeros(~in.routeReached(s.id(), k, who));
            }
        }
        return -1;
    }

    /** How many nodes a filled route alias has (the core ticks them off one by one, quest-format.md 7.2). */
    @Override
    public int routeNodes(Instance in, String route) {
        String v = in.alias(route);
        if (v == null || !v.startsWith(ROUTE)) return 0;
        return v.substring(ROUTE.length()).split("\\|").length;
    }

    /** Hal's Mapper's marker owner for an instance: {@code quest:<our mod id>:<quest>:<instance>}. */
    static String markerOwner(Instance in) {
        return "quest:" + HalsMapperPlaces.CALLER + ":" + in.quest.fullId().replace(':', '_') + ":" + in.id;
    }

    private void marker(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        HalsMapperPlaces hm = halsMapper();
        Pos p = where(in, n.text("alias"));
        if (!plugin.settings().markers) {
            log(in, "marker at " + n.pointer() + ": skipped, QuestMarkers is off on this server");
            return;
        }
        if (hm == null || !hm.can("markers")) {
            log(in, "marker at " + n.pointer() + ": skipped, Hal's Mapper isn't installed (the Quest Log and the tracker say where it is)");
            return;
        }
        if (p == null) {
            log(in, "marker at " + n.pointer() + ": " + n.text("alias") + " isn't known yet");
            return;
        }
        boolean exact = "exact".equals(n.text("style"));
        int radius = n.whole("radius") == null ? 32 : (int) (long) n.whole("radius");
        String owner = markerOwner(in) + ("quest_end".equals(n.text("until")) ? ":quest" : ":step:" + a.step());
        List<String> to = a.to().isEmpty() ? new ArrayList<>(in.participants()) : a.to();
        String label = translateFor(to.isEmpty() ? null : to.get(0), in.quest.title());
        String id = hm.marker(owner, to, new HalsMapperPlaces.Found(p.world(), (int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z()), null, null),
                label, exact, radius);
        log(in, "marker " + n.text("alias") + (id == null ? ": refused by Hal's Mapper" : " drawn (" + id + ")"));
    }

    private void describe(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        HalsMapperPlaces hm = halsMapper();
        Pos p = where(in, n.text("alias"));
        boolean route = n.flag("route");
        String style = hm == null ? null : hm.style(n.text("style") == null ? "riddle" : n.text("style"), route);
        if (hm == null || style == null || p == null) {
            log(in, "describe at " + n.pointer() + ": nothing said (" + (hm == null ? "no Hal's Mapper" : style == null ? "no describer here" : "the place isn't known") + ")");
            return;
        }
        HalsMapperPlaces.Found known = sites.get(in.id + "|" + n.text("alias"));
        HalsMapperPlaces.Found at = known != null ? known
                : new HalsMapperPlaces.Found(p.world(), (int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z()), null, null);
        for (String player : a.to().isEmpty() ? new ArrayList<>(in.participants()) : a.to()) {
            Pos me = route ? entityPos(player) : null;
            Object h = hm.describe(at, style, player, me == null ? null : new double[] {me.x(), me.y(), me.z()}, me == null ? null : me.world());
            words.add(new Words(in, player, h, System.currentTimeMillis()));
        }
    }

    private record Words(Instance in, String player, Object handle, long since) {}

    private final List<Words> words = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Descriptions answered since the last tick are told to their player. */
    private void tellWords() {
        HalsMapperPlaces hm = halsMapper;
        if (hm == null) return;
        for (Words w : words) {
            HalsMapperPlaces.Answer r = hm.poll(w.handle());
            if (!r.done()) continue;
            words.remove(w);
            PlayerRef p = player(w.player());
            if (r.text() != null && p != null) p.sendMessage(Message.raw("[" + translateFor(w.player(), w.in().quest.title()) + "] " + r.text()));
            else log(w.in(), "describe: nothing said (" + r.status() + ")");
        }
    }

    private void endPlaces(Instance in) {
        HalsMapperPlaces hm = halsMapper;
        for (Job j : jobs) {
            if (j.in() == in) {
                jobs.remove(j);
                if (hm != null) hm.cancel(j.handle());
            }
        }
        words.removeIf(w -> w.in() == in);
        highlights.removeIf(h -> h.in() == in);
        sites.keySet().removeIf(k -> k.startsWith(in.id + "|"));
        asked.removeIf(k -> k.startsWith(in.id + "|"));
        reachedNode.keySet().removeIf(k -> k.startsWith(in.id + "|"));
        if (hm != null) hm.removeMarkers(markerOwner(in));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private static List<String> strings(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> l) {
            for (Object x : l) out.add(String.valueOf(x));
        } else if (o != null) {
            out.add(String.valueOf(o));
        }
        return out;
    }

    // ---- boons and effects (boons.md; BuffEffects) ---------------------------------------------------------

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

    /** The start of every source id this instance gives its applications. */
    static String source(Instance in) {
        return "questgenerator:" + in.quest.fullId() + "#" + in.id + ":";
    }

    /** A quest's effect id, qualified: a bare id is the quest's own mod's ({@code "rebel"}, section 14). */
    static String effectId(Instance in, String effect) {
        return effect.indexOf('/') < 0 && effect.indexOf(':') < 0 ? in.quest.mod() + "/" + effect : effect;
    }

    private void applyEffect(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        String what = n.flag("ends_with_step") && a.step() != null ? "step:" + a.step() : n.flag("ends_with_quest") ? "quest" : "keep";
        Double seconds = n.fields().get("duration") instanceof questgenerator.model.Duration d ? (double) d.seconds() : null;
        Double strength = n.fields().get("strength") instanceof Number x ? x.doubleValue() : null;
        for (String p : a.to().isEmpty() ? in.participants() : a.to()) {
            boon(in, p, n.text("effect"), seconds, strength, source(in) + what, 0L, false);
        }
    }

    private void removeEffect(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        String effect = n.text("effect") == null ? null : effectId(in, n.text("effect"));
        List<String> to = a.to().isEmpty() ? new ArrayList<>(in.participants()) : a.to();
        laterEffects.removeIf(l -> l.in() == in && (effect == null || effect.equals(l.effect())));
        Boons b = boons();
        if (b == null) {
            log(in, "remove_effect at " + n.pointer() + ": skipped, BuffEffects isn't installed");
            return;
        }
        int k = 0;
        for (String p : to) k += b.remove(p, source(in), effect);
        log(in, "remove_effect: " + k + " taken off");
    }

    private void cureEffects(Action a) {
        Instance in = a.instance();
        Node n = a.action();
        Boons b = boons();
        if (b == null) {
            log(in, "cure_effects at " + n.pointer() + ": skipped, BuffEffects isn't installed");
            return;
        }
        List<String> effects = new ArrayList<>();
        if (n.fields().get("effects") instanceof List<?> l) {
            for (Object o : l) effects.add(effectId(in, String.valueOf(o)));
        }
        List<String> tags = new ArrayList<>();
        if (n.fields().get("tags") instanceof List<?> l) {
            for (Object o : l) tags.add(String.valueOf(o));
        }
        int k = 0;
        for (String p : a.to().isEmpty() ? in.participants() : a.to()) k += b.cure(p, tags, effects);
        log(in, "cure_effects " + tags + effects + ": " + k + " cured");
    }

    @Override
    public void stepEnded(Instance in, String step) {
        takeOff(in, source(in) + "step:" + step, null);
        HalsMapperPlaces hm = halsMapper();
        if (hm != null) hm.removeMarkers(markerOwner(in) + ":step:" + step);
        highlights.removeIf(h -> h.in() == in && step.equals(h.step()));
    }

    /** A {@code highlight} (quest-format.md 8): its place, who sees it, its effect, and the step it ends with (null: the quest). */
    private record Highlight(Instance in, String alias, List<String> players, String effect, String step) {}

    private final List<Highlight> highlights = new java.util.concurrent.CopyOnWriteArrayList<>();
    private long glowTicks;

    /** Every 2 s: each highlight glows for its players within 48 blocks (a route's {@code .next} moves on). */
    private void glow() {
        if (highlights.isEmpty() || glowTicks++ % 2 != 0) return;
        for (Highlight h : highlights) {
            if (!h.in().running()) {
                highlights.remove(h);
                continue;
            }
            Pos p = where(h.in(), h.alias());
            if (p == null) continue;
            for (String player : h.players()) {
                Pos me = entityPos(player);
                if (me == null || !me.world().equals(p.world()) || p.distance(new double[] {me.x(), me.y(), me.z()}) > Glows.SEEN_WITHIN) continue;
                Glows.at(player, p.x() + 0.5, p.y() + 1, p.z() + 0.5, h.effect());
            }
        }
    }

    private void takeOff(Instance in, String prefix, String effect) {
        laterEffects.removeIf(l -> l.in() == in && l.source().startsWith(prefix));
        Boons b = boons();
        if (b == null) return;
        java.util.Set<String> who = new java.util.LinkedHashSet<>(in.participants());
        if (in.starter != null) who.add(in.starter);
        int k = 0;
        for (String p : who) {
            if (player(p) != null) k += b.remove(p, prefix, effect);
        }
        if (k > 0) log(in, "effects taken off (" + prefix.substring(source(in).length()) + "): " + k);
    }

    /**
     * Applies a boon or a quest's effect to one player. Someone offline (or between worlds) gets it when they're
     * back (quest-format.md 8: offline players get it at their next login), within a day.
     */
    private void boon(Instance in, String player, String effect, Double seconds, Double strength, String sourceId, long until, boolean reward) {
        String id = effectId(in, effect);
        Boons b = boons();
        String label = (reward ? "boon " : "effect ") + id + " for " + name(player);
        if (b == null) {
            log(in, label + ": skipped, BuffEffects isn't installed");
            return;
        }
        if (reward && !plugin.rewardsOn(in.quest)) {
            log(in, label + ": rewards are off for this quest");
            return;
        }
        if (entityPos(player) == null) {
            if (until == 0L) log(in, label + ": given when they're back in a world");
            laterEffects.add(new LaterEffect(in, player, id, seconds, strength, sourceId, until == 0L ? System.currentTimeMillis() + 86_400_000L : until, reward));
            return;
        }
        String why;
        try {
            why = b.apply(player, id, seconds, strength, sourceId);
        } catch (RuntimeException | LinkageError e) {
            why = "failed: " + e;
        }
        if (why == null) {
            log(in, label + " applied");
        } else {
            log(in, label + ": " + why);
            PlayerRef p = player(player);
            if (reward && p != null) p.sendMessage(Message.raw("[" + translateFor(player, in.quest.title()) + "] The boon couldn't be given: " + why));
        }
    }

    private record LaterEffect(Instance in, String player, String effect, Double seconds, Double strength, String source, long until, boolean reward) {}

    private final List<LaterEffect> laterEffects = new java.util.concurrent.CopyOnWriteArrayList<>();

    private void retryEffects() {
        for (LaterEffect l : laterEffects) {
            if (System.currentTimeMillis() > l.until()) {
                laterEffects.remove(l);
                log(l.in(), "effect " + l.effect() + " for " + name(l.player()) + ": given up after a day");
                continue;
            }
            if (entityPos(l.player()) == null) continue;
            laterEffects.remove(l);
            boon(l.in(), l.player(), l.effect(), l.seconds(), l.strength(), l.source(), l.until(), l.reward());
        }
    }

    static String translateFor(String player, String key) {
        if (key == null) return "";
        PlayerRef p = player(player);
        String t = QuestFiles.translate(p == null ? null : p.getLanguage(), key);
        if (t == null) t = QuestFiles.translate(null, key);
        return t == null ? key : t;
    }

    // ---- text ---------------------------------------------------------------------------------------------

    @Override
    public List<String> phrases(Instance in, String player, String textKey) {
        List<String> out = new ArrayList<>();
        PlayerRef p = player(player);
        String mine = QuestFiles.translate(p == null ? null : p.getLanguage(), textKey);
        String base = QuestFiles.translate(null, textKey);
        if (mine != null) out.add(mine);
        if (base != null && !base.equals(mine)) out.add(base);
        if (out.isEmpty()) out.add(textKey);
        return out;
    }

    @Override
    public String text(String player, String textKey) {
        return translateFor(player, textKey);
    }

    @Override
    public String itemOf(Instance in, String thing) {
        Binding.ThingBinding b = thingOf(in, thing);
        return b == null ? null : b.item();
    }

    @Override
    public void journal(Instance in, String player, String textKey) {
        PlayerRef p = player(player);
        if (p != null) p.sendMessage(Message.raw("[" + translateFor(player, in.quest.title()) + "] ").insert(words(textKey, player, in, player)));
    }

    @Override
    public void log(Instance in, String line) {
        plugin.questLog((in == null ? "" : in.quest.fullId() + " #" + in.id + ": ") + line);
    }
}
