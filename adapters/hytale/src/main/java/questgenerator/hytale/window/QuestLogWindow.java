package questgenerator.hytale.window;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import questgenerator.run.QuestLog;

/**
 * The Quest Log window's state and drawing (release-1.0.md, "The Quest Log"), without Hytale types: which tab, which
 * quest is chosen, and the {@link UiOps} that draw them. The page feeds it a fresh {@link Data} on every redraw,
 * so it always shows the quests as they are now.
 */
public final class QuestLogWindow {
    public static final String DIR = "QuestGenerator/";
    public static final String DOC = DIR + "Window.ui";
    public static final String LIST_ROW = DIR + "ListRow.ui";
    public static final String LIST_HEADING = DIR + "ListHeading.ui";
    public static final String NOTE_ROW = DIR + "NoteRow.ui";
    public static final String STEP_HEAD = DIR + "StepHead.ui";
    public static final String LINE_ROW = DIR + "LineRow.ui";
    public static final String DONE_ROW = DIR + "DoneRow.ui";
    public static final String DIM_ROW = DIR + "DimRow.ui";
    /** The Start buttons (the constructor's footer row). */
    public static final String START_ROW = DIR + "StartRow.ui";
    /** The Start row's buttons (StartRow.ui): modes and greyed modes past these aren't shown. */
    static final int START_BUTTONS = 4;

    /** Every document the window uses (the plugin checks they're in the jar). */
    public static final List<String> DOCUMENTS = List.of(DOC, LIST_ROW, LIST_HEADING, NOTE_ROW, STEP_HEAD, LINE_ROW, DONE_ROW, DIM_ROW, START_ROW);

    public enum Tab { ACTIVE, OFFERED, COMPLETED, NOTICED, QUESTS, SHOWCASE, PLAYTESTS, OPS }

    /**
     * A quest the player can start or accept from the log.
     *
     * @param why    why it can't start now, in words; null when it can
     * @param modes  its startable modes, or empty
     * @param greyed modes shown but not startable, with their note key (3.7, "For future release")
     * @param group  the heading it's listed under (the Showcase tab: its mod's name), or null for none
     * @param with   the other mods it's about ({@code with KnowItAll}), shown after its title; or null
     * @param running the player is on it: Continue, not Start
     * @param played  in the playtests tab: its plan, and how the player's last run went; else null
     */
    public record Offer(String quest, String title, String summary, String why, List<String> modes, Map<String, String> greyed, String group, String with,
            boolean running, questgenerator.run.Starts.Played played) {
        public Offer(String quest, String title, String summary, String why, List<String> modes, Map<String, String> greyed, String group, String with) {
            this(quest, title, summary, why, modes, greyed, group, with, false, null);
        }

        public Offer(String quest, String title, String summary, String why, List<String> modes, Map<String, String> greyed, String group) {
            this(quest, title, summary, why, modes, greyed, group, null);
        }

        public Offer(String quest, String title, String summary, String why, List<String> modes) {
            this(quest, title, summary, why, modes, Map.of(), null);
        }

        public Offer(String quest, String title, String summary, String why, List<String> modes, Map<String, String> greyed) {
            this(quest, title, summary, why, modes, greyed, null);
        }

        public Offer {
            greyed = greyed == null ? Map.of() : greyed;
        }
    }

    /** Starts a quest for the player from the Server quests tab; returns words for the log, or null when it started. */
    public interface Starter {
        String start(String quest, String mode);

        /** Accepts an offered quest (the Offered tab); returns words for the log, or null when it was accepted. */
        default String accept(String quest, String mode) {
            return "Quests can't be accepted from here.";
        }

        /** Starts a showcase quest from the playtests tab, again if need be; returns words for the log, or null when it did. */
        default String again(String quest, String mode) {
            return start(quest, mode);
        }

        /** Starts a running quest over; returns words for the log, or null when it did. */
        default String startOver(String quest) {
            return "Quests can't be started over from here.";
        }

