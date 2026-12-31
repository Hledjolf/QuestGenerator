package questgenerator.hytale.window;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import questgenerator.run.Talks;

/**
 * The dialogue window (release-1.0.md, "The dialogue window"; from a playtest: "a little awkward having to press
 * something to bring up the chat, backspace, and press a number"): the NPC's line and its answers as buttons. No
 * game types: it draws into {@link UiOps}, and the page sends them. A pick goes back to the core's {@link Talks}
 * like a number said in chat.
 */
public final class TalkWindow {
    public static final String DIR = "QuestGenerator/";
    public static final String DOC = DIR + "Talk.ui";
    public static final String ANSWER_ROW = DIR + "ListRow.ui";
    /** The same window for one quest's offer ({@link questgenerator.run.Offering}), which chat doesn't answer. */
    public static final String OFFER = DIR + "Offer.ui";
    public static final List<String> DOCUMENTS = List.of(DOC, OFFER, ANSWER_ROW);

    /** The answer that closes a finished conversation. */
    public static final int CLOSE = 0;

    private final Function<String, String> words;
    private final String speaker;
    private Talks.View view;
    private boolean offer;

    /** A quest's offer: its title over what it's about, both in the player's language already. */
    public static TalkWindow offer(String title, Talks.View first) {
        TalkWindow w = new TalkWindow(k -> k, title, first);
        w.offer = true;
        return w;
    }

    /** The document to draw into. */
    public String document() {
        return offer ? OFFER : DOC;
    }

    /**
     * @param words   a text key (or plain words) into the player's language
     * @param speaker the NPC's name, as shown
     */
    public TalkWindow(Function<String, String> words, String speaker, Talks.View first) {
        this.words = words;
        this.speaker = speaker;
        this.view = first;
    }

    public synchronized Talks.View view() {
        return view;
    }

    /** The first draw. */
    public synchronized UiOps open() {
        UiOps ops = new UiOps();
        draw(ops);
        return ops;
    }

    /** What the NPC says now (after a pick here or in chat): the window redraws. */
    public synchronized UiOps show(Talks.View next) {
        UiOps ops = new UiOps();
        if (next == null) return ops;
        // A pick that did nothing keeps the NPC's last line, with a note on why.
        view = next.line() == null && next.note() != null && view != null
                ? next.withLine(view.line(), next.note(), next.list())
                : next;
        draw(ops);
        return ops;
    }

    /** Whether there's nothing left to show (the conversation ended without a last line): the page closes. */
    public synchronized boolean finished() {
        return view == null || (view.ended() && view.line() == null && view.note() == null);
    }

    /**
     * A client event: {@code pick} with {@code N}. Returns the answer's number to pick ({@link #CLOSE} to close),
     * or -1 when there's nothing to do.
     */
    public synchronized int onEvent(String action, Map<String, Object> data) {
        if (!"pick".equals(action) || data == null) return -1;
        try {
            int n = Integer.parseInt(String.valueOf(data.get("N")));
            if (n == CLOSE) return CLOSE;
            if (view == null || view.ended()) return -1;
            for (Talks.Option o : view.options()) {
                if (o.number() == n) return o.open() ? n : -1;
            }
            return -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void draw(UiOps ops) {
        ops.clear("#Answers");
        ops.text("#Speaker", speaker == null ? "" : speaker);
        Talks.View v = view;
        ops.text("#Line", v == null || v.line() == null ? "" : words.apply(v.line()));
        ops.text("#Note", v == null || v.note() == null ? "" : words.apply(v.note()));
        int i = 0;
        if (v != null && !v.ended()) {
            for (Talks.Option o : v.options()) {
                String sel = "#Answers[" + i++ + "]";
                ops.append("#Answers", ANSWER_ROW);
                ops.text(sel + " #Label", answerText(o));
                ops.set(sel + " #Button.Disabled", !o.open());
                if (o.open()) ops.bind(sel + " #Button", "Activating", Map.of("Action", "pick", "N", String.valueOf(o.number())));
            }
        }
        if (v == null || v.ended() || v.options().isEmpty()) {
            String sel = "#Answers[" + i + "]";
            ops.append("#Answers", ANSWER_ROW);
            ops.text(sel + " #Label", offer ? "Close" : "Goodbye");
            ops.bind(sel + " #Button", "Activating", Map.of("Action", "pick", "N", String.valueOf(CLOSE)));
        }
    }

    /** "1. What's there to do?  [quests]", with why it's greyed and how long to wait, as chat shows it. */
    String answerText(Talks.Option o) {
        StringBuilder b = new StringBuilder(offer ? "" : o.number() + ". ").append(words.apply(o.line()));
        if (o.keyword() != null) b.append("  [").append(words.apply(o.keyword())).append("]");
        if (!o.open()) {
            if (o.hint() != null) b.append(" (").append(words.apply(o.hint())).append(")");
            if (o.waitSeconds() > 0) b.append(" (in ").append(QuestLogWindow.time(o.waitSeconds())).append(")");
        }
        return b.toString();
    }
}
