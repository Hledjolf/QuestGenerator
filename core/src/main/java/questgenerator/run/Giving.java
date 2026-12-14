package questgenerator.run;

import java.util.HashSet;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import questgenerator.model.Node;
import questgenerator.model.Quest;
import questgenerator.model.Step;

/**
 * Rewards, boons and effects: whom they go to, under which reason and source, and when to try again. A kit refused
 * because the player is between worlds is tried every 5 s for 30 minutes; an effect for someone offline waits a day.
 * Effects applied for a step or for the quest come off when it ends ({@code ends_with_step}, {@code ends_with_quest}).
 */
final class Giving {
    private final Director d;

    Giving(Director d) {
        this.d = d;
    }

    static final long REWARD_RETRY_MILLIS = 30 * 60_000L;
    static final long REWARD_RETRY_EVERY = 5_000;
    static final long EFFECT_WAIT_MILLIS = 86_400_000L;

    private record LaterReward(Instance in, List<String> kits, String player, String reasonKey, long until) {}

    private record LaterEffect(Instance in, String player, String effect, Double seconds, Double strength, String source, long until, boolean reward) {}

    private final List<LaterReward> laterRewards = new ArrayList<>();
    private final List<LaterEffect> laterEffects = new ArrayList<>();
    private long nextRewardTry;
    /** Players told once per quest that rewards are off on this server. */
    private final Set<String> toldOff = new HashSet<>();

    /** The start of every source id this instance gives its applications. */
    static String source(Instance in) {
        return "questgenerator:" + in.quest.fullId() + "#" + in.id + ":";
    }

    // ---- kits ---------------------------------------------------------------------------------------------

    /** {@code give}: a kit, or a quest item's kit. */
    void give(Host.Action a) {
        Instance in = a.instance();
        Node n = a.action();
        String kit = n.text("kit");
        String thing = null;
        if (kit == null && n.text("item") != null) {
            Quest.QuestItem qi = in.quest.items().get(n.text("item"));
            kit = qi == null ? null : qi.kit();
            thing = qi == null ? null : qi.thing();
        }
        if (kit == null) {
            d.log(in, "give at " + n.pointer() + ": no kit");
            return;
        }
        boolean questItem = thing != null || in.quest.items().values().stream().anyMatch(q -> q.kit() != null && q.kit().equals(n.text("kit")));
        for (String p : a.to()) {
            if (!questItem && !pay(in, n.pointer(), p)) continue;
            // A quest item is given only to someone who doesn't hold it already (section 8).
            if (thing != null && d.held(in, p, thing) > 0) d.log(in, "give " + n.text("item") + ": " + d.game.name(p) + " holds it already");
            else give(in, List.of(kit), p, in.quest.title());
        }
    }

    void reward(Instance in, Step.Reward r, List<String> players) {
        if (r.effect() != null) {
            Double seconds = r.duration() == null ? null : (double) r.duration().seconds();
            for (String p : players) {
                if (pay(in, r.pointer(), p)) boon(in, p, r.effect(), seconds, r.strength(), source(in) + "reward", 0L, true);
            }
            return;
        }
        for (String p : players) {
            if (pay(in, r.pointer(), p)) give(in, r.kits(), p, r.reason() != null ? r.reason() : in.quest.title());
        }
    }

    /** Whether something is to be given: not when a run that was started over gave it already. */
    private boolean pay(Instance in, String pointer, String player) {
        if (in.pay(pointer + "|" + player)) return true;
        d.log(in, "reward at " + pointer + " for " + d.game.name(player) + ": given before they started over, not again");
        return false;
    }

    /** A lost quest item, given again. {@code done} hears null when it went, else why not; at once, or later. */
    void reissue(Instance in, Quest.QuestItem item, String player, java.util.function.Consumer<String> done) {
        Game.Gifts g = d.game.gifts();
        if (g == null) {
            done.accept("Generous Operator isn't installed");
            return;
        }
        g.reissue(Things.kit(in, item.kit()), player, d.text(player, in.quest.title()), in.quest.mod(), problem -> {
            d.log(in, "lost item " + item.name() + " for " + d.game.name(player) + ": " + (problem == null ? "given again" : problem));
            done.accept(problem);
        });
    }