        /** Asks for a lost quest item again; returns words for the log. */
        default String lost(String quest, String item) {
            return "Lost items can't be asked for from here.";
        }

        /** Tracks a running quest on screen, or stops; returns words for the log. */
        default String track(String quest, boolean on) {
            return "Quests can't be tracked from here.";
        }

        /** Sets how many quests the player tracks on screen; returns words for the log. */
        default String count(int n) {
            return "The count can't be changed from here.";
        }
    }

    /**
     * The player's on-screen tracking (release-1.0.md, "Track quests on screen").
     *
     * @param tracked the quests tracked now
     * @param count   how many the player tracks at most
     * @param most    the operators' most
     */
    public record Tracking(java.util.Set<String> tracked, int count, int most) {
        public static final Tracking NONE = new Tracking(java.util.Set.of(), 0, 0);
    }

    /** A player's name from their id, for leaderboards (the plugin sets it; tests keep the id). */
    public static volatile Function<String, String> names = id -> id;

    /**
     * What the log shows now, and how to put text keys into words for this player.
     *
     * @param hints whether hints are shown (QuestHints)
     */
    public record Data(List<QuestLog.Entry> active, List<QuestLog.Entry> completed, List<String> noticed, Function<String, String> words, boolean hints,
            List<Offer> offers, List<Offer> offered, Tracking tracking, List<Offer> showcase, List<Offer> playtests, List<Offer> opPlaytests,
            Function<String, List<String>> supports) {
        /**
         * @param opPlaytests the Op Playtests tab (operators only)
         * @param supports    the titles of the playtest plans a quest supports, from the test server's index
         */
        public Data {
            supports = supports == null ? q -> List.of() : supports;
        }

        public Data(List<QuestLog.Entry> active, List<QuestLog.Entry> completed, List<String> noticed, Function<String, String> words, boolean hints,
                List<Offer> offers, List<Offer> offered, Tracking tracking, List<Offer> showcase, List<Offer> playtests) {
            this(active, completed, noticed, words, hints, offers, offered, tracking, showcase, playtests, List.of(), null);
        }
        public Data(List<QuestLog.Entry> active, List<QuestLog.Entry> completed, List<String> noticed, Function<String, String> words, boolean hints,
                List<Offer> offers, List<Offer> offered, Tracking tracking, List<Offer> showcase) {
            this(active, completed, noticed, words, hints, offers, offered, tracking, showcase, List.of());
        }

        public Data(List<QuestLog.Entry> active, List<QuestLog.Entry> completed, List<String> noticed, Function<String, String> words, boolean hints,
                List<Offer> offers, List<Offer> offered, Tracking tracking) {
            this(active, completed, noticed, words, hints, offers, offered, tracking, List.of());
        }

        public Data(List<QuestLog.Entry> active, List<QuestLog.Entry> completed, List<String> noticed, Function<String, String> words, boolean hints,
                List<Offer> offers, List<Offer> offered) {
            this(active, completed, noticed, words, hints, offers, offered, Tracking.NONE, List.of());
        }

        public Data(List<QuestLog.Entry> active, List<QuestLog.Entry> completed, List<String> noticed, Function<String, String> words, boolean hints,
                List<Offer> offers) {
            this(active, completed, noticed, words, hints, offers, List.of(), Tracking.NONE, List.of());
        }

        public Data(List<QuestLog.Entry> active, List<QuestLog.Entry> completed, List<String> noticed, Function<String, String> words, boolean hints) {
            this(active, completed, noticed, words, hints, List.of(), List.of(), Tracking.NONE, List.of());
        }
    }

