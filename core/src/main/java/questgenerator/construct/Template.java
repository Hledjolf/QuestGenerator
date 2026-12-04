package questgenerator.construct;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import questgenerator.json.Json;

/**
 * A constructor template ({@code questgenerator.templates} 1.0; constructor.md, section 2): a starting draft, plus
 * the fields a newly added step of each kind starts with. Templates are data, so more can be added without code.
 *
 * <pre>
 * { "format": "questgenerator.templates", "format_version": "1.0", "kind": "template", "id": "hunt",
 *   "title": text key, "summary": text key, "draft": { ...a draft without id and name... },
 *   "defaults": { "&lt;step kind&gt;": { ...fields... } } }
 * </pre>
 *
 * A step in {@code draft.steps} may say {@code "needs": "halsmapper"} (left out when Hal's Mapper can't answer) or
 * {@code "unless": "halsmapper"} (left out when it can): the Treasure template's chest is in a cave chamber with
 * Hal's Mapper, and a set distance from where the quest starts without it.
 */
public record Template(String id, String title, String summary, Map<String, Object> draft, Map<String, Object> defaults) {
    public static final String FORMAT = "questgenerator.templates";

    /** Reads a template file; throws {@link IllegalArgumentException} saying what's wrong. */
    public static Template read(String text) {
        Map<String, Object> m;
        try {
            m = Json.parseObject(text);
        } catch (Json.ParseException e) {
            throw new IllegalArgumentException("not JSON: " + e.getMessage());
        }
        if (!FORMAT.equals(m.get("format"))) throw new IllegalArgumentException("format isn't " + FORMAT);
        if (!(m.get("format_version") instanceof String v) || !v.startsWith("1.")) throw new IllegalArgumentException("format_version isn't 1.x");
        String id = Draft.str(m, "id");
        if (id == null) throw new IllegalArgumentException("no id");
        Map<String, Object> draft = Draft.obj(m, "draft");
        if (draft == null) throw new IllegalArgumentException("template " + id + " has no draft");
        for (Map<String, Object> s : Draft.steps(draft)) {
            if (StepKind.of(Draft.str(s, "kind")) == null) throw new IllegalArgumentException("template " + id + ": no step kind " + s.get("kind"));
        }
        Map<String, Object> defaults = Draft.obj(m, "defaults");
        if (defaults != null) {
            for (String k : defaults.keySet()) {
                if (StepKind.of(k) == null) throw new IllegalArgumentException("template " + id + ": defaults for no step kind " + k);
            }
        }
        return new Template(id, Draft.str(m, "title"), Draft.str(m, "summary"), draft, defaults == null ? Map.of() : defaults);
    }

    /** A fresh draft from this template; steps that need Hal's Mapper are left out without it. */
    public Map<String, Object> start(boolean mapper) {
        Map<String, Object> d = Draft.copy(draft);
        List<Object> steps = new ArrayList<>();
        for (Map<String, Object> s : Draft.steps(d)) {
            if ("halsmapper".equals(s.get("needs")) && !mapper) continue;
            if ("halsmapper".equals(s.get("unless")) && mapper) continue;
            s.remove("needs");
            s.remove("unless");
            // "by_mode": { "easy": { "hidden": "open" } } becomes the draft's overrides, under the step's final number.
            Map<String, Object> byMode = Draft.obj(s, "by_mode");
            s.remove("by_mode");
            steps.add(s);
            if (byMode == null) continue;
            Map<String, Object> ov = Draft.obj(d, "overrides");
            if (ov == null) {
                ov = new java.util.LinkedHashMap<>();
                d.put("overrides", ov);
            }
            for (Map.Entry<String, Object> m : byMode.entrySet()) {
                Map<String, Object> into = Draft.obj(ov, m.getKey());
                if (into == null) {
                    into = new java.util.LinkedHashMap<>();
                    ov.put(m.getKey(), into);
                }
                if (m.getValue() instanceof Map<?, ?> fields) {
                    for (Map.Entry<?, ?> f : fields.entrySet()) into.put(steps.size() + "." + f.getKey(), f.getValue());
                }
            }
        }
        d.put("steps", steps);
        d.put("template", id);
        // "mode_requires": { "medium": "halsmapper" } (2026-11-14): without Hal's Mapper those modes start off;
        // "modes_later" ones are always off.
        Map<String, Object> modes = Draft.obj(d, "modes");
        if (modes != null) {
            for (String m : Draft.MODES) {
                if (Draft.modeLater(d, m) || !mapper && Draft.modeNeedsMapper(d, m)) modes.put(m, false);
            }
            List<String> on = Draft.modesOn(d);
            if (!on.isEmpty() && !on.contains(Draft.str(d, "default_mode"))) d.put("default_mode", on.get(0));
        }
        return d;
    }
}
