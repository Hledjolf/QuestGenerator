package questgenerator.hytale;

import hledjolf.conditions.api.Registered;
import hledjolf.events.api.Emitted;
import hledjolf.events.api.EventTypeRegistration;
import hledjolf.events.api.EventView;
import hledjolf.events.api.Events;
import hledjolf.events.api.Subscription;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import questgenerator.run.Host.News;

/**
 * CommandDeck's event bus (its events 1.0, CommandDeck 1.4.0 and later), where a step's or a quest's end is told to
 * other mods. The only class naming {@code hledjolf.events.api}: an older CommandDeck doesn't have it, so it's touched
 * only through {@link #register}, which says so once.
 */
final class EventBus {
    private static final String OWNER = "Hledjolf:QuestGenerator";

    private final Events events;
    private final Consumer<String> warn;
    /** Refusals already logged, so a full queue doesn't fill the log too. */
    private final Set<String> told = ConcurrentHashMap.newKeySet();

    private EventBus(Events events, Consumer<String> warn) {
        this.events = events;
        this.warn = warn;
    }

    private final Map<String, Subscription> heard = new HashMap<>();

    /** An event heard: its type, its world (or null) and its payload. */
    interface Hearer {
        void heard(String type, String world, String payloadJson);
    }

    /** Subscribes to these types, and drops the others subscribed to before. {@code to} is called on the event's world thread. */
    void listen(Set<String> types, Hearer to) {
        heard.entrySet().removeIf(e -> {
            if (types.contains(e.getKey())) return false;
            e.getValue().cancel();
            return true;
        });
        for (String t : types) {
            if (heard.containsKey(t)) continue;
            Subscription s = events.subscribe(OWNER, t, null, (EventView v) -> to.heard(v.type(), v.world(), v.payloadJson()));
            if (s.ok()) heard.put(t, s);
            else warn.accept("CommandDeck refused listening to " + t + ": " + s.code() + ", " + s.message());
        }
    }

    private static final String COMMON = "\"player\":{\"type\":\"string\"},\"quest\":{\"type\":\"string\"},\"instance\":{\"type\":\"integer\"},\"run\":{\"type\":\"integer\"},"
            + "\"mode\":{\"type\":\"string\"},\"showcase\":{\"enum\":[\"first\",\"whats_new\",\"integration\"]},\"with\":{\"type\":\"array\",\"items\":{\"type\":\"string\"}},\"test\":{\"type\":\"boolean\"}";

    /** Each type's description, and its payload's schema. An operator's advance adds {@code advanced_by} to a step, {@code advanced} to its quest. */
    static final Map<String, String[]> TYPES = Map.of(
            News.STEP_COMPLETED, new String[] {"A quest step was completed, for one player it counts for",
                    schema(",\"step\":{\"type\":\"string\"},\"advanced_by\":{\"type\":\"string\"}", ",\"step\"")},
            News.STEP_FAILED, new String[] {"A quest step failed, for one player it counts for", schema(",\"step\":{\"type\":\"string\"}", ",\"step\"")},
            News.QUEST_COMPLETED, new String[] {"A quest was completed, for one player in it", schema(",\"advanced\":{\"type\":\"boolean\"}", "")},
            News.QUEST_FAILED, new String[] {"A quest failed or was stopped, for one player in it",
                    schema(",\"reason\":{\"type\":\"string\"},\"advanced\":{\"type\":\"boolean\"}", "")});

    /** The event types' version: 1.2.0 added the advance fields. */
    static final String TYPES_VERSION = "1.2.0";

    private static String schema(String more, String required) {
        return "{\"type\":\"object\",\"properties\":{" + COMMON + more + "},\"required\":[\"player\",\"quest\",\"instance\"" + required + "],\"additionalProperties\":false}";
    }

    /** Registers the event types; null, with a line saying why, when this CommandDeck has no bus. */
    static EventBus register(Consumer<String> info, Consumer<String> warn) {
        try {
            Events e = Events.lookup();
            if (e == null) {
                info.accept("CommandDeck's event bus isn't there: quest events aren't sent.");
                return null;
            }
            for (Map.Entry<String, String[]> t : TYPES.entrySet()) {
                Registered r = e.registerEventType(new EventTypeRegistration(t.getKey(), OWNER, t.getValue()[1], t.getValue()[0], TYPES_VERSION));
                if (!r.ok()) warn.accept("CommandDeck refused the event type " + t.getKey() + ": " + r.reason());
            }
            info.accept("quest events go on CommandDeck's event bus (events " + e.apiVersion() + ").");
            return new EventBus(e, warn);
        } catch (LinkageError old) {
            info.accept("this CommandDeck has no event bus (it came in 1.4.0): quest events aren't sent.");
            return null;
        }
    }

    /** Sends one event, in {@code world} (null: server-wide). Delivered at the end of the tick. */
    void emit(String type, String payload, String world) {
        Emitted r = events.emit(type, payload, world, null);
        if (!r.ok() && told.add(type + " " + r.code())) {
            warn.accept("CommandDeck refused a " + type + " event: " + r.code() + (r.pointer() == null ? "" : " at " + r.pointer()) + ": " + r.message() + " (said once)");
        }
    }
}
