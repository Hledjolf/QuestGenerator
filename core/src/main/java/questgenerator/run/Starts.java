package questgenerator.run;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import questgenerator.model.Node;
import questgenerator.model.Problem;
import questgenerator.model.Quest;
import questgenerator.model.Step;
import questgenerator.model.Walk;

/**
 * Which quests a player may start from the Quest Log, and why not (constructor.md section 6, the Showcase tab, a
 * pack's own command root), and starting or accepting one there. A quest for everyone together is
 * started by an operator, as {@code /quest start} does; the adapter says who's an operator.
 */
public final class Starts {
    private final Engine e;
    private final Predicate<String> operator;
    private final BiFunction<String, String, String> text;

    /**
     * @param operator whether a player is an operator
     * @param text     a text key in a player's language
     */
    public Starts(Engine e, Predicate<String> operator, BiFunction<String, String, String> text) {
        this.e = e;
        this.operator = operator;
        this.text = text;
    }

    /**
     * A quest with Start, or why not; its modes, startable and greyed; where the list is by mod, the mod's name; and the
     * other mods it's about ({@code with KnowItAll}), or null.
     */
    public record Offer(String quest, String title, String summary, String why, List<String> modes, Map<String, String> greyed, String group, String with) {}

    /** The server's own quests made in the constructor ({@code default}), as offers. */
    public static final String SERVER_MOD = "default";

    /** Whether a quest is one the lists by {@code start} show: showcase quests have their own tab, retired ones none. */
    private static boolean listed(Quest q) {
        return !q.silent() && !q.retired() && q.showcase() == null;
    }

    /** A pack's quests that start by command, for its command root's Quest Log. */
    public List<Offer> startable(Collection<String> ids, String player, Set<String> only) {
        List<Offer> out = new ArrayList<>();
        for (String id : ids) {
            Quest q = e.quest(id);
            if (q == null || !only.contains(id) || !listed(q) || !q.availability().startsBy("command")) continue;
            String why = dormant(id, "Not available on this server: ");
            if (why == null) why = q.isShared() ? "A quest for everyone together: an operator starts it." : unavailable(id, player);
            out.add(offer(q, why, player));
        }
        return out;
    }

    /** The server's own quests a player can start from the Quest Log (Server quests). */
    public List<Offer> serverQuests(Collection<String> ids, String player) {
        List<Offer> out = new ArrayList<>();
        for (String id : ids) {
            Quest q = e.quest(id);
            if (q == null || !SERVER_MOD.equals(q.mod()) || q.id().startsWith("try-") || !listed(q)) continue;
            if (!q.availability().startsBy("command")) continue;
            out.add(offer(q, why(q, player, "Not available on this server yet: "), player));
        }
        return out;
    }

    /** One line of the Showcase tab: a quest, under one of its mods. */
    private record Listing(String mod, Quest quest) {}

