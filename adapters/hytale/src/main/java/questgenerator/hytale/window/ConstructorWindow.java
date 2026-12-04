package questgenerator.hytale.window;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import questgenerator.construct.Compiler;
import questgenerator.construct.Draft;
import questgenerator.construct.Session;
import questgenerator.construct.StepKind;
import questgenerator.construct.Template;
import questgenerator.construct.Words;

/**
 * The quest constructor's window (constructor.md, section 5), without Hytale types. Left: the quest and its steps,
 * one entry each, and "Add a step"; middle: the quest written out, live, with the readout under it; right: the
 * chosen part's fields, generated from its kind, and the buttons. The model is the core's {@link Session}; this
 * class turns client events into its commands and draws the result as {@link UiOps}.
 *
 * <p>No drag-and-drop: a step moves with Up and Down (CommandDeck's answer to the same Hytale limit). Typing in a
 * text field changes the draft at once but redraws only the written-out quest and the readout, so the field keeps
 * its focus.
 */
public final class ConstructorWindow {
    public static final String DIR = QuestLogWindow.DIR;
    public static final String DOC = DIR + "Constructor.ui";
    public static final String TEXT_ROW = DIR + "CTextRow.ui";
    public static final String CHOICE_ROW = DIR + "CChoiceRow.ui";
    public static final String CHECK_ROW = DIR + "CCheckRow.ui";
    public static final String SECTION_ROW = DIR + "CSectionRow.ui";
    public static final String PART_ROW = DIR + "CPartRow.ui";
    public static final String ADD_ROW = DIR + "CAddRow.ui";
    public static final String FOOTER_ROW = DIR + "CFooterRow.ui";

    /** Every document the window uses (the plugin checks they're in the jar). */
    public static final List<String> DOCUMENTS = List.of(DOC, TEXT_ROW, CHOICE_ROW, CHECK_ROW, SECTION_ROW, PART_ROW, ADD_ROW, FOOTER_ROW,
            QuestLogWindow.LIST_ROW, QuestLogWindow.LIST_HEADING, QuestLogWindow.NOTE_ROW, QuestLogWindow.DIM_ROW);

    /** A position in a world. */
    public record Where(String world, double x, double y, double z) {}

    /** A block the author looked at: its id and where it is. */
    public record Looked(String id, Where at) {}

    /** What the window asks of the game. Every call comes on the world's thread. */
    public interface Env {
        /** Where the author stands, or null. */
        Where here();

        /** The id of the item in the author's hand, or null. */
        String heldItem();

        /** The block the author is looking at (within 10 blocks), or null. */
        Looked lookedAt();

        /** Closes the window until the author uses an NPC; then {@link #npcPicked} is called and it reopens. */
        void awaitNpc();

        /** Starts the compiled draft as a test instance for the author (in this mode, or null). Returns words for the status line. */
        String tryIt(Compiler.Compiled c, String mode);

        /** Stops the author's test instance, cleaning it up. Returns words, or null when nothing was running. */
        String stopTry();

        boolean trying();

        /** Writes a saved quest into the default pack and loads it. Returns words for the status line. */
        String save(Session.Saved s);

        /** The ids of the quests in the default pack. */
        Set<String> savedIds();

        /** A default-pack quest's draft, or null. */
        Map<String, Object> savedDraft(String id);
    }

    private final Session session;
    private final Env env;
    private final Words words;
    /** 0: the quest's own fields; n: step n; -1: choosing a template or a quest to open. */
    private int section = -1;
    private String status = "";
    /** The field waiting for "the next NPC I use". */
    private int npcStep;
    private String npcField;
    private boolean confirmSave;

    public ConstructorWindow(Session session, Env env) {
        this.session = session;
        this.env = env;
        this.words = session.context().words();
    }

    public synchronized Session session() {
        return session;
    }

    public synchronized int section() {
        return section;
    }

    public synchronized String status() {
        return status;
    }

    /** Opens on a quest from the default pack ({@code /quest construct <id>}). Returns why not, or null. */
    public synchronized String openQuest(String id) {
        Map<String, Object> d = env.savedDraft(id);
        if (d == null) return "There's no quest \"" + id + "\" made in the constructor on this server.";
        Session.Outcome o = session.open(d, true);
        if (o instanceof Session.Refused r) return r.message();
        section = 0;
        return null;
    }

    /** The first draw: the bindings that stay, and the whole window. */
    public synchronized UiOps open() {
        UiOps ops = new UiOps();
        draw(ops);
        return ops;
    }

