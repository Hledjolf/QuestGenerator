package questgenerator.load;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import questgenerator.check.Validator;
import questgenerator.json.Json;
import questgenerator.model.Binding;
import questgenerator.model.Dialogue;
import questgenerator.model.Giver;
import questgenerator.model.Problem;
import questgenerator.model.Quest;

/**
 * Loads one content mod's {@code questgenerator/} files (quest-format.md, sections 1 and 12). The game side finds
 * the files (through CommandDeck's shared loader) and hands over their text; this reads and checks them all. A
 * refused quest, giver or dialogue never stops the others loading, and nothing here throws for bad input.
 */
public final class ContentLoader {
    private ContentLoader() {}

    /** The format id every file carries, which is also the contract id. */
    public static final String FORMAT = "questgenerator.quests";
    public static final int MAJOR = 1;
    public static final int MINOR = 2;

    private record Read(String file, String kind, Reading r, Object value) {}

    /** Whether CommandDeck answers a condition of this type (one of its shared types, or a namespaced one), not QuestGenerator. */
    public static boolean sharedCondition(String type) {
        return type != null && (Parts.SHARED_CONDITIONS.contains(type) || type.indexOf('.') >= 0);
    }

    /**
     * @param mod   the content mod's id
     * @param files each file's path (as the mod ships it) and text, in a stable order
     */
    public static ModContent load(String mod, Map<String, String> files, Lookups lookups) {
        List<Problem> problems = new ArrayList<>();
        List<String> ignored = new ArrayList<>();
        List<Read> reads = new ArrayList<>();
        for (Map.Entry<String, String> f : files.entrySet()) {
            Read rd = readFile(mod, f.getKey(), f.getValue());
            if (rd == null) ignored.add(f.getKey());
            else reads.add(rd);
        }

        // One id per kind within the mod.
        Map<String, Read> quests = new LinkedHashMap<>();
        Map<String, Read> givers = new LinkedHashMap<>();
        Map<String, Read> dialogues = new LinkedHashMap<>();
        List<Read> bindings = new ArrayList<>();
        for (Read rd : reads) {
            if (rd.value == null) continue;
            switch (rd.kind) {
                case "binding" -> bindings.add(rd);
                case "quest" -> unique(rd, quests, ((Quest) rd.value).id());
                case "giver" -> unique(rd, givers, ((Giver) rd.value).id());
                default -> unique(rd, dialogues, ((Dialogue) rd.value).id());
            }
        }

        // Bindings, file and inline, by quest and game.
        Map<String, Map<String, Binding>> bound = new LinkedHashMap<>();
        Map<String, List<Reading>> bindingReads = new LinkedHashMap<>();
        for (Read q : quests.values()) {
            Quest quest = (Quest) q.value;
            bound.put(quest.id(), new LinkedHashMap<>(quest.bindings()));
            bindingReads.put(quest.id(), new ArrayList<>());
        }
        for (Read rd : bindings) {
            Binding b = (Binding) rd.value;
            Read q = quests.get(b.quest());
            if (q == null) {
                rd.r.refuse(Problem.UNKNOWN_REF, "/quest", "this mod has no quest \"" + b.quest() + "\" to bind");
                continue;
            }
            Quest quest = (Quest) q.value;
            bindingReads.get(quest.id()).add(rd.r);
            Binding other = bound.get(quest.id()).get(b.game());
            if (other != null) {
                rd.r.refuse(Problem.DUPLICATE_BINDING, "/game", "quest \"" + quest.id() + "\" already has a " + b.game() + " binding"
                        + (other.inline() ? " inline" : " in " + other.file()));
                continue;
            }
            Bindings.check(b, quest, rd.r);
            bound.get(quest.id()).put(b.game(), b);
        }

        // A dialogue that names its quest uses that quest's names.
        for (Read rd : dialogues.values()) {
            String questId = ((Dialogue) rd.value).quest();
            if (questId == null) continue;
            Read q = quests.get(questId);
            if (q == null) rd.r.refuse(Problem.UNKNOWN_REF, "/quest", "this mod has no quest \"" + questId + "\"");
            else QuestReader.resolve((Quest) q.value, null, rd.r);
        }

        // Names that need the mod's other files.
        for (Read rd : reads) {
            Quest own = rd.value instanceof Quest q ? q : null;
            for (Reading.Ref ref : rd.r.refs) modRef(ref, rd, own, quests, givers, dialogues, bound);
        }

        // The quest checks, then the verdicts.
        Map<String, Quest> okQuests = new LinkedHashMap<>();
        Map<String, Map<String, Binding>> okBindings = new LinkedHashMap<>();
        List<String> refused = new ArrayList<>();
        for (Read rd : reads) {
            if (rd.value instanceof Quest quest && quests.get(quest.id()) == rd) {
                rd.r.out.addAll(Validator.validate(quest, rd.r.textKeys.keySet(), lookups));
                if (lookups.hasText()) {
                    for (Map.Entry<String, String> k : rd.r.textKeys.entrySet()) {
                        if (lookups.text(k.getKey()) == null) rd.r.warn(Problem.MISSING_TEXT, k.getValue(), "\"" + k.getKey() + "\" has no translation; players will see the key");
                    }
                }
            }
        }
        silentClosures(quests, dialogues);
        for (Read rd : reads) problems.addAll(rd.r.out);
        for (Read rd : reads) {
            if (rd.value instanceof Quest quest && quests.get(quest.id()) == rd) {
                boolean bad = rd.r.refused();
                for (Reading br : bindingReads.get(quest.id())) {
                    if (br.refused()) {
                        bad = true;
                        Problem first = firstRefusal(br);
                        rd.r.refuse(first.code(), "", "refused because its binding " + br.file + " was (" + first.code() + ")");
                        problems.add(rd.r.out.get(rd.r.out.size() - 1));
                    }
                }
                if (bad) refused.add(quest.id());
                else {
                    okQuests.put(quest.id(), quest);
                    okBindings.put(quest.id(), bound.get(quest.id()));
                }
            } else if (rd.kind.equals("binding")) {
                // A binding's verdict is its quest's.
            } else if (rd.value == null || rd.r.refused() || !isFirst(rd, givers, dialogues, quests)) {
                refused.add(rd.r.id.isEmpty() ? rd.file : rd.r.id);
            }
        }
        Map<String, Giver> okGivers = new LinkedHashMap<>();
        for (Read rd : givers.values()) {
            if (!rd.r.refused()) okGivers.put(((Giver) rd.value).id(), (Giver) rd.value);
        }
        Map<String, Dialogue> okDialogues = new LinkedHashMap<>();
        for (Read rd : dialogues.values()) {
            if (!rd.r.refused()) okDialogues.put(((Dialogue) rd.value).id(), (Dialogue) rd.value);
        }
        Map<String, String> hashes = new LinkedHashMap<>();
        for (Quest q : okQuests.values()) {
            StringBuilder def = new StringBuilder(files.getOrDefault(q.file(), ""));
            for (Binding b : okBindings.get(q.id()).values()) {
                if (!b.inline()) def.append('\u0000').append(b.file()).append('\u0000').append(files.getOrDefault(b.file(), ""));
            }
            hashes.put(q.id(), questgenerator.json.Json.hash(def.toString()));
        }
        return new ModContent(mod, okQuests, okBindings, okGivers, okDialogues, refused, ignored, problems, hashes);
    }

