package questgenerator.hytale;

import com.hypixel.hytale.server.core.Constants;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractAsyncCommand;
import com.hypixel.hytale.server.core.modules.singleplayer.SingleplayerModule;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.NameMatching;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import questgenerator.model.Quest;
import questgenerator.model.Step;
import questgenerator.run.Engine;
import questgenerator.run.Instance;

/**
 * {@code /quest} (operators.md, "Commands"): list, start, status, stop, save and reload. Works from the console
 * too. Everything but reading your own status needs {@value #OPERATOR}. Each form runs on the default world's
 * thread, where the quests live, and answers when it's done.
 */
final class QuestCommand extends AbstractAsyncCommand {
    static final String NAME = "quest";
    static final String OPERATOR = "hledjolf.questgenerator.operator";

    private final QuestGeneratorPlugin plugin;

    QuestCommand(QuestGeneratorPlugin plugin) {
        super(NAME, "QuestGenerator: quests. /quest help for more");
        this.plugin = plugin;
        setAllowsExtraArguments(true);
        requireNoPermission(); // each form checks its own, so everyone gets a clear answer
    }

    @Override
    protected CompletableFuture<Void> executeAsync(CommandContext ctx) {
        List<String> args = words(ctx.getInputString(), NAME);
        // A player's /quest (or /quest log) opens their Quest Log (operators.md, "Commands").
        if (ctx.isPlayer() && (args.isEmpty() || (args.size() == 1 && args.get(0).equalsIgnoreCase("log")))) {
            String why = plugin.openLog(ctx.sender().getUuid().toString());
            if (why != null) ctx.sendMessage(Message.raw(why));
            return CompletableFuture.completedFuture(null);
        }
        boolean operator = operator(ctx);
        // /quest construct [quest]: the quest constructor (constructor.md), for operators and modders.
        if (!args.isEmpty() && args.get(0).equalsIgnoreCase("construct")) {
            if (!ctx.isPlayer()) {
                ctx.sendMessage(Message.raw("The quest constructor is a window: open it in the game."));
            } else if (!operator && !ctx.sender().hasPermission(Constructors.PERMISSION)) {
                ctx.sendMessage(Message.raw("That needs the " + Constructors.PERMISSION + " permission."));
            } else {
                String id = args.size() > 1 ? args.get(1) : null;
                if (id != null && id.startsWith("default/")) id = id.substring("default/".length());
                String why = plugin.constructors().open(ctx.sender().getUuid().toString(), id);
                if (why != null) ctx.sendMessage(Message.raw(why));
            }
            return CompletableFuture.completedFuture(null);
        }
        String me = ctx.isPlayer() ? ctx.sender().getUuid().toString() : null;
        CompletableFuture<List<String>> answer = new CompletableFuture<>();
        plugin.onWorld(() -> {
            List<String> out = new ArrayList<>();
            try {
                handle(args, operator, me, out);
            } catch (RuntimeException e) {
                plugin.warn("/quest failed: " + e);
                out.add("/quest failed: " + e.getMessage());
            }
            answer.complete(out);
        });
        return answer.thenAccept(lines -> {
            for (String l : lines) ctx.sendMessage(Message.raw(l));
        });
    }

    /** Whether the sender may use the operators' forms: the console, the permission, or a singleplayer world's owner. */
    static boolean operator(CommandContext ctx) {
        return !ctx.isPlayer() || ctx.sender().hasPermission(OPERATOR)
                || (Constants.SINGLEPLAYER && SingleplayerModule.isOwner(ctx.sender().getUuid()));
    }