    /** The NPC the author used for "the next NPC I use": fills the waiting field. */
    public synchronized void npcPicked(String role) {
        if (npcField == null) return;
        status = say(session.setStep(npcStep, npcField, role), "Picked: " + role + ".");
        section = npcStep;
        npcField = null;
    }

    /** A client event. Returns the redraw. */
    public synchronized UiOps onEvent(String action, Map<String, Object> data) {
        UiOps ops = new UiOps();
        if (action == null) return ops;
        int n = num(data.get("N"));
        String field = str(data.get("Field"));
        Object value = data.get("Value");
        boolean full = true;
        if (!"save".equals(action)) confirmSave = false;
        switch (action) {
            case "template" -> {
                status = say(session.newDraft(str(data.get("Template")), null), "Started from the template.");
                if (session.draft() != null) section = 0;
            }
            case "open" -> {
                String why = openQuest(str(data.get("Quest")));
                status = why == null ? "Opened." : why;
            }
            case "new" -> section = -1;
            case "section" -> {
                if (session.draft() != null) section = Math.max(0, Math.min(n, steps()));
            }
            case "set" -> {
                Object rewardBefore = session.draft() == null ? null : session.draft().get("reward");
                status = say(session.set(field, value), "");
                // A typed zone can change a zone-kit reward (Session.zoneKit): then the Reward list redraws too.
                full = !isTyped(field) || (session.draft() != null && !Objects.equals(rewardBefore, session.draft().get("reward")));
            }
            case "step" -> {
                StepKind.Field f = stepField(n, field);
                full = f == null || !(f.type() == StepKind.Type.TEXT || f.type() == StepKind.Type.WHOLE
                        || f.type() == StepKind.Type.ITEM || f.type() == StepKind.Type.NPC || f.type() == StepKind.Type.BLOCK);
                status = say(session.setStep(n, field, value), "");
            }
            case "place" -> status = say(session.setStep(n, field, placeValue(n, field, str(value))), "");
            case "offset" -> {
                full = false;
                status = say(session.setStep(n, field, offsetValue(n, field, str(data.get("Axis")), str(value))), "");
            }
            case "radius" -> {
                full = false;
                Map<String, Object> area = Draft.copy(Draft.obj(step(n), field));
                if (area == null) area = Draft.map("centre", Draft.map("from", "start"));
                Long r = parse(str(value));
                if (r == null) {
                    status = "The radius is a whole number of blocks.";
                } else {
                    area.put("radius", r);
                    status = say(session.setStep(n, field, area), "");
                }
            }
            case "here" -> {
                Where w = env.here();
                status = w == null ? "You aren't in a world." : say(session.pickHere(n, field, w.world(), w.x(), w.y(), w.z()), "Marked where you stand.");
            }
            case "hand" -> {
                String item = env.heldItem();
                status = item == null ? "Hold the item in your hand first." : say(session.setStep(n, field, item), "Picked " + item + " from your hand.");
            }
            case "look" -> {
                Looked l = env.lookedAt();
                if (l == null) {
                    status = "Look at a block (within 10 blocks) before opening the window, then press Look.";
                } else {
                    status = say(session.setStep(n, field, l.id()), "Picked " + l.id() + ".");
                    // "Use something" takes the block's place too (constructor.md, section 4).
                    if (stepField(n, "place") != null && StepKind.of(Draft.str(step(n), "kind")) == StepKind.USE) {
                        say(session.pickHere(n, "place", l.at().world(), l.at().x(), l.at().y(), l.at().z()), "");
                    }
                }
            }
            case "npc" -> {
                npcStep = n;
                npcField = field;
                status = "Use (F) the NPC you want; the window comes back.";
                env.awaitNpc();
            }
            case "mode" -> status = say(session.set("mode." + str(data.get("Mode")), value), "");
            case "override" -> status = say(session.setMode(str(data.get("Mode")), n, data.get("Field") == null ? "hidden" : str(data.get("Field")), str(value)), "");
            case "add" -> {
                Session.Outcome o = session.addStep(str(value));
                status = say(o, "");
                if (o instanceof Session.Ok) section = steps();
            }
            case "up", "down" -> {
                Session.Outcome o = session.moveStep(n, "up".equals(action));
                status = say(o, "");
                if (o instanceof Session.Ok) section = "up".equals(action) ? n - 1 : n + 1;
            }
            case "dup" -> {
                Session.Outcome o = session.duplicateStep(n);
                status = say(o, "");
                if (o instanceof Session.Ok) section = n + 1;
            }
            case "del" -> {
                Session.Outcome o = session.removeStep(n);
                status = say(o, "");
                if (o instanceof Session.Ok) section = Math.min(n, steps());
            }
            case "undo" -> status = say(session.undo(), "");
            case "redo" -> status = say(session.redo(), "");
            case "try" -> status = tryOrStop();
            case "save" -> {
                Object r = session.save(confirmSave);
                if (r instanceof Session.Saved s) {
                    status = env.save(s);
                    confirmSave = false;
                } else {
                    Session.Refused ref = (Session.Refused) r;
                    status = ref.message();
                    confirmSave = "exists".equals(ref.code());
                }
            }
            default -> {
                return ops;
            }
        }
        if (section > steps()) section = steps();
        if (full) draw(ops);
        else drawPreview(ops);
        return ops;
    }