    void give(Instance in, List<String> kits, String player, String reasonKey) {
        give(in, kits, player, reasonKey, 0L);
    }

    /** {@code until} is 0 on the first try, else when a retried reward stops being tried. */
    private void give(Instance in, List<String> kits, String player, String reasonKey, long until) {
        String who = d.game.name(player);
        if (!d.rewardsOn(in.quest)) {
            d.log(in, "reward " + kits + " for " + who + ": rewards are off for this quest");
            return;
        }
        Game.Gifts g = d.game.gifts();
        if (g == null) {
            d.log(in, "reward " + kits + " for " + who + ": skipped, Generous Operator isn't installed");
            if (toldOff.add(in.quest.fullId() + "|" + player)) d.game.chat(player, "[Quest] Rewards are off on this server (Generous Operator isn't installed).");
            return;
        }
        String reason = d.text(player, reasonKey);
        String title = d.text(player, in.quest.title());
        String why = reason.equals(title) ? title : title + ": " + reason;
        List<String> qualified = new ArrayList<>();
        for (String k : kits) qualified.add(Things.kit(in, k));
        g.give(qualified, player, why, in.quest.mod(), Director.sizeOf(in.quest), problem -> {
            if (problem == null) {
                d.log(in, "reward " + kits + " given to " + who);
            } else if (betweenWorlds(problem)) {
                // In another world (a dungeon, a portal on the way): tried again every few seconds, for 30 minutes.
                if (until == 0L) d.log(in, "reward " + kits + " for " + who + ": " + problem + "; tried again when they're back in a world");
                laterRewards.add(new LaterReward(in, kits, player, reasonKey, until == 0L ? d.game.millis() + REWARD_RETRY_MILLIS : until));
            } else {
                d.log(in, "reward " + kits + " for " + who + ": " + problem);
                d.game.chat(player, "[" + title + "] The reward couldn't be given: " + problem);
            }
        });
    }

    /** Generous Operator's answer for a player who isn't in a world (between worlds, on a portal's way). */
    static boolean betweenWorlds(String problem) {
        return problem.startsWith("none") && problem.contains("world");
    }

    // ---- boons and effects --------------------------------------------------------------------------------

    void applyEffect(Host.Action a) {
        Instance in = a.instance();
        Node n = a.action();
        String what = n.flag("ends_with_step") && a.step() != null ? "step:" + a.step() : n.flag("ends_with_quest") ? "quest" : "keep";
        Double seconds = n.fields().get("duration") instanceof questgenerator.model.Duration dur ? (double) dur.seconds() : null;
        Double strength = n.fields().get("strength") instanceof Number x ? x.doubleValue() : null;
        for (String p : a.to().isEmpty() ? in.participants() : a.to()) boon(in, p, n.text("effect"), seconds, strength, source(in) + what, 0L, false);
    }

    void removeEffect(Host.Action a) {
        Instance in = a.instance();
        Node n = a.action();
        String effect = n.text("effect") == null ? null : Things.effect(in, n.text("effect"));
        List<String> to = a.to().isEmpty() ? new ArrayList<>(in.participants()) : a.to();
        laterEffects.removeIf(l -> l.in() == in && (effect == null || effect.equals(l.effect())));
        Game.Effects b = d.game.effects();
        if (b == null) {
            d.log(in, "remove_effect at " + n.pointer() + ": skipped, BuffEffects isn't installed");
            return;
        }
        int k = 0;
        for (String p : to) k += b.remove(p, source(in), effect);
        d.log(in, "remove_effect: " + k + " taken off");
    }

    void cureEffects(Host.Action a) {
        Instance in = a.instance();
        Node n = a.action();
        Game.Effects b = d.game.effects();
        if (b == null) {
            d.log(in, "cure_effects at " + n.pointer() + ": skipped, BuffEffects isn't installed");
            return;
        }
        List<String> effects = new ArrayList<>();
        if (n.fields().get("effects") instanceof List<?> l) {
            for (Object o : l) effects.add(Things.effect(in, String.valueOf(o)));
        }
        List<String> tags = new ArrayList<>();
        if (n.fields().get("tags") instanceof List<?> l) {
            for (Object o : l) tags.add(String.valueOf(o));
        }
        int k = 0;
        for (String p : a.to().isEmpty() ? in.participants() : a.to()) k += b.cure(p, tags, effects);
        d.log(in, "cure_effects " + tags + effects + ": " + k + " cured");
    }

