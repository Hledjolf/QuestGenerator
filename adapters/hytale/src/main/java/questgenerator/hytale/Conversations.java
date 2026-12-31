package questgenerator.hytale;

import questgenerator.run.Pos;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import questgenerator.run.Engine;
import questgenerator.run.Instance;
import questgenerator.run.Text;
import questgenerator.hytale.window.QuestLogWindow;
import questgenerator.hytale.window.TalkWindow;
import questgenerator.run.Talks;

/**
 * Dialogue in chat (dev build B; the window comes later): the NPC's line as "[Guide] ...", each answer numbered
 * with its [keyword], greyed ones with their hint. A player answers by saying the keyword nearby, or by typing the
 * number (that line isn't broadcast). Saying a keyword near a giver with no conversation open starts one there.
 * A conversation ends when the player walks more than {@value #RANGE} blocks away, or is left alone.
 */
final class Conversations {
    /** Keywords are heard within this many blocks of the NPC (quest-format.md 10, {@code keyword}). */
    static final double HEAR = 8;
    /** Walking further than this from the NPC ends the conversation. */
    static final double RANGE = 12;
    private static final String GREY = "#9a9a9a";

    private final QuestGeneratorPlugin plugin;
    /** Player to the NPC they're talking to: read from the chat thread, so it's concurrent. */
    private final Map<String, String> talking = new ConcurrentHashMap<>();
    /** Giver NPCs seen (entity id to role), so a keyword said near one can open its dialogue. */
    private final Map<String, String> givers = new ConcurrentHashMap<>();

    Conversations(QuestGeneratorPlugin plugin) {
        this.plugin = plugin;
    }

    /** A giver NPC the world knows about (the Guide when it's placed, any giver once used). */
    void known(String npc, String role) {
        if (npc != null && role != null) {
            givers.put(npc, role);
            // Where it stands is asked each tick (approach, walking off), from whichever world it's in.
            Elsewhere.watch(npc);
        }
    }

    void forget(String npc) {
        if (npc != null) {
            givers.remove(npc);
            Elsewhere.unwatch(npc);
        }
    }

    /** From the chat thread: whether this line is an answer's number, which isn't broadcast. */
    boolean isNumberPick(String player, String text) {
        return talking.containsKey(player) && number(text) > 0;
    }

    /** On the world thread: a player used an NPC. */
    void used(Engine e, String player, String npc, String role) {
        boolean handed = e.used(player, npc, role);
        if (!handed && role != null) plugin.director().wrongHandOver(player, npc);
        if (role == null || !e.talks().isGiver(role)) return;
        known(npc, role);
        // A use that a turn_in or contribute took is the hand-over: the dialogue doesn't open for it.
        if (handed) return;
        show(e.talks().use(player, npc, role));
    }

    /** On the world thread: a player's chat line (after it counted for {@code speak}). */
    void chat(Engine e, String player, String text) {
        Talks t = e.talks();
        int n = number(text);
        if (n > 0 && t.talkingTo(player) != null) {
            show(t.pick(player, n));
            return;
        }
        if (t.talkingTo(player) != null) {
            Talks.View v = t.said(player, text);
            if (v != null) show(v);
            return;
        }
        // No conversation: a keyword said near a giver opens one there.
        Pos me = HytaleHost.posOf(player);
        if (me == null) return;
        for (Map.Entry<String, String> g : givers.entrySet()) {
            Pos at = HytaleHost.posOf(g.getKey());
            if (at == null || !at.world().equals(me.world()) || at.distance(new double[] { me.x(), me.y(), me.z() }) > HEAR) continue;
            Talks.View opened = t.use(player, g.getKey(), g.getValue());
            if (opened == null) continue;
            Talks.View v = t.said(player, text);
            if (v != null) {
                show(v);
                return;
            }
            t.close(player);
        }
    }

    /** Who was already within an approach giver's radius ("player|npc"), so coming near opens it once, not every second. */
    private final java.util.Set<String> near = ConcurrentHashMap.newKeySet();

