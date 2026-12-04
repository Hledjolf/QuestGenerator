package questgenerator.hytale.window;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import questgenerator.run.QuestLog;

/**
 * What the on-screen tracker shows for one tracked quest (release-1.0.md, "Track quests on screen"), without Hytale
 * types: the quest's title, and one task line per objective of its current steps, with counts. The game's tracker
 * shows a title and task lines only, no description (as PlaytestGamified found), so a step's journal
 * line stands in only when it has no objective lines.
 */
public final class TrackerView {
    private TrackerView() {}

    /**
     * One task line.
     *
     * @param have progress (0 or 1 for a yes-or-no objective)
     * @param need the target (1 for a yes-or-no objective)
     */
    public record Task(String text, int have, int need) {}

    /** One tracked quest. */
    public record Card(String quest, String title, List<Task> tasks) {}

    /** Distances are rounded to this many blocks, so walking doesn't resend the tracker every second. */
    static final long DISTANCE_STEP = 5;

    public static Card card(QuestLog.Entry e, Function<String, String> words) {
        List<Task> tasks = new ArrayList<>();
        for (QuestLog.StepView s : e.steps()) {
            int before = tasks.size();
            for (QuestLog.Line l : s.lines()) {
                if (l.done()) continue;
                String t = l.label(words.apply(l.text()));
                if (l.where() != null && l.where().distance() > 2) {
                    long d = Math.max(DISTANCE_STEP, Math.round((double) l.where().distance() / DISTANCE_STEP) * DISTANCE_STEP);
                    t += " (about " + d + " blocks)";
                }
                boolean counted = l.need() > 1;
                tasks.add(new Task(t, counted ? (int) Math.min(Integer.MAX_VALUE, l.have()) : 0,
                        counted ? (int) Math.min(Integer.MAX_VALUE, l.need()) : 1));
            }
            if (tasks.size() == before && s.journal() != null) tasks.add(new Task(words.apply(s.journal()), 0, 1));
            if (s.timeLeft() >= 0) tasks.add(new Task("Time left: " + QuestLogWindow.time(roundTime(s.timeLeft())), 0, 1));
        }
        if (e.timeLeft() >= 0) tasks.add(new Task("Quest time left: " + QuestLogWindow.time(roundTime(e.timeLeft())), 0, 1));
        if (tasks.isEmpty()) tasks.add(new Task(e.summary() == null ? "Open the Quest Log (/quest)" : words.apply(e.summary()), 0, 1));
        return new Card(e.quest(), words.apply(e.title()), tasks);
    }

    /** A timer shown to the minute while there's more than a minute left, so it doesn't resend every second. */
    static long roundTime(long s) {
        return s > 60 ? (s / 60) * 60 : s;
    }
}
