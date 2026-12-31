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
    private final PlaytestIndex index;
    /** Whether a mod ships a plan now (mod, plan id); a played plan leaves its jar. */
    private java.util.function.BiPredicate<String, String> shipped = (mod, plan) -> true;

    /**
     * @param operator whether a player is an operator
     * @param text     a text key in a player's language
     */
    public Starts(Engine e, Predicate<String> operator, BiFunction<String, String, String> text) {
        this(e, operator, text, null);
    }

    /** @param index the test server's playtest index, or null on a server that isn't one */
    public Starts(Engine e, Predicate<String> operator, BiFunction<String, String, String> text, PlaytestIndex index) {
        this.e = e;
        this.operator = operator;
        this.text = text;
        this.index = index;
    }

    /** Which plans the mods ship now: a quest's plan that isn't shipped isn't named in the playtests tab. */
    public Starts withPlans(java.util.function.BiPredicate<String, String> shipped) {
        this.shipped = shipped;
        return this;
    }

    /** The heading over the priorities in a playtest tab. */
    public static final String PRIORITY_GROUP = "Test these first";

    /**
     * A quest with Start, or why not; its modes, startable and greyed; where the list is by mod, the mod's name; and the
     * other mods it's about ({@code with KnowItAll}), or null. {@code running}: the player is on it, so it's to be
     * continued, not started.
     */
    public record Offer(String quest, String title, String summary, String why, List<String> modes, Map<String, String> greyed, String group, String with, boolean running,
            Played played) {
        Offer(String quest, String title, String summary, String why, List<String> modes, Map<String, String> greyed, String group, String with, boolean running) {
            this(quest, title, summary, why, modes, greyed, group, with, running, null);
        }
    }

    /**
     * In the playtests tab: the plan that mirrors the quest (or null), and how the player's last run of it ended
     * ({@code complete}, {@code failed}, or null for never), and when (host seconds).
     */
    public record Played(String plan, String state, long endedAt) {}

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
        return showcase(ids, player, q -> e.host().questOn(q) && (only == null || only.contains(q.fullId())), false);
    }

    /**
     * The playtests tab: while it's on, every showcase quest a player can start without an operator ({@code start: offer},
     * one of their own), whatever its mod's showcase switch says. A finished one can be run again, whatever its
     * {@code repeat} says. By mod as the Showcase tab is; inside a mod, what it does with others comes last.
     */
    public List<Offer> playtests(Collection<String> ids, String player) {
        if (!e.host().playtests()) return List.of();
        if (index != null) return fromIndex(player, false);
        return showcase(ids, player, Starts::testable, true);
    }

    /**
     * The Op Playtests tab, for operators only: quests in the index's {@code operators} and {@code together} plans.
     * Empty on a server without an index, and for a player who isn't an operator.
     */
    public List<Offer> opPlaytests(String player) {
        if (!e.host().playtests() || index == null || !operator.test(player)) return List.of();
        return fromIndex(player, true);
    }

    /** One line of a playtest tab from the index: a quest, the plans of this tab it's in, and why it's a priority. */
    private record Indexed(Quest quest, PlaytestIndex.Entry entry, List<PlaytestIndex.Plan> plans, List<String> priority) {}

    /** A playtest tab from the index: priorities first, then the catalog by mod (QuestGenerator's first), each by title. */
    private List<Offer> fromIndex(String player, boolean operators) {
        List<Indexed> all = new ArrayList<>();
        for (PlaytestIndex.Entry en : index.entries()) {
            Quest q = e.quest(en.quest());
            if (q == null || q.silent() || q.retired()) continue;
            List<PlaytestIndex.Plan> plans = new ArrayList<>();
            List<String> priority = new ArrayList<>();
            for (PlaytestIndex.Plan p : en.plans()) {
                if (p.forOperators() != operators) continue;
                plans.add(p);
                for (String r : p.priority()) {
                    if (!priority.contains(r)) priority.add(r);
                }
            }
            if (!plans.isEmpty()) all.add(new Indexed(q, en, plans, priority));
        }
        all.sort(Comparator.<Indexed>comparingInt(x -> x.priority().isEmpty() ? 1 : 0)
                .thenComparingInt(x -> !x.priority().isEmpty() || Director.OWN_MOD.equals(x.entry().mod()) ? 0 : 1)
                .thenComparing(x -> x.priority().isEmpty() ? groupName(x.entry()) : "", String.CASE_INSENSITIVE_ORDER)
                .thenComparing(x -> text.apply(player, x.quest().title()), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(x -> x.quest().fullId()));
        List<Offer> out = new ArrayList<>();
        for (Indexed x : all) {
            Quest q = x.quest();
            String why = indexedWhy(q, player, operators);
            Offer o = offer(q, why, player);
            List<String> notes = new ArrayList<>(x.priority());
            if (x.plans().stream().anyMatch(PlaytestIndex.Plan::together)) notes.add("for two players");
            Played played = played(q, player);
            out.add(new Offer(o.quest(), o.title(), o.summary(), o.why(), o.modes(), o.greyed(),
                    x.priority().isEmpty() ? groupName(x.entry()) : PRIORITY_GROUP, notes.isEmpty() ? null : String.join(", ", notes), o.running(),
                    new Played(x.plans().get(0).id(), played.state(), played.endedAt())));
        }
        return out;
    }

    private static String groupName(PlaytestIndex.Entry en) {
        return en.modName() != null ? en.modName() : en.mod() != null ? modName(en.mod()) : "Other";
    }

    /** Why a quest in a playtest tab can't be started (again) here, or null. An operator starts any quest that isn't dormant. */
    private String indexedWhy(Quest q, String player, boolean operators) {
        if (operators) {
            String why = dormant(q.fullId(), "Not available on this server: ");
            if (why != null) return why;
            List<String> needs = e.needs(q);
            return needs.isEmpty() ? null : "Needs " + String.join(", ", needs) + ".";
        }
        List<String> needs = e.needs(q);
        if (!needs.isEmpty()) return "Needs " + String.join(", ", needs) + ".";
        if (q.isShared() || !q.availability().startsBy("offer")) return "An operator starts this one.";
        return whyNotAgain(q.fullId(), player);
    }

    /** Whether a playtest tab lists a quest for this player: from the index when there is one. */
    private boolean listedForTesting(Quest q, String player) {
        if (index == null) return testable(q);
        PlaytestIndex.Entry en = index.entry(q.fullId());
        if (en == null || q.silent() || q.retired()) return false;
        for (PlaytestIndex.Plan p : en.plans()) {
            if (p.forOperators() ? operator.test(player) : testable(q) || operator.test(player)) return true;
        }
        return false;
    }

    private static boolean testable(Quest q) {
        return q.showcase() != null && !q.isShared() && !q.silent() && !q.retired() && q.availability().startsBy("offer");
    }

    private static int rank(Quest q, boolean testing) {
        int r = q.showcase().rank();
        return testing && Quest.Showcase.INTEGRATION.equals(q.showcase().kind()) ? 3 : r;
    }

    private List<Offer> showcase(Collection<String> ids, String player, Predicate<Quest> which, boolean testing) {
        List<Listing> all = new ArrayList<>();
        for (String id : ids) {
            Quest q = e.quest(id);
            if (q == null || q.showcase() == null || q.silent() || q.retired() || !which.test(q)) continue;
            all.add(new Listing(q.mod(), q));
            List<String> missing = e.missingPartners(q);
            for (String mod : q.showcase().with()) {
                if (!missing.contains(mod)) all.add(new Listing(mod, q));
            }
        }
        all.sort(Comparator.<Listing>comparingInt(l -> Director.OWN_MOD.equals(l.mod()) ? 0 : 1)
                .thenComparing(l -> modName(l.mod()), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Listing::mod)
                .thenComparingInt(l -> rank(l.quest(), testing))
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
            if (testing && needs.isEmpty()) why = whyNotAgain(q.fullId(), player);
            Offer o = offer(q, why, player);
            List<String> others = new ArrayList<>();
            if (!l.mod().equals(q.mod())) others.add(modName(q.mod()));
            for (String mod : q.showcase().with()) {
                if (!mod.equals(l.mod())) others.add(modName(mod));
            }
            boolean together = !q.showcase().with().isEmpty();
            out.add(new Offer(o.quest(), o.title(), o.summary(), o.why(), o.modes(), o.greyed(), modName(l.mod()), together ? "with " + String.join(", ", others) : null, o.running(),
                    testing ? played(q, player) : null));
        }
        return out;
    }

    private Played played(Quest q, String player) {
        Instance.State st = e.history(player).get(q.fullId());
        Long at = e.endedAt(q.fullId(), player);
        String plan = q.showcase() == null ? null : q.showcase().plan();
        if (plan != null && !shipped.test(q.mod(), plan)) plan = null;
        return new Played(plan, st == Instance.State.COMPLETE ? "complete" : st == Instance.State.FAILED ? "failed" : null, at == null ? 0 : at);
    }

    private String whyNotAgain(String id, String player) {
        String why = dormant(id, "Not available on this server: ");
        return why != null ? why : words(id, player, e.unavailable(id, player, true));
    }

    /** Start, or Run again, in the playtests tab. */
    public Outcome again(String quest, String mode, String player, String playerName) {
        Quest q = e.quest(quest);
        if (q == null || !e.host().playtests() || !listedForTesting(q, player)) return new Outcome("That quest isn't listed any more.", null);
        if (on(quest, player)) return new Outcome(null, null);
        boolean byOperator = !testable(q) && operator.test(player);
        String why = byOperator ? indexedWhy(q, player, true) : whyNotAgain(quest, player);
        if (why != null) return new Outcome(why, null);
        try {
            e.start(quest, q.isShared() ? null : player, false, mode, null);
            return new Outcome(null, "quest log: " + playerName + " started " + quest + " from the playtests tab" + (mode == null ? "" : " (" + mode + ")"));
        } catch (RuntimeException ex) {
            return new Outcome("Couldn't start it: " + ex.getMessage(), null);
        }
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
                    q.isShared() ? Map.of() : e.greyedModes(q.fullId(), player), null, null, false));
        }
        return out;
    }

    private Offer offer(Quest q, String why, String player) {
        boolean on = on(q.fullId(), player);
        return new Offer(q.fullId(), q.title(), q.summary(), on ? null : why, e.availableModes(q.fullId(), player), e.greyedModes(q.fullId(), player), null, null, on);
    }

    /** Whether a player is on a quest now: their own run, or one for everyone that they're in. */
    private boolean on(String id, String player) {
        for (Instance in : e.running()) {
            if (!in.test && in.quest.fullId().equals(id) && (player.equals(in.starter) || in.participants().contains(player))) return true;
        }
        return false;
    }

    /** Start over in the Quest Log, after the player said they're sure. */
    public Outcome startOver(String quest, String player, String playerName) {
        String why = Recover.startOver(e, quest, player);
        return new Outcome(why == null ? null : words(quest, player, why), why == null ? "quest log: " + playerName + " started " + quest + " over" : null);
    }

    /** "I lost my ..." in the Quest Log: what to tell the player. */
    public String lost(String quest, String item, String player) {
        for (Instance in : e.running()) {
            if (!in.test && in.quest.fullId().equals(quest) && in.participants().contains(player)) return e.host().giveLost(in, player, item);
        }
        return text.apply(player, "questgenerator.log.not_running");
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
        return words(id, player, e.unavailable(id, player));
    }

    /** Why a quest is unavailable, in words, from its text key. */
    private String words(String id, String player, String key) {
        if (key == null) return null;
        if (Engine.CHAIN.equals(key)) return chain(id, player);
        if (Engine.OTHER_WORLD.equals(key)) {
            List<String> worlds = e.worldsFor(e.quest(id), player);
            if (worlds.isEmpty() || worlds.contains("?")) return text.apply(player, key);
            return Text.fill(text.apply(player, "questgenerator.talk.other_world_named"), n -> "worlds".equals(n) ? String.join(", ", worlds) : null);
        }
        // A quest whose "requires" is what's in the way says so itself, with its hint (11).
        Quest q = e.quest(id);
        String hint = NOT_YET.equals(key) && q != null && q.availability().requires() != null ? q.availability().requires().hint() : null;
        return text.apply(player, hint != null && e.host().hintsOn(player) ? hint : key);
    }

    /** "You still have Sample: The follow-up running. Finish it first." */
    private String chain(String id, String player) {
        String title = e.titleKey(e.chainBlocker(id, player));
        return Text.fill(text.apply(player, "questgenerator.talk.chain_named"), n -> "quest".equals(n) ? text.apply(player, title) : null);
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
        if (on(quest, player)) return new Outcome(null, null); // it began since the list was drawn: shown, as Continue does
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
        if (why != null) return new Outcome(unavailable(quest, player), null);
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
        if (on(quest, player)) return new Outcome(null, null);
        try {
            String why = e.accept(quest, player, mode);
            if (why != null) return new Outcome(Engine.CHAIN.equals(why) ? chain(quest, player) : text.apply(player, why), null);
            return new Outcome(null, "quest log: " + playerName + " accepted " + quest + (mode == null ? "" : " (" + mode + ")"));
        } catch (RuntimeException ex) {
            return new Outcome("Couldn't accept it: " + ex.getMessage(), null);
        }
    }

    /** One quest as it's offered to a player now, with why it can't be, or null when it isn't loaded. */
    Offer one(String quest, String player) {
        Quest q = e.quest(quest);
        if (q == null) return null;
        String why = dormant(quest, "Not available on this server: ");
        return offer(q, why != null ? why : unavailable(quest, player), player);
    }

    /** Accept in an offer's own window ({@link Offering}): as from a giver, who may be null. */
    Outcome take(String quest, String mode, String player, String playerName, String npc) {
        if (e.quest(quest) == null) return new Outcome("That quest isn't loaded any more.", null);
        if (on(quest, player)) return new Outcome(null, null);
        String why = unavailable(quest, player);
        if (why != null) return new Outcome(why, null);
        try {
            Instance i = e.startFromGiver(quest, player, npc, mode);
            return new Outcome(i == null ? "It's already running." : null, "offer: " + playerName + " accepted " + quest + (mode == null ? "" : " (" + mode + ")"));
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