    /**
     * {@code silent_closure} (section 12): an option that closes others with no {@code show} line, which no
     * dialogue answer of the mod chooses. The player can't see the branch closing. A warning; it needs the mod's
     * dialogue, which the validator doesn't see.
     */
    private static void silentClosures(Map<String, Read> quests, Map<String, Read> dialogues) {
        Map<String, java.util.Set<String>> answered = new java.util.HashMap<>();
        for (Read rd : dialogues.values()) {
            Dialogue d = (Dialogue) rd.value;
            if (d.quest() == null || rd.r.refused()) continue;
            for (Dialogue.DialogueNode n : d.nodes().values()) {
                for (Dialogue.Choice c : n.choices()) {
                    for (questgenerator.model.Node a : c.actions()) {
                        if ("choose".equals(a.type()) && a.text("option") != null) answered.computeIfAbsent(d.quest(), k -> new java.util.HashSet<>()).add(a.text("option"));
                    }
                }
            }
        }
        for (Read rd : quests.values()) {
            Quest q = (Quest) rd.value;
            for (questgenerator.model.Step s : q.steps()) {
                for (questgenerator.model.Step.Option o : s.choices()) {
                    String ref = s.id() + "/" + o.id();
                    if (o.closes().isEmpty() || o.show() != null || answered.getOrDefault(q.id(), java.util.Set.of()).contains(ref)) continue;
                    rd.r.warn(Problem.SILENT_CLOSURE, o.pointer(), "option \"" + ref + "\" closes " + String.join(", ", o.closes())
                            + " but has no \"show\" line and no dialogue answer chooses it: players won't see those branches close");
                }
            }
        }
    }

