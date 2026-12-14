package questgenerator.hytale;

import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.PluginBase;
import com.hypixel.hytale.server.core.plugin.PluginManager;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Generous Operator's gifts (operators.md, "Rewards"), when it's installed with API 1.1 or later:
 * {@code GiveRequest.forQuest(kits, recipient, reason, forMod, powerLimit)} and {@code reissue(...)}, given from the
 * server. Found by reflection through that mod's own class loader, its pattern for optional mods, so neither mod
 * depends on the other. Without it, rewards are skipped and the caller says so.
 */
final class Rewards implements questgenerator.run.Game.Gifts {
    static final String PLUGIN = "Hledjolf:GenerousOperator";
    private static final String API = "generousoperator.api.GenerousOperatorApi";

    private final Method get;
    private final Method forQuest;
    private final Method reissue;
    private final Method give;
    private final Class<?> listenerType;
    private final String version;
    /** {@code GiveRequest.intoContainer}, Generous Operator 1.1.0's container fill; null on an older jar. */
    private final Method intoContainer;
    /** {@code GiveRequest.sized(zone, band)}, Generous Operator 1.2's; null on an older jar, whose gifts aren't sized. */
    private Method sized;

    private Rewards(Method get, Method forQuest, Method reissue, Method give, Class<?> listenerType, String version, Method intoContainer) {
        this.get = get;
        this.forQuest = forQuest;
        this.reissue = reissue;
        this.give = give;
        this.listenerType = listenerType;
        this.version = version;
        this.intoContainer = intoContainer;
    }

    private static volatile Rewards current;

    /** The calls found last, or null. */
    static Rewards current() {
        return current;
    }

    /** The calls, or null when Generous Operator isn't there, hasn't published its API, or is older than 1.1. */
    static Rewards find(Consumer<String> log) {
        for (PluginBase p : PluginManager.get().getPlugins()) {
            if (!(p instanceof JavaPlugin jp) || !PLUGIN.equals(p.getIdentifier().toString())) continue;
            try {
                ClassLoader cl = jp.getClassLoader();
                Method get = Class.forName(API, true, cl).getMethod("get");
                Object api = get.invoke(null);
                if (api == null) {
                    log.accept("Generous Operator is installed but hasn't published its API: rewards are off.");
                    return null;
                }
                Class<?> gifts = Class.forName("generousoperator.api.Gifts", true, cl);
                String v = String.valueOf(gifts.getMethod("apiVersion").invoke(api));
                if (!atLeast(v, 1, 1)) {
                    log.accept("Generous Operator's API is " + v + "; quest rewards need 1.1 or later: rewards are off.");
                    return null;
                }
                Class<?> request = Class.forName("generousoperator.api.GiveRequest", true, cl);
                Class<?> listener = Class.forName("generousoperator.api.GiveListener", true, cl);
                // The container fill is found by its method, not the API version (it stays 1.1).
                Method fill = null;
                try {
                    fill = request.getMethod("intoContainer", List.class, String.class, int.class, int.class, int.class, String.class, String.class, Integer.class);
                } catch (NoSuchMethodException e) {
                    log.accept("Generous Operator can't fill containers (no intoContainer): a quest chest's kit goes to whoever opens it.");
                }
                Method intoContainer = fill;
                Rewards r = new Rewards(get,
                        request.getMethod("forQuest", List.class, String.class, String.class, String.class, Integer.class),
                        request.getMethod("reissue", String.class, String.class, String.class, String.class),
                        gifts.getMethod("give", request, String.class, listener), listener, v, intoContainer);
                // Sizes are found by the method too: from Generous Operator 1.2, a gift says its quest's zone and band.
                try {
                    r.sized = request.getMethod("sized", int.class, String.class);
                } catch (NoSuchMethodException e) {
                    log.accept("Generous Operator " + v + " doesn't size gifts by band (1.2 does): drawn kits fill to their own default.");
                }
                current = r;
                return current;
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                log.accept("Generous Operator's API couldn't be reached (" + e + "): rewards are off.");
                return null;
            }
        }
        return null;
    }

