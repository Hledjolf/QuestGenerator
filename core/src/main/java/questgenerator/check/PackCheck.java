package questgenerator.check;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import questgenerator.construct.Template;
import questgenerator.json.Json;
import questgenerator.load.ContentLoader;
import questgenerator.load.Lookups;
import questgenerator.load.ModContent;
import questgenerator.load.Names;
import questgenerator.load.Overrides;
import questgenerator.load.PackCommands;
import questgenerator.model.Condition;
import questgenerator.model.Node;
import questgenerator.model.Problem;
import questgenerator.model.Quest;
import questgenerator.model.Step;
import questgenerator.model.Walk;

/**
 * Checks one mod's quest files offline, for their author: what a server checks at boot (the same loader and the same
 * validator), the pack's templates and command root, and what those name in other mods, as far as the mods are given.
 * What only a server can tell is listed as unchecked, never as an error. For a release it adds the rules for showcase
 * quests (quest-format.md 3.8): nothing lasting in the world, text fit for everyone, hints and small rewards.
 */
public final class PackCheck {
    private PackCheck() {}

    /**
     * One mod, as its files say.
     *
     * @param mod     its id
     * @param version its version, or null
     * @param files   the JSON files under {@code questgenerator/}, by path there
     * @param words   its texts by key, in its default language
     * @param kits    the kits in its Generous Operator catalog: local id to whether it's reissuable
     */
    public record Pack(String mod, String version, Map<String, String> files, Map<String, String> words, Map<String, Boolean> kits) {}

    public enum Level { ERROR, WARNING, UNCHECKED }

    /** One finding. {@code file}, {@code id} and {@code pointer} may be empty. */
    public record Line(Level level, String code, String file, String id, String pointer, String message) {
        static Line of(Problem p) {
            return new Line(p.refused() ? Level.ERROR : Level.WARNING, p.code(), p.file(), p.id(), p.pointer(), p.message());
        }

        /** {@code ERROR dead_end quests/hunt.json hunt /steps/0: ...}. */
        public String text() {
            StringBuilder b = new StringBuilder(level.name()).append(' ').append(code);
            if (!file.isEmpty()) b.append(' ').append(file);
            if (!id.isEmpty()) b.append(' ').append(id);
            if (!pointer.isEmpty()) b.append(' ').append(pointer);
            return b.append(": ").append(message).toString();
        }
    }

    /**
     * @param quests    the quests that load, by full id
     * @param showcase  those of them that are showcase quests
     * @param templates the constructor templates that read, by full id
     */
    public record Result(List<String> quests, List<String> showcase, List<String> templates, List<Line> lines) {
        public int count(Level level) {
            int n = 0;
            for (Line l : lines) {
                if (l.level() == level) n++;
            }
            return n;
        }

        /** 0: clean. 1: something is refused, or breaks a release rule. 2: warnings only. */
        public int exitCode() {
            return count(Level.ERROR) > 0 ? 1 : count(Level.WARNING) > 0 ? 2 : 0;
        }
    }

    /** The codes this check adds to the format's own. */
    public static final String UNKNOWN_KIT = "unknown_kit";
    public static final String BAD_TEMPLATE = "template";
    public static final String BAD_COMMANDS = "commands";
    public static final String BAD_OVERRIDE = "override";
    /** A creature file ({@code creatures/*.json}) that doesn't read. */
    public static final String BAD_CREATURES = "creatures";
    public static final String SHOWCASE_LASTING = "showcase_lasting";
    public static final String SHOWCASE_TEXT = "showcase_text";
    public static final String SHOWCASE_NO_HINT = "showcase_no_hint";
    public static final String SHOWCASE_REWARD = "showcase_reward";
    /** Codes of what couldn't be checked here. */
    public static final String OTHER_MOD = "other_mod";
    public static final String CONDITION = "condition";
    public static final String REWARD_SIZE = "reward_size";
    /** A condition CommandDeck answers that doesn't fit its rules: it could never be true. */
    public static final String CONDITION_SCHEMA = "condition_schema";

