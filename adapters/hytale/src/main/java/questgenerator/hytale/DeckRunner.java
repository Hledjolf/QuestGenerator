package questgenerator.hytale;

import com.hypixel.hytale.server.core.console.ConsoleSender;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import commanddeck.api.CheckResult;
import commanddeck.api.CommandDeckApi;
import commanddeck.api.Deck;
import commanddeck.api.Presser;
import commanddeck.api.Refusal;
import commanddeck.api.RunItem;
import commanddeck.api.RunListener;
import commanddeck.api.RunRequest;
import commanddeck.api.RunResult;
import commanddeck.api.StartResult;
import commanddeck.api.StepEvent;
import java.util.List;
import java.util.function.Consumer;
import questgenerator.run.Game;

/** Quests' commands and macros, run through CommandDeck: checked, limited and logged as anyone's are. */
final class DeckRunner {
    private static final String SOURCE = "QuestGenerator";

    private DeckRunner() {}

    /** {@link Game#command}: null when it started. How a run that didn't complete ended goes to {@code log}. */
    static String run(String line, boolean macro, String as, Consumer<String> log) {
        Deck deck = CommandDeckApi.get();
        if (deck == null) return "CommandDeck isn't running";
        PlayerRef player = as == null ? null : HytaleHost.player(as);
        if (as != null && player == null) return "the player isn't online";
        Presser who = player == null ? new Presser(ConsoleSender.INSTANCE.getUuid().toString(), ConsoleSender.INSTANCE.getUsername())
                : new Presser(player.getUuid().toString(), player.getUsername());
        RunRequest ask = new RunRequest(List.of(macro ? RunItem.ref(line) : RunItem.line(line)), SOURCE);
        CheckResult c = deck.check(who, ask);
        if (!c.ok()) return why(c.refusal());
        // The console has no one to ask: the quest's author meant it. A player's own command that asks first isn't answered for them.
        if (c.needsConfirmation() && as != null) return "it asks the player first (" + c.confirmPrompt() + ")";
        StartResult r = deck.start(who, ask, new RunListener() {
            @Override
            public void onStep(StepEvent e) {}

            @Override
            public void onFinish(RunResult end) {
                if (end.reason() != null || end.message() != null) log.accept("command " + line + " ended " + end.end() + ": " + end.reason() + (end.message() == null ? "" : ", " + end.message()));
            }
        }, c.needsConfirmation() ? c.confirmToken() : null);
        return r.started() ? null : "busy".equals(r.refusal().code()) ? Game.BUSY : why(r.refusal());
    }

    private static String why(Refusal r) {
        return r.code() + (r.message() == null ? "" : ": " + r.message());
    }
}