    private String tryOrStop() {
        if (env.trying()) {
            String s = env.stopTry();
            return s == null ? "Nothing to stop." : s;
        }
        Object r = session.tryIt();
        if (r instanceof Session.Refused ref) return ref.message();
        Map<String, Object> d = session.draft();
        String mode = Draft.modesOn(d).isEmpty() ? null : Draft.str(d, "default_mode");
        return env.tryIt((Compiler.Compiled) r, mode);
    }

    // ---- drawing --------------------------------------------------------------------------------------------

    private void draw(UiOps ops) {
        ops.clear("#List");
        ops.clear("#Rows");
        ops.clear("#Footer");
        Map<String, Object> d = session.draft();
        if (d == null || section < 0) {
            drawPicker(ops, d != null);
        } else {
            drawList(ops, d);
            if (section == 0) drawQuest(ops, d);
            else drawStep(ops, d, section);
        }
        drawPreview(ops);
        drawFooter(ops, d != null && section >= 0);
    }

    private void drawPicker(UiOps ops, boolean back) {
        int i = 0;
        ops.text("#Count", "Start from a template, or open one of this server's quests.");
        ops.append("#List", QuestLogWindow.LIST_HEADING);
        ops.text("#List[" + i++ + "]", "Templates");
        for (Template t : session.templates()) {
            ops.append("#List", QuestLogWindow.LIST_ROW);
            ops.text("#List[" + i + "] #Label", words.say(t.title()));
            ops.bind("#List[" + i + "] #Button", "Activating", Map.of("Action", "template", "Template", t.fullId()));
            i++;
        }
        Set<String> saved = env.savedIds();
        ops.append("#List", QuestLogWindow.LIST_HEADING);
        ops.text("#List[" + i++ + "]", "This server's quests");
        if (saved.isEmpty()) {
            ops.append("#List", QuestLogWindow.DIM_ROW);
            ops.text("#List[" + i++ + "]", "None yet. Save one and it's listed here.");
        }
        for (String id : saved) {
            ops.append("#List", QuestLogWindow.LIST_ROW);
            // A draft whose template's mod isn't installed (a Treasure Map without Hal's Mapper) is kept, and says so.
            String needs = session.needsMod(env.savedDraft(id));
            ops.text("#List[" + i + "] #Label", needs == null ? id : id + " (needs " + session.context().catalog().modName(needs) + ")");
            ops.bind("#List[" + i + "] #Button", "Activating", Map.of("Action", "open", "Quest", id));
            i++;
        }
        ops.text("#Heading", "Quest constructor");
        ops.text("#Meta", "Each template is described below. Mods can add their own."
                + (back ? " Your draft is kept until you start another." : ""));
        int r = 0;
        for (Template t : session.templates()) {
            ops.append("#Rows", SECTION_ROW);
            ops.text("#Rows[" + r++ + "]", words.say(t.title()));
            ops.append("#Rows", QuestLogWindow.NOTE_ROW);
            ops.text("#Rows[" + r++ + "]", t.summary() == null ? "" : words.say(t.summary()));
        }
    }