    private final Supplier<Data> source;
    private Starter starter = (q, m) -> "Quests can't be started from here.";
    private String notice;
    private Tab tab = Tab.ACTIVE;
    private String chosen;
    /** The running quest the player is being asked about: start it over? */
    private String sure;
    private final java.util.EnumSet<Tab> hidden = java.util.EnumSet.noneOf(Tab.class);
    private boolean hideEmpty;
    /** Groups folded or opened by the player, by tab and group; a group not in it is shut unless the chosen quest is in it. */
    private final Map<String, Boolean> folded = new java.util.HashMap<>();
    /** Whether each group was drawn shut, by tab and group: a fold turns that round. */
    private final Map<String, Boolean> drawnShut = new java.util.HashMap<>();

    /**
     * A pack's own log (its command root, operators.md): the tabs with nothing of the pack's in them (Showcase, Server
     * quests, Offered, Noticed) are hidden, not shown empty. Active and Completed always show. The Showcase tab is hidden
     * in every log while no mod's showcase quests are on.
     */
    public synchronized QuestLogWindow hideEmptyTabs() {
        hideEmpty = true;
        return this;
    }

    /** Which tabs to hide now, from what they'd show. */
    private void hideEmpty(Data d) {
        hidden.clear();
        if (d.showcase().isEmpty()) hidden.add(Tab.SHOWCASE);
        if (d.playtests().isEmpty()) hidden.add(Tab.PLAYTESTS);
        if (d.opPlaytests().isEmpty()) hidden.add(Tab.OPS);
        if (hideEmpty) {
            if (d.offers().isEmpty()) hidden.add(Tab.QUESTS);
            if (d.offered().isEmpty()) hidden.add(Tab.OFFERED);
            if (d.noticed().isEmpty()) hidden.add(Tab.NOTICED);
        }
        if (hidden.contains(tab)) tab = Tab.ACTIVE;
    }

    public QuestLogWindow(Supplier<Data> source) {
        this.source = source;
    }

    public QuestLogWindow(Supplier<Data> source, Starter starter) {
        this.source = source;
        this.starter = starter;
    }

    /** What the first draw shows, read beforehand on the quests' thread; null: read it then. */
    private Data primed;

    /** What the window shows now, read from its source (on a thread that may wait for the quests). */
    public Data read() {
        return source.get();
    }

    /** Hands over what the first draw shows, so {@link #open} needn't ask for it (the page opens on another thread). */
    public synchronized void prime(Data d) {
        primed = d;
    }

    /** The tab the window opens on (before {@link #open}). */
    public synchronized void startOn(Tab t) {
        if (t != null) tab = t;
    }

    public synchronized Tab tab() {
        return tab;
    }

    public synchronized String chosen() {
        return chosen;
    }

    /** The first draw: the bindings that stay, and the whole window. */
    public synchronized UiOps open() {
        UiOps ops = new UiOps();
        for (Tab t : Tab.values()) {
            ops.bind("#Tab" + cap(t), "Activating", Map.of("Action", "tab", "Tab", t.name()));
            ops.bind("#Tab2" + cap(t), "Activating", Map.of("Action", "tab", "Tab", t.name()));
        }
        Data d = primed != null ? primed : source.get();
        primed = null;
        draw(ops, d);
        return ops;
    }

