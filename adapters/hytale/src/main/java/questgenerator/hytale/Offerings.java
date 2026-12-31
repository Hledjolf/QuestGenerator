package questgenerator.hytale;

import com.hypixel.hytale.server.core.universe.PlayerRef;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import questgenerator.hytale.window.TalkWindow;
import questgenerator.run.Engine;
import questgenerator.run.Offering;
import questgenerator.run.Talks;

/**
 * A quest offered in a window of its own when another mod asks ({@link HearsayOffers}). Whoever asked is told once when
 * the window has closed, however it closed: an answer, Escape, another window over it, or the player leaving.
 */
final class Offerings {
    private final QuestGeneratorPlugin plugin;
    /** Players with an offer asked for or open, each with what tells the one who asked. */
    private final Map<String, Runnable> open = new ConcurrentHashMap<>();

    Offerings(QuestGeneratorPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Opens the offer, from any thread. False when it can't be opened, and then {@code closed} is never run; otherwise it's run
     * once.
     *
     * @param speaker who offers it: an NPC's entity id, or another mod's name for it, which quests don't know
     */
    boolean open(String player, String speaker, Object given, Runnable closed) {
        if (plugin.engine() == null || HytaleHost.world() == null) return false;
        String quest = Offering.named(plugin.questIds(), given);
        PlayerRef p = HytaleHost.player(player);
        if (quest == null || p == null) {
            plugin.questLog("offer: " + (p == null ? player + " isn't online" : "no quest " + given + " (or it's in several mods: give its full id)"));
            return false;
        }
        AtomicBoolean told = new AtomicBoolean();
        Runnable once = new Runnable() {
            @Override
            public void run() {
                if (!told.compareAndSet(false, true)) return;
                open.remove(player, this);
                closed.run();
            }
        };
        Runnable before = open.put(player, once);
        if (before != null) before.run();
        plugin.onWorld(() -> {
            try {
                if (!show(p, player, entity(speaker), quest, once)) once.run();
            } catch (RuntimeException e) {
                once.run();
                throw e;
            }
        });
        return true;
    }

    private boolean show(PlayerRef p, String player, String npc, String quest, Runnable closed) {
        Engine e = plugin.engine();
        if (e == null) return false;
        Offering o = new Offering(plugin.starts(e), HytaleHost::translateFor, quest, player, HytaleHost.nameOf(player), npc);
        TalkWindow w = TalkWindow.offer(HytaleHost.translateFor(player, e.titleKey(quest)), o.first());
        TalkPage[] page = new TalkPage[1];
        String about = "offer: " + quest + " to " + HytaleHost.nameOf(player);
        AtomicBoolean answered = new AtomicBoolean();
        page[0] = TalkPage.open(p, w, plugin, n -> plugin.onWorld(() -> {
            Talks.View next = o.pick(n, plugin::questLog);
            answered.set(next.ended());
            plugin.questLog(about + ": " + (!next.ended() ? "not accepted: " + next.note() : o.accepted() ? "accepted" : "not now"));
            page[0].update(w.show(next));
        }), () -> {
            if (answered.compareAndSet(false, true)) plugin.questLog(about + ": closed without an answer");
            closed.run();
        });
        if (page[0] == null) return false;
        plugin.questLog(about);
        return true;
    }

    /** Each second: a player who left has no window to close. */
    void tick() {
        for (String player : List.copyOf(open.keySet())) {
            Runnable r = HytaleHost.player(player) == null ? open.get(player) : null;
            if (r != null) r.run();
        }
    }

    /** An entity id, or null for a name that isn't one. */
    static String entity(String speaker) {
        try {
            return speaker == null ? null : java.util.UUID.fromString(speaker).toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