    private void drawList(UiOps ops, Map<String, Object> d) {
        ops.text("#Count", "default/" + Draft.str(d, "id"));
        int i = 0;
        ops.append("#List", QuestLogWindow.LIST_ROW);
        ops.text("#List[0] #Label", "The quest: " + Draft.str(d, "name"));
        ops.set("#List[0] #Button.Disabled", section == 0);
        ops.bind("#List[0] #Button", "Activating", Map.of("Action", "section", "N", "0"));
        i++;
        List<Map<String, Object>> steps = Draft.steps(d);
        for (int n = 1; n <= steps.size(); n++) {
            ops.append("#List", QuestLogWindow.LIST_ROW);
            ops.text("#List[" + i + "] #Label", n + ". " + kindName(Draft.str(steps.get(n - 1), "kind")));
            ops.set("#List[" + i + "] #Button.Disabled", section == n);
            ops.bind("#List[" + i + "] #Button", "Activating", Map.of("Action", "section", "N", String.valueOf(n)));
            i++;
        }
        ops.append("#List", ADD_ROW);
        String sel = "#List[" + i + "]";
        List<UiOps.Entry> kinds = new ArrayList<>();
        for (StepKind k : StepKind.values()) {
            kinds.add(new UiOps.Entry(kindName(k.id) + (k.needsMapper() && !session.context().mapper() ? " (needs Hal's Mapper)" : ""), k.id));
        }
        ops.entries(sel + " #Input", kinds);
        ops.set(sel + " #Input.Value", StepKind.GOTO.id);
        ops.bind(sel + " #Button", "Activating", Map.of("Action", "add", "@Value", sel + " #Input.Value"));
    }

    private void drawQuest(UiOps ops, Map<String, Object> d) {
        ops.text("#Heading", "The quest");
        ops.text("#Meta", "Template: " + templateName(Draft.str(d, "template")) + ". Started with /quest start, or from the Quest Log's list of this server's quests.");
        Rows rows = new Rows(ops);
        rows.text("Name", "set", Map.of("Field", "name"), Draft.str(d, "name"), null);
        rows.text("Summary", "set", Map.of("Field", "summary"), Draft.str(d, "summary"), "Empty: the first step, written out.");
        rows.choice("Who", "set", Map.of("Field", "scope"), Draft.str(d, "scope"),
                List.of(e("Each player on their own", "personal"), e("Everyone together", "shared")), null);
        rows.choice("How often", "set", Map.of("Field", "repeat"), Draft.str(d, "repeat"),
                List.of(e("Once", "once"), e("Once a day", "daily"), e("Whenever it's done", "always")), null);
        rows.choice("Only", "set", Map.of("Field", "gate"), Draft.str(d, "gate") == null ? "none" : Draft.str(d, "gate"),
                List.of(e("Any time", "none"), e("At night", "night"), e("By day", "day"), e("In the rain", "rain"),
                        e("Underground", "underground"), e("On an occasion (Calendar & Seasons)", "occasion")), null);
        if ("occasion".equals(Draft.str(d, "gate"))) rows.text("Occasion", "set", Map.of("Field", "occasion"), Draft.str(d, "occasion"), "Calendar & Seasons' occasion id, such as easter.");
        rows.text("Zone", "set", Map.of("Field", "zone"), String.valueOf(Draft.whole(d, "zone", 1)), "For reward sizing: 1 is the starting zone.");
        rows.choice("Difficulty", "set", Map.of("Field", "band"), Draft.str(d, "band") == null ? "errand" : Draft.str(d, "band"),
                List.of(e("An errand", "errand"), e("Standard", "standard"), e("Hard", "hard")), null);
        rows.choice("Reward", "set", Map.of("Field", "reward"), Draft.str(d, "reward") == null ? "" : Draft.str(d, "reward"), kits(), "Given by Generous Operator when the quest is done.");
        rows.text("Time limit (s)", "set", Map.of("Field", "time_limit"), String.valueOf(Draft.whole(d, "time_limit", 0)), "0: none. The whole quest ends when it runs out.");
        rows.section("Modes");
        Map<String, Object> modes = Draft.obj(d, "modes");
        for (String m : Draft.MODES) {
            // A mode that needs a mod the server doesn't have (the template's mode_requires) is greyed without it.
            String mod = Draft.modeNeeds(d, m);
            String needs = Draft.modeLater(d, m) ? " (" + words.say(Draft.LATER_NOTE) + ")"
                    : !session.context().installed(mod) ? " (needs " + session.context().catalog().modName(mod) + ")" : "";
            rows.check(words.say("questgenerator.constructor.mode." + m) + needs, "mode", Map.of("Mode", m), modes != null && Boolean.TRUE.equals(modes.get(m)));
        }
        List<String> on = Draft.modesOn(d);
        if (!on.isEmpty()) {
            List<UiOps.Entry> es = new ArrayList<>();
            for (String m : on) es.add(e(words.say("questgenerator.constructor.mode." + m), m));
            rows.choice("Started in", "set", Map.of("Field", "default_mode"), Draft.str(d, "default_mode"), es,
                    "The mode /quest start and Try it use. A step's reward, a route's lights and where a treasure is hidden can differ in each mode (on the step's tab).");
        }
    }