    /** A client event: {@code tab} (with {@code Tab}) or {@code pick} (with {@code Quest}). */
    public synchronized UiOps onEvent(String action, Map<String, Object> data) {
        UiOps ops = new UiOps();
        if (action == null) return ops;
        String asked = sure;
        sure = null;
        switch (action) {
            case "tab" -> {
                try {
                    Tab t = Tab.valueOf(String.valueOf(data.get("Tab")));
                    if (hidden.contains(t)) return ops;
                    tab = t;
                } catch (IllegalArgumentException e) {
                    return ops;
                }
                chosen = null;
            }
            case "continue" -> {
                tab = Tab.ACTIVE;
                chosen = String.valueOf(data.get("Quest"));
            }
            case "over" -> {
                chosen = String.valueOf(data.get("Quest"));
                sure = chosen;
            }
            case "oversure" -> {
                chosen = String.valueOf(data.get("Quest"));
                if (chosen.equals(asked)) notice = starter.startOver(chosen);
            }
            case "lost" -> {
                chosen = String.valueOf(data.get("Quest"));
                notice = starter.lost(chosen, String.valueOf(data.get("Item")));
            }
            case "pick" -> chosen = String.valueOf(data.get("Quest"));
            case "fold" -> {
                String g = tab + "|" + data.get("Group");
                folded.put(g, !drawnShut.getOrDefault(g, Boolean.TRUE));
            }
            case "track" -> {
                chosen = String.valueOf(data.get("Quest"));
                notice = starter.track(chosen, "on".equals(String.valueOf(data.get("On"))));
            }
            case "count" -> {
                int n;
                try {
                    n = Integer.parseInt(String.valueOf(data.get("Count")));
                } catch (NumberFormatException e) {
                    return ops;
                }
                chosen = data.get("Quest") == null ? chosen : String.valueOf(data.get("Quest"));
                notice = starter.count(n);
            }
            case "start", "accept", "again" -> {
                Object m = data.get("Mode");
                String mode = m == null || "".equals(m) ? null : String.valueOf(m);
                String quest = String.valueOf(data.get("Quest"));
                notice = "accept".equals(action) ? starter.accept(quest, mode) : "again".equals(action) ? starter.again(quest, mode) : starter.start(quest, mode);
                if (notice == null) {
                    tab = Tab.ACTIVE;
                    chosen = String.valueOf(data.get("Quest"));
                }
            }
            default -> {
                return ops;
            }
        }
        draw(ops, source.get());
        return ops;
    }

    /** What the last draw showed, in outline: each quest, its steps, and which are still "Generating...". */
    private String drawnShape;

    /** An outline of the data that changes when a step starts or ends, not when a distance ticks. */
    static String shape(Data d) {
        StringBuilder b = new StringBuilder();
        for (QuestLog.Entry e : d.active()) {
            b.append(e.quest()).append('[');
            for (QuestLog.StepView s : e.steps()) b.append(s.id()).append(s.journal() == null ? "~" : "").append(',');
            b.append(']').append(e.run()).append(e.lost()).append(e.advancedBy());
        }
        return b.append('|').append(d.completed().size()).append('|').append(d.showcase().size()).append('|').append(d.playtests().size())
                .append('|').append(d.opPlaytests().size()).toString();
    }

    /**
     * A redraw when the quests or their steps changed since the last draw (a place found, a step started or ended):
     * an open log doesn't wait for a click to stop saying "Generating..." (2026-11-17 playtest, s4.2). Null if not.
     */
    public synchronized UiOps refresh() {
        Data d = source.get();
        if (shape(d).equals(drawnShape)) return null;
        UiOps ops = new UiOps();
        draw(ops, d);
        return ops;
    }

    private void draw(UiOps ops, Data d) {
        drawnShape = shape(d);
        hideEmpty(d);
        drawTabs(ops);
        ops.clear("#List");
        ops.clear("#Rows");
        if (tab == Tab.NOTICED) {
            drawNoticed(ops, d);
            return;
        }
        if (tab == Tab.QUESTS || tab == Tab.OFFERED || tab == Tab.SHOWCASE || tab == Tab.PLAYTESTS || tab == Tab.OPS) {
            drawOffers(ops, d, tab);
            return;
        }
        List<QuestLog.Entry> list = tab == Tab.ACTIVE ? d.active() : d.completed();
        QuestLog.Entry pick = null;
        for (QuestLog.Entry e : list) {
            if (e.quest().equals(chosen)) pick = e;
        }
        if (pick == null && !list.isEmpty()) pick = list.get(0);
        chosen = pick == null ? null : pick.quest();
        int i = 0;
        for (QuestLog.Entry e : list) {
            String sel = "#List[" + i++ + "]";
            ops.append("#List", LIST_ROW);
            String title = d.words().apply(e.title());
            if (tab == Tab.COMPLETED && "failed".equals(e.state())) title += " (failed)";
            ops.text(sel + " #Label", title);
            ops.set(sel + " #Button.Disabled", e == pick);
            ops.bind(sel + " #Button", "Activating", Map.of("Action", "pick", "Quest", e.quest()));
        }
        ops.text("#Count", list.isEmpty() ? (tab == Tab.ACTIVE ? "No quests yet" : "Nothing finished yet")
                : list.size() + (list.size() == 1 ? " quest" : " quests"));
        if (pick == null) {
            ops.text("#Heading", tab == Tab.ACTIVE ? "No quests yet" : "Nothing finished yet");
            ops.text("#Meta", tab == Tab.ACTIVE ? "Talk to the Guide near the spawn point to start one." : "Quests you finish or fail are listed here.");
            return;
        }
        drawQuest(ops, d, pick);
    }

