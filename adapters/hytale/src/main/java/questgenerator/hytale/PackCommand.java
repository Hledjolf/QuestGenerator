package questgenerator.hytale;

import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractAsyncCommand;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import questgenerator.load.PackCommands;
import questgenerator.model.Quest;
import questgenerator.run.Engine;

/**
 * A quest pack's own command root (operators.md, "A quest pack's own commands"): {@code /tutorial} is
 * {@code /quest} for that pack's content only, with {@code /quest}'s permissions and log lines.
 *
 * <ul>
 * <li>{@code /<root>}: the Quest Log on the pack's quests, and where its giver stands;
 * <li>{@code /<root> giver here | remove} (operators);
 * <li>{@code /<root> start <quest> [player]} (operators, or a player for themselves where the quest can start by command);
 * <li>{@code /<root> reset <quest> [player]} (operators).
 * </ul>
 * The pack it serves is looked up each time, so {@code /quest reload} picks up a changed {@code commands.json}.
 */
final class PackCommand extends AbstractAsyncCommand {
    private final QuestGeneratorPlugin plugin;
    private final String root;

    PackCommand(QuestGeneratorPlugin plugin, String root, String mod) {
        super(root, "Quests from " + mod + ". /" + root + " help for more");
        this.plugin = plugin;
        this.root = root;
        setAllowsExtraArguments(true);
        requireNoPermission(); // each form checks its own, as /quest does
    }

    @Override
    protected CompletableFuture<Void> executeAsync(CommandContext ctx) {
        List<String> args = QuestCommand.words(ctx.getInputString(), root);
        boolean operator = QuestCommand.operator(ctx);
        String me = ctx.isPlayer() ? ctx.sender().getUuid().toString() : null;
        CompletableFuture<List<String>> answer = new CompletableFuture<>();
        plugin.onWorld(() -> {
            List<String> out = new ArrayList<>();
            try {
                handle(args, operator, me, out);
            } catch (RuntimeException e) {
                plugin.warn("/" + root + " failed: " + e);
                out.add("/" + root + " failed: " + e.getMessage());
            }
            answer.complete(out);
        });
        return answer.thenAccept(lines -> {
            for (String l : lines) ctx.sendMessage(Message.raw(l));
        });
    }

    private void handle(List<String> args, boolean operator, String me, List<String> out) {
        PackCommands.PackCommand pc = plugin.packCommand(root);
        Engine engine = plugin.engine();
        if (pc == null || engine == null) {
            out.add(engine == null ? "QuestGenerator is still starting." : "/" + root + " isn't set up any more (its pack's commands.json is gone).");
            return;
        }
        String first = args.isEmpty() ? "" : args.get(0).toLowerCase(Locale.ROOT);
        switch (first) {
            case "" -> {
                if (me == null) {
                    out.add("/" + root + " opens a player's Quest Log. Its quests: " + pc.shortIds());
                    return;
                }
                String why = plugin.openLog(me, pc);
                if (why != null) out.add(why);
                String where = plugin.giverWhere(pc.giver(), me);
                if (where != null) out.add(where);
            }
            case "giver" -> {
                if (!operator) { out.add("That needs the " + QuestCommand.OPERATOR + " permission."); return; }
                if (pc.giver() == null) { out.add("This pack has no giver."); return; }
                String what = args.size() == 2 ? args.get(1).toLowerCase(Locale.ROOT) : "";
                if (what.equals("here")) {
                    out.add(me == null ? "Run /" + root + " giver here as a player, where it should stand." : plugin.giverPlace(pc.giver(), me, true));
                } else if (what.equals("remove")) {
                    out.add(plugin.giverRemove(pc.giver(), me));
                } else {
                    out.add("Usage: /" + root + " giver here | remove");
                }
            }
            case "start", "reset" -> {
                if (args.size() < 2 || args.size() > 3) { out.add("Usage: /" + root + " " + first + " <quest> [player]"); return; }
                List<String> why = new ArrayList<>();
                String id = pc.quest(args.get(1), why);
                if (id == null) { out.addAll(why); return; }
                String who = args.size() > 2 ? args.get(2) : null;
                if (!operator) {
                    // A player may start a quest for themselves when it can start by command and is available to them.
                    Quest q = engine.quest(id);
                    boolean own = first.equals("start") && who == null && me != null && q != null && !q.isShared()
                            && q.availability().startsBy("command") && engine.unavailable(id, me) == null;
                    if (!own) { out.add("That needs the " + QuestCommand.OPERATOR + " permission."); return; }
                }
                List<String> forward = new ArrayList<>(List.of(first, id));
                if (who != null) forward.add(who);
                plugin.questCommand().handle(forward, true, me, out);
            }
            default -> {
                out.add("/" + root + ": open your Quest Log on these quests" + (pc.giver() == null ? "" : ", and see where the giver stands"));
                out.add("/" + root + " start <quest> [player]: start one (" + pc.shortIds() + "; a unique beginning will do)");
                out.add("/" + root + " reset <quest> [player]: forget a player's run of one (operators)");
                if (pc.giver() != null) out.add("/" + root + " giver here | remove: move the giver to where you stand, or take it away (operators)");
            }
        }
    }
}