    /**
     * @param others  the other mods at hand, whose kits, quests and texts resolve
     * @param release whether to hold showcase quests to the release rules
     * @param private_ words no showcase quest's text may hold in a release (whole words, any case)
     */
    public static Result check(Pack pack, List<Pack> others, boolean release, List<String> private_) {
        return check(pack, others, release, private_, null);
    }

    /** @param rules CommandDeck's check of a condition, or null when CommandDeck isn't at hand */
    public static Result check(Pack pack, List<Pack> others, boolean release, List<String> private_, SharedConditions.Rules rules) {
        return new Run(pack, others, rules).go(release, private_);
    }

    /**
     * Checks a server's overrides of a mod ({@code overrides/<mod>/}): each one's shape, and the mod's files with
     * them applied.
     */
    public static Result checkOverrides(Pack pack, Map<String, String> overrides, List<Pack> others) {
        return checkOverrides(pack, overrides, others, null);
    }

    public static Result checkOverrides(Pack pack, Map<String, String> overrides, List<Pack> others, SharedConditions.Rules rules) {
        Overrides.Result r = Overrides.apply(pack.mod(), pack.version(), pack.files(), overrides);
        List<Line> lines = new ArrayList<>();
        for (String l : r.lines()) {
            if (l.contains(" refused: ")) lines.add(new Line(Level.ERROR, BAD_OVERRIDE, "", "", "", l));
        }
        for (String c : r.checks()) lines.add(new Line(Level.WARNING, BAD_OVERRIDE, "", "", "", c));
        Result merged = check(new Pack(pack.mod(), pack.version(), r.files(), pack.words(), pack.kits()), others, false, List.of(), rules);
        lines.addAll(merged.lines());
        return new Result(merged.quests(), merged.showcase(), merged.templates(), lines);
    }

    private static final class Run {
        private final Pack pack;
        private final Map<String, Pack> mods = new LinkedHashMap<>();
        private final Map<String, ModContent> loaded = new HashMap<>();
        private final List<Line> lines = new ArrayList<>();
        /** What's been said already, so one missing mod isn't a line per place that names it. */
        private final Set<String> said = new HashSet<>();

        private final SharedConditions.Rules rules;

        Run(Pack pack, List<Pack> others, SharedConditions.Rules rules) {
            this.pack = pack;
            this.rules = rules;
            for (Pack p : others) mods.put(p.mod().toLowerCase(Locale.ROOT), p);
            mods.put(pack.mod().toLowerCase(Locale.ROOT), pack);
        }

        private final Lookups lookups = new Lookups() {
            @Override
            public String text(String key) {
                for (Pack p : mods.values()) {
                    String s = p.words().get(key);
                    if (s != null) return s;
                }
                return null;
            }

            @Override
            public boolean hasText() {
                return true;
            }

            @Override
            public Boolean kitReissuable(String kit) {
                Pack p = mods.get(Names.modOf(kit, pack.mod()).toLowerCase(Locale.ROOT));
                return p == null ? null : p.kits().get(Names.localOf(kit));
            }
        };

        Result go(boolean release, List<String> private_) {
            ModContent c = ContentLoader.load(pack.mod(), pack.files(), lookups);
            for (Problem p : c.problems()) lines.add(Line.of(p));
            List<String> templates = otherFiles(c);
            List<String> showcase = new ArrayList<>();
            for (Quest q : c.quests().values()) {
                names(q);
                if (q.showcase() == null) continue;
                showcase.add(q.fullId());
                if (release) releaseRules(q, private_);
            }
            sharedConditions(c);
            return new Result(c.questIds(), showcase, templates, lines);
        }

        private void add(Level level, String code, String file, String id, String pointer, String message) {
            lines.add(new Line(level, code, file, id, pointer, message));
        }

        private void unchecked(String code, String message) {
            if (said.add(code + message)) add(Level.UNCHECKED, code, "", "", "", message);
        }

        // ---- the files that aren't quests ----------------------------------------------------------------------

