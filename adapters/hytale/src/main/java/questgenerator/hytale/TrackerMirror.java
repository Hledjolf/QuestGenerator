package questgenerator.hytale;

import com.hypixel.hytale.protocol.FormattedMessage;
import com.hypixel.hytale.protocol.Objective;
import com.hypixel.hytale.protocol.ObjectiveTask;
import com.hypixel.hytale.protocol.packets.assets.TrackOrUpdateObjective;
import com.hypixel.hytale.protocol.packets.assets.UntrackObjective;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import questgenerator.hytale.window.TrackerView;

/**
 * Mirrors each player's tracked quests into Hytale's own objective tracker (hytale.md, "QG's core owns the quest,
 * Hytale shows it"). Display only: it sends the tracker packets ({@code TrackOrUpdateObjective},
 * {@code UntrackObjective}) with raw text, and builds no objective asset, so nothing is saved in the world's
 * objective files and nothing breaks if QuestGenerator is removed. The core keeps the quest; this redraws a card
 * only when its text or counts changed.
 *
 * <p>If sending fails (the packets change in a game update), the mirror switches itself off and says so once; the
 * Quest Log still shows everything (hytale.md, "Every mapping has a fallback").
 */
final class TrackerMirror {
    private final Consumer<String> warn;
    /** Per player: what their tracker shows now, by quest. */
    private final Map<String, Map<String, TrackerView.Card>> shown = new HashMap<>();
    private boolean broken;

    TrackerMirror(Consumer<String> warn) {
        this.warn = warn;
    }

    boolean broken() {
        return broken;
    }

    /** The tracker's id for one player's card of a quest: the same every time, so an update replaces it. */
    static UUID id(String player, String quest) {
        return UUID.nameUUIDFromBytes(("questgenerator|" + player + "|" + quest).getBytes(StandardCharsets.UTF_8));
    }

    /** Brings one player's tracker up to date with {@code cards} (newest first). */
    void draw(String player, List<TrackerView.Card> cards) {
        if (broken) return;
        PlayerRef p = HytaleHost.player(player);
        if (p == null) {
            shown.remove(player);
            return;
        }
        Map<String, TrackerView.Card> before = shown.computeIfAbsent(player, k -> new LinkedHashMap<>());
        Map<String, TrackerView.Card> now = new LinkedHashMap<>();
        for (TrackerView.Card c : cards) now.put(c.quest(), c);
        try {
            for (String q : List.copyOf(before.keySet())) {
                if (!now.containsKey(q)) {
                    p.getPacketHandler().write(new UntrackObjective(id(player, q)));
                    before.remove(q);
                }
            }
            for (TrackerView.Card c : cards) {
                if (c.equals(before.get(c.quest()))) continue;
                p.getPacketHandler().write(new TrackOrUpdateObjective(objective(player, c)));
                before.put(c.quest(), c);
            }
        } catch (RuntimeException | LinkageError e) {
            broken = true;
            warn.accept("The on-screen quest tracker failed and is off until the next restart (the Quest Log still shows every quest): " + e);
        }
    }

    /** A player joined or left: their client's tracker is empty, so everything is sent again next time. */
    void forget(String player) {
        shown.remove(player);
    }

    /** Untracks everything a player's tracker shows (QuestGenerator stopping). */
    void clear(String player) {
        Map<String, TrackerView.Card> before = shown.remove(player);
        PlayerRef p = HytaleHost.player(player);
        if (before == null || p == null || broken) return;
        try {
            for (String q : before.keySet()) p.getPacketHandler().write(new UntrackObjective(id(player, q)));
        } catch (RuntimeException | LinkageError ignored) {
            // Shutting down anyway.
        }
    }

    List<String> players() {
        return List.copyOf(shown.keySet());
    }

    static Objective objective(String player, TrackerView.Card c) {
        ObjectiveTask[] tasks = new ObjectiveTask[c.tasks().size()];
        for (int k = 0; k < tasks.length; k++) {
            TrackerView.Task t = c.tasks().get(k);
            tasks[k] = new ObjectiveTask(raw(t.text()), t.have(), t.need());
        }
        return new Objective(id(player, c.quest()), raw(c.title()), raw(""), null, tasks);
    }

    static FormattedMessage raw(String s) {
        FormattedMessage m = new FormattedMessage();
        m.rawText = s;
        return m;
    }
}
