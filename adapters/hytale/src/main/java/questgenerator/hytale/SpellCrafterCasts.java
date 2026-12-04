package questgenerator.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.PluginBase;
import com.hypixel.hytale.server.core.plugin.PluginManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import questgenerator.run.Event;

/**
 * SpellCrafter's cast listener, for the {@code cast} objective and the {@code spells} engine (quest format 1.1). The
 * only class that names {@code hledjolf.spellcrafter.api}, and only by reflection: the calls are found by name, so
 * a field that comes out shaped differently changes this class and nothing else.
 *
 * <p>Gated on {@code SpellCrafterApi.apiVersion()} (major 1) and {@code capabilities()} holding
 * {@code "cast-events"}. Each cast is read once, on the caster's world thread, into a core {@link Event}: the
 * caster, the spell's qualified id, its categories and resolved groups, the vessel, the result ({@code cast} or
 * {@code fizzled}), the entities it affected and where the caster stood.
 */
final class SpellCrafterCasts {
    static final String PLUGIN = "Hledjolf:SpellCrafter";
    static final String API = "hledjolf.spellcrafter.api.SpellCrafterApi";
    static final String CAPABILITY = "cast-events";

    private final Object api;
    private final Method addListener;
    private final String version;

    private SpellCrafterCasts(Object api, Method addListener, String version) {
        this.api = api;
        this.addListener = addListener;
        this.version = version;
    }

    /** SpellCrafter's calls, or null when it isn't installed, hasn't published them, or can't report casts. */
    static SpellCrafterCasts find(Consumer<String> log) {
        for (PluginBase p : PluginManager.get().getPlugins()) {
            if (!(p instanceof JavaPlugin jp) || !PLUGIN.equals(p.getIdentifier().toString())) continue;
            try {
                return of(Class.forName(API, true, jp.getClassLoader()), log);
            } catch (ClassNotFoundException | LinkageError e) {
                log.accept("SpellCrafter is installed but has no cast API (" + e + "): cast objectives stay dormant.");
                return null;
            }
        }
        return null;
    }

    /** The calls on SpellCrafter's API class (static, or on the instance its {@code get()} returns). */
    static SpellCrafterCasts of(Class<?> type, Consumer<String> log) {
        try {
            Object api = null;
            try {
                Method get = type.getMethod("get");
                if (Modifier.isStatic(get.getModifiers())) api = get.invoke(null);
            } catch (NoSuchMethodException e) {
                // the calls are static
            }
            String v = String.valueOf(call(type, api, "apiVersion"));
            int dot = v.indexOf('.');
            if (!"1".equals(dot < 0 ? v : v.substring(0, dot))) {
                log.accept("SpellCrafter's API is " + v + "; cast objectives read 1.x: they stay dormant.");
                return null;
            }
            Object caps = call(type, api, "capabilities");
            if (!(caps instanceof Collection<?> c) || !c.contains(CAPABILITY)) {
                log.accept("SpellCrafter " + v + " doesn't report casts (no \"" + CAPABILITY + "\"): cast objectives stay dormant.");
                return null;
            }
            for (Method m : type.getMethods()) {
                if ("addCastListener".equals(m.getName()) && m.getParameterCount() == 1 && m.getParameterTypes()[0].isInterface()) {
                    return new SpellCrafterCasts(api, m, v);
                }
            }
            log.accept("SpellCrafter " + v + " has no addCastListener: cast objectives stay dormant.");
        } catch (ReflectiveOperationException | RuntimeException e) {
            log.accept("SpellCrafter's API couldn't be reached (" + e + "): cast objectives stay dormant.");
        }
        return null;
    }

    String version() {
        return version;
    }