    private void drawQuest(UiOps ops, Data d, QuestLog.Entry e) {
        ops.text("#Heading", d.words().apply(e.title()) + (e.run() > 1 ? ", run " + e.run() : "")
                + (e.advancedBy() == null ? "" : " (a step was advanced by " + (e.advancedBy().isEmpty() ? "an operator" : e.advancedBy()) + ")"));
        String meta = ((e.summary() == null ? "" : d.words().apply(e.summary())) + supportsText(d, e.quest())).strip();
        if (e.participants() > 1) meta += (meta.isEmpty() ? "" : "  ·  ") + "Shared with " + (e.participants() - 1) + (e.participants() == 2 ? " other" : " others");
        if ("complete".equals(e.state())) meta += (meta.isEmpty() ? "" : "  ·  ") + "Complete";
        if ("failed".equals(e.state())) meta += (meta.isEmpty() ? "" : "  ·  ") + "Failed";
        if (notice != null) meta += (meta.isEmpty() ? "" : "\n") + notice;
        notice = null;
        ops.text("#Meta", meta);
        List<Row> rows = new ArrayList<>();
        if (!e.steps().isEmpty() || e.timeLeft() >= 0) {
            rows.add(new Row(STEP_HEAD, "Now"));
            if (e.timeLeft() >= 0) rows.add(new Row(DIM_ROW, "Quest time left: " + time(e.timeLeft())));
            for (QuestLog.StepView s : e.steps()) {
                if (s.journal() != null) rows.add(new Row(NOTE_ROW, d.words().apply(s.journal())));
                for (QuestLog.Line l : s.lines()) {
                    rows.add(new Row(l.done() ? DONE_ROW : LINE_ROW, lineText(d, l)));
                    if (!l.done() && l.hint() != null && d.hints()) rows.add(new Row(DIM_ROW, d.words().apply(l.hint())));
                    if (l.where() != null) rows.add(new Row(DIM_ROW, whereText(l.where())));
                    if (!l.board().isEmpty()) {
                        rows.add(new Row(DIM_ROW, "Leaderboard"));
                        int place = 0;
                        for (QuestLog.Rank r : l.board()) rows.add(new Row(DIM_ROW, "  " + (++place) + ". " + names.apply(r.player()) + ": " + r.count()));
                    }
                }
                if (s.timeLeft() >= 0) rows.add(new Row(DIM_ROW, "Time left: " + time(s.timeLeft())));
            }
        }
        List<String> history = new ArrayList<>(e.history());
        // The step that's active now already shows its journal line above.
        for (QuestLog.StepView s : e.steps()) {
            if (s.journal() != null && !history.isEmpty() && history.get(history.size() - 1).equals(s.journal())) history.remove(history.size() - 1);
        }
        if (!history.isEmpty()) {
            rows.add(new Row(STEP_HEAD, "So far"));
            for (String h : history) rows.add(new Row(DIM_ROW, d.words().apply(h)));
        }
        if (rows.isEmpty()) rows.add(new Row(DIM_ROW, "Nothing to do here right now."));
        boolean running = "running".equals(e.state());
        boolean asking = running && e.over() && e.quest().equals(sure);
        if (asking) rows.add(new Row(NOTE_ROW, d.words().apply("questgenerator.log.over_sure").replace("{quest}", d.words().apply(e.title()))));
        draw(ops, rows);
        if (running) drawButtons(ops, asking ? sureButtons(d, e) : buttons(d, e), rows.size());
    }