    private void drawStep(UiOps ops, Map<String, Object> d, int n) {
        Map<String, Object> s = Draft.steps(d).get(n - 1);
        StepKind kind = StepKind.of(Draft.str(s, "kind"));
        ops.text("#Heading", n + ". " + kindName(kind.id));
        ops.text("#Meta", words.say("questgenerator.constructor.kind." + kind.id + ".about"));
        Rows rows = new Rows(ops);
        rows.part(n, Draft.steps(d).size());
        String nn = String.valueOf(n);
        for (StepKind.Field f : kind.fields) {
            String label = words.say("questgenerator.constructor.field." + f.name());
            Map<String, String> p = Map.of("N", nn, "Field", f.name());
            switch (f.type()) {
                case PLACE -> place(rows, d, n, f.name(), label, Draft.obj(s, f.name()));
                case AREA -> {
                    Map<String, Object> area = Draft.obj(s, f.name());
                    place(rows, d, n, f.name(), label + ": centre", area == null ? null : Draft.obj(area, "centre"));
                    rows.text("Radius", "radius", p, String.valueOf(Draft.whole(area, "radius", 16)), null);
                }
                case ITEM -> rows.pick(label, "step", p, Draft.str(s, f.name()), "Hand", "hand", "The item's id; Hand takes what you're holding.");
                case NPC -> rows.pick(label, "step", p, Draft.str(s, f.name()), "Next NPC", "npc", "The NPC role's id; Next NPC closes this window until you use one.");
                case BLOCK -> rows.pick(label, "step", p, Draft.str(s, f.name()), "Look", "look", "The block's id; Look takes the block you looked at before opening this window.");
                case WHOLE -> rows.text(label, "step", p, String.valueOf(Draft.whole(s, f.name(), f.min())), null);
                case BOOL -> {
                    rows.check(label, "step", p, Draft.flag(s, f.name()));
                    if (kind == StepKind.ROUTE && "light".equals(f.name())) {
                        List<UiOps.Entry> yn = List.of(e("Lit", "true"), e("Not lit", "false"));
                        for (Map.Entry<String, String> m : Draft.byMode(d, n - 1, "light", String.valueOf(Draft.flag(s, "light"))).entrySet()) {
                            rows.choice(words.say("questgenerator.constructor.mode." + m.getKey()) + ": lights", "override",
                                    Map.of("N", nn, "Mode", m.getKey(), "Field", "light"), m.getValue(), yn, null);
                        }
                    }
                }
                case CHOICE -> {
                    List<UiOps.Entry> es = new ArrayList<>();
                    for (String c : f.choices()) es.add(e(words.say("questgenerator.constructor.hidden." + c), c));
                    rows.choice(label, "step", p, Draft.str(s, f.name()), es, null);
                    if (kind == StepKind.TREASURE && "hidden".equals(f.name())) {
                        for (Map.Entry<String, String> m : Draft.byMode(d, n - 1, "hidden", Draft.str(s, "hidden")).entrySet()) {
                            rows.choice(words.say("questgenerator.constructor.mode." + m.getKey()) + ": hidden", "override",
                                    Map.of("N", nn, "Mode", m.getKey(), "Field", "hidden"), m.getValue(), es, null);
                        }
                    }
                }
                default -> rows.text(label, "step", p, Draft.str(s, f.name()), null);
            }
        }
        rows.section("Every step");
        rows.text(words.say("questgenerator.constructor.field.journal"), "step", Map.of("N", nn, "Field", "journal"), Draft.str(s, "journal"),
                "Empty: \"" + questgenerator.construct.Sentences.step(d, s, words) + "\"");
        rows.text(words.say("questgenerator.constructor.field.hint"), "step", Map.of("N", nn, "Field", "hint"), Draft.str(s, "hint"), "Shown under the step in the Quest Log, if hints are on.");
        rows.text("Time limit (s)", "step", Map.of("N", nn, "Field", "time_limit"), String.valueOf(Draft.whole(s, "time_limit", 0)), "0: none. When it runs out, the quest fails.");
        rows.choice("Reward for this step", "step", Map.of("N", nn, "Field", "reward"), Draft.str(s, "reward") == null ? "" : Draft.str(s, "reward"), kits(), null);
        // A kit per mode (a Treasure Map's Easy and Medium chests).
        for (Map.Entry<String, String> m : Draft.byMode(d, n - 1, "reward", Draft.str(s, "reward")).entrySet()) {
            rows.choice(words.say("questgenerator.constructor.mode." + m.getKey()) + ": reward", "override",
                    Map.of("N", nn, "Mode", m.getKey(), "Field", "reward"), m.getValue() == null ? "" : m.getValue(), kits(), null);
        }
    }

