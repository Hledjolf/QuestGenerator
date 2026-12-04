package questgenerator.construct;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import questgenerator.json.Json;

/**
 * A constructor template ({@code questgenerator.templates} 1.0; constructor.md, section 2): a starting draft, plus
 * the fields a newly added step of each kind starts with. Templates are data: any mod ships them as sidecars under
 * {@code questgenerator/}, and QuestGenerator's own are read the same way, as {@code Hledjolf:QuestGenerator}'s.
 *
 * <pre>
 * { "format": "questgenerator.templates", "format_version": "1.0", "kind": "template", "id": "scavenge",
 *   "title": text key, "summary": text key, "name": text key (optional: a new draft's name),
 *   "zone_kits": "&lt;mod&gt;/&lt;prefix&gt;" (optional: the draft's reward follows its zone, prefix + n),
 *   "draft": { ...a draft without id and name... },
 *   "defaults": { "&lt;step kind&gt;": { ...fields... } } }
 * </pre>
 *
 * A step in {@code draft.steps} may say {@code "needs": "<mod id>"} (left out unless that mod is installed) or
 * {@code "unless": "<mod id>"} (left out when it is); {@code draft.mode_requires} names a mod per mode the same
 * way. Its {@code by_mode} sets a field per mode (constructor.md, "Modes"): {@code hidden}, {@code reward},
 * {@code light} or {@code skip}.
 *
 * @param mod the mod that ships it; {@link #fullId()} is {@code <mod>/<id>}
 */
