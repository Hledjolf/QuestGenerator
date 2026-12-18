package questgenerator.hytale;

import com.hypixel.hytale.server.core.modules.i18n.I18nModule;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.PluginBase;
import com.hypixel.hytale.server.core.plugin.PluginManager;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import questgenerator.load.ContentLoader;
import questgenerator.load.Lookups;
import questgenerator.load.ModContent;

/**
 * Finds the quest sidecars: every {@code questgenerator/**.json} inside each loaded mod's
 * jar (or unpacked folder), loaded as that mod's content. A server owner's files in
 * {@code <data>/overrides/<Group>_<Name>/} replace or disable that mod's quests, givers, dialogues, bindings and
 * templates by id ({@link questgenerator.load.Overrides}); they never add new ones. A mod whose files don't read is
 * logged and left out; it never stops the others.
 */
final class QuestFiles {
    static final String DIR = "questgenerator/";

    private QuestFiles() {
    }

    /** What one mod shipped, before loading. */
    record Found(String mod, String where, Map<String, String> files) {
    }

    /** Every mod's files, in plugin order, with the server's overrides applied. */
    static List<Found> find(Path dataDir, Consumer<String> warn) {
        return find(dataDir, warn, warn);
    }

    /** As above; {@code log} hears what each override did. */
    static List<Found> find(Path dataDir, Consumer<String> warn, Consumer<String> log) {
        List<Found> out = new ArrayList<>();
        for (PluginBase p : PluginManager.get().getPlugins()) {
            if (!(p instanceof JavaPlugin jp) || jp.getFile() == null) continue;
            String mod = p.getIdentifier().toString();
            Map<String, String> files = new TreeMap<>();
            try {
                read(jp.getFile(), files);
            } catch (IOException e) {
                warn.accept("Can't read the quests in " + jp.getFile().getFileName() + ": " + e.getMessage());
                continue;
            }
            int overridden = overrides(dataDir, mod, version(p.getManifest()), files, warn, log);
            if (!files.isEmpty()) {
                out.add(new Found(mod, jp.getFile().getFileName() + (overridden > 0 ? " (+" + overridden + " from overrides)" : ""), files));
            }
        }
        // Quest packs that are only data (2026-11-14: HytaleTutorial): an asset pack with a manifest and no code is
        // no Java plugin, so its files are read from the pack itself. A plugin's own asset pack was read above.
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Found f : out) seen.add(f.mod().toLowerCase(java.util.Locale.ROOT));
        try {
            com.hypixel.hytale.server.core.asset.AssetModule am = com.hypixel.hytale.server.core.asset.AssetModule.get();
            if (am != null) {
                for (com.hypixel.hytale.assetstore.AssetPack pack : am.getAssetPacks()) {
                    String mod = pack.getName();
                    if (mod == null || pack.getRoot() == null || !seen.add(mod.toLowerCase(java.util.Locale.ROOT))) continue;
                    Map<String, String> files = new TreeMap<>();
                    try {
                        read(pack.getRoot(), files);
                    } catch (IOException | RuntimeException e) {
                        warn.accept("Can't read the quests in the pack " + mod + ": " + e.getMessage());
                        continue;
                    }
                    int overridden = overrides(dataDir, mod, version(pack.getManifest()), files, warn, log);
                    if (!files.isEmpty()) out.add(new Found(mod, "the pack " + mod + (overridden > 0 ? " (+" + overridden + " from overrides)" : ""), files));
                }
            }
        } catch (RuntimeException e) {
            warn.accept("Can't list the asset packs: " + e);
        }
        // The server's own quests, made in the constructor.
        try {
            Map<String, String> own = DefaultPack.read(dataDir);
            if (!own.isEmpty()) out.add(new Found(questgenerator.construct.Compiler.MOD, "the server's own quests (default)", own));
        } catch (IOException e) {
            warn.accept("Can't read the server's own quests: " + e.getMessage());
        }
        return out;
    }

    /** Where a mod's playtest plans are in its jar: {@code playtest/<plan id>.md}. */
    static final String PLANS = "playtest/";

    /** Every plugin's playtest plans now, as {@code <mod>/<plan id>}. A plan that was played leaves the jar. */
    static java.util.Set<String> plans() {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (PluginBase p : PluginManager.get().getPlugins()) {
            if (!(p instanceof JavaPlugin jp) || jp.getFile() == null) continue;
            String mod = p.getIdentifier().toString();
            if (Files.isDirectory(jp.getFile())) {
                try (Stream<Path> list = Files.list(jp.getFile().resolve(PLANS))) {
                    list.forEach(f -> {
                        String plan = planId(PLANS + f.getFileName());
                        if (plan != null) out.add(mod + "/" + plan);
                    });
                } catch (IOException e) {
                    // No playtest folder: no plans.
                }
                continue;
            }
            if (!Files.isRegularFile(jp.getFile())) continue;
            try (ZipFile zf = new ZipFile(jp.getFile().toFile())) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    String name = en.nextElement().getName();
                    String plan = planId(name);
                    if (plan != null) out.add(mod + "/" + plan);
                }
            } catch (IOException e) {
                // Unreadable here means unreadable for its quests too, and that's told there.
            }
        }
        return out;
    }

    /** {@code playtest/<id>.md} to its id; null for anything else (a subfolder, another file). */
    static String planId(String entry) {
        if (!entry.startsWith(PLANS) || !entry.endsWith(".md")) return null;
        String id = entry.substring(PLANS.length(), entry.length() - 3);
        return id.isEmpty() || id.contains("/") ? null : id;
    }

    /** Loads one mod's files through the core: checked, with the game's translations for {@code missing_text}. */
    static ModContent load(Found f) {
        return ContentLoader.load(f.mod(), f.files(), LOOKUPS);
    }

    static final Lookups LOOKUPS = new Lookups() {
        @Override
        public String text(String key) {
            return translate(I18nModule.DEFAULT_LANGUAGE, key);
        }

        @Override
        public boolean hasText() {
            return I18nModule.get() != null;
        }
    };

    /** A text key in a language, or null when there's no translation. */
    static String translate(String language, String key) {
        String own = DefaultPack.text(key);
        if (own != null) return own;
        try {
            I18nModule i = I18nModule.get();
            String s = i == null || key == null ? null : i.getMessage(language == null ? I18nModule.DEFAULT_LANGUAGE : language, key);
            return s == null || s.isBlank() ? null : s;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void read(Path jarOrDir, Map<String, String> into) throws IOException {
        if (Files.isDirectory(jarOrDir)) {
            Path root = jarOrDir.resolve(DIR);
            if (!Files.isDirectory(root)) return;
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path f : walk.filter(Files::isRegularFile).filter(x -> x.toString().endsWith(".json")).sorted().toList()) {
                    into.put(root.relativize(f).toString().replace('\\', '/'), Files.readString(f, StandardCharsets.UTF_8));
                }
            }
            return;
        }
        if (!Files.isRegularFile(jarOrDir)) return;
        try (ZipFile zf = new ZipFile(jarOrDir.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String name = e.getName();
                if (e.isDirectory() || !name.startsWith(DIR) || !name.endsWith(".json")) continue;
                try (InputStream in = zf.getInputStream(e)) {
                    into.put(name.substring(DIR.length()), new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
    }

    /** The server's own files for a mod, applied by id; returns how many took effect. */
    private static int overrides(Path dataDir, String mod, String version, Map<String, String> into, Consumer<String> warn,
            Consumer<String> log) {
        Path root = dataDir.resolve("overrides").resolve(mod.replace(':', '_'));
        if (!Files.isDirectory(root)) return 0;
        Map<String, String> found = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path f : walk.filter(Files::isRegularFile).filter(x -> x.toString().endsWith(".json")).sorted().toList()) {
                found.put(root.relativize(f).toString().replace('\\', '/'), Files.readString(f, StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            warn.accept("Can't read the overrides in " + root + ": " + e.getMessage());
            return 0;
        }
        questgenerator.load.Overrides.Result r = questgenerator.load.Overrides.apply(mod, version, into, found);
        into.clear();
        into.putAll(r.files());
        for (String line : r.lines()) (line.contains(" refused: ") ? warn : log).accept(line);
        for (String c : r.checks()) log.accept("check " + mod + ": " + c);
        return r.applied();
    }

    private static String version(com.hypixel.hytale.common.plugin.PluginManifest m) {
        try {
            return m == null || m.getVersion() == null ? null : m.getVersion().toString();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