    private record Button(String label, Map<String, String> event) {}

    private static List<Button> sureButtons(Data d, QuestLog.Entry e) {
        return List.of(new Button(d.words().apply("questgenerator.talk.over_yes"), Map.of("Action", "oversure", "Quest", e.quest())),
                new Button(d.words().apply("questgenerator.talk.over_no"), Map.of("Action", "pick", "Quest", e.quest())));
    }

    /** A running quest's buttons: tracking, starting it over, and each quest item that's been lost. */
    private static List<Button> buttons(Data d, QuestLog.Entry e) {
        List<Button> out = new ArrayList<>();
        Tracking t = d.tracking();
        if (t.most() > 0) {
            boolean on = t.tracked().contains(e.quest());
            out.add(new Button(on ? "Stop tracking" : "Track on screen", Map.of("Action", "track", "Quest", e.quest(), "On", on ? "off" : "on")));
        }
        if (t.most() > 1) {
            int next = t.count() >= t.most() ? 1 : t.count() + 1;
            out.add(new Button("On screen: " + t.count() + " (make it " + next + ")", Map.of("Action", "count", "Count", String.valueOf(next), "Quest", e.quest())));
        }
        if (e.over()) out.add(new Button(d.words().apply("questgenerator.log.start_over"), Map.of("Action", "over", "Quest", e.quest())));
        for (questgenerator.run.Director.Lost l : e.lost()) {
            out.add(new Button(d.words().apply("questgenerator.log.lost").replace("{item}", l.name()), Map.of("Action", "lost", "Quest", e.quest(), "Item", l.item())));
        }
        return out;
    }

    /** Buttons in rows of {@link #START_BUTTONS}, from row {@code at}. */
    private static void drawButtons(UiOps ops, List<Button> buttons, int at) {
        for (int k = 0; k < buttons.size(); k += START_BUTTONS) {
            String row = "#Rows[" + (at + k / START_BUTTONS) + "]";
            ops.append("#Rows", START_ROW);
            for (int b = 0; b < START_BUTTONS; b++) {
                String sel = row + " #B" + (b + 1);
                if (k + b >= buttons.size()) {
                    ops.visible(sel, false);
                    continue;
                }
                ops.text(sel + " #Label", buttons.get(k + b).label());
                ops.bind(sel, "Activating", buttons.get(k + b).event());
            }
        }
    }

    private void drawNoticed(UiOps ops, Data d) {
        ops.text("#Count", d.noticed().isEmpty() ? "Nothing noticed yet" : d.noticed().size() + " noticed");
        ops.text("#Heading", "Noticed");
        ops.text("#Meta", "Things you've noticed on your travels. Some of them may matter later.");
        List<Row> rows = new ArrayList<>();
        for (String n : d.noticed()) rows.add(new Row(NOTE_ROW, d.words().apply(n)));
        if (rows.isEmpty()) rows.add(new Row(DIM_ROW, "Nothing yet. Keep your eyes open."));
        draw(ops, rows);
    }