        private List<String> otherFiles(ModContent c) {
            Map<String, String> templates = new TreeMap<>();
            for (String file : c.ignored()) {
                String text = pack.files().get(file);
                Object format;
                try {
                    format = Json.parseObject(text).get("format");
                } catch (RuntimeException e) {
                    continue; // the loader refused it already
                }
                if (PackCommands.FILE.equals(file)) {
                    for (String p : PackCommands.read(pack.mod(), text, c.listedQuestIds(), c.givers().keySet()).problems()) {
                        add(Level.ERROR, BAD_COMMANDS, file, "", "", p);
                    }
                } else if (Template.FORMAT.equals(format)) {
                    try {
                        Template t = Template.read(pack.mod(), text);
                        String first = templates.putIfAbsent(t.fullId(), file);
                        if (first != null) add(Level.ERROR, BAD_TEMPLATE, file, t.id(), "/id", "this mod already has a template \"" + t.id() + "\", in " + first);
                        for (String key : new String[] {t.title(), t.summary(), t.name()}) {
                            if (key != null && lookups.text(key) == null) {
                                add(Level.WARNING, Problem.MISSING_TEXT, file, t.id(), "", "\"" + key + "\" has no translation; players will see the key");
                            }
                        }
                        if (t.zoneKits() != null) otherMod(Names.modOf(t.zoneKits(), pack.mod()), "the kits " + t.zoneKits() + "...");
                    } catch (IllegalArgumentException e) {
                        add(Level.ERROR, BAD_TEMPLATE, file, "", "", e.getMessage());
                    }
                } else if (questgenerator.load.Creatures.FORMAT.equals(format)) {
                    if (!file.startsWith(questgenerator.load.Creatures.DIR)) {
                        add(Level.ERROR, BAD_CREATURES, file, "", "", "a creature file is read only from " + questgenerator.load.Creatures.DIR + ", so this one is left out");
                    }
                    for (String p : questgenerator.load.Creatures.problems(text)) add(Level.ERROR, BAD_CREATURES, file, "", "", p);
                } else {
                    add(Level.WARNING, Problem.INVALID, file, "", "/format", (format == null ? "this file has no \"format\"" : "\"" + format + "\" isn't one of QuestGenerator's formats")
                            + ", so it's left out (quests: \"" + ContentLoader.FORMAT + "\"; templates: \"" + Template.FORMAT + "\"; creatures: \""
                            + questgenerator.load.Creatures.FORMAT + "\")");
                }
            }
            return List.copyOf(templates.keySet());
        }

        // ---- what a quest names outside itself -----------------------------------------------------------------

        private void names(Quest q) {
            boolean gives = false;
            for (String mod : q.showcase() == null ? List.<String>of() : q.showcase().with()) otherMod(mod, "what the quest does with its partner");
            for (Step.Reward r : Walk.rewards(q)) {
                gives = true;
                for (String kit : r.kits()) kit(q, kit, r.pointer());
                effect(r.effect());
            }
            for (Quest.QuestItem i : q.items().values()) kit(q, i.kit(), i.pointer());
            for (Node a : Walk.actions(q)) {
                switch (a.type()) {
                    case "give" -> {
                        gives |= a.text("kit") != null;
                        kit(q, a.text("kit"), a.pointer());
                    }
                    case "place_block" -> {
                        gives |= a.text("fill") != null;
                        kit(q, a.text("fill"), a.pointer());
                    }
                    case "start_quest" -> quest(q, a.text("quest"), a.pointer());
                    case "apply_effect", "remove_effect" -> effect(a.text("effect"));
                    case "command" -> unchecked(OTHER_MOD, "the command " + a.text("line") + ": what it does is known only in game");
                    case "run_macro" -> unchecked(OTHER_MOD, "the macro " + a.text("macro") + ": CommandDeck's, checked in game");
                    default -> { }
                }
            }
            for (Node o : Walk.objectives(q)) {
                String type = "event".equals(o.type()) ? o.text("event") : null;
                if (type != null && !type.startsWith("questgenerator.")) unchecked(OTHER_MOD, "the event " + type + ": its mod registers it while the server runs");
                if ("perform".equals(o.type()) && o.text("rule") != null) unchecked(OTHER_MOD, "the rule " + o.text("rule") + ": CustomAffordances knows it in game");
            }
            for (Node a : q.aliases().values()) {
                String place = a.text("place");
                if (place != null && place.indexOf('/') >= 0) unchecked(OTHER_MOD, "the place " + place + ": its mod registers it while the server runs");
            }
            for (Condition c : Walk.conditions(q)) {
                String near = "near".equals(c.type()) ? c.text("at") : null;
                if (near != null && near.indexOf('/') >= 0) unchecked(OTHER_MOD, "the place " + near + ": its mod registers it while the server runs");
                if (c.type().indexOf('.') >= 0) unchecked(CONDITION, "the condition type " + c.type() + ": another mod's or the game's, checked in game");
                if ("quest".equals(c.type()) || "export".equals(c.type()) || "step".equals(c.type())) quest(q, c.text("quest"), c.pointer());
            }
            if (gives) unchecked(REWARD_SIZE, "whether the rewards fit their zone and band: Generous Operator rates them in game");
        }