    /**
     * The Showcase tab (3.8): every switched-on mod's showcase quests, QuestGenerator's first, then by the mod's name;
     * inside a mod its {@code first} quests by {@code order} and title, its {@code integration} quests, then its
     * {@code whats_new} quests, newest version first. An {@code integration} quest is also under each partner that's
     * installed. Empty when no mod's are on.
     *
     * @param only these quests alone (a pack's own command root), or null for all
     */
    public List<Offer> showcase(Collection<String> ids, String player, Set<String> only) {
        List<Listing> all = new ArrayList<>();
        for (String id : ids) {
            Quest q = e.quest(id);
            if (q == null || q.showcase() == null || q.silent() || q.retired() || only != null && !only.contains(id)) continue;
            if (!e.host().questOn(q)) continue;
            all.add(new Listing(q.mod(), q));
            List<String> missing = e.missingPartners(q);
            for (String mod : q.showcase().with()) {
                if (!missing.contains(mod)) all.add(new Listing(mod, q));
            }
        }
        all.sort(Comparator.<Listing>comparingInt(l -> Director.OWN_MOD.equals(l.mod()) ? 0 : 1)
                .thenComparing(l -> modName(l.mod()), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Listing::mod)
                .thenComparingInt(l -> l.quest().showcase().rank())
                .thenComparing((x, y) -> x.quest().showcase().version() == null || y.quest().showcase().version() == null ? 0
                        : Quest.Showcase.compareVersions(y.quest().showcase().version(), x.quest().showcase().version()))
                .thenComparingLong(l -> l.quest().showcase().order())
                .thenComparing(l -> text.apply(player, l.quest().title()), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(l -> l.quest().fullId()));
        List<Offer> out = new ArrayList<>();
        for (Listing l : all) {
            Quest q = l.quest();
            List<String> needs = e.needs(q);
            String why = needs.isEmpty() ? why(q, player, "Not available on this server: ") : "Needs " + String.join(", ", needs) + ".";
            Offer o = offer(q, why, player);
            List<String> others = new ArrayList<>();
            if (!l.mod().equals(q.mod())) others.add(modName(q.mod()));
            for (String mod : q.showcase().with()) {
                if (!mod.equals(l.mod())) others.add(modName(mod));
            }
            boolean together = !q.showcase().with().isEmpty();
            out.add(new Offer(o.quest(), o.title(), o.summary(), o.why(), o.modes(), o.greyed(), modName(l.mod()), together ? "with " + String.join(", ", others) : null));
        }
        return out;
    }

    /** A mod's name from its id: {@code Hledjolf:SpellCrafter} is SpellCrafter. */
    static String modName(String mod) {
        if (SERVER_MOD.equals(mod)) return "This server";
        return mod.substring(mod.indexOf(':') + 1);
    }

    /** The boot log's line for the mods whose showcase quests are off, or null when there are none. */
    public String showcaseOffLine(Collection<String> ids) {
        Set<String> seen = new HashSet<>();
        List<String> off = new ArrayList<>();
        for (String id : ids) {
            Quest q = e.quest(id);
            if (q == null || q.showcase() == null || q.retired() || e.host().questOn(q)) continue;
            if (seen.add(q.mod())) off.add(q.mod());
        }
        off.sort(Comparator.naturalOrder());
        return off.isEmpty() ? null : "showcase quests are off for " + String.join(", ", off) + " (the setting \"Showcase quests\"); an operator can still start one with /quest start";
    }

    /**
     * {@code excessive} warnings for showcase quests (3.8): their rewards are sized as zone 1, whatever their zone
     * says. One line for each kit that rates higher.
     *
     * @param zoneOf a kit's zone for a mod's quests, as Generous Operator rates it; null when it can't say
     */
    public List<String> excessiveShowcase(Collection<String> ids, BiFunction<String, String, Integer> zoneOf) {
        List<String> out = new ArrayList<>();
        for (String id : ids) {
            Quest q = e.quest(id);
            if (q == null || q.showcase() == null) continue;
            for (Step.Reward r : Walk.rewards(q)) {
                for (String kit : r.kits()) excessive(q, kit, r.pointer(), zoneOf, out);
            }
            for (Node a : Walk.actions(q)) {
                if ("give".equals(a.type())) excessive(q, a.text("kit"), a.pointer(), zoneOf, out);
                if ("place_block".equals(a.type())) excessive(q, a.text("fill"), a.pointer(), zoneOf, out);
            }
        }
        return out;
    }

    private static void excessive(Quest q, String kit, String pointer, BiFunction<String, String, Integer> zoneOf, List<String> out) {
        if (kit == null) return;
        String full = Talks.full(q.mod(), kit);
        Integer zone = zoneOf.apply(full, q.mod());
        if (zone == null || zone <= Quest.Showcase.REWARD_ZONE) return;
        out.add(new Problem(Problem.Severity.WARNING, Problem.EXCESSIVE, q.file(), q.id(), pointer, "showcase: the kit " + full + " rates zone " + zone
                + "; a showcase quest's rewards are sized as zone 1, errand band").line());
    }

    /** Quests offered to the player ({@code start: offer}, the Offered tab). */
    public List<Offer> offered(String player) {
        List<Offer> out = new ArrayList<>();
        for (Quest q : e.offered(player)) {
            out.add(new Offer(q.fullId(), q.title(), q.summary(), null, q.isShared() ? List.of() : e.availableModes(q.fullId(), player),
                    q.isShared() ? Map.of() : e.greyedModes(q.fullId(), player), null, null));
        }
        return out;
    }

    private Offer offer(Quest q, String why, String player) {
        return new Offer(q.fullId(), q.title(), q.summary(), why, e.availableModes(q.fullId(), player), e.greyedModes(q.fullId(), player), null, null);
    }

    private String why(Quest q, String player, String dormantLead) {
        String why = dormant(q.fullId(), dormantLead);
        if (why != null) return why;
        // quest-format.md 3, start: operators get Start, the same as /quest start; others are told.
        return q.isShared() ? sharedWhy(q.fullId(), player) : unavailable(q.fullId(), player);
    }

    private String dormant(String id, String lead) {
        List<String> dormant = e.dormant(id);
        return dormant.isEmpty() ? null : lead + String.join(", ", dormant) + ".";
    }

    private String unavailable(String id, String player) {
        String key = e.unavailable(id, player);
        if (key == null) return null;
        // A quest whose "requires" is what's in the way says so itself, with its hint (11).
        Quest q = e.quest(id);
        String hint = NOT_YET.equals(key) && q != null && q.availability().requires() != null ? q.availability().requires().hint() : null;
        return text.apply(player, hint != null && e.host().hintsOn(player) ? hint : key);
    }

    private static final String NOT_YET = "questgenerator.talk.not_yet";

    /** Why a quest for everyone has no Start button for this player, or null when they may start it (an operator). */
    private String sharedWhy(String id, String player) {
        if (e.running().stream().anyMatch(r -> r.quest.fullId().equals(id))) return "Running now, for everyone: see the Active tab.";
        return operator.test(player) ? null : "An operator starts this one.";
    }

    /** What happened when a player pressed Start or Accept: null when it went, else why not; and a log line. */
    public record Outcome(String why, String log) {}

    /** Start in the Quest Log: for everyone (an operator only), or for the player. */
    public Outcome start(String quest, String mode, String player, String playerName) {
        Quest q = e.quest(quest);
        if (q == null) return new Outcome("That quest isn't loaded any more.", null);
        String in = mode == null ? "" : " (" + mode + ")";
        if (q.isShared()) {
            if (!operator.test(player)) return new Outcome("An operator starts this one.", null);
            try {
                Instance i = e.start(quest, null, false, mode, null);
                return new Outcome(i == null ? "It's already running." : null, "quest log: operator " + playerName + " started " + quest + " for everyone" + in);
            } catch (RuntimeException ex) {
                return new Outcome("Couldn't start it: " + ex.getMessage(), null);
            }
        }
        String why = e.unavailable(quest, player);
        if (why != null) return new Outcome(text.apply(player, why), null);
        try {
            Instance i = e.start(quest, player, false, mode, null);
            return new Outcome(i == null ? "It's already running." : null, "quest log: " + playerName + " started " + quest + in);
        } catch (RuntimeException ex) {
            return new Outcome("Couldn't start it: " + ex.getMessage(), null);
        }
    }

    /** Accept in the Quest Log's Offered tab. */
    public Outcome accept(String quest, String mode, String player, String playerName) {
        if (e.quest(quest) == null) return new Outcome("That quest isn't loaded any more.", null);
        try {
            String why = e.accept(quest, player, mode);
            if (why != null) return new Outcome(text.apply(player, why), null);
            return new Outcome(null, "quest log: " + playerName + " accepted " + quest + (mode == null ? "" : " (" + mode + ")"));
        } catch (RuntimeException ex) {
            return new Outcome("Couldn't accept it: " + ex.getMessage(), null);
        }
    }

    /** The boot log's lines for the quests that can't run here: {@code dormant <id>: <reasons>}. */
    public List<String> dormantLines(Collection<String> ids) {
        List<String> out = new ArrayList<>();
        for (String id : ids) {
            List<String> why = e.dormant(id);
            if (!why.isEmpty()) out.add("dormant " + id + ": " + String.join(", ", why));
        }
        return out;
    }
}
