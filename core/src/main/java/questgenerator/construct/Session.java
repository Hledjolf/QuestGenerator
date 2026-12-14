package questgenerator.construct;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import questgenerator.json.Json;
import questgenerator.load.ContentLoader;
import questgenerator.load.Lookups;
import questgenerator.load.ModContent;
import questgenerator.model.Problem;

/**
 * The quest constructor's model (constructor.md, section 7): one draft, the commands that change it, the readout,
 * undo and redo, Try it and Save. A view-model, as SpellCrafter's editor is: state and commands, no drawing and no
 * file input or output. The adapter draws {@link #draft()} and {@link #readout()}, and writes what {@link #save}
 * returns.
 *
 * <p>Every command returns {@link Ok} or {@link Refused}; a refused command changes nothing. After every command the
 * draft is written out as a quest and checked by the core's own loader and validator, so the constructor never
 * holds a quest the loader would refuse.
 */
public final class Session {


    /** The draft's band, {@code errand} when it says none. */
    private String band() {
        return Draft.str(draft, "band") == null ? "errand" : Draft.str(draft, "band");
    }

    /** Why the picker leaves this kit out of the draft as it stands, or null. */
    private String unfit(String kit) {
        return draft == null ? null : ctx.catalog().kitUnfit(kit, Draft.whole(draft, "zone", 1), Draft.str(draft, "band") == null ? "errand" : Draft.str(draft, "band"),
                "occasion".equals(Draft.str(draft, "gate")) ? Draft.str(draft, "occasion") : null);
    }

    /**
     * The kits the reward picker offers for the draft as it stands (constructor.md 8): those Generous Operator would
     * give for the server's quests and that fit its zone, band and occasion; boons always; in the catalog's order.
     */
    public List<String> offeredKits() {
        List<String> out = new ArrayList<>();
        for (String kit : ctx.catalog().kits()) {
            if (kit.startsWith(Compiler.BOON) || ctx.catalog().rewardCheck(kit) == null && unfit(kit) == null) out.add(kit);
        }
        return out;
    }