    /** A place field: a dropdown of kinds of place, a Here button, and the offset from where the quest starts. */
    private void place(Rows rows, Map<String, Object> d, int n, String field, String label, Map<String, Object> value) {
        String nn = String.valueOf(n);
        boolean mapper = session.context().mapper();
        List<UiOps.Entry> es = new ArrayList<>();
        es.add(e("Where the quest starts", "start"));
        es.add(e("The world spawn", "spawn"));
        for (Map.Entry<String, Object> p : Draft.places(d).entrySet()) {
            es.add(e("Marked: " + questgenerator.construct.Sentences.place(d, Draft.map("from", "here", "place", p.getKey()), words), "here:" + p.getKey()));
        }
        String hm = mapper ? "" : " (needs Hal's Mapper)";
        es.add(e("A cave chamber" + hm, "site:chamber"));
        es.add(e("A cave entrance" + hm, "site:caveEntrance"));
        es.add(e("The nearest spawner" + hm, "nearest:spawner"));
        es.add(e("The nearest Kweebec village" + hm, "prefab:Npc/Kweebec"));
        String code = placeCode(value);
        rows.choicePick(label, "place", Map.of("N", nn, "Field", field), code, es, "Here", "here",
                mapper ? null : "Places Hal's Mapper finds are greyed until it's installed; Here marks where you stand.");
        String from = value == null ? "start" : String.valueOf(value.getOrDefault("from", "start"));
        if ("start".equals(from) || "spawn".equals(from)) {
            List<?> off = value != null && value.get("offset") instanceof List<?> l && l.size() == 3 ? l : List.of(0L, 0L, 0L);
            rows.text("  blocks east", "offset", Map.of("N", nn, "Field", field, "Axis", "x"), String.valueOf(off.get(0)), null);
            rows.text("  blocks south", "offset", Map.of("N", nn, "Field", field, "Axis", "z"), String.valueOf(off.get(2)), "West and north are negative.");
        }
    }

    private void drawPreview(UiOps ops) {
        Session.Readout r = session.readout();
        if (session.draft() == null || r == null) {
            ops.text("#Preview", "No quest yet.");
            ops.text("#PreviewNote", "");
        } else {
            ops.text("#Preview", String.join("\n", r.writtenOut()));
            StringBuilder b = new StringBuilder();
            b.append(r.valid() ? "Valid" : "NOT VALID");
            b.append(r.needs().isEmpty() ? "  ·  needs nothing else" : "  ·  needs " + String.join(", ", r.needs()));
            if (session.context().mapper() || !r.needs().contains("Hal's Mapper")) b.append('\n');
            else b.append("\n! Hal's Mapper isn't installed: this quest won't be offered until it is.\n");
            for (String w : r.warnings()) b.append("! ").append(w).append('\n');
            if (r.change() != null && !r.change().isEmpty()) b.append("Last change: ").append(r.change());
            ops.text("#PreviewNote", b.toString().trim());
        }
        ops.text("#Status", status);
    }

    private void drawFooter(UiOps ops, boolean editing) {
        ops.append("#Footer", FOOTER_ROW);
        String[][] buttons = editing
                ? new String[][] {{env.trying() ? "Stop" : "Try it", "try"}, {confirmSave ? "Save over it" : "Save", "save"},
                        {"Undo", "undo"}, {"Redo", "redo"}, {"Templates and saved quests", "new"}}
                : new String[][] {};
        for (int b = 1; b <= 6; b++) {
            String sel = "#Footer[0] #B" + b;
            if (b > buttons.length) {
                ops.visible(sel, false);
                continue;
            }
            ops.visible(sel, true);
            ops.text(sel + " #Label", buttons[b - 1][0]);
            ops.bind(sel, "Activating", Map.of("Action", buttons[b - 1][1]));
            if ("undo".equals(buttons[b - 1][1])) ops.set(sel + ".Disabled", !session.canUndo());
            if ("redo".equals(buttons[b - 1][1])) ops.set(sel + ".Disabled", !session.canRedo());
        }
    }

    // ---- rows -----------------------------------------------------------------------------------------------

    /** Appends field rows into #Rows, keeping count of their indexes. */
    private final class Rows {
        final UiOps ops;
        int i;

        Rows(UiOps ops) {
            this.ops = ops;
        }