    /**
     * {@code trigger: approach} (quest-format.md 9): a player who comes within a known giver's {@code radius} is
     * greeted as if they used it, once per coming near, never while a quest from it runs for them (the core checks).
     */
    private void approach(Engine e) {
        com.hypixel.hytale.server.core.universe.Universe u = com.hypixel.hytale.server.core.universe.Universe.get();
        if (u == null) return;
        for (Map.Entry<String, String> g : givers.entrySet()) {
            questgenerator.model.Giver giver = e.talks().giverFor(g.getValue());
            if (giver == null || !"approach".equals(giver.trigger())) continue;
            Pos at = HytaleHost.posOf(g.getKey());
            if (at == null) continue;
            for (PlayerRef p : u.getPlayers()) {
                String player = p.getUuid().toString();
                String key = player + "|" + g.getKey();
                Pos me = HytaleHost.posOf(player);
                boolean in = me != null && me.world().equals(at.world()) && at.distance(new double[] { me.x(), me.y(), me.z() }) <= giver.radius();
                if (!in) {
                    near.remove(key);
                    continue;
                }
                if (!near.add(key) || e.talks().talkingTo(player) != null) continue;
                Talks.View v = e.talks().approach(player, g.getKey(), g.getValue());
                if (v != null) show(v);
            }
        }
    }

    /** Each tick: approach givers, then conversations whose player walked away, or that ended by themselves. */
    void tick(Engine e) {
        approach(e);
        for (Map.Entry<String, String> c : talking.entrySet()) {
            String player = c.getKey();
            if (e.talks().talkingTo(player) == null) {
                talking.remove(player);
                continue;
            }
            Pos me = HytaleHost.posOf(player);
            Pos npc = HytaleHost.posOf(c.getValue());
            if (me == null || npc == null || !me.world().equals(npc.world()) || npc.distance(new double[] { me.x(), me.y(), me.z() }) > RANGE) {
                e.talks().close(player);
                talking.remove(player);
                TalkPage page = pages.remove(player);
                if (page != null) page.closeNow();
            }
        }
    }

    /** Open dialogue windows, by player. */
    private final Map<String, TalkPage> pages = new ConcurrentHashMap<>();
    /** By player: the instance their conversation is about, whose facts fill the lines' placeholders. */
    private final Map<String, Instance> about = new ConcurrentHashMap<>();

    /**
     * Shows what the NPC says and offers: the answers in the dialogue window (release-1.0.md), the NPC's lines in
     * chat too, so they stay readable. Without a window (the player isn't in a world), the answers go to chat.
     */
    void show(Talks.View v) {
        if (v == null) return;
        if (v.ended()) talking.remove(v.player());
        else talking.put(v.player(), v.npc());
        if (v.about() != null) about.put(v.player(), v.about());
        else if (v.ended()) about.remove(v.player());
        PlayerRef p = HytaleHost.player(v.player());
        if (p == null) return;
        boolean windowed = window(p, v);
        chat(p, v, windowed);
        openList(v);
    }

    /** Shows or updates the dialogue window; true when it shows the answers. */
    private boolean window(PlayerRef p, Talks.View v) {
        String player = v.player();
        TalkPage page = pages.get(player);
        if (page != null && !page.isClosed()) {
            page.update(page.window().show(v));
            if (page.isClosed()) pages.remove(player);
            return true;
        }
        // A conversation that ends with no answers left needs no window of its own: chat has the last line.
        if (v.ended() || v.options().isEmpty()) return false;
        String id = v.player();
        TalkWindow w = new TalkWindow(k -> words(k, p, about.get(id), id), npcName(v.role(), v.npc()), v);
        TalkPage opened = TalkPage.open(p, w, plugin, n -> plugin.onWorld(() -> picked(player, n)));
        if (opened == null) return false;
        pages.put(player, opened);
        return true;
    }

    /** An answer clicked in the window ({@link TalkWindow#CLOSE}: Goodbye). */
    private void picked(String player, int n) {
        Engine e = plugin.engine();
        TalkPage page = pages.get(player);
        if (n == TalkWindow.CLOSE || e == null) {
            if (e != null) e.talks().close(player);
            talking.remove(player);
            if (page != null) page.closeNow();
            pages.remove(player);
            return;
        }
        show(e.talks().pick(player, n));
    }

