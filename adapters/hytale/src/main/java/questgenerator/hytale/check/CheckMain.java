package questgenerator.hytale.check;

import java.io.IOException;
import java.io.PrintStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import questgenerator.check.PackCheck;
import questgenerator.check.PackCheck.Level;
import questgenerator.check.PackCheck.Line;
import questgenerator.check.PackCheck.Pack;
import questgenerator.check.SharedConditions;
import questgenerator.json.Json;

/**
 * Checks a mod's quest files from the command line, with the same reader and validator a server uses:
 *
 * <pre>java -jar QuestGenerator.jar &lt;mod folder, jar or zip&gt; [--with &lt;jar&gt;]... [--release] [--json] [--mod &lt;id&gt;] [--private &lt;word&gt;]...</pre>
 *
 * <p>It needs no game: it reads the files as a Hytale mod lays them out (the manifest, {@code questgenerator/},
 * {@code Server/Languages/} and {@code generousoperator/catalog.json}). Exit codes: 0 clean, 1 something is refused (or
 * breaks a release rule), 2 warnings only, 3 the check couldn't run.
 */
public final class CheckMain {
    private CheckMain() {}

    private static final String USAGE = "Usage: java -jar QuestGenerator.jar <mod folder, jar or zip> [--with <jar>]... [--release] [--json] [--mod <id>] [--private <word>]...";
    /** Where a mod's resources are inside its folder, the first that has any. */
    private static final List<String> RESOURCES = List.of("", "src/main/resources", "resources", "adapters/hytale/src/main/resources");

    public static void main(String[] args) {
        System.exit(run(List.of(args), new PrintStream(System.out, true, StandardCharsets.UTF_8), System.err));
    }

    /** One checked thing: a mod, or a server's overrides of one. */
    private record Checked(String what, PackCheck.Result result) {}

    static int run(List<String> args, PrintStream out, PrintStream err) {
        Path target = null;
        String mod = null;
        boolean release = false;
        boolean json = false;
        List<Path> with = new ArrayList<>();
        List<String> private_ = new ArrayList<>();
        for (int k = 0; k < args.size(); k++) {
            String a = args.get(k);
            boolean value = k + 1 < args.size();
            if (a.equals("--release")) release = true;
            else if (a.equals("--json")) json = true;
            else if (a.equals("--with") && value) with.add(Path.of(args.get(++k)));
            else if (a.equals("--mod") && value) mod = args.get(++k);
            else if (a.equals("--private") && value) private_.add(args.get(++k));
            else if (!a.startsWith("--") && target == null) target = Path.of(a);
            else {
                err.println("What's \"" + a + "\"? " + USAGE);
                return 3;
            }
        }
        if (target == null) {
            err.println(USAGE);
            return 3;
        }
        try {
            List<Pack> others = new ArrayList<>();
            Pack own = own();
            for (Path p : with) others.add(pack(p, null));
            if (own != null && others.stream().noneMatch(o -> o.mod().equals(own.mod()))) others.add(own);
            List<Checked> done = new ArrayList<>();
            SharedConditions.Rules rules = deckRules(with, err);
            if (Files.isDirectory(target.resolve("overrides")) && !Files.isDirectory(target.resolve("questgenerator"))) {
                overrides(target.resolve("overrides"), others, done, rules);
            } else {
                Pack p = pack(target, mod);
                if (p.files().isEmpty()) throw new IOException("no quest files in " + target + " (questgenerator/**.json)");
                done.add(new Checked(p.mod(), PackCheck.check(p, others, release, private_, rules)));
            }
            return report(done, json, out);
        } catch (IOException | RuntimeException e) {
            err.println("Can't check " + target + ": " + (e.getMessage() == null ? e : e.getMessage()));
            return 3;
        }
    }

