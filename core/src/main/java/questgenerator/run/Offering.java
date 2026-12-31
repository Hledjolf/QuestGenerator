package questgenerator.run;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.BiFunction;

/**
 * One quest offered to one player in a window of its own, because another mod asked for it (a conversation's choice):
 * its title, what it's about, and Accept (one for each mode it has) or Not now. What the player sees is a
 * {@link Talks.View}, as a giver's dialogue is. Accepting it is accepting it from a giver.
 */
public final class Offering {
    private final Starts starts;
    private final BiFunction<String, String, String> text;
    private final String quest;
    private final String player;
    private final String playerName;
    private final String npc;
    private final Talks.View first;
    /** The mode each answer accepts, by its number less one; what's past the end is Not now. */
    private final List<String> modes = new ArrayList<>();
    private boolean accepted;

    /**
     * @param text a text key in a player's language
     * @param npc  the entity id of the NPC that offers it, or null when it isn't known: then a giver alias is the first NPC of
     *             its role the player goes to
     */
    public Offering(Starts starts, BiFunction<String, String, String> text, String quest, String player, String playerName, String npc) {
        this.starts = starts;
        this.text = text;
        this.quest = quest;
        this.player = player;
        this.playerName = playerName;
        this.npc = npc;
        this.first = draw(null);
    }

    /** The quest meant: a full id, or a quest's own id when only one mod has it; null otherwise. */
    public static String named(Collection<String> ids, Object given) {
        if (!(given instanceof String g) || g.isBlank()) return null;
        if (ids.contains(g)) return g;
        if (g.indexOf('/') >= 0) return null;
        String found = null;
        for (String id : ids) {
            if (!id.endsWith("/" + g)) continue;
            if (found != null) return null;
            found = id;
        }
        return found;
    }

    public String quest() {
        return quest;
    }

    /** What the window opens with. When the quest can't be accepted now, it says why and has no Accept. */
    public Talks.View first() {
        return first;
    }

    /** Whether an answer has accepted it. */
    public boolean accepted() {
        return accepted;
    }

    /**
     * An answer was picked. Returns what to show next: an ended view when the window closes, otherwise the offer again
     * with why it couldn't be accepted.
     */
    public Talks.View pick(int number, java.util.function.Consumer<String> log) {
        if (number < 1 || number > modes.size()) return over();
        Starts.Outcome o = starts.take(quest, modes.get(number - 1), player, playerName, npc);
        if (o.log() != null) log.accept(o.log());
        accepted = o.why() == null;
        return accepted ? over() : draw(o.why());
    }

    private Talks.View over() {
        return new Talks.View(player, npc, null, null, null, List.of(), true, null);
    }

    private Talks.View draw(String refused) {
        Starts.Offer o = starts.one(quest, player);
        modes.clear();
        if (o == null) return new Talks.View(player, npc, null, null, "", List.of(), false, say("questgenerator.offer.gone"));
        List<Talks.Option> options = new ArrayList<>();
        String note = refused;
        if (o.running()) note = say("questgenerator.talk.running");
        else if (o.why() != null) note = o.why();
        else {
            if (o.modes().isEmpty()) {
                modes.add(null);
                options.add(new Talks.Option(1, say("questgenerator.offer.accept"), null, true, null, 0));
            }
            for (String m : o.modes()) {
                modes.add(m);
                options.add(new Talks.Option(modes.size(), Text.fill(say("questgenerator.offer.accept_mode"), n -> "mode".equals(n) ? capital(m) : null), null, true, null, 0));
            }
            options.add(new Talks.Option(modes.size() + 1, say("questgenerator.offer.not_now"), null, true, null, 0));
            // A mode that comes later: shown greyed with its note, as the Quest Log does.
            o.greyed().forEach((m, why) -> options.add(new Talks.Option(options.size() + 1, capital(m), null, false, say(why), 0)));
        }
        return new Talks.View(player, npc, null, null, o.summary() == null ? "" : say(o.summary()), options, false, note);
    }

    private String say(String key) {
        return text.apply(player, key);
    }

    private static String capital(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