        private void kit(Quest q, String kit, String pointer) {
            if (kit == null) return;
            String mod = Names.modOf(kit, pack.mod());
            Pack p = mods.get(mod.toLowerCase(Locale.ROOT));
            if (p == null) otherMod(mod, "the kit " + kit);
            else if (!p.kits().containsKey(Names.localOf(kit))) {
                add(Level.WARNING, UNKNOWN_KIT, q.file(), q.id(), pointer, mod + "'s Generous Operator catalog (generousoperator/catalog.json) has no kit \"" + Names.localOf(kit)
                        + "\": nothing is given");
            }
        }

        private void effect(String effect) {
            if (effect != null && !Names.modOf(effect, pack.mod()).equals(pack.mod())) unchecked(OTHER_MOD, "the effect " + effect + ": BuffEffects knows it in game");
        }

        private void quest(Quest q, String quest, String pointer) {
            if (quest == null) return;
            String mod = Names.modOf(quest, pack.mod());
            if (mod.equals(pack.mod())) return; // the loader checked it
            Pack p = mods.get(mod.toLowerCase(Locale.ROOT));
            if (p == null) {
                otherMod(mod, "the quest " + quest);
                return;
            }
            Quest other = loaded.computeIfAbsent(p.mod(), k -> ContentLoader.load(p.mod(), p.files(), Lookups.NONE)).quests().get(Names.localOf(quest));
            if (other == null) add(Level.WARNING, Problem.UNKNOWN_REF, q.file(), q.id(), pointer, mod + " has no quest \"" + Names.localOf(quest) + "\"");
            else if (other.retired() && pointer.contains("on_")) {
                add(Level.WARNING, Problem.RETIRED_REFERENCE, q.file(), q.id(), pointer, "quest \"" + quest + "\" is retired: it never starts");
            }
        }

        private void otherMod(String mod, String what) {
            if (!mods.containsKey(mod.toLowerCase(Locale.ROOT))) unchecked(OTHER_MOD, what + ": " + mod + " isn't here (give its jar too, to check it)");
        }

        /** Conditions CommandDeck answers, against its own rules: an error, since one that doesn't fit is never true. */
        private void sharedConditions(ModContent c) {
            boolean any = false;
            for (Quest q : c.quests().values()) {
                for (Condition k : Walk.conditions(q)) any |= SharedConditions.asksCommandDeck(k.type());
            }
            if (!any) return;
            if (rules == null) {
                unchecked(CONDITION, "the fields of the conditions CommandDeck answers: give CommandDeck's jar (1.4.1 or later) with --with to check them");
                return;
            }
            for (SharedConditions.Finding f : SharedConditions.check(c.quests().values(), rules)) {
                add(Level.ERROR, CONDITION_SCHEMA, f.quest().file(), f.quest().id(), f.pointer(), f.message() + ": CommandDeck can't answer it, so the condition is never true");
            }
        }

        // ---- a release's showcase quests ------------------------------------------------------------------------