    private static boolean isFirst(Read rd, Map<String, Read> givers, Map<String, Read> dialogues, Map<String, Read> quests) {
        return givers.containsValue(rd) || dialogues.containsValue(rd) || quests.containsValue(rd);
    }

    private static Problem firstRefusal(Reading r) {
        for (Problem p : r.out) {
            if (p.refused()) return p;
        }
        throw new IllegalStateException("no refusal");
    }

    private static void unique(Read rd, Map<String, Read> seen, String id) {
        Read first = seen.get(id);
        if (first == null) seen.put(id, rd);
        else rd.r.refuse(Problem.INVALID, "/id", "this mod already has a " + rd.kind + " \"" + id + "\", in " + first.file);
    }

    /** Reads one file: null when it isn't in this format. */
    private static Read readFile(String mod, String file, String text) {
        Reading probe = new Reading(mod, file, false);
        Map<String, Object> json;
        try {
            json = Json.parseObject(text);
        } catch (Json.ParseException e) {
            probe.refuse(Problem.INVALID, "", "not valid JSON: " + e.getMessage());
            return new Read(file, "", probe, null);
        }
        if (!FORMAT.equals(json.get("format"))) return null;
        Object kind = json.get("kind");
        boolean quest = "quest".equals(kind);
        Reading r = new Reading(mod, file, quest);
        Object id = "binding".equals(kind) ? json.get("quest") : json.get("id");
        if (id instanceof String s && Names.isLocalId(s)) r.id = s; // so even an early refusal names it
        Ctx root = new Ctx(json, "", r);
        root.raw("format");
        if (!version(root)) return new Read(file, String.valueOf(kind), r, null);
        String k = root.choice("kind", null, "quest", "binding", "giver", "dialogue");
        if (k == null) {
            root.takeRest();
            return new Read(file, "", r, null);
        }
        Object value = switch (k) {
            case "quest" -> QuestReader.read(root);
            case "binding" -> OtherReaders.binding(root);
            case "giver" -> OtherReaders.giver(root);
            default -> OtherReaders.dialogue(root);
        };
        return new Read(file, k, r, value);
    }

    /** Checks {@code format_version}: refuses a newer major (2.0). An older major (the draft, "0.1") loads as 1.0. */
    private static boolean version(Ctx root) {
        String v = root.str("format_version", true);
        if (v == null) return false;
        int dot = v.indexOf('.');
        long major = dot > 0 ? digits(v.substring(0, dot)) : -1;
        long minor = dot > 0 ? digits(v.substring(dot + 1)) : -1;
        if (major < 0 || minor < 0) {
            root.invalid("format_version", "\"format_version\" is \"major.minor\", such as \"" + MAJOR + "." + MINOR + "\"");
            return false;
        }
        if (major > MAJOR) {
            root.invalid("format_version", "this file is format " + v + "; this QuestGenerator reads " + MAJOR + "." + MINOR + " and older. Update QuestGenerator");
            return false;
        }
        return true;
    }