public record Template(String mod, String id, String title, String summary, String name, String zoneKits, Map<String, Object> draft,
        Map<String, Object> defaults) {
    public static final String FORMAT = "questgenerator.templates";
    /** QuestGenerator's own templates' mod. */
    public static final String OWN = "Hledjolf:QuestGenerator";
    /** The mod id the 1.0.0 templates' {@code "halsmapper"} meant. */
    public static final String HALS_MAPPER = "Hledjolf:HalsMapper";

    /** {@code <mod>/<id>}. */
    public String fullId() {
        return mod + "/" + id;
    }

    /** Reads one of QuestGenerator's own templates. */
    public static Template read(String text) {
        return read(OWN, text);
    }

    /** Reads a template file shipped by {@code mod}; throws {@link IllegalArgumentException} saying what's wrong. */
    public static Template read(String mod, String text) {
        Map<String, Object> m;
        try {
            m = Json.parseObject(text);
        } catch (Json.ParseException e) {
            throw new IllegalArgumentException("not JSON: " + e.getMessage());
        }
        if (!FORMAT.equals(m.get("format"))) throw new IllegalArgumentException("format isn't " + FORMAT);
        if (!(m.get("format_version") instanceof String v) || !v.startsWith("1.")) throw new IllegalArgumentException("format_version isn't 1.x");
        if (!"template".equals(m.get("kind"))) throw new IllegalArgumentException("kind isn't \"template\"");
        String id = Draft.str(m, "id");
        if (id == null || !localId(id)) throw new IllegalArgumentException("no id, or not a local id (lower case, digits, _ and -)");
        // Any field this format doesn't define, at any level, refuses the file: a template never half-works.
        String unknown = unknownField(m);
        if (unknown != null) throw new IllegalArgumentException("template " + id + ": \"" + unknown + "\" isn't a field in " + FORMAT + " 1.0");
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
        String zoneKits = Draft.str(m, "zone_kits");
        if (zoneKits != null && zoneKits.indexOf('/') <= 0) throw new IllegalArgumentException("template " + id + ": zone_kits isn't <mod>/<kit prefix>");
        return new Template(mod, id, Draft.str(m, "title"), Draft.str(m, "summary"), Draft.str(m, "name"), zoneKits, draft,
                defaults == null ? Map.of() : defaults);
    }

    /** A mod id a template names ({@code needs}, {@code unless}, {@code mode_requires}), with 1.0.0's word for Hal's Mapper. */
    public static String modOf(Object v) {
        if (!(v instanceof String s) || s.isEmpty()) return null;
        return "halsmapper".equals(s) ? HALS_MAPPER : s;
    }

    /** A fresh draft from this template; steps that need a mod that isn't installed are left out. */
    public Map<String, Object> start(Predicate<String> installed) {
        Map<String, Object> d = Draft.copy(draft);
        List<Object> steps = new ArrayList<>();
        for (Map<String, Object> s : Draft.steps(d)) {
            String needs = modOf(s.get("needs"));
            String unless = modOf(s.get("unless"));
            if (needs != null && !installed.test(needs)) continue;
            if (unless != null && installed.test(unless)) continue;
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
        d.put("template", fullId());
        if (zoneKits != null) d.put("zone_kits", zoneKits);
        // "mode_requires": { "medium": "<mod id>" }: without that mod those modes start off; "modes_later" ones are always off.
        Map<String, Object> modes = Draft.obj(d, "modes");
        if (modes != null) {
            for (String m : Draft.MODES) {
                String needs = Draft.modeNeeds(d, m);
                if (Draft.modeLater(d, m) || needs != null && !installed.test(needs)) modes.put(m, false);
            }
            List<String> on = Draft.modesOn(d);
            if (!on.isEmpty() && !on.contains(Draft.str(d, "default_mode"))) d.put("default_mode", on.get(0));
        }
        return d;
    }

    private static final List<String> TOP = List.of("format", "format_version", "kind", "id", "title", "summary", "name",
            "zone_kits", "draft", "defaults");
    private static final List<String> DRAFT = List.of("scope", "repeat", "gate", "occasion", "zone", "band", "reward",
            "time_limit", "modes", "default_mode", "mode_requires", "modes_later", "steps", "places");
    private static final List<String> TEMPLATE_STEP = List.of("needs", "unless", "by_mode");
    private static final List<String> PLACE = List.of("from", "place", "site", "prefab", "nearest", "offset");
    private static final List<String> AREA = List.of("centre", "radius");

    /** The first field, as a path, that the format doesn't define; null when there's none. */
    static String unknownField(Map<String, Object> m) {
        String bad = only(m, TOP, "");
        if (bad != null) return bad;
        Map<String, Object> draft = Draft.obj(m, "draft");
        if (draft != null) {
            if ((bad = only(draft, DRAFT, "draft.")) != null) return bad;
            if ((bad = only(Draft.obj(draft, "modes"), Draft.MODES, "draft.modes.")) != null) return bad;
            if ((bad = only(Draft.obj(draft, "mode_requires"), Draft.MODES, "draft.mode_requires.")) != null) return bad;
            List<Map<String, Object>> steps = Draft.steps(draft);
            for (int k = 0; k < steps.size(); k++) {
                if ((bad = step(steps.get(k), "draft.steps." + k + ".", true, null)) != null) return bad;
            }
        }
        Map<String, Object> defaults = Draft.obj(m, "defaults");
        if (defaults != null) {
            for (String kind : defaults.keySet()) {
                if ((bad = step(Draft.obj(defaults, kind), "defaults." + kind + ".", false, kind)) != null) return bad;
            }
        }
        return null;
    }

    private static String step(Map<String, Object> s, String at, boolean inDraft, String kind) {
        if (s == null) return null;
        StepKind k = StepKind.of(kind != null ? kind : Draft.str(s, "kind"));
        if (k == null) return null;
        List<String> allowed = new ArrayList<>();
        if (kind == null) allowed.add("kind");
        for (StepKind.Field f : k.allFields()) allowed.add(f.name());
        if (k == StepKind.ROUTE) allowed.add("query");
        if (inDraft) allowed.addAll(TEMPLATE_STEP);
        String bad = only(s, allowed, at);
        if (bad != null) return bad;
        for (StepKind.Field f : k.allFields()) {
            if (f.type() == StepKind.Type.PLACE && (bad = only(Draft.obj(s, f.name()), PLACE, at + f.name() + ".")) != null) return bad;
            if (f.type() == StepKind.Type.AREA) {
                Map<String, Object> area = Draft.obj(s, f.name());
                if ((bad = only(area, AREA, at + f.name() + ".")) != null) return bad;
                if ((bad = only(Draft.obj(area, "centre"), PLACE, at + f.name() + ".centre.")) != null) return bad;
            }
        }
        Map<String, Object> byMode = Draft.obj(s, "by_mode");
        if (inDraft && byMode != null) {
            if ((bad = only(byMode, Draft.MODES, at + "by_mode.")) != null) return bad;
            for (String mode : byMode.keySet()) {
                if ((bad = only(Draft.obj(byMode, mode), Draft.MODE_FIELDS, at + "by_mode." + mode + ".")) != null) return bad;
            }
        }
        return null;
    }

    private static String only(Map<String, Object> m, List<String> allowed, String at) {
        if (m == null) return null;
        for (String k : m.keySet()) {
            if (!allowed.contains(k)) return at + k;
        }
        return null;
    }

    private static boolean localId(String id) {
        if (id.isEmpty() || id.length() > 64) return false;
        for (char c : id.toCharArray()) {
            if (!(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_' || c == '-')) return false;
        }
        return true;
    }
}
