package questgenerator.hytale;

import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.PluginBase;
import com.hypixel.hytale.server.core.plugin.PluginManager;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import questgenerator.run.Game;

/**
 * CustomAffordances' bindings, for the {@code perform} objective and the {@code affordances} engine (quest format 1.2). The
 * only class that names its API, and only by reflection, so nothing of it is needed to build or to start.
 *
 * <p>Gated on {@code CustomAffordancesApi.apiVersion()} (major 1) and {@code capabilities()} holding {@link #NEEDS}. One
 * listener hears every interaction; the completed ones that came through a binding, and lost bindings, are passed on.
 */
final class CustomAffordancesVerbs implements Game.Affordances {
    static final String PLUGIN = "Hledjolf:CustomAffordances";
    static final String API = "customaffordances.hytale.api.CustomAffordancesApi";
    static final List<String> NEEDS = List.of("bind", "audience", "inline_rules", "listen");
    static final String SINCE = "not_placed_after";
    /** Binding any matching block in an area ({@code Selector.Area}). */
    static final String AREAS = "within_area";
    /** Binding a block that has its own Use, a chest or a door (CustomAffordances 1.1); refused before it. */
    static final String NATIVE_USE = "bind_native_use";
    private static final String BY = "QuestGenerator";

    /** What a binding's events are told to. */
    interface Heard {
        void completed(String handle, String player);

        void lost(String handle, String player, String reason, String type, int facing);
    }

    private final Class<?> selector;
    private final Class<?> target;
    private final Method bind;
    private final Method bindRule;
    /** The same two with who binds and {@code notPlacedAfter} (capability {@link #SINCE}); null before it had them. */
    private final Method bindSince;
    private final Method bindRuleSince;
    private final Method setAudience;
    private final Method release;
    private final Class<?> policy;
    private final String version;
    /** {@code Selector.Area}, {@code Selector.describe(List, List, Area)} and the API's {@code note}; null before {@link #AREAS}. */
    private final Class<?> area;
    private final Method describe;
    private final Method note;
    /** Whether it binds a block with its own Use ({@link #NATIVE_USE}). */
    private boolean nativeUse;

    private CustomAffordancesVerbs(Class<?> api, String version, boolean since, boolean areas) throws ReflectiveOperationException {
        ClassLoader l = api.getClassLoader();
        selector = Class.forName("customaffordances.core.bind.Selector", true, l);
        target = Class.forName("customaffordances.core.model.Target", true, l);
        policy = Class.forName("customaffordances.core.bind.Bindings$LossPolicy", true, l);
        bind = api.getMethod("bind", String.class, selector, policy, Collection.class);
        bindRule = api.getMethod("bindRule", Map.class, selector, policy, Collection.class);
        bindSince = since ? api.getMethod("bind", String.class, selector, policy, Collection.class, String.class, Long.class) : null;
        bindRuleSince = since ? api.getMethod("bindRule", Map.class, selector, policy, Collection.class, String.class, Long.class) : null;
        setAudience = api.getMethod("setAudience", String.class, Collection.class);
        release = api.getMethod("release", String.class);
        this.version = version;
        area = areas ? Class.forName("customaffordances.core.bind.Selector$Area", true, l) : null;
        describe = areas ? selector.getMethod("describe", List.class, List.class, area) : null;
        note = areas ? api.getMethod("note", String.class) : null;
    }

    /** CustomAffordances' bindings, or null when it isn't installed, hasn't started, or can't do what's needed. */
    static CustomAffordancesVerbs find(Heard heard, Consumer<String> log) {
        for (PluginBase p : PluginManager.get().getPlugins()) {
            if (!(p instanceof JavaPlugin jp) || !PLUGIN.equals(p.getIdentifier().toString())) continue;
            try {
                return of(Class.forName(API, true, jp.getClassLoader()), heard, log);
            } catch (ClassNotFoundException | LinkageError e) {
                log.accept("CustomAffordances is installed but has no API (" + e + "): perform objectives stay dormant.");
                return null;
            }
        }
        return null;
    }