    private void drawOffers(UiOps ops, Data d, Tab which) {
        boolean accepting = which == Tab.OFFERED;
        List<Offer> offers = accepting ? d.offered() : which == Tab.SHOWCASE ? d.showcase() : which == Tab.PLAYTESTS ? d.playtests()
                : which == Tab.OPS ? d.opPlaytests() : d.offers();
        boolean folding = which == Tab.SHOWCASE || which == Tab.PLAYTESTS || which == Tab.OPS;
        Offer pick = null;
        for (Offer o : offers) {
            if (o.quest().equals(chosen)) pick = o;
        }
        if (pick == null && !offers.isEmpty()) pick = offers.get(0);
        chosen = pick == null ? null : pick.quest();
        int i = 0;
        String group = null;
        boolean shut = false;
        for (Offer o : offers) {
            if (o.group() != null && !o.group().equals(group)) {
                group = o.group();
                if (folding && !questgenerator.run.Starts.PRIORITY_GROUP.equals(group)) {
                    // A mod's group folds: shut at first unless the chosen quest is in it.
                    String g = group;
                    boolean hasPick = offers.stream().anyMatch(x -> g.equals(x.group()) && x.quest().equals(chosen));
                    shut = folded.getOrDefault(which + "|" + g, !hasPick);
                    drawnShut.put(which + "|" + g, shut);
                    long n = offers.stream().filter(x -> g.equals(x.group())).count();
                    String sel = "#List[" + i++ + "]";
                    ops.append("#List", LIST_ROW);
                    ops.text(sel + " #Label", (shut ? "+ " : "- ") + g + " (" + n + ")");
                    ops.bind(sel + " #Button", "Activating", Map.of("Action", "fold", "Group", g));
                } else {
                    shut = false;
                    ops.append("#List", LIST_HEADING);
                    ops.text("#List[" + i++ + "]", group);
                }
            }
            if (shut) continue;
            String sel = "#List[" + i++ + "]";
            ops.append("#List", LIST_ROW);
            ops.text(sel + " #Label", d.words().apply(o.title()) + (o.with() == null ? "" : " (" + o.with() + ")"));
            ops.set(sel + " #Button.Disabled", o.quest().equals(pick.quest())); // an integration quest is under each of its mods
            ops.bind(sel + " #Button", "Activating", Map.of("Action", "pick", "Quest", o.quest()));
        }
        String none = accepting ? "Nothing offered right now" : "No quests to start";
        long quests = offers.stream().map(Offer::quest).distinct().count();
        ops.text("#Count", offers.isEmpty() ? none : quests + (quests == 1 ? " quest" : " quests"));
        if (pick == null) {
            ops.text("#Heading", none);
            ops.text("#Meta", accepting ? "Quests offered to everyone, such as a holiday's, are listed here while they're on."
                    : "This server's own quests are listed here, made with the quest constructor (/quest construct).");
            notice = null;
            return;
        }
        ops.text("#Heading", d.words().apply(pick.title()));
        String played = playedText(pick);
        ops.text("#Meta", ((pick.summary() == null ? "" : d.words().apply(pick.summary())) + supportsText(d, pick.quest())).strip() + (played == null ? "" : "\n" + played)
                + (notice == null ? "" : "\n" + notice));
        notice = null;
        if (pick.why() != null) {
            ops.append("#Rows", DIM_ROW);
            ops.text("#Rows[0]", pick.why());
            return;
        }
        if (pick.running()) {
            drawButtons(ops, List.of(new Button("Continue", Map.of("Action", "continue", "Quest", pick.quest()))), 0);
            return;
        }
        ops.append("#Rows", START_ROW);
        List<String> modes = pick.modes().isEmpty() && pick.greyed().isEmpty() ? java.util.Collections.singletonList(null) : pick.modes();
        List<String> greyed = new ArrayList<>(pick.greyed().keySet());
        for (int b = 1; b <= START_BUTTONS; b++) {
            String sel = "#Rows[0] #B" + b;
            String verb = accepting ? "Accept" : pick.played() != null && pick.played().state() != null ? "Run again" : "Start";
            if (b <= modes.size()) {
                String m = modes.get(b - 1);
                ops.text(sel + " #Label", m == null ? verb : verb + ": " + capital(m));
                ops.bind(sel, "Activating", Map.of("Action", accepting ? "accept" : which == Tab.PLAYTESTS || which == Tab.OPS ? "again" : "start", "Quest", pick.quest(), "Mode", m == null ? "" : m));
            } else if (b <= modes.size() + greyed.size()) {
                // A mode coming later (3.7): shown greyed with its note, never startable.
                String m = greyed.get(b - modes.size() - 1);
                ops.text(sel + " #Label", capital(m) + " (" + d.words().apply(pick.greyed().get(m)) + ")");
                ops.set(sel + ".Disabled", true);
            } else {
                ops.visible(sel, false);
            }
        }
    }