    private static int report(List<Checked> done, boolean json, PrintStream out) {
        int code = 0;
        List<Object> all = new ArrayList<>();
        for (Checked c : done) {
            PackCheck.Result r = c.result();
            int mine = r.exitCode();
            code = mine == 1 || code == 1 ? 1 : Math.max(code, mine);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("checked", c.what());
            m.put("quests", r.quests());
            m.put("showcase", r.showcase());
            m.put("templates", r.templates());
            m.put("errors", r.count(Level.ERROR));
            m.put("warnings", r.count(Level.WARNING));
            List<Object> lines = new ArrayList<>();
            for (Line l : r.lines()) {
                Map<String, Object> j = new LinkedHashMap<>();
                j.put("level", l.level().name().toLowerCase(java.util.Locale.ROOT));
                j.put("code", l.code());
                j.put("file", l.file());
                j.put("id", l.id());
                j.put("pointer", l.pointer());
                j.put("message", l.message());
                lines.add(j);
            }
            m.put("lines", lines);
            all.add(m);
            if (json) continue;
            for (Level level : Level.values()) {
                for (Line l : r.lines()) {
                    if (l.level() == level) out.println(l.text());
                }
            }
            out.println(c.what() + ": " + r.quests().size() + (r.quests().size() == 1 ? " quest loads" : " quests load")
                    + (r.showcase().isEmpty() ? "" : " (" + r.showcase().size() + " showcase)") + (r.templates().isEmpty() ? "" : ", " + r.templates().size() + " templates") + "; "
                    + r.count(Level.ERROR) + " errors, " + r.count(Level.WARNING) + " warnings, " + r.count(Level.UNCHECKED) + " unchecked");
        }
        if (json) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("exit", code);
            m.put("results", all);
            out.println(Json.write(m));
        }
        return code;
    }

    /** A server's {@code overrides/} folder: {@code <Group>_<Name>/} for each mod, checked against the mods given. */
    private static void overrides(Path dir, List<Pack> others, List<Checked> done, SharedConditions.Rules rules) throws IOException {
        List<Path> folders;
        try (Stream<Path> l = Files.list(dir)) {
            folders = l.filter(Files::isDirectory).sorted().toList();
        }
        for (Path f : folders) {
            String name = f.getFileName().toString();
            Pack p = others.stream().filter(o -> o.mod().replace(':', '_').equals(name)).findFirst().orElse(null);
            String what = "overrides/" + name;
            if (p == null) {
                done.add(new Checked(what, new PackCheck.Result(List.of(), List.of(), List.of(), List.of(new Line(Level.UNCHECKED, PackCheck.OTHER_MOD, "", "", "",
                        "the overrides of " + name + ": that mod isn't here (give its jar with --with)")))));
            } else {
                done.add(new Checked(what, PackCheck.checkOverrides(p, json(f), others, rules)));
            }
        }
    }

    // ---- CommandDeck's rules for conditions ------------------------------------------------------------------------

    /** The class in CommandDeck's jar that checks conditions; it needs no game to check one. */
    private static final String LIBRARY = "hledjolf.conditions.Library";

    /**
     * CommandDeck's own check of a condition, from its jar among those given (the first that has its condition library),
     * or null. It runs in a loader of its own, without the game: what it can't tell offline (whether a type is
     * registered, or answered on this game) is left out, and only a condition that doesn't fit its type's rules counts.
     */
    static SharedConditions.Rules deckRules(List<Path> jars, PrintStream err) {
        for (Path jar : jars) {
            if (!hasLibrary(jar)) continue;
            try {
                java.net.URLClassLoader loader = new java.net.URLClassLoader(new java.net.URL[] {jar.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
                Class<?> lib = Class.forName(LIBRARY, true, loader);
                java.lang.reflect.Constructor<?> make = null;
                for (java.lang.reflect.Constructor<?> k : lib.getConstructors()) {
                    if (k.getParameterCount() == 4) make = k;
                }
                if (make == null) throw new NoSuchMethodException(LIBRARY + "(facts, warn, nanos, budget)");
                java.util.function.Consumer<String> quiet = s -> { };
                java.util.function.LongSupplier nanos = System::nanoTime;
                java.util.function.IntSupplier budget = () -> 1000;
                Object library = make.newInstance(null, quiet, nanos, budget);
                java.lang.reflect.Method validate = lib.getMethod("validate", String.class);
                return json -> faults(library, validate, json);
            } catch (ReflectiveOperationException | IOException | RuntimeException | LinkageError e) {
                err.println("CommandDeck's condition check couldn't be loaded from " + jar + ": " + e);
                return null;
            }
        }
        return null;
    }

    private static boolean hasLibrary(Path jar) {
        if (!Files.isRegularFile(jar)) return false;
        try (FileSystem z = FileSystems.newFileSystem(jar)) {
            return Files.isRegularFile(z.getPath("/" + LIBRARY.replace('.', '/') + ".class"));
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** Problems with code {@code INVALID} or {@code WRONG_GAME}: the others need a running server to say. */
    private static List<SharedConditions.Fault> faults(Object library, java.lang.reflect.Method validate, String json) {
        List<SharedConditions.Fault> out = new ArrayList<>();
        try {
            for (Object p : (List<?>) validate.invoke(library, json)) {
                String code = String.valueOf(p.getClass().getMethod("code").invoke(p));
                if (!"INVALID".equals(code) && !"WRONG_GAME".equals(code)) continue;
                Object pointer = p.getClass().getMethod("pointer").invoke(p);
                Object message = p.getClass().getMethod("message").invoke(p);
                out.add(new SharedConditions.Fault(pointer == null ? "" : pointer.toString(), String.valueOf(message)));
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            Throwable why = e.getCause() == null ? e : e.getCause();
            out.add(new SharedConditions.Fault("", "CommandDeck's check failed on it: " + why));
        }
        return out;
    }

    // ---- reading a mod -------------------------------------------------------------------------------------------

    /** QuestGenerator's own jar (or its built classes): its kits and texts always resolve. Null when it can't be read. */
    private static Pack own() {
        try {
            Path jar = Path.of(CheckMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return Files.isRegularFile(jar) ? pack(jar, null) : null;
        } catch (URISyntaxException | IOException | RuntimeException e) {
            return null;
        }
    }

    private static Pack pack(Path p, String mod) throws IOException {
        if (Files.isDirectory(p)) {
            for (String r : RESOURCES) {
                Path root = p.resolve(r);
                if (Files.isDirectory(root.resolve("questgenerator")) || Files.isRegularFile(root.resolve("manifest.json"))) return read(root, mod, p);
            }
            return read(p, mod, p);
        }
        if (!Files.isRegularFile(p)) throw new IOException("there's no " + p);
        try (FileSystem z = FileSystems.newFileSystem(p)) {
            return read(z.getPath("/"), mod, p);
        }
    }

    private static final Pattern GROUP = Pattern.compile("\"Group\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern NAME = Pattern.compile("\"Name\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern VERSION = Pattern.compile("\"Version\"\\s*:\\s*\"([^\"$]+)\"");

    private static Pack read(Path root, String mod, Path shown) throws IOException {
        Path manifest = root.resolve("manifest.json");
        String version = null;
        String id = mod;
        if (Files.isRegularFile(manifest)) {
            // By its text: a mod's source manifest may hold its build's placeholders, which aren't JSON.
            String m = Files.readString(manifest, StandardCharsets.UTF_8);
            if (id == null && find(GROUP, m) != null && find(NAME, m) != null) id = find(GROUP, m) + ":" + find(NAME, m);
            version = find(VERSION, m);
        }
        if (id == null) throw new IOException("no manifest.json with a Group and a Name in " + shown + " (or say the mod's id with --mod)");
        Path files = root.resolve("questgenerator");
        return new Pack(id, version, Files.isDirectory(files) ? json(files) : Map.of(), words(root), kits(root));
    }

    private static String find(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    /** The JSON files in a folder, by path there. */
    private static Map<String, String> json(Path dir) throws IOException {
        Map<String, String> out = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path f : walk.filter(Files::isRegularFile).filter(x -> x.toString().endsWith(".json")).toList()) {
                out.put(dir.relativize(f).toString().replace('\\', '/'), Files.readString(f, StandardCharsets.UTF_8));
            }
        }
        return out;
    }

    /** The mod's English texts: {@code key = words} in {@code Server/Languages/en-US/<name>.lang} is {@code <name>.key}. */
    private static Map<String, String> words(Path root) throws IOException {
        Map<String, String> out = new TreeMap<>();
        Path dir = root.resolve("Server/Languages/en-US");
        if (!Files.isDirectory(dir)) return out;
        List<Path> files;
        try (Stream<Path> walk = Files.walk(dir)) {
            files = walk.filter(Files::isRegularFile).filter(x -> x.toString().endsWith(".lang")).sorted().toList();
        }
        for (Path f : files) {
            String name = dir.relativize(f).toString().replace('\\', '/');
            String prefix = name.substring(0, name.length() - ".lang".length()).replace('/', '.') + ".";
            for (String l : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                int eq = l.indexOf('=');
                if (eq > 0 && !l.startsWith("#")) out.put(prefix + l.substring(0, eq).trim(), l.substring(eq + 1).trim());
            }
        }
        return out;
    }

    /** The kits in the mod's Generous Operator catalog. */
    private static Map<String, Boolean> kits(Path root) throws IOException {
        Map<String, Boolean> out = new TreeMap<>();
        Path f = root.resolve("generousoperator/catalog.json");
        if (!Files.isRegularFile(f)) return out;
        try {
            if (Json.parseObject(Files.readString(f, StandardCharsets.UTF_8)).get("kits") instanceof List<?> l) {
                for (Object o : l) {
                    if (o instanceof Map<?, ?> k && k.get("id") instanceof String id) out.put(id, Boolean.TRUE.equals(k.get("reissuable")));
                }
            }
        } catch (RuntimeException e) {
            throw new IOException(f + " isn't JSON: " + e.getMessage(), e);
        }
        return out;
    }
}