    /**
     * When the picker offers no kit though the catalog has some: why, in one line (the most common reason, so the
     * list isn't just empty). Null when some kit is offered, or there are none at all.
     */
    public String noKitsWhy() {
        Map<String, Integer> why = new java.util.LinkedHashMap<>();
        boolean any = false;
        for (String kit : ctx.catalog().kits()) {
            if (kit.startsWith(Compiler.BOON)) continue;
            any = true;
            String refused = ctx.catalog().rewardCheck(kit);
            String r = refused != null && refused.startsWith("not_trusted") ? ctx.words().say("questgenerator.constructor.no_kits.trust")
                    : refused != null ? ctx.words().say("questgenerator.constructor.no_kits.power") : unfit(kit);
            if (r == null) return null;
            why.merge(r, 1, Integer::sum);
        }
        if (!any) return null;
        return why.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    /**
     * The kit a draft's reward becomes at zone {@code zone}: when the draft's template names zone kits
     * ({@code zone_kits}, a prefix) and the reward is one of them, the same prefix with the largest n, n at most the
     * zone, that has a kit ({@code kits}; when it's empty, nothing is known and the zone itself is taken);
     * otherwise, or when no such kit exists, the reward unchanged (template-format.md, section 2).
     */
    static String zoneKit(Map<String, Object> d, String kit, long zone, java.util.Collection<String> kits) {
        String prefix = Draft.str(d, "zone_kits");
        if (prefix == null || kit == null || !kit.startsWith(prefix) || kit.length() == prefix.length()) return kit;
        String z = kit.substring(prefix.length());
        for (int k = 0; k < z.length(); k++) {
            if (z.charAt(k) < '0' || z.charAt(k) > '9') return kit;
        }
        if (kits == null || kits.isEmpty()) return prefix + zone;
        for (long n = zone; n >= 1; n--) {
            if (kits.contains(prefix + n)) return prefix + n;
        }
        return kit;
    }

    /** What the game can tell the constructor. Every answer may be null for "don't know", and isn't checked then. */
    public interface Catalog {
        default Boolean item(String id) {
            return null;
        }

        default Boolean npc(String id) {
            return null;
        }

        default Boolean block(String id) {
            return null;
        }

        /** The kits the reward picker lists (qualified ids), or empty when unknown. */
        default List<String> kits() {
            return List.of();
        }

        /**
         * The mod a kit ships from ({@code default} for the server's own), or null when unknown. A quest saved here is
         * the {@code default} mod's, and Generous Operator gives another mod's kit for it only once the operator
         * trusts it to (gifts.md, "Trust"), so the readout warns.
         */
        default String kitSource(String kit) {
            return null;
        }

        /**
         * Why the reward picker leaves a kit out of a quest of this zone, band and occasion, in words (constructor.md
         * 8: its strongest item's zone above the quest's, one higher for {@code hard}; a holiday kit for a quest
         * without its occasion; a bench milestone; another pack's lesson kit); null when it fits or can't be told.
         * Generous Operator's own {@code check} is {@link #rewardCheck}.
         */
        default String kitUnfit(String kit, long zone, String band, String occasion) {
            return null;
        }

        /** A kit's name, for the picker ("Sample: a small thank-you" couldn't be found by id); null if none. */
        default String kitName(String kit) {
            return null;
        }

        /**
         * The reward's power check (constructor.md 5: "the reward's power against the quest's budget, from Generous
         * Operator's {@code check}, and 'too powerful' if it would be refused"): null when it would be given or it
         * can't be told, otherwise why it would be refused, in words.
         */
        default String rewardCheck(String kit) {
            return null;
        }

        /**
         * Whether the rewards mod rates a kit over what a quest of this zone and band pays: {@code over}; null when it's
         * within, or can't be told. Never a refusal: the readout notes it, and the picker still offers it.
         */
        default String rewardSize(String kit, long zone, String band) {
            return null;
        }

        /** A boon's rating in BuffEffects' steps, or null when unknown (boons.md 4: shown next to the reward). */
        default Double boonSteps(String effect) {
            return null;
        }

        /** A mod's name for people ({@code Hledjolf:HalsMapper}: its own name), else its id's name part. */
        default String modName(String mod) {
            return mod == null ? "?" : mod.substring(mod.indexOf(':') + 1);
        }
    }

    /**
     * @param game    the game whose binding the quest gets ({@code hytale})
     * @param mapper  whether the {@code places} engine (Hal's Mapper) can answer places: its pick buttons, route
     *                steps and found places work only then
     * @param existing the ids already in the {@code default} pack
     * @param mods    the mods installed, by id: templates' {@code needs}, {@code unless} and {@code mode_requires}
     */
    public record Context(List<Template> templates, String game, Words words, Catalog catalog, Lookups lookups, boolean mapper,
            Set<String> existing, Set<String> mods) {
        public Context {
            templates = List.copyOf(templates);
            existing = Set.copyOf(existing);
            mods = Set.copyOf(mods);
        }

        /** With no list of mods: Hal's Mapper counts as installed when it can answer places. */
        public Context(List<Template> templates, String game, Words words, Catalog catalog, Lookups lookups, boolean mapper, Set<String> existing) {
            this(templates, game, words, catalog, lookups, mapper, existing, mapper ? Set.of(Template.HALS_MAPPER) : Set.of());
        }

        /** Whether a mod is installed. */
        public boolean installed(String mod) {
            if (mod == null) return true;
            for (String m : mods) {
                if (m.equalsIgnoreCase(mod)) return true;
            }
            return false;
        }
    }

    /**
     * What the readout under the written-out quest shows (constructor.md, section 5).
     *
     * @param needs  the mods it needs, by name
     * @param change the last edit, in words
     */
    public record Readout(boolean valid, List<String> refusals, List<String> warnings, List<String> needs, String change, List<String> writtenOut) {}

    public sealed interface Outcome permits Ok, Refused {}

    public record Ok(Readout readout) implements Outcome {}

    /**
     * Nothing changed. {@code code}: {@code invalid}, {@code bounds}, {@code unknown}, {@code exists}, {@code no_draft},
     * {@code needs_mapper}, {@code needs_mod}, {@code later}.
     */
    public record Refused(String code, String message) implements Outcome {}

    /** A save: the quest file, the draft beside it, and the words for the pack's language file. */
    public record Saved(String id, String questText, String draftText, Map<String, String> texts) {}

    private final Context ctx;
    private final Map<String, Template> templates = new LinkedHashMap<>();
    private final Deque<Map<String, Object>> undo = new ArrayDeque<>();
    private final Deque<Map<String, Object>> redo = new ArrayDeque<>();
    private Map<String, Object> draft;
    private Readout readout;
    private boolean saved;
    /** Ids this session saved, on top of {@code ctx.existing()}. */
    private final java.util.Set<String> savedHere = new java.util.HashSet<>();

    public Session(Context ctx) {
        this.ctx = ctx;
        for (Template t : ctx.templates()) templates.put(t.fullId(), t);
    }

    /** The templates offered, by full id ({@code <mod>/<id>}), in the order given. */
    public List<Template> templates() {
        return List.copyOf(templates.values());
    }

    /**
     * A template by its full id, or by its local id when only one mod has it; a 1.0.0 id ({@code hunt},
     * {@code treasure}) as {@link Draft#templateId} maps it. Null when there's none.
     */
    public Template template(String id) {
        if (id == null) return null;
        Template t = templates.get(id);
        if (t == null) t = templates.get(Draft.templateId(id));
        if (t != null || id.indexOf('/') > 0) return t;
        Template only = null;
        for (Template x : templates.values()) {
            if (!x.id().equals(id)) continue;
            if (only != null) return null;
            only = x;
        }
        return only;
    }

    /**
     * The mod a saved draft's template comes from when it isn't installed (a Treasure Map without Hal's Mapper):
     * the draft is kept, listed as needing it, and opens again once it's back. Null when its template is here, or
     * it's QuestGenerator's own.
     */
    public String needsMod(Map<String, Object> savedDraft) {
        String id = Draft.templateId(Draft.str(savedDraft, "template"));
        if (id == null || template(id) != null) return null;
        String mod = id.substring(0, id.indexOf('/'));
        return mod.equals(Template.OWN) ? null : mod;
    }

    /** The draft (a copy). Null before {@code new} or {@code open}. */
    public Map<String, Object> draft() {
        return draft == null ? null : Draft.copy(draft);
    }

    public Readout readout() {
        return readout;
    }

    public boolean canUndo() {
        return !undo.isEmpty();
    }

    public boolean canRedo() {
        return !redo.isEmpty();
    }

    public Context context() {
        return ctx;
    }

    // ---- commands -------------------------------------------------------------------------------------------

    /** {@code new(template)}: a draft from the template, with an id from its name. */
    public Outcome newDraft(String template, String name) {
        Template t = template(template);
        if (t == null) return new Refused("unknown", "There's no template \"" + template + "\".");
        Map<String, Object> d = t.start(ctx::installed);
        String key = t.name() != null ? t.name() : t.mod().equals(Template.OWN) ? "questgenerator.constructor.template." + t.id() + ".name" : t.title();
        String n = name == null || name.isBlank() ? ctx.words().say(key == null ? t.id() : key) : name.trim();
        d.put("name", n);
        d.put("id", freeId(Draft.slug(n)));
        Map<String, Object> before = draft;
        boolean wasSaved = saved;
        draft = d;
        saved = false;
        Outcome o = check(ctx.words().say("questgenerator.constructor.change.new", ctx.words().say(t.title() == null ? t.id() : t.title())));
        if (o instanceof Refused) {
            draft = before;
            saved = wasSaved;
            return o;
        }
        undo.clear();
        redo.clear();
        return o;
    }

    /**
     * {@code open(quest id)} for a quest made in the constructor: its draft, as saved beside it. {@code same}: it
     * stays the same quest (saving writes over it); otherwise it's a copy with an id of its own.
     */
    public Outcome open(Map<String, Object> savedDraft, boolean same) {
        if (savedDraft == null || !Draft.FORMAT.equals(savedDraft.get("format"))) {
            return new Refused("unknown", "Only quests made in the constructor can be opened in this build.");
        }
        String needs = needsMod(savedDraft);
        if (needs != null) return new Refused("needs_mod", ctx.words().say("questgenerator.constructor.needs_mod", ctx.catalog().modName(needs)));
        Map<String, Object> d = Draft.copy(savedDraft);
        d.remove("format");
        d.remove("format_version");
        if (d.get("template") instanceof String old) {
            Template t = template(old);
            d.put("template", t != null ? t.fullId() : Draft.templateId(old));
        }
        if (!same) {
            d.put("name", ctx.words().say("questgenerator.constructor.copy_of", Draft.str(d, "name")));
            d.put("id", freeId(Draft.slug(Draft.str(d, "name"))));
        }
        Map<String, Object> before = draft;
        boolean wasSaved = saved;
        draft = d;
        saved = same;
        Outcome o = check(ctx.words().say("questgenerator.constructor.change.open", Draft.str(d, "name")));
        if (o instanceof Refused) {
            draft = before;
            saved = wasSaved;
            return o;
        }
        undo.clear();
        redo.clear();
        return o;
    }

    /** {@code set(field, value)}: a quest-wide field (section 3). Values arrive as the window sends them, as text. */
    public Outcome set(String field, Object value) {
        if (draft == null) return noDraft();
        Map<String, Object> d = Draft.copy(draft);
        String v = value == null ? null : String.valueOf(value).trim();
        switch (field) {
            case "name" -> {
                if (v == null || v.isEmpty()) return new Refused("bounds", "A quest needs a name.");
                if (v.length() > 80) return new Refused("bounds", "A name is at most 80 characters.");
                d.put("name", v);
                if (!saved) d.put("id", freeId(Draft.slug(v)));
            }
            case "summary" -> d.put("summary", v == null ? "" : clip(v));
            case "scope" -> {
                if (!List.of("personal", "shared").contains(v)) return bounds(field, v);
                d.put("scope", v);
            }
            case "repeat" -> {
                if (!List.of("once", "daily", "always").contains(v)) return bounds(field, v);
                d.put("repeat", v);
            }
            case "gate" -> {
                if (!List.of("none", "night", "day", "rain", "underground", "occasion").contains(v)) return bounds(field, v);
                d.put("gate", v);
            }
            case "occasion" -> d.put("occasion", v == null || v.isEmpty() ? null : v);
            case "zone" -> {
                Long z = whole(v, 1, 10);
                if (z == null) return new Refused("bounds", "The zone is a whole number from 1 to 10.");
                d.put("zone", z);
                // A template's zone kits follow the zone (its zone_kits prefix + the zone).
                String kit = Draft.str(d, "reward");
                if (kit != null) d.put("reward", zoneKit(d, kit, z, ctx.catalog().kits()));
            }
            case "band" -> {
                if (!List.of("errand", "standard", "hard").contains(v)) return bounds(field, v);
                d.put("band", v);
            }
            case "reward" -> {
                if (v != null && !v.isEmpty() && !ctx.catalog().kits().isEmpty() && !ctx.catalog().kits().contains(v)) {
                    return new Refused("unknown", "There's no kit \"" + v + "\" in Generous Operator's catalog.");
                }
                d.put("reward", v == null || v.isEmpty() ? null : v);
            }
            case "time_limit" -> {
                Long t = whole(v == null || v.isEmpty() ? "0" : v, 0, 86400);
                if (t == null) return new Refused("bounds", "The time limit is in seconds, from 0 (none) to 86400.");
                d.put("time_limit", t);
            }
            case "default_mode" -> {
                if (!Draft.modesOn(d).contains(v)) return new Refused("bounds", "That mode isn't switched on.");
                d.put("default_mode", v);
            }
            case "mode.easy", "mode.medium", "mode.hard" -> {
                Map<String, Object> modes = Draft.obj(d, "modes");
                if (modes == null) {
                    modes = new LinkedHashMap<>();
                    d.put("modes", modes);
                }
                String mode = field.substring(5);
                if (Boolean.parseBoolean(v) && Draft.modeLater(d, mode)) {
                    return new Refused("later", ctx.words().say("questgenerator.constructor.mode_later"));
                }
                String needs = Draft.modeNeeds(d, mode);
                if (Boolean.parseBoolean(v) && !ctx.installed(needs)) {
                    return new Refused("needs_mod", ctx.words().say("questgenerator.constructor.needs_mod", ctx.catalog().modName(needs)));
                }
                modes.put(mode, Boolean.parseBoolean(v));
            }
            default -> {
                return new Refused("unknown", "There's no quest field \"" + field + "\".");
            }
        }
        return apply(d, ctx.words().say("questgenerator.constructor.change.set", ctx.words().say("questgenerator.constructor.field." + field)));
    }

    /** {@code add_step(kind)}: a step at the end, with its kind's defaults from the draft's template. */
    public Outcome addStep(String kind) {
        if (draft == null) return noDraft();
        StepKind k = StepKind.of(kind);
        if (k == null) return new Refused("unknown", "There's no step kind \"" + kind + "\".");
        if (k.needsMapper() && !ctx.mapper()) return new Refused("needs_mapper", ctx.words().say("questgenerator.constructor.needs_mapper"));
        if (Draft.steps(draft).size() >= 20) return new Refused("bounds", "A constructor quest has at most 20 steps.");
        Map<String, Object> d = Draft.copy(draft);
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("kind", k.id);
        Map<String, Object> defaults = defaults(k);
        if (defaults != null) s.putAll(Draft.copy(defaults));
        steps(d).add(s);
        return apply(d, ctx.words().say("questgenerator.constructor.change.add", ctx.words().say("questgenerator.constructor.kind." + k.id)));
    }

    public Outcome removeStep(int n) {
        if (draft == null) return noDraft();
        if (n < 1 || n > Draft.steps(draft).size()) return noStep(n);
        Map<String, Object> d = Draft.copy(draft);
        steps(d).remove(n - 1);
        shiftOverrides(d, n, -1);
        return apply(d, ctx.words().say("questgenerator.constructor.change.remove", n));
    }

    /** {@code move_step(n, up|down)}. */
    public Outcome moveStep(int n, boolean up) {
        if (draft == null) return noDraft();
        int size = Draft.steps(draft).size();
        if (n < 1 || n > size) return noStep(n);
        int to = up ? n - 1 : n + 1;
        if (to < 1 || to > size) return new Refused("bounds", up ? "It's already the first step." : "It's already the last step.");
        Map<String, Object> d = Draft.copy(draft);
        List<Object> l = steps(d);
        Object s = l.remove(n - 1);
        l.add(to - 1, s);
        swapOverrides(d, n, to);
        return apply(d, ctx.words().say("questgenerator.constructor.change.move", n, to));
    }

    public Outcome duplicateStep(int n) {
        if (draft == null) return noDraft();
        if (n < 1 || n > Draft.steps(draft).size()) return noStep(n);
        if (Draft.steps(draft).size() >= 20) return new Refused("bounds", "A constructor quest has at most 20 steps.");
        Map<String, Object> d = Draft.copy(draft);
        List<Object> l = steps(d);
        shiftOverrides(d, n + 1, +1);
        l.add(n, Draft.copy(l.get(n - 1)));
        return apply(d, ctx.words().say("questgenerator.constructor.change.duplicate", n));
    }

    /**
     * {@code set_step(n, field, value)}. Text, numbers and choices arrive as text; places and areas as their
     * values (see {@link Draft}); items, NPCs and blocks as game ids.
     */
    public Outcome setStep(int n, String field, Object value) {
        if (draft == null) return noDraft();
        if (n < 1 || n > Draft.steps(draft).size()) return noStep(n);
        Map<String, Object> d = Draft.copy(draft);
        Map<String, Object> s = Draft.steps(d).get(n - 1);
        StepKind k = StepKind.of(Draft.str(s, "kind"));
        StepKind.Field f = k == null ? null : k.field(field);
        if (f == null) return new Refused("unknown", "A " + (k == null ? "step" : k.id) + " step has no field \"" + field + "\".");
        Object v;
        Outcome bad = null;
        String text = value == null ? null : String.valueOf(value).trim();
        switch (f.type()) {
            case WHOLE -> {
                Long x = whole(text == null || text.isEmpty() ? String.valueOf(f.min()) : text, f.min(), f.max());
                if (x == null) bad = new Refused("bounds", ctx.words().say("questgenerator.constructor.field." + field) + ": a whole number from " + f.min() + " to " + f.max() + ".");
                v = x;
            }
            case BOOL -> v = Boolean.parseBoolean(text);
            case CHOICE -> {
                if (!f.choices().contains(text)) bad = bounds(field, text);
                v = text;
            }
            case TEXT -> {
                if ("reward".equals(field) && text != null && !text.isEmpty() && !ctx.catalog().kits().isEmpty() && !ctx.catalog().kits().contains(text)) {
                    bad = new Refused("unknown", "There's no kit \"" + text + "\" in Generous Operator's catalog.");
                }
                v = text == null || text.isEmpty() ? null : clip(text);
            }
            case ITEM, NPC, BLOCK -> {
                if (text == null || text.isEmpty()) {
                    bad = new Refused("bounds", ctx.words().say("questgenerator.constructor.field." + field) + " can't be empty.");
                } else {
                    Boolean known = f.type() == StepKind.Type.ITEM ? ctx.catalog().item(text) : f.type() == StepKind.Type.NPC ? ctx.catalog().npc(text) : ctx.catalog().block(text);
                    if (Boolean.FALSE.equals(known)) bad = new Refused("unknown", "The game has no " + f.type().name().toLowerCase() + " \"" + text + "\".");
                }
                v = text;
            }
            case PLACE -> {
                bad = checkPlace(value);
                v = Draft.copy(value);
            }
            case AREA -> {
                if (!(value instanceof Map<?, ?> m)) {
                    bad = new Refused("bounds", "An area is a centre and a radius.");
                    v = null;
                } else {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> a = (Map<String, Object>) m;
                    bad = checkPlace(a.get("centre"));
                    long r = Draft.whole(a, "radius", -1);
                    if (bad == null && (r < 2 || r > 128)) bad = new Refused("bounds", "An area's radius is from 2 to 128 blocks.");
                    v = Draft.copy(a);
                }
            }
            default -> v = text;
        }
        if (bad != null) return bad;
        if (v == null) s.remove(field);
        else s.put(field, v);
        return apply(d, ctx.words().say("questgenerator.constructor.change.step", n, ctx.words().say("questgenerator.constructor.field." + field)));
    }

    /** Records where the author stands as a named place in the binding (the "Here" button), for a step's field. */
    public Outcome pickHere(int n, String field, String world, double x, double y, double z) {
        if (draft == null) return noDraft();
        String name = placeName(world, x, y, z);
        Map<String, Object> place = Draft.map("from", "here", "place", name);
        StepKind.Field f = fieldOf(n, field);
        Object value = f != null && f.type() == StepKind.Type.AREA ? Draft.map("centre", place, "radius", radiusOf(n, field)) : place;
        return withPlace(name, world, x, y, z, () -> setStep(n, field, value));
    }

    /**
     * {@code set_mode(mode, field, value)}: a mode's override of a step field ({@link Draft#MODE_FIELDS}): a treasure's
     * {@code hidden}, any step's {@code reward} (a kit per mode, or empty for the step's own), a route's
     * {@code light} ("true" or "false"), or any step's {@code skip} ("true" leaves it out in that mode). A value equal
     * to the step's own removes the override.
     */
    public Outcome setMode(String mode, int n, String field, String value) {
        if (draft == null) return noDraft();
        if (!Draft.modesOn(draft).contains(mode)) return new Refused("bounds", "That mode isn't switched on.");
        if (n < 1 || n > Draft.steps(draft).size()) return noStep(n);
        Map<String, Object> d = Draft.copy(draft);
        Map<String, Object> step = Draft.steps(d).get(n - 1);
        StepKind kind = StepKind.of(Draft.str(step, "kind"));
        String v = value == null ? "" : value.trim();
        String own;
        switch (field) {
            case Draft.SKIP -> {
                if (!v.isEmpty() && !List.of("true", "false").contains(v)) return bounds(field, v);
                own = "false";
                if (v.isEmpty()) v = "false";
            }
            case "hidden" -> {
                if (kind != StepKind.TREASURE) return new Refused("unknown", "Only a treasure step is hidden.");
                if (!v.isEmpty() && !List.of("open", "buried").contains(v)) return bounds(field, v);
                own = Draft.str(step, "hidden");
            }
            case "light" -> {
                if (kind != StepKind.ROUTE) return new Refused("unknown", "Only a route step lights its way.");
                if (!v.isEmpty() && !List.of("true", "false").contains(v)) return bounds(field, v);
                own = String.valueOf(Draft.flag(step, "light"));
            }
            case "reward" -> {
                if (!v.isEmpty() && !v.startsWith(Compiler.BOON) && !ctx.catalog().kits().isEmpty() && !ctx.catalog().kits().contains(v)) {
                    return new Refused("unknown", "There's no kit \"" + v + "\" in Generous Operator's catalog.");
                }
                own = Draft.str(step, "reward");
            }
            default -> {
                return new Refused("unknown", "A mode can change where a treasure is hidden, a step's reward, a route's lights, or leave a step out.");
            }
        }
        Map<String, Object> ov = Draft.obj(d, "overrides");
        if (ov == null) {
            ov = new LinkedHashMap<>();
            d.put("overrides", ov);
        }
        Map<String, Object> m = Draft.obj(ov, mode);
        if (m == null) {
            m = new LinkedHashMap<>();
            ov.put(mode, m);
        }
        if (v.isEmpty() || v.equals(own)) m.remove(n + "." + field);
        else m.put(n + "." + field, v);
        return apply(d, ctx.words().say("questgenerator.constructor.change.mode", ctx.words().say("questgenerator.constructor.mode." + mode), n));
    }

    public Outcome undo() {
        if (undo.isEmpty()) return new Refused("bounds", "Nothing to undo.");
        redo.push(draft);
        draft = undo.pop();
        return check(ctx.words().say("questgenerator.constructor.change.undo"));
    }

    public Outcome redo() {
        if (redo.isEmpty()) return new Refused("bounds", "Nothing to redo.");
        undo.push(draft);
        draft = redo.pop();
        return check(ctx.words().say("questgenerator.constructor.change.redo"));
    }

    /**
     * {@code save()}: the quest file, the draft and the words. Writing over a quest already in the pack needs
     * {@code confirm}, unless this draft was opened from it.
     */
    public Object save(boolean confirm) {
        if (draft == null) return noDraft();
        if (readout == null || !readout.valid()) return new Refused("invalid", "The quest isn't valid yet.");
        String id = Draft.str(draft, "id");
        if (!saved && !confirm && taken(id)) {
            return new Refused("exists", "There's already a quest \"" + id + "\" on this server. Save again to write over it.");
        }
        Compiler.Compiled c = Compiler.compile(draft, id, ctx.game(), ctx.words());
        Map<String, Object> keep = new LinkedHashMap<>();
        keep.put("format", Draft.FORMAT);
        keep.put("format_version", "1.0");
        keep.putAll(draft);
        saved = true;
        savedHere.add(id);
        return new Saved(id, Json.write(c.quest()), Json.write(keep), c.texts());
    }

    /** {@code try()}: the draft as a test quest of its own ({@code try-<id>}), for the adapter to start for the author. */
    public Object tryIt() {
        if (draft == null) return noDraft();
        if (readout == null || !readout.valid()) return new Refused("invalid", "The quest isn't valid yet.");
        return Compiler.compile(draft, "try-" + Draft.str(draft, "id"), ctx.game(), ctx.words());
    }

    /** The quest as it would be written now (for tests and the window's "show the file"). */
    public Compiler.Compiled compiled() {
        return draft == null ? null : Compiler.compile(draft, Draft.str(draft, "id"), ctx.game(), ctx.words());
    }

    // ---- checking -------------------------------------------------------------------------------------------

    private Outcome apply(Map<String, Object> d, String change) {
        Map<String, Object> before = draft;
        Readout r = readout;
        draft = d;
        Outcome o = check(change);
        if (o instanceof Refused) {
            draft = before;
            readout = r;
            return o;
        }
        undo.push(before);
        if (undo.size() > 100) undo.removeLast();
        redo.clear();
        return o;
    }

    /** Writes the draft out and checks it; refuses when the loader would refuse it. */
    private Outcome check(String change) {
        String id = Draft.str(draft, "id");
        // No steps yet (the Epic template starts empty): not a quest yet, but a fine draft. Save and Try it wait.
        if (Draft.steps(draft).isEmpty()) {
            readout = new Readout(false, List.of(), List.of(ctx.words().say("questgenerator.constructor.warn.no_steps")), needs(), change,
                    Sentences.writtenOut(draft, ctx.words()));
            return new Ok(readout);
        }
        Compiler.Compiled c = Compiler.compile(draft, id, ctx.game(), ctx.words());
        ModContent mc = ContentLoader.load(Compiler.MOD, Map.of("quests/" + id + ".json", Json.write(c.quest())), ctx.lookups());
        List<String> refusals = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (Problem p : mc.problems()) {
            if (p.refused()) refusals.add(p.message() + " (" + p.pointer() + ")");
            else if (!Problem.MISSING_TEXT.equals(p.code())) warnings.add(p.message());
        }
        if (!refusals.isEmpty()) return new Refused("invalid", ctx.words().say("questgenerator.constructor.refused", refusals.get(0)));
        List<Map<String, Object>> steps = Draft.steps(draft);
        if (steps.isEmpty()) warnings.add(ctx.words().say("questgenerator.constructor.warn.no_steps"));
        for (int n = 0; n < steps.size(); n++) {
            String hint = Draft.str(steps.get(n), "hint");
            if (hint == null || hint.isBlank()) warnings.add(ctx.words().say("questgenerator.constructor.warn.no_hint", n + 1));
        }
        List<String> rewards = new ArrayList<>();
        if (Draft.str(draft, "reward") != null) rewards.add(Draft.str(draft, "reward"));
        for (Map<String, Object> s : steps) {
            if (Draft.str(s, "reward") != null) rewards.add(Draft.str(s, "reward"));
        }
        for (String kit : new java.util.LinkedHashSet<>(rewards)) {
            if (kit.isEmpty()) continue;
            if (kit.startsWith(Compiler.BOON)) {
                String effect = kit.substring(Compiler.BOON.length());
                Double rated = ctx.catalog().boonSteps(effect);
                if (rated != null && rated > 1) warnings.add(ctx.words().say("questgenerator.constructor.warn.boon_strong", effect, rated));
                continue;
            }
            // What Generous Operator itself says about giving it for the server's quests: a trust refusal says so
            // in words (2026-11-17 playtest, s4.3: a chest left empty, "some permissions error"); others are power.
            String refused = ctx.catalog().rewardCheck(kit);
            String source = ctx.catalog().kitSource(kit);
            if (refused != null && refused.startsWith("not_trusted")) {
                warnings.add(ctx.words().say("questgenerator.constructor.warn.kit_trust", kit, source == null ? "another mod" : source));
            } else if (refused != null) {
                warnings.add(ctx.words().say("questgenerator.constructor.warn.too_powerful", kit, refused));
            } else {
                // Typed in by id, though the picker leaves it out: say why (constructor.md 8).
                String unfit = unfit(kit);
                if (unfit != null) warnings.add(ctx.words().say("questgenerator.constructor.warn.not_offered", kit, unfit));
                else if ("over".equals(ctx.catalog().rewardSize(kit, Draft.whole(draft, "zone", 1), band()))) {
                    warnings.add(ctx.words().say("questgenerator.constructor.warn.over_band", kit, band()));
                }
            }
        }
        readout = new Readout(true, List.of(), warnings, needs(), change, Sentences.writtenOut(draft, ctx.words()));
        return new Ok(readout);
    }

    /** The mods the quest needs, by name. */
    private List<String> needs() {
        List<String> out = new ArrayList<>();
        boolean mapper = usesMapper(draft);
        for (Map<String, Object> s : Draft.steps(draft)) {
            if (StepKind.of(Draft.str(s, "kind")) == StepKind.ROUTE) mapper = true;
        }
        if (mapper) out.add("Hal's Mapper");
        boolean rewards = Draft.str(draft, "reward") != null;
        for (Map<String, Object> s : Draft.steps(draft)) {
            if (Draft.str(s, "reward") != null) rewards = true;
        }
        if (rewards) out.add("Generous Operator");
        if ("occasion".equals(Draft.str(draft, "gate"))) out.add("Calendar & Seasons");
        return out;
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    /** Whether any place in the draft is one Hal's Mapper finds. */
    private static boolean usesMapper(Object v) {
        if (v instanceof Map<?, ?> m) {
            Object from = m.get("from");
            if ("site".equals(from) || "prefab".equals(from) || "nearest".equals(from) || "route".equals(from)) return true;
            for (Object o : m.values()) {
                if (usesMapper(o)) return true;
            }
        } else if (v instanceof List<?> l) {
            for (Object o : l) {
                if (usesMapper(o)) return true;
            }
        }
        return false;
    }

    private Refused checkPlace(Object value) {
        if (!(value instanceof Map<?, ?> m)) return new Refused("bounds", "A place is where the quest starts, the world spawn, a place you marked, or one Hal's Mapper finds.");
        String from = String.valueOf(m.get("from"));
        switch (from) {
            case "start", "spawn" -> {
                return null;
            }
            case "here" -> {
                return Draft.places(draft).containsKey(String.valueOf(m.get("place"))) ? null : new Refused("unknown", "That marked place isn't in this quest.");
            }
            case "site", "prefab", "nearest", "route" -> {
                return ctx.mapper() ? null : new Refused("needs_mapper", ctx.words().say("questgenerator.constructor.needs_mapper"));
            }
            default -> {
                return new Refused("bounds", "There's no kind of place \"" + from + "\".");
            }
        }
    }

    /** Adds the named place to the draft (so the value refers to something that exists), then runs the command. */
    private Outcome withPlace(String name, String world, double x, double y, double z, java.util.function.Supplier<Outcome> then) {
        Map<String, Object> before = draft;
        Map<String, Object> d = Draft.copy(draft);
        Map<String, Object> places = Draft.obj(d, "places");
        if (places == null) {
            places = new LinkedHashMap<>();
            d.put("places", places);
        }
        places.put(name, Draft.map("at", List.of((double) Math.round(x), (double) Math.round(y), (double) Math.round(z)), "world", world));
        draft = d;
        Outcome o = then.get();
        if (o instanceof Refused) {
            draft = before;
            return o;
        }
        // The step command pushed the draft with the place but not the field; undo should go back past both.
        if (!undo.isEmpty()) {
            undo.pop();
            undo.push(before);
        }
        return o;
    }

    private String placeName(String world, double x, double y, double z) {
        Map<String, Object> places = Draft.places(draft);
        for (Map.Entry<String, Object> e : places.entrySet()) {
            if (e.getValue() instanceof Map<?, ?> m && m.get("at") instanceof List<?> at && at.size() == 3 && world.equals(m.get("world"))
                    && near(at.get(0), x) && near(at.get(1), y) && near(at.get(2), z)) return e.getKey();
        }
        int i = 1;
        while (places.containsKey("here" + i)) i++;
        return "here" + i;
    }

    private static boolean near(Object a, double b) {
        return a instanceof Number n && Math.abs(n.doubleValue() - Math.round(b)) < 0.5;
    }

    private StepKind.Field fieldOf(int n, String field) {
        List<Map<String, Object>> steps = Draft.steps(draft);
        if (n < 1 || n > steps.size()) return null;
        StepKind k = StepKind.of(Draft.str(steps.get(n - 1), "kind"));
        return k == null ? null : k.field(field);
    }

    private long radiusOf(int n, String field) {
        Map<String, Object> a = Draft.obj(Draft.steps(draft).get(n - 1), field);
        return Draft.whole(a, "radius", 24);
    }

    private Map<String, Object> defaults(StepKind k) {
        Template t = template(Draft.str(draft, "template"));
        Map<String, Object> d = t == null ? null : Draft.obj(t.defaults(), k.id);
        if (d != null) return d;
        // A kind the template gives no defaults for takes QuestGenerator's own (template-format.md, section 2),
        // whatever order the other mods' templates loaded in.
        for (Template own : templates.values()) {
            if (!Template.OWN.equals(own.mod())) continue;
            d = Draft.obj(own.defaults(), k.id);
            if (d != null) return d;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> steps(Map<String, Object> d) {
        Object l = d.get("steps");
        if (!(l instanceof List<?>)) {
            l = new ArrayList<>();
            d.put("steps", l);
        }
        return (List<Object>) l;
    }

    /** Mode overrides follow their step when steps shift: from step {@code from} on, by {@code by}. */
    private static void shiftOverrides(Map<String, Object> d, int from, int by) {
        Map<String, Object> ov = Draft.obj(d, "overrides");
        if (ov == null) return;
        for (Object m : ov.values()) {
            if (!(m instanceof Map<?, ?> mm)) continue;
            @SuppressWarnings("unchecked")
            Map<String, Object> mode = (Map<String, Object>) mm;
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : mode.entrySet()) {
                int dot = e.getKey().indexOf('.');
                int n = Integer.parseInt(e.getKey().substring(0, dot));
                if (by < 0 && n == from) continue;
                out.put((n >= from ? n + by : n) + e.getKey().substring(dot), e.getValue());
            }
            mode.clear();
            mode.putAll(out);
        }
    }

    private static void swapOverrides(Map<String, Object> d, int a, int b) {
        Map<String, Object> ov = Draft.obj(d, "overrides");
        if (ov == null) return;
        for (Object m : ov.values()) {
            if (!(m instanceof Map<?, ?> mm)) continue;
            @SuppressWarnings("unchecked")
            Map<String, Object> mode = (Map<String, Object>) mm;
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : mode.entrySet()) {
                int dot = e.getKey().indexOf('.');
                int n = Integer.parseInt(e.getKey().substring(0, dot));
                out.put((n == a ? b : n == b ? a : n) + e.getKey().substring(dot), e.getValue());
            }
            mode.clear();
            mode.putAll(out);
        }
    }

    private String freeId(String base) {
        String id = base;
        int i = 2;
        while (taken(id)) id = base + "-" + i++;
        return id;
    }

    private boolean taken(String id) {
        return ctx.existing().contains(id) || savedHere.contains(id);
    }

    private static Long whole(String text, long min, long max) {
        if (text == null || text.isEmpty() || text.length() > 12) return null;
        long v = 0;
        for (char c : text.toCharArray()) {
            if (c < '0' || c > '9') return null;
            v = v * 10 + (c - '0');
        }
        return v < min || v > max ? null : v;
    }

    private static String clip(String s) {
        return s.length() > 300 ? s.substring(0, 300) : s;
    }

    private Refused bounds(String field, String v) {
        return new Refused("bounds", "\"" + v + "\" isn't one of the choices for " + ctx.words().say("questgenerator.constructor.field." + field) + ".");
    }

    private static Refused noDraft() {
        return new Refused("no_draft", "Start a quest from a template first.");
    }

    private static Refused noStep(int n) {
        return new Refused("bounds", "There's no step " + n + ".");
    }
}