    /** "This quest supports PlaytestGamified test ...", a line for each plan the test server's index lists for it. */
    static String supportsText(Data d, String quest) {
        StringBuilder b = new StringBuilder();
        for (String title : d.supports().apply(quest)) b.append("\nThis quest supports PlaytestGamified test \"").append(title).append('"');
        return b.toString();
    }

    /** Each tab's width in the window, as Window.ui has it, with the gap after it. */
    private static final Map<Tab, Integer> TAB_WIDTH = Map.of(Tab.ACTIVE, 116, Tab.OFFERED, 126, Tab.COMPLETED, 136, Tab.NOTICED, 126,
            Tab.QUESTS, 166, Tab.SHOWCASE, 136, Tab.PLAYTESTS, 196, Tab.OPS, 166);
    /** How wide a row of tabs may be before the rest go on a second row. */
    static final int TAB_ROW = 1040;

    /** The tabs shown, in order, on the first row while they fit and on the second after. */
    private void drawTabs(UiOps ops) {
        int used = 0;
        boolean second = false;
        for (Tab t : Tab.values()) {
            boolean shown = !hidden.contains(t);
            boolean row2 = false;
            if (shown) {
                used += TAB_WIDTH.get(t);
                row2 = used > TAB_ROW;
                second |= row2;
            }
            ops.set("#Tab" + cap(t) + ".Disabled", t == tab);
            ops.set("#Tab2" + cap(t) + ".Disabled", t == tab);
            ops.visible("#Tab" + cap(t), shown && !row2);
            ops.visible("#Tab2" + cap(t), shown && row2);
        }
        ops.visible("#Tabs2", second);
    }

    /** The playtests tab's line about a quest: its plan, and how the player's last run of it went. */
    static String playedText(Offer o) {
        if (o.played() == null) return null;
        String when = o.played().endedAt() <= 0 ? "" : " " + java.time.Instant.ofEpochSecond(o.played().endedAt()).atZone(java.time.ZoneId.systemDefault()).toLocalDate();
        String state = o.running() ? "Running" : "complete".equals(o.played().state()) ? "Done" + when : "failed".equals(o.played().state()) ? "Not finished" + when : "Not started";
        return (o.played().plan() == null ? "" : "Plan: /pt " + o.played().plan() + "  ·  ") + state;
    }

    private static String capital(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private record Row(String doc, String text) {}

    private static void draw(UiOps ops, List<Row> rows) {
        int i = 0;
        for (Row r : rows) {
            ops.append("#Rows", r.doc());
            ops.text("#Rows[" + i++ + "]", r.text());
        }
    }

    static String lineText(Data d, QuestLog.Line l) {
        String raw = d.words().apply(l.text());
        String t = l.label(raw);
        if (l.need() > 1 && !QuestLog.Line.countsItself(raw)) t += ": " + l.have() + " of " + l.need();
        return (l.done() ? "[x] " : "[ ] ") + t;
    }

    /** Which way a place is: its coordinates (as the debug screen shows them) and how far it is. */
    static String whereText(QuestLog.Where w) {
        String at = "At X " + w.x() + ", Y " + w.y() + ", Z " + w.z();
        if (w.world() != null) return at + ", in the world " + w.world() + ".";
        if (w.distance() < 0) return at + ".";
        if (w.distance() <= 2) return at + ": right here.";
        return at + ", about " + w.distance() + " blocks from you.";
    }

    static String time(long s) {
        if (s >= 3600) return s / 3600 + " h " + (s % 3600) / 60 + " min";
        if (s >= 60) return s / 60 + " min " + s % 60 + " s";
        return s + " s";
    }

    private static String cap(Tab t) {
        String n = t.name().toLowerCase();
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }
}