    private static long digits(String s) {
        if (s.isEmpty() || s.length() > 6) return -1;
        long n = 0;
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            if (c < '0' || c > '9') return -1;
            n = n * 10 + (c - '0');
        }
        return n;
    }

    // ---- names across the mod -----------------------------------------------------------------------------

    private static void modRef(Reading.Ref ref, Read rd, Quest own, Map<String, Read> quests, Map<String, Read> givers,
            Map<String, Read> dialogues, Map<String, Map<String, Binding>> bound) {
        Reading r = rd.r;
        String mod = r.mod;
        switch (ref.kind()) {
            case QUEST -> {
                if (!Names.modOf(ref.name(), mod).equals(mod)) return; // another mod's: checked when it's installed
                Read q = quests.get(Names.localOf(ref.name()));
                if (q == null) {
                    r.refuse(Problem.UNKNOWN_REF, ref.pointer(), "this mod has no quest \"" + ref.name() + "\"");
                    return;
                }
                Quest quest = (Quest) q.value;
                for (String k : ref.kinds()) {
                    if (k.equals("giver") && !quest.availability().startsBy("giver")) {
                        r.refuse(Problem.INVALID, ref.pointer(), "quest \"" + quest.id() + "\" isn't offered by givers: none of its ways in has \"start\": \"giver\"");
                    }
                    if (k.startsWith("offer:")) offer(ref, k.substring(6), quest, r, givers);
                    if (quest.retired() && (k.equals("giver") || k.equals("start"))) {
                        r.warn(Problem.RETIRED_REFERENCE, ref.pointer(), "quest \"" + quest.id() + "\" is retired: it never starts");
                    }
                }
            }
            case QUEST_STEP -> {
                if (!Names.modOf(ref.name(), mod).equals(mod)) return; // another mod's: read as FALSE if it's missing
                Read q = quests.get(Names.localOf(ref.name()));
                String step = (String) ref.value();
                if (q == null) {
                    r.refuse(Problem.UNKNOWN_REF, ref.pointer(), "this mod has no quest \"" + ref.name() + "\"");
                } else if (!((Quest) q.value).silent()) {
                    r.refuse(Problem.UNKNOWN_REF, ref.pointer(), "quest \"" + ref.name() + "\" isn't silent: only silent quests' steps can be read from another quest (read others through \"exports\")");
                } else if (((Quest) q.value).step(step) == null) {
                    r.refuse(Problem.UNKNOWN_REF, ref.pointer(), "quest \"" + ref.name() + "\" has no step \"" + step + "\"");
                }
            }
            case QUEST_MODE -> {
                if (!Names.modOf(ref.name(), mod).equals(mod)) return;
                Read q = quests.get(Names.localOf(ref.name()));
                if (q == null) return; // refused as QUEST already
                Quest quest = (Quest) q.value;
                String mode = (String) ref.value();
                if (quest.modes() == null || !quest.modes().has(mode)) {
                    r.refuse(Problem.UNKNOWN_MODE, ref.pointer(), "quest \"" + quest.id() + "\" has no mode \"" + mode + "\"");
                }
            }
            case EXPORT -> {
                if (!Names.modOf(ref.name(), mod).equals(mod)) return;
                Read q = quests.get(Names.localOf(ref.name()));
                String fact = (String) ref.value();
                if (q == null) r.refuse(Problem.UNKNOWN_REF, ref.pointer(), "this mod has no quest \"" + ref.name() + "\"");
                else if (!((Quest) q.value).exports().contains(fact)) {
                    r.refuse(Problem.UNKNOWN_REF, ref.pointer(), "quest \"" + ref.name() + "\" doesn't export a fact \"" + fact + "\"");
                }
            }
            case DIALOGUE -> {
                if (!dialogues.containsKey(ref.name())) r.refuse(Problem.UNKNOWN_REF, ref.pointer(), "this mod has no dialogue \"" + ref.name() + "\"");
            }
            case NODE -> {
                boolean found = false;
                for (Read d : dialogues.values()) found |= ((Dialogue) d.value).nodes().containsKey(ref.name());
                if (!found) r.refuse(Problem.UNKNOWN_REF, ref.pointer(), "no dialogue of this mod has a node \"" + ref.name() + "\"");
            }
            case PLACE -> {
                if (own == null) return;
                for (Binding b : bound.getOrDefault(own.id(), Map.of()).values()) {
                    if (!b.places().containsKey(ref.name())) {
                        r.refuse(Problem.UNBOUND_THING, ref.pointer(), "the " + b.game() + " binding (" + (b.inline() ? "inline" : b.file()) + ") has no place \"" + ref.name() + "\"");
                    }
                }
            }
            default -> { }
        }
    }

    /** A dialogue choice's {@code offer} must be offered by a giver that uses that dialogue. */
    private static void offer(Reading.Ref ref, String dialogueId, Quest quest, Reading r, Map<String, Read> givers) {
        boolean usedBy = false;
        for (Read g : givers.values()) {
            Giver giver = (Giver) g.value;
            if (dialogueId.equals(giver.dialogue())) {
                usedBy = true;
                if (giver.offers().contains(quest.id())) return;
            }
        }
        r.refuse(Problem.INVALID, ref.pointer(), usedBy
                ? "no giver that uses this dialogue offers \"" + quest.id() + "\" (add it to the giver's \"offers\")"
                : "only a giver's dialogue can offer quests, and no giver uses this dialogue");
    }
}
