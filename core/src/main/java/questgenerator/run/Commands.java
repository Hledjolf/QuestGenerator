package questgenerator.run;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import questgenerator.model.Node;

/**
 * {@code command} and {@code run_macro} (quest-format.md 8): a command, or a macro, run through the game's command runner
 * as the console or the action's player. They run in order, and one the runner is too busy for waits. A command's
 * {@code undo} is filled in at once and kept in the instance's ledger ({@code undo|<n>|<as>|<line>}), so it runs when the
 * quest is over however it ends, and a restart doesn't lose it.
 */
final class Commands {
    static final String GROUP = "~undo";
    static final String PREFIX = "undo|";
    /** How long a command waits for the runner. */
    static final long WAIT_MILLIS = 60_000;
    static final long UNDO_WAIT_MILLIS = 600_000;

    private record Waiting(Instance in, String line, boolean macro, String as, long until) {}

    private final Director d;
    private final Deque<Waiting> queue = new ArrayDeque<>();

    Commands(Director d) {
        this.d = d;
    }

    void run(Host.Action a) {
        Instance in = a.instance();
        Node n = a.action();
        boolean macro = "run_macro".equals(n.type());
        String who = a.player() != null ? a.player() : in.starter;
        boolean player = "player".equals(n.text("as"));
        if (player && who == null) {
            d.log(in, n.type() + " at " + n.pointer() + ": no one player to run it as, skipped");
            return;
        }
        String as = player ? who : null;
        String line = macro ? n.text("macro") : filled(in, n, n.text("line"), who);
        String undo = macro || n.text("undo") == null ? null : filled(in, n, n.text("undo"), who);
        if (line == null || undo == null && n.text("undo") != null) return;
        if (undo != null) remember(in, (as == null ? "" : as) + "|" + undo);
        add(new Waiting(in, line, macro, as, d.game.millis() + WAIT_MILLIS));
    }

    /** Keeps an undo once, numbered in the order the commands ran. */
    private static void remember(Instance in, String undo) {
        int n = 0;
        for (Map.Entry<String, String> e : in.ledger().entrySet()) {
            if (!GROUP.equals(e.getValue())) continue;
            n++;
            if (rest(e.getKey()).equals(undo)) return;
        }
        in.recordSpawn(GROUP, PREFIX + (10_000 + n) + "|" + undo);
    }

    /** {@code <as>|<line>} of a ledger entry. */
    private static String rest(String key) {
        return key.substring(key.indexOf('|', PREFIX.length()) + 1);
    }

    /** The quest is over: what its commands did is undone, the last first. */
    void ended(Instance in) {
        List<String> undo = new ArrayList<>();
        for (Map.Entry<String, String> e : in.ledger().entrySet()) {
            if (GROUP.equals(e.getValue())) undo.add(e.getKey());
        }
        undo.sort((a, b) -> b.compareTo(a));
        for (String u : undo) {
            String r = rest(u);
            int bar = r.indexOf('|');
            // A player who has left can't run their own undo, so the console does: it's tidying up.
            String as = bar == 0 || d.game.onlineName(r.substring(0, bar)) == null ? null : r.substring(0, bar);
            add(new Waiting(in, r.substring(bar + 1), false, as, d.game.millis() + UNDO_WAIT_MILLIS));
        }
    }

    /** A line with its placeholders filled; null (and logged) when one of ours isn't known. */
    private String filled(Instance in, Node n, String line, String player) {
        StringBuilder out = new StringBuilder();
        int from = 0;
        for (int k = line.indexOf('{'); k >= 0; k = line.indexOf('{', from)) {
            int end = line.indexOf('}', k);
            if (end < 0) break;
            String name = line.substring(k + 1, end);
            String v = switch (name) {
                case "player" -> player == null ? null : d.game.name(player);
                case "player_uuid" -> player;
                case "instance" -> String.valueOf(in.id);
                default -> name.startsWith("alias:") ? place(in, name.substring(6)) : "{" + name + "}"; // the runner's own
            };
            if (v == null) {
                d.log(in, "command at " + n.pointer() + ": {" + name + "} isn't known, skipped: " + line);
                return null;
            }
            out.append(line, from, k).append(v);
            from = end + 1;
        }
        return out.append(line.substring(from)).toString();
    }

    /** {@code <alias>} as "x y z" in whole blocks, or {@code <alias>.world}; null when it isn't filled. */
    private String place(Instance in, String name) {
        boolean world = name.endsWith(".world");
        Pos p = d.where(in, world ? name.substring(0, name.length() - 6) : name);
        if (p == null) return null;
        return world ? p.world() : (long) Math.floor(p.x()) + " " + (long) Math.floor(p.y()) + " " + (long) Math.floor(p.z());
    }

    private void add(Waiting w) {
        queue.add(w);
        sweep();
    }

    /** Runs what waits, in order, until the runner is busy. */
    void sweep() {
        while (!queue.isEmpty()) {
            Waiting w = queue.peek();
            String why = d.game.command(w.line(), w.macro(), w.as());
            if (Game.BUSY.equals(why) && d.game.millis() < w.until()) return;
            queue.poll();
            d.log(w.in(), (w.macro() ? "macro " : "command ") + w.line() + (w.as() == null ? " (console)" : " (as " + d.game.name(w.as()) + ")")
                    + (why == null ? "" : ": not run, " + (Game.BUSY.equals(why) ? "the command runner stayed busy" : why)));
        }
    }
}
