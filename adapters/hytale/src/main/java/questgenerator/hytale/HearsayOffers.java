package questgenerator.hytale;

import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.PluginBase;
import com.hypixel.hytale.server.core.plugin.PluginManager;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Lends Hearsay the window a quest is offered in, so a conversation's choice can hand over to it:
 * {@code { "handoff": "Hledjolf:QuestGenerator/offer", "args": { "quest": "<quest id>" } }}. The only class that names
 * Hearsay's types, and only by reflection, so nothing of it is needed to build or to start.
 */
final class HearsayOffers {
    static final String PLUGIN = "Hledjolf:Hearsay";
    static final String MAIN = "hearsay.hytale.HearsayPlugin";
    static final String ID = "Hledjolf:QuestGenerator/offer";

    /** Opens an offer: see {@link Offerings#open}. */
    interface Opener {
        boolean open(String player, String speaker, Object quest, Runnable closed);
    }

    private HearsayOffers() {}

    /** Registers with Hearsay when it's installed. Returns a line for the boot log. */
    static String register(BooleanSupplier ready, Opener opener) {
        for (PluginBase p : PluginManager.get().getPlugins()) {
            if (!(p instanceof JavaPlugin jp) || !PLUGIN.equals(p.getIdentifier().toString())) continue;
            try {
                return with(Class.forName(MAIN, true, jp.getClassLoader()), ready, opener);
            } catch (ClassNotFoundException | LinkageError e) {
                return "Hearsay is installed but couldn't be reached (" + e + "): its conversations can't open a quest's offer.";
            }
        }
        return "Hearsay: not installed.";
    }

    static String with(Class<?> main, BooleanSupplier ready, Opener opener) {
        try {
            Object hearsay = main.getMethod("get").invoke(null);
            if (hearsay == null) return "Hearsay hasn't started: its conversations can't open a quest's offer.";
            for (Method m : main.getMethods()) {
                if (!"registerHandoff".equals(m.getName()) || m.getParameterCount() != 2 || m.getParameterTypes()[0] != String.class
                        || !m.getParameterTypes()[1].isInterface()) continue;
                Class<?> type = m.getParameterTypes()[1];
                Object refused = m.invoke(hearsay, ID, Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, provider(ready, opener)));
                return refused == null ? "Hearsay's conversations can open a quest's offer." : "Hearsay refused the quest offer window: " + refused;
            }
            return "this Hearsay has no hand-offs: its conversations can't open a quest's offer.";
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return "Hearsay couldn't be reached (" + e + "): its conversations can't open a quest's offer.";
        }
    }

    private static InvocationHandler provider(BooleanSupplier ready, Opener opener) {
        return (proxy, call, args) -> switch (call.getName()) {
            case "reportsClose" -> true;
            case "available" -> ready.getAsBoolean();
            case "open" -> opener.open((String) args[0], (String) args[1], args[2] instanceof Map<?, ?> m ? m.get("quest") : null, (Runnable) args[3]);
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            case "toString" -> "QuestGenerator's offer window";
            default -> call.isDefault() ? InvocationHandler.invokeDefault(proxy, call, args) : null;
        };
    }
}