        private void releaseRules(Quest q, List<String> private_) {
            Set<String> removed = new HashSet<>();
            for (Node a : Walk.actions(q)) {
                if ("despawn".equals(a.type())) removed.addAll(a.ids("spawns"));
            }
            for (Node a : Walk.actions(q)) {
                switch (a.type()) {
                    case "swap_role" -> {
                        if (Boolean.FALSE.equals(a.fields().get("restore"))) lasting(q, a.pointer(), "swap_role with \"restore\": false leaves the NPC changed");
                    }
                    case "command" -> {
                        if (a.text("undo") == null) lasting(q, a.pointer(), "what the command leaves behind can't be checked: give it an \"undo\"");
                    }
                    case "run_macro" -> lasting(q, a.pointer(), "what a macro leaves behind can't be checked");
                    case "spawn_items" -> { // spawned NPCs go at cleanup by themselves; spawned items don't
                        String group = a.text("id");
                        if (group == null || !removed.contains(group)) {
                            lasting(q, a.pointer(), "nothing removes the spawn group \"" + group + "\": add { \"do\": \"despawn\", \"spawns\": [\"" + group + "\"] } to \"cleanup\"");
                        }
                    }
                    default -> { }
                }
            }
            for (Node a : q.aliases().values()) {
                if ("npc".equals(a.type()) && "spawn".equals(a.text("fill")) && !a.flag("despawn")) lasting(q, a.pointer(), "\"despawn\": false leaves the NPC behind");
            }
            for (Map.Entry<String, String> k : textOf(q).entrySet()) {
                for (String w : private_) {
                    if (holdsWord(k.getValue(), w)) {
                        add(Level.ERROR, SHOWCASE_TEXT, q.file(), q.id(), "", "the text \"" + k.getKey() + "\" says \"" + w + "\", which published text doesn't");
                    }
                }
            }
            for (Step s : q.steps()) {
                for (Node o : s.objectives()) {
                    if (o.text("hint") == null) noHint(q, o.pointer(), "objectives");
                }
                for (Step.Option o : s.choices()) {
                    if (o.hint() == null && !o.hidden()) noHint(q, o.pointer(), "options");
                }
            }
            Set<String> kits = new LinkedHashSet<>();
            String at = "";
            for (Step.Reward r : Walk.rewards(q)) {
                kits.addAll(r.kits().isEmpty() ? List.of(String.valueOf(r.effect())) : r.kits());
                if (at.isEmpty()) at = r.pointer();
            }
            for (Node a : Walk.actions(q)) {
                String kit = "give".equals(a.type()) ? a.text("kit") : "place_block".equals(a.type()) ? a.text("fill") : null;
                if (kit != null) {
                    kits.add(kit);
                    if (at.isEmpty()) at = a.pointer();
                }
            }
            if (!kits.isEmpty()) {
                add(Level.WARNING, SHOWCASE_REWARD, q.file(), q.id(), at, "gives " + String.join(", ", kits)
                        + ": a showcase quest's rewards are tokens (zone 1, errand band), which only the game can rate. Look at them once");
            }
        }

        private void noHint(Quest q, String pointer, String what) {
            add(Level.WARNING, SHOWCASE_NO_HINT, q.file(), q.id(), pointer, "a showcase quest's " + what + " each have a \"hint\", for a player who's stuck");
        }

        private void lasting(Quest q, String pointer, String why) {
            add(Level.ERROR, SHOWCASE_LASTING, q.file(), q.id(), pointer, "a showcase quest leaves nothing lasting in the world: " + why);
        }

        /** Every text key in a quest's file, with its words in the pack's language. */
        private Map<String, String> textOf(Quest q) {
            Map<String, String> out = new TreeMap<>();
            strings(Json.parse(pack.files().get(q.file())), out);
            return out;
        }

        private void strings(Object v, Map<String, String> out) {
            if (v instanceof String s) {
                String words = pack.words().get(s);
                if (words != null) out.put(s, words);
            } else if (v instanceof Map<?, ?> m) {
                for (Object o : m.values()) strings(o, out);
            } else if (v instanceof Iterable<?> l) {
                for (Object o : l) strings(o, out);
            }
        }
    }

    /** Whether a text holds a word by itself, in any case. */
    static boolean holdsWord(String text, String word) {
        String t = text.toLowerCase(Locale.ROOT);
        String w = word.toLowerCase(Locale.ROOT);
        if (w.isEmpty()) return false;
        for (int k = t.indexOf(w); k >= 0; k = t.indexOf(w, k + 1)) {
            boolean before = k == 0 || !Character.isLetterOrDigit(t.charAt(k - 1));
            int end = k + w.length();
            boolean after = end == t.length() || !Character.isLetterOrDigit(t.charAt(end));
            if (before && after) return true;
        }
        return false;
    }
}
