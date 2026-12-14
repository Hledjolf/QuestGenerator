package questgenerator.hytale;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import questgenerator.json.Json;

/**
 * The operator's switches (operators.md, "Operator control"), kept in {@code <data>/config.json} so Mod Settings
 * Manager shows them (its sidecar is {@code Settings/Hledjolf_QuestGenerator.settings.json}, and its live hook is the
 * plugin's {@code onSettingsChanged}). Read at boot, on {@code /quest reload} and when Mod Settings Manager writes
 * the file. Missing keys take their defaults, and the file is written with every default the first time.
 */
final class Settings {
    static final String FILE = "config.json";
    static final String SHOWCASE = "showcase_quests";
    static final String SHOWCASE_FOR = "showcase_quests_for";
    static final String PLAYTESTS = "playtest_tab";
    /** 1.0.0's switch for QuestGenerator's own samples, which are its showcase quests now. */
    static final String OLD_SAMPLES = "QuestSamples";
    private static final String OWN = "Hledjolf:QuestGenerator";

    /** Mods' showcase quests are listed in the Quest Log (quest-format.md 3.8). */
    volatile boolean showcase;
    /** Mods that differ from {@link #showcase}: by id, or by the name after its colon, in lower case. */
    private volatile Map<String, Boolean> showcaseFor = Map.of();
    /** The Quest Log has a tab of every showcase quest a player can test without an operator. */
    volatile boolean playtests;
    /** Hints shown (quest-format.md 1.6). */
    volatile boolean hints = true;
    /** Quests' map markers ({@code marker}, quest-format.md 8). */
    volatile boolean markers = true;

    /** Whether a mod's showcase quests are on: its own entry, else the switch for all. */
    boolean showcase(String mod) {
        Map<String, Boolean> by = showcaseFor;
        String id = mod.toLowerCase(Locale.ROOT);
        Boolean own = by.get(id);
        if (own == null) own = by.get(id.substring(id.indexOf(':') + 1));
        return own == null ? showcase : own;
    }

    /** Reads the file (writing the defaults if there's none); a bad file keeps the values as they are, with a warning. */
    void read(Path dataDir, Consumer<String> warn) {
        Path f = dataDir.resolve(FILE);
        try {
            if (!Files.isRegularFile(f)) {
                Files.createDirectories(dataDir);
                write(f, defaults());
                return;
            }
            Map<String, Object> m = Json.parseObject(Files.readString(f, StandardCharsets.UTF_8));
            if (m.containsKey(OLD_SAMPLES)) {
                m = withoutSamples(m);
                write(f, m);
            }
            showcase = flag(m, SHOWCASE, false, warn);
            showcaseFor = perMod(m.get(SHOWCASE_FOR), warn);
            playtests = flag(m, PLAYTESTS, false, warn);
            hints = flag(m, "QuestHints", true, warn);
            markers = flag(m, "QuestMarkers", true, warn);
        } catch (IOException | RuntimeException e) {
            warn.accept("Can't read " + f + ": " + e.getMessage() + " (the switches keep their values)");
        }
    }

    private static void write(Path f, Map<String, Object> m) throws IOException {
        Files.writeString(f, Json.write(m) + "\n", StandardCharsets.UTF_8);
    }

    static Map<String, Object> defaults() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(SHOWCASE, false);
        m.put(SHOWCASE_FOR, "");
        m.put(PLAYTESTS, false);
        m.put("QuestHints", true);
        m.put("QuestMarkers", true);
        return m;
    }

    /**
     * A 1.0.0 file with its {@code QuestSamples} carried over, as QuestGenerator's own entry. 1.0.0 wrote every
     * switch as on the first time it ran, so a file still exactly like that is one nobody set: it takes the new
     * default (off).
     */
    static Map<String, Object> withoutSamples(Map<String, Object> old) {
        boolean untouched = old.equals(Map.of(OLD_SAMPLES, true, "QuestHints", true, "QuestMarkers", true));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(SHOWCASE, false);
        m.put(SHOWCASE_FOR, !untouched && old.get(OLD_SAMPLES) instanceof Boolean b ? OWN + "=" + (b ? "on" : "off") : "");
        m.put(PLAYTESTS, false);
        for (Map.Entry<String, Object> e : old.entrySet()) {
            if (!OLD_SAMPLES.equals(e.getKey())) m.put(e.getKey(), e.getValue());
        }
        return m;
    }

    /**
     * The per-mod entries: text as Mod Settings Manager edits it ({@code "Hledjolf:SpellCrafter=on, KnowItAll=off"}; a
     * mod alone means on), or an object of mod to true or false, as a file may say it.
     */
    static Map<String, Boolean> perMod(Object v, Consumer<String> warn) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        if (v instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getValue() instanceof Boolean b) out.put(String.valueOf(e.getKey()).trim().toLowerCase(Locale.ROOT), b);
                else warn.accept(FILE + ": " + SHOWCASE_FOR + ": " + e.getKey() + " is " + e.getValue() + ", not true or false (left out)");
            }
        } else if (v instanceof String s) {
            for (String part : s.split("[,;]")) {
                if (part.isBlank()) continue;
                int eq = part.indexOf('=');
                String mod = (eq < 0 ? part : part.substring(0, eq)).trim().toLowerCase(Locale.ROOT);
                String is = eq < 0 ? "on" : part.substring(eq + 1).trim().toLowerCase(Locale.ROOT);
                if (!mod.isEmpty() && (is.equals("on") || is.equals("true"))) out.put(mod, true);
                else if (!mod.isEmpty() && (is.equals("off") || is.equals("false"))) out.put(mod, false);
                else warn.accept(FILE + ": " + SHOWCASE_FOR + ": \"" + part.trim() + "\" isn't <mod>=on or <mod>=off (left out)");
            }
        } else if (v != null) {
            warn.accept(FILE + ": " + SHOWCASE_FOR + " is " + v + ", not \"<mod>=on, <mod>=off\" (taken as empty)");
        }
        return Map.copyOf(out);
    }

    private static boolean flag(Map<String, Object> m, String key, boolean dflt, Consumer<String> warn) {
        Object v = m.get(key);
        if (v == null) return dflt;
        if (v instanceof Boolean b) return b;
        warn.accept(FILE + ": " + key + " is " + v + ", not true or false (taken as " + dflt + ")");
        return dflt;
    }
}