        String next(String doc) {
            ops.append("#Rows", doc);
            return "#Rows[" + i++ + "]";
        }

        void section(String title) {
            ops.text(next(SECTION_ROW), title);
        }

        void part(int n, int count) {
            String sel = next(PART_ROW);
            ops.text(sel + " #Label", "Step " + n + " of " + count);
            String nn = String.valueOf(n);
            ops.bind(sel + " #Up", "Activating", Map.of("Action", "up", "N", nn));
            ops.bind(sel + " #Down", "Activating", Map.of("Action", "down", "N", nn));
            ops.bind(sel + " #Dup", "Activating", Map.of("Action", "dup", "N", nn));
            ops.bind(sel + " #Del", "Activating", Map.of("Action", "del", "N", nn));
            ops.set(sel + " #Up.Disabled", n == 1);
            ops.set(sel + " #Down.Disabled", n == count);
        }

        void text(String label, String action, Map<String, String> params, String value, String hint) {
            String sel = next(TEXT_ROW);
            ops.text(sel + " #Label", label);
            ops.set(sel + " #Input.Value", value == null ? "" : value);
            ops.visible(sel + " #Pick", false);
            hint(sel, hint);
            bindValue(sel, action, params);
        }

        void pick(String label, String action, Map<String, String> params, String value, String button, String pickAction, String hint) {
            String sel = next(TEXT_ROW);
            ops.text(sel + " #Label", label);
            ops.set(sel + " #Input.Value", value == null ? "" : value);
            ops.text(sel + " #Pick", button);
            ops.bind(sel + " #Pick", "Activating", with(params, "Action", pickAction));
            hint(sel, hint);
            bindValue(sel, action, params);
        }

        void choice(String label, String action, Map<String, String> params, String value, List<UiOps.Entry> entries, String hint) {
            choicePick(label, action, params, value, entries, null, null, hint);
        }

        void choicePick(String label, String action, Map<String, String> params, String value, List<UiOps.Entry> entries, String button,
                String pickAction, String hint) {
            String sel = next(CHOICE_ROW);
            ops.text(sel + " #Label", label);
            ops.entries(sel + " #Input", entries);
            ops.set(sel + " #Input.Value", value == null ? "" : value);
            if (button == null) {
                ops.visible(sel + " #Pick", false);
            } else {
                ops.text(sel + " #Pick", button);
                ops.bind(sel + " #Pick", "Activating", with(params, "Action", pickAction));
            }
            hint(sel, hint);
            bindValue(sel, action, params);
        }

        void check(String label, String action, Map<String, String> params, boolean value) {
            String sel = next(CHECK_ROW);
            ops.text(sel + " #Label", label);
            ops.set(sel + " #Input.Value", value);
            bindValue(sel, action, params);
        }

        private void hint(String sel, String hint) {
            ops.visible(sel + " #Hint", hint != null);
            if (hint != null) ops.text(sel + " #Hint", hint);
        }

        private void bindValue(String sel, String action, Map<String, String> params) {
            Map<String, String> data = with(params, "Action", action);
            data.put("@Value", sel + " #Input.Value");
            ops.bind(sel + " #Input", "ValueChanged", data);
        }
    }

    // ---- values ---------------------------------------------------------------------------------------------

    /** A place's code in the dropdown: start, spawn, here:&lt;name&gt;, site:&lt;kind&gt;, nearest:&lt;kind&gt;, prefab:&lt;kind&gt;. */
    static String placeCode(Map<String, Object> p) {
        String from = p == null ? "start" : String.valueOf(p.getOrDefault("from", "start"));
        return switch (from) {
            case "here" -> "here:" + p.get("place");
            case "site" -> "site:" + (Draft.obj(p, "site") == null ? "chamber" : Draft.obj(p, "site").get("kind"));
            case "nearest" -> "nearest:" + (Draft.obj(p, "nearest") == null ? "spawner" : Draft.obj(p, "nearest").get("kind"));
            case "prefab" -> "prefab:" + p.get("prefab");
            default -> from;
        };
    }

    /** The value for a step field from a place code, keeping an area's radius. */
    private Object placeValue(int n, String field, String code) {
        Map<String, Object> place;
        if (code == null || code.equals("start") || code.equals("spawn")) {
            place = Draft.map("from", code == null ? "start" : code);
        } else {
            int c = code.indexOf(':');
            String kind = c < 0 ? code : code.substring(0, c);
            String arg = c < 0 ? "" : code.substring(c + 1);
            place = switch (kind) {
                case "here" -> Draft.map("from", "here", "place", arg);
                case "site" -> Draft.map("from", "site", "site", Draft.map("kind", arg));
                case "nearest" -> Draft.map("from", "nearest", "nearest", Draft.map("kind", arg));
                case "prefab" -> Draft.map("from", "prefab", "prefab", arg);
                default -> Draft.map("from", "start");
            };
        }
        return wrap(n, field, place);
    }

