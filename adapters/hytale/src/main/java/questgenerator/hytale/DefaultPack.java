package questgenerator.hytale;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import questgenerator.construct.Session;
import questgenerator.json.Json;

/**
 * The server's own quests, made in the constructor (constructor.md, section 6): the mod {@code default}, kept in
 * {@code <data>/default/}. Each quest is {@code quests/<id>.json} (a quest file with its binding inline), with its
 * draft beside it in {@code drafts/<id>.json}, and the words it wrote in {@code default.lang} ({@code key = text}
 * lines). Its text keys have no translation in any asset pack, so the server puts them into words itself.
 *
 * <p>Reading: one file per quest rather than one {@code default.quests.json}, so the core's loader reads the
 * pack as it reads any mod, and a bad quest can't take the others with it.
 */
final class DefaultPack {
    private DefaultPack() {}

    /** The words of every {@code default.*} key, server-wide. */
    private static final Map<String, String> TEXTS = new ConcurrentHashMap<>();

    static Path root(Path dataDir) {
        return dataDir.resolve("default");
    }

    /** The pack's quest files for the loader, by path ({@code quests/<id>.json}); its words are read too. */
    static Map<String, String> read(Path dataDir) throws IOException {
        Map<String, String> files = new TreeMap<>();
        Path quests = root(dataDir).resolve("quests");
        if (Files.isDirectory(quests)) {
            try (Stream<Path> l = Files.list(quests)) {
                for (Path f : l.filter(x -> x.getFileName().toString().endsWith(".json")).sorted().toList()) {
                    files.put("quests/" + f.getFileName(), Files.readString(f, StandardCharsets.UTF_8));
                }
            }
        }
        readTexts(dataDir);
        return files;
    }

    /** The ids of the quests in the pack. */
    static java.util.Set<String> ids(Path dataDir) {
        java.util.Set<String> out = new java.util.TreeSet<>();
        Path quests = root(dataDir).resolve("quests");
        if (!Files.isDirectory(quests)) return out;
        try (Stream<Path> l = Files.list(quests)) {
            for (Path f : l.toList()) {
                String n = f.getFileName().toString();
                if (n.endsWith(".json")) out.add(n.substring(0, n.length() - 5));
            }
        } catch (IOException e) {
            // an empty list: nothing to open
        }
        return out;
    }

    /** A quest's saved draft, or null. */
    static Map<String, Object> draft(Path dataDir, String id) {
        Path f = root(dataDir).resolve("drafts").resolve(id + ".json");
        if (!Files.isRegularFile(f)) return null;
        try {
            return Json.parseObject(Files.readString(f, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Writes a saved quest: its file, its draft, and its words merged into {@code default.lang}. */
    static void write(Path dataDir, Session.Saved s) throws IOException {
        Path root = root(dataDir);
        Files.createDirectories(root.resolve("quests"));
        Files.createDirectories(root.resolve("drafts"));
        atomic(root.resolve("quests").resolve(s.id() + ".json"), s.questText() + "\n");
        atomic(root.resolve("drafts").resolve(s.id() + ".json"), s.draftText() + "\n");
        readTexts(dataDir);
        // A quest's old words go first, so a removed step's lines don't linger.
        String prefix = "default." + s.id() + ".";
        TEXTS.keySet().removeIf(k -> k.startsWith(prefix));
        TEXTS.putAll(s.texts());
        StringBuilder b = new StringBuilder("# The server's own quests' words, written by the quest constructor. Edit with care.\n");
        for (Map.Entry<String, String> e : new TreeMap<>(TEXTS).entrySet()) {
            b.append(e.getKey()).append(" = ").append(e.getValue().replace("\n", " ")).append('\n');
        }
        atomic(root.resolve("default.lang"), b.toString());
    }

    /** Words for a test instance's keys, kept in memory only. */
    static void putTexts(Map<String, String> texts) {
        TEXTS.putAll(texts);
    }

    /** The words of a {@code default.*} key, or null. */
    static String text(String key) {
        return key == null ? null : TEXTS.get(key);
    }

    private static void readTexts(Path dataDir) throws IOException {
        Path f = root(dataDir).resolve("default.lang");
        if (!Files.isRegularFile(f)) return;
        for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            TEXTS.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
        }
    }

    private static void atomic(Path f, String text) throws IOException {
        Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        Files.writeString(tmp, text, StandardCharsets.UTF_8);
        Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