    static boolean atLeast(String v, int major, int minor) {
        String[] p = v.split("\\.");
        try {
            int a = Integer.parseInt(p[0]);
            int b = p.length > 1 ? Integer.parseInt(p[1]) : 0;
            return a > major || (a == major && b >= minor);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    String version() {
        return version;
    }

    /**
     * Gives a reward's kits (a list of seasonal variants, or one kit) to a player. {@code done} hears once: null
     * when it was delivered in full, otherwise why not, in plain words.
     */
    @Override
    public void give(List<String> kits, String player, String reason, String forMod, Consumer<String> done) {
        give(kits, player, reason, forMod, (Integer) null, done);
    }

    void give(List<String> kits, String player, String reason, String forMod, Integer powerLimit, Consumer<String> done) {
        start(() -> forQuest.invoke(null, kits, player, reason, forMod, powerLimit), done);
    }

    @Override
    public void give(List<String> kits, String player, String reason, String forMod, Size size, Consumer<String> done) {
        start(() -> sized(forQuest.invoke(null, kits, player, reason, forMod, null), size), done);
    }

    /** A request sized for its quest, when Generous Operator can be told; otherwise as it is. */
    private Object sized(Object request, Size size) throws ReflectiveOperationException {
        if (size == null || sized == null || size.band() == null) return request;
        return sized.invoke(request, (int) Math.min(Integer.MAX_VALUE, size.zone()), size.band());
    }

    /** Whether gifts are sized ({@code GiveRequest.sized}). */
    boolean sizes() {
        return sized != null;
    }

    /**
     * A kit Generous Operator knows: its qualified id, the mod it ships from ({@code default} for the server's), its
     * name, group and occasion (null when it has none).
     */
    record Kit(String id, String source, String name, String group, String occasion) {
        Kit(String id, String source) {
            this(id, source, null, null, null);
        }
    }

    /** Every kit Generous Operator knows, or an empty list. */
    List<Kit> kits() {
        List<Kit> out = new java.util.ArrayList<>();
        try {
            Object api = get.invoke(null);
            if (api == null) return out;
            Method m = api.getClass().getMethod("kits");
            m.setAccessible(true);
            if (m.invoke(api) instanceof List<?> l) {
                for (Object k : l) {
                    out.add(new Kit(String.valueOf(call(k, "kit")), String.valueOf(call(k, "source")), text(call(k, "name")), text(call(k, "group")),
                            text(call(k, "occasion"))));
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            // nothing to list; a typed kit id still works
        }
        return out;
    }

    private static String text(Object o) {
        return o == null || String.valueOf(o).isBlank() ? null : String.valueOf(o);
    }

    /** Recent power checks, by kit: the answer, when it was asked, and the kit's zone (the readout redraws on every edit). */
    private final Map<String, Object[]> checked = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The zone of a kit's strongest item, as Generous Operator's power check rates it (its verdict's {@code zone}),
     * or null when it can't say.
     */
    Integer zone(String kit, String forMod) {
        check(kit, null, forMod);
        Object[] c = checked.get(kit + "|" + forMod);
        return c == null ? null : (Integer) c[2];
    }

    /**
     * Generous Operator's {@code check} for a kit given for a quest of {@code forMod} (its power check and trust;
     * constructor.md 5): null when it would be given, or can't be told; otherwise why not.
     */
    String check(String kit, String player, String forMod) {
        return check(kit, player, forMod, null);
    }

    /**
     * Generous Operator's size for a kit given for a quest of this zone and band: {@code over} when it pays more than
     * the band does, {@code within}, or null when it can't be told (before Generous Operator 1.2).
     */
    String size(String kit, String forMod, long zone, String band) {
        Size s = new Size(zone, band);
        check(kit, null, forMod, s);
        Object[] c = checked.get(kit + "|" + forMod + "|" + s);
        return c == null ? null : (String) c[3];
    }

    private String check(String kit, String player, String forMod, Size size) {
        String key = kit + "|" + forMod + (size == null ? "" : "|" + size);
        Object[] c = checked.get(key);
        if (c != null && System.currentTimeMillis() - (Long) c[1] < 30_000) return (String) c[0];
        String why = null;
        Integer zone = null;
        String answered = null;
        try {
            Object api = get.invoke(null);
            if (api == null) return null;
            // A gift needs a recipient, and the constructor has none: asked with no player, Generous Operator
            // answered "invalid", which the readout showed as "too powerful" every time (2026-11-17 playtests). A
            // container fill has no recipient, and its block is checked last, so "not_a_container" (or
            // "not_loaded") means trust and power passed. Without that call, and no player, it can't be told.
            Object request;
            if (intoContainer != null) {
                request = intoContainer.invoke(null, List.of(kit), "default", 0, 0, 0, "check", forMod, null);
            } else if (player != null) {
                request = forQuest.invoke(null, List.of(kit), player, "check", forMod, null);
            } else {
                return null;
            }
            request = sized(request, size);
            Method m = api.getClass().getMethod("check", forQuest.getReturnType());
            m.setAccessible(true);
            Object r = m.invoke(api, request);
            try {
                if (call(r, "size") instanceof String sz) answered = sz;
            } catch (ReflectiveOperationException | RuntimeException e) {
                // before Generous Operator 1.2: no size
            }
            Object power = call(r, "power");
            if (power != null && call(power, "zone") instanceof Integer z) zone = z;
            if (!Boolean.TRUE.equals(call(r, "ok"))) {
                Object refusal = call(r, "refusal");
                String code = refusal == null ? "refused" : String.valueOf(call(refusal, "code"));
                if (!List.of("not_a_container", "not_loaded", "recipient_offline").contains(code)) {
                    why = refusal == null ? "refused" : code + (call(refusal, "message") == null ? "" : ": " + call(refusal, "message"));
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
        checked.put(key, new Object[] {why, System.currentTimeMillis(), zone, answered});
        return why;
    }

    /** Whether Generous Operator can fill a container ({@code intoContainer}). */
    @Override
    public boolean canFill() {
        return intoContainer != null;
    }

    /**
     * Fills the container at a position from the kits ({@code intoContainer}, from the server, for {@code forMod}).
     * {@code done} hears once: null when the kit went in full, otherwise why not.
     */
    @Override
    public void fill(List<String> kits, String world, int x, int y, int z, String reason, String forMod, Consumer<String> done) {
        if (intoContainer == null) {
            done.accept("Generous Operator can't fill containers");
            return;
        }
        start(() -> intoContainer.invoke(null, kits, world, x, y, z, reason, forMod, null), done);
    }

    @Override
    public void fill(List<String> kits, String world, int x, int y, int z, String reason, String forMod, Size size, Consumer<String> done) {
        if (intoContainer == null) {
            done.accept("Generous Operator can't fill containers");
            return;
        }
        start(() -> sized(intoContainer.invoke(null, kits, world, x, y, z, reason, forMod, null), size), done);
    }

    /** Gives a lost quest item again ({@code reissue}). */
    @Override
    public void reissue(String kit, String player, String reason, String forMod, Consumer<String> done) {
        start(() -> reissue.invoke(null, kit, player, reason, forMod), done);
    }

    private interface Make {
        Object request() throws ReflectiveOperationException;
    }

    private void start(Make make, Consumer<String> done) {
        try {
            Object api = get.invoke(null);
            if (api == null) {
                done.accept("Generous Operator has stopped");
                return;
            }
            InvocationHandler h = (proxy, m, args) -> {
                if (m.getName().equals("onFinish") && args != null && args.length == 1) {
                    done.accept(finished(args[0]));
                    return null;
                }
                return switch (m.getName()) {
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "QuestGenerator gift listener";
                    default -> null;
                };
            };
            Object listener = Proxy.newProxyInstance(listenerType.getClassLoader(), new Class<?>[] { listenerType }, h);
            Object started = give.invoke(api, make.request(), null, listener);
            if (!(Boolean) call(started, "started")) {
                Object refusal = call(started, "refusal");
                done.accept(refusal == null ? "refused" : call(refusal, "code") + ": " + call(refusal, "message"));
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            done.accept("the gift failed: " + e);
        }
    }

    private static String finished(Object result) {
        try {
            String delivery = String.valueOf(call(result, "delivery"));
            if ("FULL".equals(delivery)) return null;
            Object message = call(result, "message");
            return delivery.toLowerCase() + (message == null ? "" : ": " + message);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "unknown result: " + e;
        }
    }

    private static Object call(Object o, String accessor) throws ReflectiveOperationException {
        Method m = o.getClass().getMethod(accessor);
        m.setAccessible(true);
        return m.invoke(o);
    }
}