    private Object offsetValue(int n, String field, String axis, String text) {
        Long v = parseSigned(text);
        StepKind.Field f = stepField(n, field);
        Map<String, Object> cur = f != null && f.type() == StepKind.Type.AREA ? Draft.obj(Draft.obj(step(n), field), "centre") : Draft.obj(step(n), field);
        Map<String, Object> place = cur == null ? Draft.map("from", "start") : Draft.copy(cur);
        List<Object> off = new ArrayList<>(place.get("offset") instanceof List<?> l && l.size() == 3 ? l : List.of(0L, 0L, 0L));
        off.set("x".equals(axis) ? 0 : 2, v == null ? 0L : v);
        if (((Number) off.get(0)).longValue() == 0 && ((Number) off.get(2)).longValue() == 0) place.remove("offset");
        else place.put("offset", off);
        return wrap(n, field, place);
    }

    /** An area field takes the place as its centre, keeping its radius. */
    private Object wrap(int n, String field, Map<String, Object> place) {
        StepKind.Field f = stepField(n, field);
        if (f == null || f.type() != StepKind.Type.AREA) return place;
        Map<String, Object> area = Draft.obj(step(n), field);
        return Draft.map("centre", place, "radius", Draft.whole(area, "radius", 16));
    }

    /**
     * The reward picker: the kits that fit the quest (constructor.md 8), by name with their id; when none fits, one
     * line saying why. The kit already chosen stays listed, so the picker shows it.
     */
    private List<UiOps.Entry> kits() {
        List<UiOps.Entry> out = new ArrayList<>();
        out.add(e("None", ""));
        List<String> offered = session.offeredKits();
        String chosen = session.draft() == null ? null : Draft.str(session.draft(), "reward");
        if (chosen != null && !chosen.isEmpty() && !offered.contains(chosen)) out.add(e(kitLabel(chosen), chosen));
        for (String k : offered) out.add(e(kitLabel(k), k));
        String why = session.noKitsWhy();
        if (why != null) out.add(e(words.say("questgenerator.constructor.no_kits.line", why), ""));
        return out;
    }

    private String kitLabel(String kit) {
        String name = session.context().catalog().kitName(kit);
        return name == null || name.equals(kit) ? kit : name + " (" + kit + ")";
    }

    private Map<String, Object> step(int n) {
        List<Map<String, Object>> steps = Draft.steps(session.draft());
        return n >= 1 && n <= steps.size() ? steps.get(n - 1) : null;
    }

    private StepKind.Field stepField(int n, String field) {
        Map<String, Object> s = step(n);
        StepKind k = s == null ? null : StepKind.of(Draft.str(s, "kind"));
        return k == null || field == null ? null : k.field(field);
    }

    private int steps() {
        return session.draft() == null ? 0 : Draft.steps(session.draft()).size();
    }

    private String kindName(String kind) {
        return words.say("questgenerator.constructor.kind." + kind);
    }

    private String templateName(String id) {
        Template t = session.template(id);
        if (t != null) return words.say(t.title());
        return id == null ? "none" : id;
    }

    private static boolean isTyped(String field) {
        return List.of("name", "summary", "occasion", "zone", "time_limit").contains(field);
    }

    private static String say(Session.Outcome o, String ok) {
        return o instanceof Session.Refused r ? r.message() : ok;
    }

    private static UiOps.Entry e(String label, String value) {
        return new UiOps.Entry(label, value);
    }

    private static Map<String, String> with(Map<String, String> m, String k, String v) {
        Map<String, String> out = new LinkedHashMap<>(m);
        out.put(k, v);
        return out;
    }

    private static int num(Object o) {
        Long v = o == null ? null : parse(String.valueOf(o));
        return v == null ? 0 : (int) Math.min(v, 1000);
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Long parse(String s) {
        if (s == null || s.isEmpty() || s.length() > 9) return null;
        long v = 0;
        for (char c : s.toCharArray()) {
            if (c < '0' || c > '9') return null;
            v = v * 10 + (c - '0');
        }
        return v;
    }

    private static Long parseSigned(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.startsWith("-")) {
            Long v = parse(t.substring(1));
            return v == null ? null : -v;
        }
        return parse(t);
    }
}