    /** Hands every cast to {@code sink} as a core event; false when SpellCrafter refused the listener. */
    boolean listen(Consumer<Event> sink, Consumer<String> log) {
        Class<?> type = addListener.getParameterTypes()[0];
        Object listener = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, m, args) -> {
            if (m.getDeclaringClass() == Object.class) {
                return switch (m.getName()) {
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> "QuestGenerator's cast listener";
                };
            }
            if (m.isDefault()) return InvocationDefaults.call(proxy, m, args);
            if (args != null && args.length == 1) {
                try {
                    Event e = event(args[0]);
                    if (e != null) sink.accept(e);
                } catch (RuntimeException ex) {
                    log.accept("a SpellCrafter cast couldn't be read: " + ex);
                }
            }
            return m.getReturnType() == boolean.class ? Boolean.TRUE : null;
        });
        try {
            Object r = addListener.invoke(Modifier.isStatic(addListener.getModifiers()) ? null : api, listener);
            return !(r instanceof Boolean b) || b;
        } catch (ReflectiveOperationException | RuntimeException e) {
            log.accept("SpellCrafter refused the cast listener (" + e + "): cast objectives won't count.");
            return false;
        }
    }

    /** One cast as a core event; null when it has no player caster or no spell. */
    static Event event(Object cast) {
        String caster = player(read(cast, "caster"));
        Object spell = read(cast, "spell");
        if (caster == null || spell == null) return null;
        List<String[]> affected = new ArrayList<>();
        if (read(cast, "affected") instanceof Collection<?> c) {
            for (Object a : c) {
                String[] who = entity(a);
                if (who != null) affected.add(who);
            }
        }
        return Event.cast(caster, String.valueOf(spell), word(read(cast, "vessel")), word(read(cast, "result")),
                names(read(cast, "categories")), names(read(cast, "groups")), affected, pos(read(cast, "at")));
    }

    /** A field of the cast, by accessor ({@code name()} or {@code getName()}) or public field. */
    static Object read(Object o, String name) {
        if (o == null) return null;
        for (String m : new String[] {name, "get" + Character.toUpperCase(name.charAt(0)) + name.substring(1)}) {
            try {
                return o.getClass().getMethod(m).invoke(o);
            } catch (ReflectiveOperationException | RuntimeException e) {
                // try the next shape
            }
        }
        try {
            return o.getClass().getField(name).get(o);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static Object call(Class<?> type, Object api, String name) throws ReflectiveOperationException {
        Method m = type.getMethod(name);
        return m.invoke(Modifier.isStatic(m.getModifiers()) ? null : api);
    }

    /** An enum or a string, as the format spells it ({@code wand}, {@code fizzled}). */
    private static String word(Object v) {
        if (v == null) return null;
        String s = v instanceof Enum<?> e ? e.name() : String.valueOf(v);
        return s.toLowerCase(Locale.ROOT);
    }

    private static List<String> names(Object v) {
        List<String> out = new ArrayList<>();
        if (v instanceof Collection<?> c) {
            for (Object o : c) {
                if (o != null) out.add(String.valueOf(o));
            }
        }
        return out;
    }

    /** The caster as our player id (a {@code PlayerRef}, a player's entity ref, a UUID or already an id). */
    @SuppressWarnings("unchecked")
    private static String player(Object o) {
        if (o == null) return null;
        if (o instanceof String s) return s;
        if (o instanceof UUID u) return u.toString();
        if (o instanceof PlayerRef p) return p.getUuid().toString();
        if (o instanceof Ref<?> r && r.isValid()) {
            Ref<EntityStore> ref = (Ref<EntityStore>) r;
            return Signals.playerId(ref.getStore(), ref);
        }
        return null;
    }

    /** An affected entity as {ref, role}: a player is its player id with no role; an NPC its UUID and role. */
    @SuppressWarnings("unchecked")
    private static String[] entity(Object o) {
        if (o == null) return null;
        if (o instanceof String s) return new String[] {s, null};
        if (o instanceof UUID u) return new String[] {u.toString(), null};
        if (o instanceof PlayerRef p) return new String[] {p.getUuid().toString(), null};
        if (o instanceof Ref<?> r && r.isValid()) {
            Ref<EntityStore> ref = (Ref<EntityStore>) r;
            Store<EntityStore> store = ref.getStore();
            String player = Signals.playerId(store, ref);
            if (player != null) return new String[] {player, null};
            String id = Signals.uuid(store, ref);
            return id == null ? null : new String[] {id, Signals.roleOf(store, ref)};
        }
        return null;
    }

    /** Where the caster stood: a vector or position with x, y and z (fields or accessors); null if unknown. */
    static double[] pos(Object o) {
        if (o == null) return null;
        double[] out = new double[3];
        String[] axes = {"x", "y", "z"};
        for (int k = 0; k < 3; k++) {
            Object v = read(o, axes[k]);
            if (!(v instanceof Number n)) return null;
            out[k] = n.doubleValue();
        }
        return out;
    }

    /** Default methods on the listener interface run as written. */
    private static final class InvocationDefaults {
        static Object call(Object proxy, Method m, Object[] args) throws Throwable {
            return java.lang.reflect.InvocationHandler.invokeDefault(proxy, m, args);
        }
    }
}