    /** The same for a player by id (the Quest Log's Start for an operator's quest); false if unknown. */
    static boolean operator(String player) {
        try {
            java.util.UUID id = java.util.UUID.fromString(player);
            return com.hypixel.hytale.server.core.permissions.PermissionsModule.get().hasPermission(id, OPERATOR)
                    || (Constants.SINGLEPLAYER && SingleplayerModule.isOwner(id));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Runs one form, on the world thread (a pack's command forwards here too, operators.md). */
    void handle(List<String> args, boolean operator, String me, List<String> out) {
        Engine engine = plugin.engine();
        if (engine == null) {
            out.add("QuestGenerator is still starting.");
            return;
        }
        String first = args.isEmpty() ? "help" : args.get(0).toLowerCase(Locale.ROOT);
        if (!operator && !first.equals("help") && !first.equals("status") && !first.equals("track")) {
            out.add("That needs the " + OPERATOR + " permission.");
            return;
        }
        switch (first) {
            case "list" -> list(engine, args.size() > 1 ? args.get(1) : null, out);
            case "start" -> {
                if (args.size() < 2 || args.size() > 4) { out.add("Usage: /quest start <quest> [player] [mode]"); return; }
                start(engine, args.get(1), args.size() > 2 ? args.get(2) : null, args.size() > 3 ? args.get(3) : null, me, out);
            }
            case "status" -> {
                String who = args.size() > 1 && operator ? playerId(args.get(1)) : me;
                if (args.size() > 1 && operator && who == null) { out.add(noPlayer(args.get(1), false)); return; }
                status(engine, who, out);
            }
            case "stop" -> {
                if (args.size() < 2 || args.size() > 3) { out.add("Usage: /quest stop <quest> [player]"); return; }
                stop(engine, args.get(1), args.size() > 2 ? args.get(2) : null, me, out);
            }
            case "reset" -> {
                if (args.size() < 2 || args.size() > 3) { out.add("Usage: /quest reset <quest> [player]"); return; }
                reset(engine, args.get(1), args.size() > 2 ? args.get(2) : null, me, out);
            }
            case "save" -> out.add(plugin.save());
            case "giver" -> {
                String what = args.size() > 1 ? args.get(1).toLowerCase(Locale.ROOT) : "";
                if (what.equals("place") && (args.size() == 3 || (args.size() == 4 && args.get(3).equalsIgnoreCase("here")))) {
                    boolean here = args.size() == 4;
                    if (here && me == null) out.add("Run /quest giver place <giver> here as a player, where it should stand.");
                    else out.add(plugin.giverPlace(args.get(2), me, here));
                } else if (what.equals("remove") && args.size() == 3) {
                    out.add(plugin.giverRemove(args.get(2), me));
                } else {
                    out.add("Usage: /quest giver place <giver> [here] | /quest giver remove <giver>");
                }
            }
            case "reload" -> {
                plugin.questLog("operator " + QuestGeneratorPlugin.actor(me) + " reloads the quest files");
                out.add(plugin.reload());
            }
            case "track" -> track(engine, args, operator, me, out);
            case "advance", "step" -> {
                if (args.size() < 3 || args.size() > 4) { out.add("Usage: /quest " + first + " <player> <quest> [step]"); return; }
                advance(engine, args.get(1), args.get(2), args.size() > 3 ? args.get(3) : null, me, out);
            }
            case "reissue" -> {
                if (args.size() < 3 || args.size() > 4) { out.add("Usage: /quest reissue <player> <quest> [item]"); return; }
                reissue(engine, args.get(1), args.get(2), args.size() > 3 ? args.get(3) : null, me, out);
            }
            case "creatures" -> {
                if (args.size() > 2) { out.add("Usage: /quest creatures [role]"); return; }
                out.addAll(CreatureList.lines(HytaleHost.creatures, CreatureList.roles(), args.size() > 1 ? args.get(1) : null, HytaleHost::inNpcGroup));
            }
            default -> usage(out);
        }
    }

    /** {@code /quest help}: every form, from the one list the command list for other tools is written from too. */
    private static void usage(List<String> out) {
        out.addAll(CommandList.help());
    }

    /** {@code /quest track ...}: anyone, for themselves; {@code most} for operators. */
    private void track(Engine engine, List<String> args, boolean operator, String me, List<String> out) {
        questgenerator.run.Tracker t = plugin.tracker();
        String what = args.size() > 1 ? args.get(1).toLowerCase(Locale.ROOT) : "";
        if (what.equals("most")) {
            if (!operator) { out.add("That needs the " + OPERATOR + " permission."); return; }
            if (args.size() != 3) { out.add("Usage: /quest track most <1-3>"); return; }
            try {
                int n = t.setMost(Integer.parseInt(args.get(2)));
                plugin.questLog("operator " + QuestGeneratorPlugin.actor(me) + " set the most tracked quests to " + n);
                out.add("Players can track up to " + n + " quests on screen.");
            } catch (NumberFormatException e) {
                out.add("Usage: /quest track most <1-3>");
            }
            return;
        }
        if (me == null) { out.add("Run it as a player: it's about your own screen."); return; }
        if (what.equals("count")) {
            try {
                out.add("You track up to " + t.setCount(me, Integer.parseInt(args.get(2))) + " quests on screen (the most is " + t.most() + ").");
            } catch (RuntimeException e) {
                out.add("Usage: /quest track count <1-" + t.most() + ">");
            }
            return;
        }
        if (args.size() == 1) {
            List<String> on = t.tracked(me);
            out.add(on.isEmpty() ? "You aren't tracking any quest." : "On screen: " + String.join(", ", on));
            out.add("You track up to " + t.count(me) + " (the most is " + t.most() + "). /quest track <quest>, /quest track off <quest>, /quest track count <n>.");
            return;
        }
        String quest = questId(engine, args.get(args.size() - 1), out);
        if (quest == null) return;
        out.add(plugin.trackQuest(me, quest, !what.equals("off")));
    }

    private void list(Engine engine, String mod, List<String> out) {
        int n = 0;
        for (String id : plugin.questIds()) {
            Quest q = engine.quest(id);
            if (q == null || (mod != null && !q.mod().toLowerCase(Locale.ROOT).contains(mod.toLowerCase(Locale.ROOT)))) continue;
            out.add(id + " (" + (q.isShared() ? "shared" : "personal") + ", start " + q.availability().start()
                    + (q.availability().occasion() == null ? "" : ", occasion " + q.availability().occasion())
                    + (q.showcase() == null ? "" : ", showcase") + (q.retired() ? ", retired" : "") + ")");
            n++;
        }
        out.add(n + (n == 1 ? " quest" : " quests") + (plugin.refusedCount() > 0 ? "; " + plugin.refusedCount() + " refused (see the server log)" : ""));
    }

    /** A quest by full id, or by its local id when only one mod has it. */
    private String questId(Engine engine, String given, List<String> out) {
        if (engine.quest(given) != null) return given;
        List<String> found = new ArrayList<>();
        for (String id : plugin.questIds()) {
            if (id.endsWith("/" + given)) found.add(id);
        }
        if (found.size() == 1) return found.get(0);
        List<String> near = found.isEmpty() ? questgenerator.load.Names.nearest(given, plugin.questIds(), 3) : List.of();
        out.add(found.isEmpty() ? "No quest " + given + ". " + (near.isEmpty() ? "" : "Did you mean " + String.join(", ", near) + "? ") + "/quest list shows them." : given + " is in several mods: " + String.join(", ", found));
        return null;
    }

    private void start(Engine engine, String given, String who, String mode, String me, List<String> out) {
        String id = questId(engine, given, out);
        if (id == null) return;
        Quest q = engine.quest(id);
        List<String> dormant = engine.dormant(id);
        if (!dormant.isEmpty()) {
            // It would start, and then wait for ever for what isn't here.
            out.add("Can't start " + id + ": it isn't available on this server: " + String.join(", ", dormant) + ".");
            return;
        }
        String player = null;
        if (!q.isShared()) {
            if (who == null && me == null) { out.add(id + " is personal: name the player."); return; }
            player = who == null ? me : playerId(who);
            // "/quest start <quest> <mode>" for yourself (2026-11-17 playtest: "No player easy online").
            if (player == null && me != null && mode == null && q.modes() != null && q.modes().has(who)) {
                mode = who;
                player = me;
            }
            if (player == null) { out.add(noPlayer(who, false)); return; }
        } else if (who != null && mode == null && q.modes() != null && q.modes().has(who)) {
            mode = who; // "/quest start <shared quest> <mode>"
        }
        if (player != null) {
            for (Instance live : engine.running()) {
                if (!live.quest.fullId().equals(id) || !player.equals(live.starter)) continue;
                if (!q.availability().entries().isEmpty()) break; // another way in is recorded, not a second run
                out.add(HytaleHost.nameOf(player) + " is already on " + id + (live.run() > 0 ? ", run " + live.run() : "") + ". /quest stop it first.");
                return;
            }
            String blocker = engine.chainBlocker(id, player);
            if (blocker != null) {
                out.add(id + " leads to " + blocker + ", which " + HytaleHost.nameOf(player) + " is on now. Finish it or /quest stop it first.");
                return;
            }
        }
        try {
            Instance in = engine.start(id, player, false, mode, null);
            plugin.questLog("operator " + QuestGeneratorPlugin.actor(me) + " started " + id + (player == null ? "" : " for " + HytaleHost.nameOf(player)));
            out.add(in == null ? id + " is already running" + (player == null ? "" : " for " + who) + "." : "Started " + id + " #" + in.id + ".");
        } catch (IllegalArgumentException e) {
            out.add("Can't start " + id + ": " + e.getMessage());
        }
    }

    /** Every quest a player has a run of, or every finished one: {@code /quest stop all}, {@code /quest reset all}. */
    private void all(Engine engine, boolean stop, String who, String me, List<String> out) {
        String player = who == null ? null : playerId(who);
        if (player == null) {
            out.add(who == null ? "Usage: /quest " + (stop ? "stop" : "reset") + " all <player>" : noPlayer(who, false));
            return;
        }
        List<String> done = stop ? engine.stopAll(player) : engine.resetAll(player);
        plugin.questLog("operator " + QuestGeneratorPlugin.actor(me) + (stop ? " stopped" : " reset") + " all for " + who + ": " + (done.isEmpty() ? "none" : String.join(", ", done)));
        if (!done.isEmpty()) plugin.save();
        String whose = HytaleHost.nameOf(player);
        if (done.isEmpty()) out.add(whose + (stop ? " has no quest of their own running." : " has no finished quests to forget."));
        else out.add((stop ? "Stopped for " : "Forgotten for ") + whose + ": " + String.join(", ", done) + ".");
    }

    private void stop(Engine engine, String given, String who, String me, List<String> out) {
        if (given.equalsIgnoreCase("all")) {
            all(engine, true, who, me, out);
            return;
        }
        String id = questId(engine, given, out);
        if (id == null) return;
        String player = who == null ? null : playerId(who);
        if (who != null && player == null) { out.add(noPlayer(who, false)); return; }
        int n = 0;
        for (Instance in : engine.running()) {
            if (!in.quest.fullId().equals(id) || (player != null && !player.equals(in.starter))) continue;
            engine.stop(in, Instance.State.FAILED);
            n++;
        }
        plugin.questLog("operator " + QuestGeneratorPlugin.actor(me) + " stopped " + id + (player == null ? "" : " for " + who) + ": " + n);
        out.add(n == 0 ? id + " isn't running" + (who == null ? "" : " for " + who) + "." : "Stopped " + n + " of " + id + ".");
    }

    /** operators.md, "Fixes": forgets a run, so the quest can be taken again (from a playtest). */
    private void reset(Engine engine, String given, String who, String me, List<String> out) {
        if (given.equalsIgnoreCase("all")) {
            all(engine, false, who, me, out);
            return;
        }
        String id = questId(engine, given, out);
        if (id == null) return;
        Quest q = engine.quest(id);
        String player = null;
        if (!q.isShared()) {
            if (who == null && me == null) { out.add(id + " is personal: name the player."); return; }
            player = who == null ? me : playerId(who);
            if (player == null && who.length() == 36 && who.chars().filter(c -> c == '-').count() == 4) player = who;
            if (player == null) { out.add(noPlayer(who, true)); return; }
        }
        boolean any = engine.reset(id, player);
        String whose = player == null ? "the server's" : (player.equals(me) ? "your" : HytaleHost.nameOf(player) + "'s");
        plugin.questLog("operator " + QuestGeneratorPlugin.actor(me) + " reset " + id + (player == null ? "" : " for " + HytaleHost.nameOf(player)) + (any ? "" : ": nothing to forget"));
        if (any) plugin.save();
        out.add(any ? "Forgot " + whose + " run of " + id + ": it can be taken again." : "Nothing to forget: " + id + " was never taken" + (player == null ? "" : " by " + HytaleHost.nameOf(player)) + ".");
    }

    /** A player's running instance of a quest, as an operator names them (online, or by UUID); null, with why in {@code out}. */
    private Instance runOf(Engine engine, String who, String given, List<String> out) {
        String id = questId(engine, given, out);
        if (id == null) return null;
        String player = playerId(who);
        if (player == null && who.length() == 36 && who.chars().filter(c -> c == '-').count() == 4) player = who;
        if (player == null) { out.add(noPlayer(who, true)); return null; }
        for (Instance in : engine.running()) {
            if (!in.test && in.quest.fullId().equals(id) && (in.participants().contains(player) || player.equals(in.starter))) return in;
        }
        out.add(id + " isn't running for " + who + ".");
        return null;
    }

    /**
     * operators.md: advances a run past a stuck step, as if its objectives were met: one whose block was lost
     * ({@code if_lost: complete}) or any other. With no step, the one active step.
     */
    private void advance(Engine engine, String who, String given, String stepId, String me, List<String> out) {
        Instance in = runOf(engine, who, given, out);
        if (in == null) return;
        String operator = QuestGeneratorPlugin.actor(me);
        questgenerator.run.Progress.Advanced a = questgenerator.run.Progress.advance(in, stepId, operator);
        if (!a.ok()) {
            out.add("Can't advance " + in.quest.fullId() + " for " + who + ": " + a.refusal() + ".");
            return;
        }
        plugin.questLog("operator " + operator + " advanced step " + a.step() + " of " + in.quest.fullId() + " #" + in.id + " for " + who);
        plugin.save();
        out.add("Advanced step " + a.step() + " of " + in.quest.fullId() + " for " + who
                + (a.questCompleted() ? ": the quest is complete." : a.started().isEmpty() ? "." : "; started: " + String.join(", ", a.started()) + "."));
    }

    /** operators.md: a lost quest item again, through Generous Operator, as the player's "I lost my ..." does but without looking first. */
    private void reissue(Engine engine, String who, String given, String item, String me, List<String> out) {
        Instance in = runOf(engine, who, given, out);
        if (in == null) return;
        String player = in.participants().stream().filter(p -> p.equals(playerId(who)) || p.equals(who)).findFirst().orElse(in.starter);
        List<String> items = engine.lostItems(in, player);
        if (item == null || !items.contains(item)) {
            out.add(items.isEmpty() ? who + " has no lost item of " + in.quest.fullId() + " to have again (one they still hold, or no longer need, isn't)."
                    : (item == null ? "" : "No lost item \"" + item + "\". ") + who + " can have again: " + String.join(", ", items) + ".");
            return;
        }
        plugin.questLog("operator " + QuestGeneratorPlugin.actor(me) + " reissues " + item + " of " + in.quest.fullId() + " #" + in.id + " to " + who);
        out.add(engine.reissue(in, player, item));
    }

    private static void status(Engine engine, String player, List<String> out) {
        int n = 0;
        for (Instance in : engine.running()) {
            if (player != null && !in.participants().contains(player) && !player.equals(in.starter)) continue;
            n++;
            StringBuilder b = new StringBuilder(in.quest.fullId() + " #" + in.id);
            if (in.starter != null) b.append(" for ").append(HytaleHost.nameOf(in.starter));
            if (in.mode != null) b.append(", mode ").append(in.mode);
            b.append(": ");
            List<String> active = new ArrayList<>();
            for (Step s : in.quest.steps()) {
                if (in.step(s.id()) == Instance.StepState.ACTIVE) {
                    StringBuilder a = new StringBuilder(s.id());
                    for (int k = 0; k < s.objectives().size(); k++) {
                        String who = player != null ? player : in.starter;
                        if (who != null) a.append(k == 0 ? " (" : ", ").append(s.objectives().get(k).type()).append(' ').append(in.progress(s.id(), k, who));
                        if (who != null && k == s.objectives().size() - 1) a.append(')');
                    }
                    active.add(a.toString());
                }
            }
            b.append(active.isEmpty() ? "no active step" : "active " + String.join("; ", active));
            long spawns = in.ledger().values().stream().filter(g -> !g.startsWith("~")).count(); // "~" groups are our own notes
            if (spawns > 0) b.append("; ").append(spawns).append(" spawns");
            out.add(b.toString());
        }
        if (n == 0) out.add(player == null ? "No quests running." : "No quests running for " + HytaleHost.nameOf(player) + ".");
    }

    private static String playerId(String name) {
        Universe u = Universe.get();
        PlayerRef p = u == null ? null : u.getPlayerByUsername(name, NameMatching.EXACT_IGNORE_CASE);
        return p == null ? null : p.getUuid().toString();
    }

    private static String noPlayer(String given, boolean uuid) {
        List<String> online = new ArrayList<>();
        Universe u = Universe.get();
        if (u != null) {
            for (PlayerRef p : u.getPlayers()) online.add(p.getUsername());
        }
        return questgenerator.load.Names.noPlayer(given, online, uuid);
    }

    /** The words after the command's name. */
    static List<String> words(String raw, String name) {
        List<String> out = new ArrayList<>();
        for (String w : raw.trim().split("[ \t]+")) {
            if (!w.isEmpty()) out.add(w);
        }
        if (!out.isEmpty() && out.get(0).replace("/", "").equalsIgnoreCase(name)) out.remove(0);
        return out;
    }
}
