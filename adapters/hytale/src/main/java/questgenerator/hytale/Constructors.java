package questgenerator.hytale;

import questgenerator.run.Pos;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import com.hypixel.hytale.server.npc.NPCPlugin;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.joml.Vector3i;
import questgenerator.construct.Compiler;
import questgenerator.construct.Session;
import questgenerator.construct.Template;
import questgenerator.construct.Words;
import questgenerator.hytale.window.ConstructorWindow;
import questgenerator.json.Json;
import questgenerator.load.ContentLoader;
import questgenerator.load.ModContent;
import questgenerator.run.Engine;
import questgenerator.run.Instance;

/**
 * The quest constructor on Hytale (constructor.md): one window and one draft per author, kept while the server runs,
 * so closing the window (or "the next NPC I use") doesn't lose the draft. It answers the window's questions about
 * the game, runs Try it as a test instance, and writes Save into the {@code default} pack.
 */
final class Constructors {
    static final String PERMISSION = "hledjolf.questgenerator.constructor";
    /** Our own templates' order in the window; any mod's others follow, by full id. */
    static final List<String> OWN_ORDER = List.of("scavenge", "errand", "epic");

    private final QuestGeneratorPlugin plugin;
    private final Map<String, ConstructorWindow> windows = new ConcurrentHashMap<>();
    /** Authors waiting to use an NPC for "the next NPC I use". */
    private final Set<String> awaitingNpc = ConcurrentHashMap.newKeySet();
    /** Each author's test quest (its full id), while it runs. */
    private final Map<String, String> trying = new ConcurrentHashMap<>();

    // ---- tests across a restart (constructor.md 6) --------------------------------------------------------

    /** Where each author's test quest is kept while it runs: {@code <data>/tests/<player>.json}. */
    private java.nio.file.Path testFile(String player) {
        return plugin.getDataDirectory().resolve("tests").resolve(player + ".json");
    }

    private void keepTest(String player, String full, Compiler.Compiled c) {
        try {
            java.nio.file.Files.createDirectories(testFile(player).getParent());
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("quest", full);
            m.put("file", c.quest());
            m.put("texts", new java.util.TreeMap<>(c.texts()));
            java.nio.file.Files.writeString(testFile(player), Json.write(m) + "\n", StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            plugin.warn("Couldn't keep the test for after a restart: " + e.getMessage());
        }
    }

    private void dropTest(String player) {
        try {
            java.nio.file.Files.deleteIfExists(testFile(player));
        } catch (IOException ignored) {
            // Discarded at the next boot anyway: its instance isn't restored once untouched.
        }
    }

    /**
     * Adds every kept test quest to an engine before its save is restored (boot and reload), so the tests carry
     * on; the engine discards one untouched for 7 days, and then its file goes too.
     */
    @SuppressWarnings("unchecked")
    List<String> addTests(Engine e) {
        List<String> out = new ArrayList<>();
        java.nio.file.Path dir = plugin.getDataDirectory().resolve("tests");
        if (!java.nio.file.Files.isDirectory(dir)) return out;
        try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.list(dir)) {
            for (java.nio.file.Path f : files.filter(p -> p.toString().endsWith(".json")).toList()) {
                String player = f.getFileName().toString().replace(".json", "");
                try {
                    Map<String, Object> m = Json.parseObject(java.nio.file.Files.readString(f, StandardCharsets.UTF_8));
                    String full = String.valueOf(m.get("quest"));
                    Map<String, Object> quest = (Map<String, Object>) m.get("file");
                    String id = String.valueOf(quest.get("id"));
                    if (m.get("texts") instanceof Map<?, ?> t) {
                        Map<String, String> texts = new java.util.HashMap<>();
                        t.forEach((k, v) -> texts.put(String.valueOf(k), String.valueOf(v)));
                        DefaultPack.putTexts(texts);
                    }
                    ModContent mc = ContentLoader.load(Compiler.MOD, Map.of("quests/" + id + ".json", Json.write(quest)), QuestFiles.LOOKUPS);
                    if (mc.anyRefused()) {
                        out.add("test of " + player + " not kept: " + mc.describe());
                        dropTest(player);
                        continue;
                    }
                    e.remove(full);
                    e.add(mc);
                    trying.put(player, full);
                    out.add("test " + full + " of " + HytaleHost.nameOf(player) + " kept across the restart");
                } catch (IOException | RuntimeException ex) {
                    out.add("test file " + f.getFileName() + " unreadable: " + ex.getMessage());
                }
            }
        } catch (IOException ex) {
            out.add("tests folder unreadable: " + ex.getMessage());
        }
        return out;
    }