    /**
     * Applies a boon or a quest's effect to one player. Someone offline (or between worlds) gets it when they're
     * back (quest-format.md 8: offline players get it at their next login), within a day.
     */
    private void boon(Instance in, String player, String effect, Double seconds, Double strength, String sourceId, long until, boolean reward) {
        String id = Things.effect(in, effect);
        Game.Effects b = d.game.effects();
        String label = (reward ? "boon " : "effect ") + id + " for " + d.game.name(player);
        if (b == null) {
            d.log(in, label + ": skipped, BuffEffects isn't installed");
            return;
        }
        if (reward && !d.rewardsOn(in.quest)) {
            d.log(in, label + ": rewards are off for this quest");
            return;
        }
        if (d.game.entityPos(player) == null) {
            if (until == 0L) d.log(in, label + ": given when they're back in a world");
            laterEffects.add(new LaterEffect(in, player, id, seconds, strength, sourceId, until == 0L ? d.game.millis() + EFFECT_WAIT_MILLIS : until, reward));
            return;
        }
        String why;
        try {
            why = b.apply(player, id, seconds, strength, sourceId);
        } catch (RuntimeException | LinkageError e) {
            why = "failed: " + e;
        }
        if (why == null) {
            d.log(in, label + " applied");
        } else {
            d.log(in, label + ": " + why);
            if (reward) d.game.chat(player, "[" + d.text(player, in.quest.title()) + "] The boon couldn't be given: " + why);
        }
    }

    /** Takes off what this instance applied under a source prefix, from everyone in it who's online. */
    private void takeOff(Instance in, String prefix) {
        laterEffects.removeIf(l -> l.in() == in && l.source().startsWith(prefix));
        Game.Effects b = d.game.effects();
        if (b == null) return;
        Set<String> who = new LinkedHashSet<>(in.participants());
        if (in.starter != null) who.add(in.starter);
        Set<String> online = Set.copyOf(d.game.online());
        int k = 0;
        for (String p : who) {
            if (online.contains(p)) k += b.remove(p, prefix, null);
        }
        if (k > 0) d.log(in, "effects taken off (" + prefix.substring(source(in).length()) + "): " + k);
    }

    void stepEnded(Instance in, String step) {
        takeOff(in, source(in) + "step:" + step);
    }

    void ended(Instance in) {
        // What was applied for a step or for the quest comes off (quest-format.md 8, apply_effect).
        takeOff(in, source(in) + "step:");
        takeOff(in, source(in) + "quest");
    }

    /** Rewards for players back in a world, every 5 s; effects for players back, each tick. */
    void sweep() {
        long now = d.game.millis();
        if (!laterRewards.isEmpty() && now >= nextRewardTry) {
            nextRewardTry = now + REWARD_RETRY_EVERY;
            for (LaterReward r : List.copyOf(laterRewards)) {
                if (now > r.until()) {
                    laterRewards.remove(r);
                    d.log(r.in(), "reward " + r.kits() + " for " + d.game.name(r.player()) + ": given up after 30 minutes");
                    continue;
                }
                if (d.game.entityPos(r.player()) == null) continue; // not back yet
                laterRewards.remove(r);
                give(r.in(), r.kits(), r.player(), r.reasonKey(), r.until());
            }
        }
        for (LaterEffect l : List.copyOf(laterEffects)) {
            if (now > l.until()) {
                laterEffects.remove(l);
                d.log(l.in(), "effect " + l.effect() + " for " + d.game.name(l.player()) + ": given up after a day");
                continue;
            }
            if (d.game.entityPos(l.player()) == null) continue;
            laterEffects.remove(l);
            boon(l.in(), l.player(), l.effect(), l.seconds(), l.strength(), l.source(), l.until(), l.reward());
        }
    }
}