    static CustomAffordancesVerbs of(Class<?> api, Heard heard, Consumer<String> log) {
        try {
            String v = String.valueOf(api.getMethod("apiVersion").invoke(null));
            if (!v.equals("1") && !v.startsWith("1.")) {
                log.accept("CustomAffordances' API is " + v + "; perform objectives use 1.x: they stay dormant.");
                return null;
            }
            Set<?> can = (Set<?>) api.getMethod("capabilities").invoke(null);
            if (!can.containsAll(NEEDS)) {
                log.accept("CustomAffordances " + v + " doesn't offer " + NEEDS + " yet (it has " + can + ").");
                return null;
            }
            CustomAffordancesVerbs out = new CustomAffordancesVerbs(api, v, can.contains(SINCE), can.contains(AREAS));
            out.nativeUse = can.contains(NATIVE_USE);
            for (Method m : api.getMethods()) {
                if (!"listen".equals(m.getName()) || m.getParameterCount() != 1 || !m.getParameterTypes()[0].isInterface()) continue;
                Class<?> type = m.getParameterTypes()[0];
                Object listener = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, call, args) -> {
                    if (call.getDeclaringClass() == Object.class) {
                        return switch (call.getName()) {
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            default -> "QuestGenerator's affordance listener";
                        };
                    }
                    if (args != null && args.length == 1) tell(args[0], heard, log);
                    return null;
                });
                if (Boolean.FALSE.equals(m.invoke(null, listener))) break;
                return out;
            }
            log.accept("CustomAffordances " + v + " took no listener: perform objectives stay dormant.");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            log.accept("CustomAffordances' API couldn't be reached (" + e + "): perform objectives stay dormant.");
        }
        return null;
    }

    private static void tell(Object event, Heard heard, Consumer<String> log) {
        try {
            String binding = text(event, "binding");
            if (binding == null) return;
            switch (text(event, "type")) {
                case "COMPLETED" -> heard.completed(binding, text(event, "actor"));
                case "BINDING_LOST" -> {
                    Object t = event.getClass().getField("target").get(event);
                    String reason = text(event, "reason");
                    heard.lost(binding, text(event, "actor"), reason == null ? "environment" : reason, t == null ? null : text(t, "type"),
                            t == null ? 0 : t.getClass().getField("facing").getInt(t));
                }
                default -> { }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            log.accept("a CustomAffordances event couldn't be read: " + e);
        }
    }

    /** A public field as text; null for null. */
    private static String text(Object o, String field) throws ReflectiveOperationException {
        Object v = o.getClass().getField(field).get(o);
        return v == null ? null : v instanceof Enum<?> e ? e.name() : String.valueOf(v);
    }

    String version() {
        return version;
    }

    @Override
    public boolean areas() {
        return describe != null;
    }

    /** Whether a block with its own Use (a chest, a door) can be bound. */
    @Override
    public boolean nativeUse() {
        return nativeUse;
    }

    @Override
    public String note(String handle) {
        if (note == null) return null;
        Object n = call(note, handle);
        return n == null ? null : String.valueOf(n);
    }

    @Override
    public String bind(Game.Deed d) {
        int x = (int) d.at().x();
        int y = (int) d.at().y();
        int z = (int) d.at().z();
        if (d.area() != null) {
            if (describe == null) throw new IllegalArgumentException("CustomAffordances " + version + " can't bind an area (no " + AREAS + ")");
            Object a;
            try {
                a = area.getConstructor(String.class, int.class, int.class, int.class, double.class).newInstance(d.at().world(), x, y, z, d.area().radius());
            } catch (InvocationTargetException e) {
                throw e.getCause() instanceof IllegalArgumentException ex ? ex : new IllegalArgumentException(String.valueOf(e.getCause()));
            } catch (ReflectiveOperationException e) {
                throw new IllegalArgumentException(e.toString());
            }
            Object where = call(describe, d.area().families(), d.area().ids(), a);
            Object how = call(method(policy, "valueOf", String.class), "RESTORE");
            Object what = d.rule() != null ? d.rule() : rule(d);
            Object handle = bindSince == null ? call(d.rule() != null ? bind : bindRule, what, where, how, d.audience())
                    : call(d.rule() != null ? bindSince : bindRuleSince, what, where, how, d.audience(), BY, d.notAfter());
            return handle == null ? null : String.valueOf(handle);
        }
        Object where = d.type() == null ? call(method(selector, "at", String.class, int.class, int.class, int.class), d.at().world(), x, y, z)
                : call(method(selector, "atType", target), call(method(target, "block", String.class, int.class, int.class, int.class, String.class), d.at().world(), x, y, z, d.type()));
        Object how = call(method(policy, "valueOf", String.class), d.policy().toUpperCase(java.util.Locale.ROOT));
        Object what = d.rule() != null ? d.rule() : rule(d);
        Object handle = bindSince == null ? call(d.rule() != null ? bind : bindRule, what, where, how, d.audience())
                : call(d.rule() != null ? bindSince : bindRuleSince, what, where, how, d.audience(), BY, d.notAfter());
        return handle == null ? null : String.valueOf(handle);
    }

    /** A rule with this verb and nothing else, so all it does is complete. */
    static Map<String, Object> rule(Game.Deed d) {
        Map<String, Object> verb = new LinkedHashMap<>();
        verb.put("id", d.verb());
        if (d.seconds() != null) verb.put("hold_seconds", d.seconds());
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("verb", verb);
        if (d.message() != null) r.put("message", d.message());
        if (d.alone()) r.put("alone", true);
        return r;
    }

    @Override
    public void audience(String handle, List<String> players) {
        call(setAudience, handle, players);
    }

    @Override
    public void release(String handle) {
        call(release, handle);
    }

    private static Method method(Class<?> on, String name, Class<?>... takes) {
        try {
            return on.getMethod(name, takes);
        } catch (NoSuchMethodException e) {
            throw new IllegalArgumentException("CustomAffordances has no " + on.getSimpleName() + "." + name);
        }
    }

    /** A static call; what it throws for a bad rule comes out as it is. */
    private static Object call(Method m, Object... with) {
        try {
            return m.invoke(null, with);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof IllegalArgumentException x ? x : new IllegalArgumentException(String.valueOf(e.getCause()), e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
