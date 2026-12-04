package questgenerator.hytale;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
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

    /** QuestGenerator's own sample quests (release-1.0.md, "Samples"). */
    volatile boolean samples = true;
    /** Hints shown (quest-format.md 1.6). */
    volatile boolean hints = true;
    /** Quests' map markers ({@code marker}, quest-format.md 8). */
    volatile boolean markers = true;

    /** Reads the file (writing the defaults if there's none); a bad file keeps the values as they are, with a warning. */
    void read(Path dataDir, Consumer<String> warn) {
        Path f = dataDir.resolve(FILE);
        try {
            if (!Files.isRegularFile(f)) {
                Files.createDirectories(dataDir);
                Files.writeString(f, Json.write(defaults()) + "\n", StandardCharsets.UTF_8);
                return;
            }
            Map<String, Object> m = Json.parseObject(Files.readString(f, StandardCharsets.UTF_8));
            samples = flag(m, "QuestSamples", true, warn);
            hints = flag(m, "QuestHints", true, warn);
            markers = flag(m, "QuestMarkers", true, warn);
        } catch (IOException | RuntimeException e) {
            warn.accept("Can't read " + f + ": " + e.getMessage() + " (the switches keep their values)");
        }
    }

    static Map<String, Object> defaults() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("QuestSamples", true);
        m.put("QuestHints", true);
        m.put("QuestMarkers", true);
        return m;
    }

    private static boolean flag(Map<String, Object> m, String key, boolean dflt, Consumer<String> warn) {
        Object v = m.get(key);
        if (v == null) return dflt;
        if (v instanceof Boolean b) return b;
        warn.accept(FILE + ": " + key + " is " + v + ", not true or false (taken as " + dflt + ")");
        return dflt;
    }
}