    /** After a restore: a kept test the engine discarded (untouched for 7 days) loses its quest and file too. */
    void tidyTests(Engine e) {
        for (Map.Entry<String, String> t : Map.copyOf(trying).entrySet()) {
            boolean runs = e.running().stream().anyMatch(in -> in.test && in.quest.fullId().equals(t.getValue()));
            if (runs) continue;
            trying.remove(t.getKey());
            e.remove(t.getValue());
            dropTest(t.getKey());
        }
    }
    /** Every loaded mod's templates (their {@code questgenerator.templates} sidecars), read at boot and on reload. */
    private volatile List<Template> templates = List.of();

    Constructors(QuestGeneratorPlugin plugin) {
        this.plugin = plugin;
    }

    /** Words from QuestGenerator's language file, and game ids' names. */
    static final Words WORDS = new Words() {
        @Override
        public String say(String key, Object... args) {
            String t = QuestFiles.translate(null, key);
            return Words.fill(t == null ? key : t, args);
        }

        @Override
        public String item(String id) {
            String t = id == null ? null : QuestFiles.translate(null, "server.items." + id + ".name");
            return t != null ? t : id == null ? "?" : id.replace('_', ' ');
        }

        @Override
        public String npc(String id) {
            String t = id == null ? null : QuestFiles.translate(null, "server.npcRoles." + id + ".name");
            return t != null ? t : id == null ? "?" : id.replace('_', ' ');
        }

        @Override
        public String block(String id) {
            return item(id);
        }
    };

    /** What the game knows: items, roles, blocks, and the kits QuestGenerator ships. */
    static final Session.Catalog CATALOG = new Session.Catalog() {
        @Override
        public Boolean item(String id) {
            try {
                return Item.getAssetMap().getAsset(id) != null;
            } catch (RuntimeException e) {
                return null;
            }
        }

        @Override
        public Boolean npc(String id) {
            NPCPlugin np = NPCPlugin.get();
            return np == null ? null : np.hasRoleName(id);
        }

        @Override
        public Boolean block(String id) {
            return Blocks.exists(id);
        }

        /** Generous Operator's kits, the server's own ({@code default}) first; ours when it can't say. */
        @Override
        public List<String> kits() {
            Rewards r = Rewards.current();
            List<Rewards.Kit> all = r == null ? List.of() : r.kits();
            if (all.isEmpty()) return ownKits();
            List<String> out = new ArrayList<>();
            for (Rewards.Kit k : all) {
                if (Compiler.MOD.equals(k.source())) out.add(k.id());
            }
            for (Rewards.Kit k : all) {
                if (!Compiler.MOD.equals(k.source())) out.add(k.id());
            }
            out.addAll(boons());
            return out;
        }

        /** BuffEffects' boons, listed beside the kits as {@code boon:<effect>} (boons.md 5). */
        private List<String> boons() {
            QuestGeneratorPlugin pl = QuestGeneratorPlugin.instance();
            HytaleHost h = pl == null ? null : pl.host();
            Boons b = h == null ? null : h.boons();
            List<String> out = new ArrayList<>();
            if (b != null) {
                for (String e : b.boons()) out.add(Compiler.BOON + e);
            }
            return out;
        }

        @Override
        public String rewardCheck(String kit) {
            Rewards r = Rewards.current();
            return r == null ? null : r.check(kit, null, Compiler.MOD);
        }

        @Override
        public String rewardSize(String kit, long zone, String band) {
            Rewards r = Rewards.current();
            return r == null ? null : r.size(kit, Compiler.MOD, zone, band);
        }

        @Override
        public Double boonSteps(String effect) {
            QuestGeneratorPlugin pl = QuestGeneratorPlugin.instance();
            HytaleHost h = pl == null ? null : pl.host();
            Boons b = h == null ? null : h.boons();
            return b == null ? null : b.steps(effect);
        }

        @Override
        public String kitName(String kit) {
            Rewards.Kit k = kit(kit);
            return k == null ? null : k.name();
        }

        /** constructor.md 8: the picker's zone, holiday, milestone and lesson rules (Generous Operator's check apart). */
        @Override
        public String kitUnfit(String kit, long zone, String band, String occasion) {
            Rewards r = Rewards.current();
            Rewards.Kit k = kit(kit);
            if (r == null || k == null) return null;
            if (k.occasion() != null && !k.occasion().equals(occasion)) return WORDS.say("questgenerator.constructor.unfit.holiday", k.occasion());
            if ("Milestones".equalsIgnoreCase(String.valueOf(k.group()))) return WORDS.say("questgenerator.constructor.unfit.milestone");
            // Another quest pack's lesson kit: its mod has a quest with the kit's own name.
            int slash = kit.indexOf('/');
            QuestGeneratorPlugin pl = QuestGeneratorPlugin.instance();
            if (slash > 0 && !Compiler.MOD.equals(k.source()) && pl != null && pl.engine() != null && pl.engine().quest(kit) != null) {
                return WORDS.say("questgenerator.constructor.unfit.lesson", kit.substring(0, slash));
            }
            Integer z = r.zone(kit, Compiler.MOD);
            long most = zone + ("hard".equals(band) || "boss".equals(band) ? 1 : 0);
            if (z != null && z > most) return WORDS.say("questgenerator.constructor.unfit.zone", z, zone);
            return null;
        }

        private Rewards.Kit kit(String id) {
            Rewards r = Rewards.current();
            if (r == null || id == null) return null;
            for (Rewards.Kit k : r.kits()) {
                if (k.id().equals(id)) return k;
            }
            return null;
        }

        @Override
        public String kitSource(String kit) {
            Rewards r = Rewards.current();
            if (r == null) return null;
            for (Rewards.Kit k : r.kits()) {
                if (k.id().equals(kit)) return k.source();
            }
            return null;
        }
    };