    private void chat(PlayerRef p, Talks.View v, boolean windowed) {
        String speaker = npcName(v.role(), v.npc());
        if (v.note() != null) p.sendMessage(Message.raw("[" + speaker + "] ").insert(text(v.note(), p, v)).color(GREY));
        if (v.line() != null) p.sendMessage(Message.raw("[" + speaker + "] ").insert(text(v.line(), p, v)));
        if (v.line() == null && v.note() == null) return;
        if (windowed) return;
        for (Talks.Option o : v.options()) {
            Message m = Message.raw("  " + o.number() + ". ").insert(text(o.line(), p, v));
            if (o.keyword() != null) m.insert(Message.raw("  [").insert(text(o.keyword(), p)).insert("]"));
            if (!o.open()) {
                if (o.hint() != null) m.insert(Message.raw(" (").insert(text(o.hint(), p, v)).insert(")"));
                if (o.waitSeconds() > 0) m.insert(" (" + timeLeft(o.waitSeconds()) + ")");
                m.color(GREY);
            }
            p.sendMessage(m);
        }
        if (!v.ended() && !v.options().isEmpty()) p.sendMessage(text("questgenerator.talk.prompt", p).color(GREY));
    }

    /** A choice with {@code list} (10): the Quest Log opens on the list it names. */
    private void openList(Talks.View v) {
        if (v.list() == null) return;
        String why = plugin.openLog(v.player(), "offered".equals(v.list()) ? QuestLogWindow.Tab.OFFERED : QuestLogWindow.Tab.QUESTS);
        PlayerRef p = HytaleHost.player(v.player());
        if (why != null && p != null) p.sendMessage(Message.raw(why).color(GREY));
    }

    /** A text key in the player's language; plain words (a note that isn't a key) as they are. */
    private static Message text(String keyOrWords, PlayerRef p) {
        return Message.raw(words(keyOrWords, p));
    }

    /** A line of the conversation, with its placeholders filled. */
    private Message text(String keyOrWords, PlayerRef p, Talks.View v) {
        Instance in = v.about() != null ? v.about() : about.get(v.player());
        return Message.raw(words(keyOrWords, p, in, v.player()));
    }

    /**
     * A line in the player's language with the placeholders filled (quest-format.md, "Placeholders";
     * dialogue.md): {@code {fact:<name>}} from the instance the dialogue is about, {@code {player}} the talking
     * player, {@code {players}} its participants. Unknown ones stay as written.
     */
    static String words(String keyOrWords, PlayerRef p, Instance in, String player) {
        String t = words(keyOrWords, p);
        if (t.indexOf('{') < 0) return t;
        return Text.fill(t, Text.of(in, player, HytaleHost.nameOf(player), HytaleHost::onlineNameOf));
    }

    static String words(String keyOrWords, PlayerRef p) {
        if (keyOrWords.indexOf(' ') >= 0) return keyOrWords;
        String t = QuestFiles.translate(p.getLanguage(), keyOrWords);
        if (t == null) t = QuestFiles.translate(null, keyOrWords);
        return t != null ? t : keyOrWords;
    }

    /**
     * The name a giver speaks under in the Talk window and chat: the same as its nameplate (quest-format.md 9,
     * {@code name}). The giver's {@code name}, else the role's {@code NameTranslationKey} (from the content mod's own
     * language file), else QuestGenerator's and the server's keys for the role, else the role id.
     */
    String npcName(String role, String npc) {
        if (role == null) return "?";
        String t = named(giverName(role));
        if (t == null) t = named(HytaleHost.roleNameKey(role, npc));
        if (t != null) return t;
        for (String key : new String[] { "questgenerator.npcRoles." + role + ".name", "server.npcRoles." + role + ".name" }) {
            t = named(key);
            if (t != null) return t;
        }
        return role.replace('_', ' ');
    }

    private static String named(String key) {
        if (key == null || key.isBlank()) return null;
        String t = QuestFiles.translate(null, key);
        return t == null || t.isBlank() ? null : t;
    }

    /** The {@code name} key of the giver whose NPC is this role, or null. */
    private String giverName(String role) {
        Engine e = plugin.engine();
        questgenerator.model.Giver g = e == null ? null : e.talks().giverFor(role);
        return g == null ? null : g.name();
    }

    private static String timeLeft(long s) {
        return s >= 3600 ? (s + 3599) / 3600 + " h" : s >= 60 ? (s + 59) / 60 + " min" : s + " s";
    }

    /** A line that's only a whole number from 1 to 99, or 0. */
    static int number(String text) {
        if (text == null) return 0;
        String t = text.trim();
        if (t.isEmpty() || t.length() > 2) return 0;
        for (int k = 0; k < t.length(); k++) {
            if (t.charAt(k) < '0' || t.charAt(k) > '9') return 0;
        }
        return Integer.parseInt(t);
    }
}