    private static volatile List<String> kits;

    /** The kits in QuestGenerator's own Generous Operator catalog, qualified. */
    static List<String> ownKits() {
        if (kits != null) return kits;
        List<String> out = new ArrayList<>();
        try (InputStream in = Constructors.class.getResourceAsStream("/generousoperator/catalog.json")) {
            if (in != null) {
                Map<String, Object> c = Json.parseObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                String mod = c.get("mod") instanceof Map<?, ?> m ? String.valueOf(m.get("id")) : "Hledjolf:QuestGenerator";
                if (c.get("kits") instanceof List<?> l) {
                    for (Object o : l) {
                        if (o instanceof Map<?, ?> k) out.add(mod + "/" + k.get("id"));
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // no kits to list; a typed kit id still works
        }
        kits = List.copyOf(out);
        return kits;
    }

    /** The templates offered: every loaded mod's, QuestGenerator's own first. */
    List<Template> templates() {
        return templates;
    }

    /** Replaces the templates (boot and reload); windows opened from now on offer these. */
    void setTemplates(List<Template> ts) {
        templates = List.copyOf(ts);
    }

    /**
     * Every {@code questgenerator.templates} file among the mods' sidecars, each as {@code <mod>/<id>}: a file that
     * doesn't read (a version this build can't read, a bad step kind) is logged and skipped, and a second template
     * with the same full id is an error, logged, and the first kept. QuestGenerator's own come first, in
     * {@link #OWN_ORDER}; the others by full id.
     */
    static List<Template> readTemplates(List<QuestFiles.Found> found, java.util.function.Consumer<String> warn) {
        Map<String, Template> byId = new java.util.TreeMap<>();
        for (QuestFiles.Found f : found) {
            for (Map.Entry<String, String> file : f.files().entrySet()) {
                if (!file.getValue().contains(Template.FORMAT)) continue;
                Object format;
                try {
                    format = questgenerator.json.Json.parseObject(file.getValue()).get("format");
                } catch (RuntimeException e) {
                    continue; // not JSON: the quest loader says so
                }
                if (!Template.FORMAT.equals(format)) continue;
                try {
                    Template t = Template.read(f.mod(), file.getValue());
                    if (byId.containsKey(t.fullId())) warn.accept(f.where() + ": " + file.getKey() + ": a second template " + t.fullId() + " (the first is kept)");
                    else byId.put(t.fullId(), t);
                } catch (IllegalArgumentException e) {
                    warn.accept(f.where() + ": " + file.getKey() + ": the template can't be read (" + e.getMessage() + "), so it's left out");
                }
            }
        }
        List<Template> out = new ArrayList<>();
        for (String id : OWN_ORDER) {
            Template t = byId.remove(Template.OWN + "/" + id);
            if (t != null) out.add(t);
        }
        out.addAll(byId.values());
        return out;
    }

    /** The mods installed, by id (templates' needs, unless and mode_requires). */
    static Set<String> installedMods() {
        Set<String> out = new java.util.TreeSet<>();
        try {
            for (com.hypixel.hytale.server.core.plugin.PluginBase p : com.hypixel.hytale.server.core.plugin.PluginManager.get().getPlugins()) {
                out.add(p.getIdentifier().toString());
            }
            com.hypixel.hytale.server.core.asset.AssetModule am = com.hypixel.hytale.server.core.asset.AssetModule.get();
            if (am != null) {
                for (com.hypixel.hytale.assetstore.AssetPack pack : am.getAssetPacks()) {
                    if (pack.getName() != null) out.add(pack.getName());
                }
            }
        } catch (RuntimeException e) {
            // what's listed so far
        }
        return out;
    }

    /** Opens the constructor for an author, on a default-pack quest if given. Returns null when it opened, or why not. */
    String open(String player, String questId) {
        PlayerRef p = HytaleHost.player(player);
        if (p == null) return "You aren't online.";
        awaitingNpc.remove(player);
        ConstructorWindow w = windows.computeIfAbsent(player, this::window);
        if (questId != null) {
            String why = plugin.onWorldAndWait(() -> w.openQuest(questId));
            if (why != null) return why;
        }
        return ConstructorPage.open(p, w, this) ? null : "You aren't in a world.";
    }

    private ConstructorWindow window(String player) {
        Session s = new Session(new Session.Context(templates(), "hytale", WORDS, CATALOG, QuestFiles.LOOKUPS, mapper(),
                DefaultPack.ids(plugin.getDataDirectory()), installedMods()));
        return new ConstructorWindow(s, new Env(player));
    }

    /** Whether Hal's Mapper can answer places (its prefabs, sites and nearest pick buttons). */
    boolean mapper() {
        HytaleHost h = plugin.host();
        return h != null && h.halsMapper() != null;
    }

    // ---- the area glow (constructor.md 3, "Area around here": its edge glows for 60 s after the window closes, and
    // again each time it's reopened and closed; a window hides the world, 2026-11-16 playtest s7.6)

    /** How long the edge glows after the window closes. */
    static final long GLOW_MILLIS = 60_000;
    private final Map<String, ConstructorPage> pages = new ConcurrentHashMap<>();
    /** When each author's glow ends, set when their window is first seen closed. */
    private final Map<String, Long> glowUntil = new ConcurrentHashMap<>();
    private long glowTicks;

    /** The page now open for an author (the latest one). */
    void opened(String player, ConstructorPage page) {
        pages.put(player, page);
        glowUntil.remove(player);
    }

    /** Every 2 s: for 60 s after an author's window closes, its areas around a picked place glow at their edge, for them alone. */
    void glowTick() {
        if (pages.isEmpty() || glowTicks++ % 2 != 0) return;
        long now = System.currentTimeMillis();
        for (Map.Entry<String, ConstructorPage> e : pages.entrySet()) {
            if (!e.getValue().isClosed()) continue;
            long until = glowUntil.computeIfAbsent(e.getKey(), k -> now + GLOW_MILLIS);
            if (now > until) {
                pages.remove(e.getKey(), e.getValue());
                glowUntil.remove(e.getKey());
                continue;
            }
            ConstructorWindow w = windows.get(e.getKey());
            if (w == null) continue;
            for (double[] ring : areas(w.session().draft())) Glows.ring(e.getKey(), ring[0], ring[1], ring[2], ring[3]);
        }
    }

    /** The draft's areas whose centre is a picked place: {@code x, y, z, radius} each. */
    static List<double[]> areas(Map<String, Object> d) {
        List<double[]> out = new ArrayList<>();
        if (d == null) return out; // no draft open yet (the window shows the templates): nothing to glow
        Map<String, Object> places = questgenerator.construct.Draft.places(d);
        for (Map<String, Object> s : questgenerator.construct.Draft.steps(d)) {
            for (Object v : s.values()) {
                if (!(v instanceof Map<?, ?> area) || !(area.get("centre") instanceof Map<?, ?> c) || !"here".equals(c.get("from"))) continue;
                if (!(places.get(String.valueOf(c.get("place"))) instanceof Map<?, ?> p) || !(p.get("at") instanceof List<?> at) || at.size() != 3) continue;
                double r = area.get("radius") instanceof Number n ? n.doubleValue() : 24;
                out.add(new double[] {num(at.get(0)), num(at.get(1)), num(at.get(2)), r});
            }
        }
        return out;
    }

    private static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    /** An author used an NPC: if they were picking one, it fills the field and the window comes back. */
    boolean used(String player, String role) {
        if (role == null || !awaitingNpc.remove(player)) return false;
        ConstructorWindow w = windows.get(player);
        PlayerRef p = HytaleHost.player(player);
        if (w == null || p == null) return true;
        w.npcPicked(role);
        ConstructorPage.open(p, w, this);
        return true;
    }

    /** Whether the page should close after this event (it's waiting for an NPC). */
    boolean closing(String player) {
        return awaitingNpc.contains(player);
    }

    /**
     * A test's author left. Leaving isn't a Stop (constructor.md 6, 2026-11-16 playtest s7.5: quitting a single-player
     * game is a leave and a restart at once): the test is kept, paused (the engine's {@code playerLeft} stops its
     * timers and its time limit), until they're back. Stop, Try it again, or 7 days untouched still end it.
     */
    void left(String player) {
        awaitingNpc.remove(player);
        String q = trying.get(player);
        if (q != null) plugin.questLog("constructor: " + HytaleHost.nameOf(player) + " left; test " + q + " kept, paused until they're back");
        // A finished test's opened chests are only remembered until a restart, so they're put back now, as before.
        putBack(player);
    }

    /** Puts back the opened chests an author's finished tests left. */
    private int putBack(String player) {
        int n = plugin.director() == null ? 0 : plugin.director().clearLeftovers(player);
        if (n > 0) plugin.questLog("constructor: " + HytaleHost.nameOf(player) + "'s finished test: " + n + " opened chest(s) put back");
        return n;
    }

    /**
     * At boot: every template reads, starts a valid draft, and its window draws through Hytale's UI builders.
     * Returns a line for {@code quests.log}; throws when something is broken, so it shows at boot.
     */
    String selfCheck() {
        List<Template> ts = templates();
        for (String own : OWN_ORDER) {
            boolean found = ts.stream().anyMatch(t -> t.fullId().equals(Template.OWN + "/" + own));
            if (!found) throw new IllegalStateException("QuestGenerator's own " + own + " template didn't read");
        }
        int commands = 0;
        Set<String> mods = installedMods();
        for (Template t : ts) {
            Session s = new Session(new Session.Context(ts, "hytale", WORDS, CATALOG, QuestFiles.LOOKUPS, mapper(), Set.of(), mods));
            if (s.newDraft(t.fullId(), null) instanceof Session.Refused r) throw new IllegalStateException(t.fullId() + ": " + r.message());
            ConstructorWindow w = new ConstructorWindow(s, new ConstructorWindow.Env() {
                public ConstructorWindow.Where here() { return null; }
                public String heldItem() { return null; }
                public ConstructorWindow.Looked lookedAt() { return null; }
                public void awaitNpc() {}
                public String tryIt(Compiler.Compiled c, String mode) { return ""; }
                public String stopTry() { return null; }
                public boolean trying() { return false; }
                public String save(Session.Saved saved) { return ""; }
                public Set<String> savedIds() { return Set.of(); }
                public Map<String, Object> savedDraft(String id) { return null; }
            });
            w.onEvent("section", Map.of("N", "1"));
            commands += UiTranslate.translateCounts(w.open())[0];
        }
        List<String> ids = new ArrayList<>();
        for (Template t : ts) ids.add(t.fullId());
        return ts.size() + " templates (" + String.join(", ", ids) + "), " + commands + " UI commands";
    }

    void warn(String s) {
        plugin.warn(s);
    }

    QuestGeneratorPlugin plugin() {
        return plugin;
    }

    /** One author's answers to the window. */
    private final class Env implements ConstructorWindow.Env {
        final String player;

        Env(String player) {
            this.player = player;
        }

        @Override
        public ConstructorWindow.Where here() {
            Pos p = HytaleHost.posOf(player);
            return p == null ? null : new ConstructorWindow.Where(p.world(), p.x(), p.y(), p.z());
        }

        @Override
        public String heldItem() {
            PlayerRef p = HytaleHost.player(player);
            Ref<EntityStore> ref = p == null ? null : p.getReference();
            if (ref == null || !ref.isValid()) return null;
            try {
                ItemStack hand = InventoryComponent.getItemInHand(ref.getStore(), ref);
                return hand == null || hand.isEmpty() ? null : hand.getItemId();
            } catch (RuntimeException e) {
                return null;
            }
        }

        @Override
        public ConstructorWindow.Looked lookedAt() {
            PlayerRef p = HytaleHost.player(player);
            Ref<EntityStore> ref = p == null ? null : p.getReference();
            if (ref == null || !ref.isValid()) return null;
            try {
                Store<EntityStore> store = ref.getStore();
                World w = store.getExternalData().getWorld();
                Vector3i at = TargetUtil.getTargetBlock(ref, 10.0, store);
                if (at == null) return null;
                String id = Blocks.get(w, at.x, at.y, at.z);
                if (id == null || Blocks.EMPTY.equals(id)) return null;
                return new ConstructorWindow.Looked(id, new ConstructorWindow.Where(w.getName(), at.x, at.y, at.z));
            } catch (RuntimeException e) {
                return null;
            }
        }

        @Override
        public void awaitNpc() {
            awaitingNpc.add(player);
            PlayerRef p = HytaleHost.player(player);
            if (p != null) {
                p.sendMessage(com.hypixel.hytale.server.core.Message.raw(
                        "[Quest constructor] Use (F) the NPC you want; the constructor comes back with it. (/quest construct reopens it without picking.)"));
            }
        }

        @Override
        public String tryIt(Compiler.Compiled c, String mode) {
            Engine e = plugin.engine();
            if (e == null) return "QuestGenerator is still starting.";
            String id = String.valueOf(c.quest().get("id"));
            String full = Compiler.MOD + "/" + id;
            ModContent mc = ContentLoader.load(Compiler.MOD, Map.of("quests/" + id + ".json", Json.write(c.quest())), QuestFiles.LOOKUPS);
            if (mc.anyRefused()) return "The test quest was refused: " + mc.describe();
            String old = trying.remove(player);
            if (old != null) e.remove(old);
            putBack(player);
            DefaultPack.putTexts(c.texts());
            e.remove(full);
            e.add(mc);
            Instance in;
            try {
                in = e.startTest(full, player, mode);
            } catch (RuntimeException ex) {
                return "Couldn't start the test: " + ex.getMessage();
            }
            if (in == null) return "The test is already running.";
            trying.put(player, full);
            keepTest(player, full, c);
            plugin.questLog("constructor: " + HytaleHost.nameOf(player) + " is trying " + full + (mode == null ? "" : " (" + mode + ")"));
            return "Trying it" + (mode == null ? "" : " in " + mode) + ": close this window and play. No rewards are given; Stop cleans everything up.";
        }

        @Override
        public String stopTry() {
            String q = trying.remove(player);
            dropTest(player);
            Engine e = plugin.engine();
            int chests = putBack(player);
            if ((q == null || e == null) && chests > 0) return "Cleaned up: the opened chest from your last test is put back.";
            if (q == null || e == null) return null;
            e.remove(q);
            plugin.questLog("constructor: " + HytaleHost.nameOf(player) + " stopped " + q);
            return "Stopped, and cleaned up: hidden items removed, placed blocks put back.";
        }

        @Override
        public boolean trying() {
            String q = trying.get(player);
            Engine e = plugin.engine();
            if (q == null || e == null) return false;
            for (Instance in : e.running()) {
                if (in.quest.fullId().equals(q)) return true;
            }
            // It finished by itself: take the test quest out again.
            trying.remove(player);
            dropTest(player);
            e.remove(q);
            return false;
        }

        @Override
        public String save(Session.Saved s) {
            try {
                DefaultPack.write(plugin.getDataDirectory(), s);
            } catch (IOException ex) {
                return "Couldn't save: " + ex.getMessage();
            }
            plugin.questLog("constructor: " + HytaleHost.nameOf(player) + " saved default/" + s.id());
            String reloaded = plugin.reload();
            return "Saved as default/" + s.id() + ". " + reloaded + " Start it with /quest start default/" + s.id() + " or from the Quest Log.";
        }

        @Override
        public Set<String> savedIds() {
            return DefaultPack.ids(plugin.getDataDirectory());
        }

        @Override
        public Map<String, Object> savedDraft(String id) {
            return DefaultPack.draft(plugin.getDataDirectory(), id);
        }
    }
}
