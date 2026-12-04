package questgenerator.run;

import java.util.function.BiPredicate;
import questgenerator.model.Binding;
import questgenerator.model.Node;

/** How a quest's things and places are read: bindings matched, items picked, spots scattered, areas measured. */
public final class Things {
    private Things() {}

    /**
     * Whether a game id is the binding's thing: its item, block or NPC, a pick's item, or a match's id or tag.
     * {@code tagged} answers whether a game id has a tag (the game's own tags; a stand-in in tests).
     */
    public static boolean isThing(Binding.ThingBinding b, String gameId, BiPredicate<String, String> tagged) {
        if (b == null || gameId == null) return false;
        if (gameId.equals(b.item()) || gameId.equals(b.block()) || gameId.equals(b.npc())) return true;
        if (b.pick() != null) {
            for (Binding.Pick p : b.pick()) {
                if (gameId.equals(p.item())) return true;
            }
        }
        if (b.match() != null) {
            for (Binding.Match m : b.match()) {
                if (gameId.equals(m.item()) || gameId.equals(m.block()) || gameId.equals(m.npc())) return true;
                if (m.tag() != null && tagged.test(gameId, m.tag())) return true;
            }
        }
        return false;
    }

    /** The NPC role a thing spawns as: its {@code npc}, else its {@code spawn}; null for neither. */
    public static String role(Binding.ThingBinding b) {
        return b == null ? null : b.npc() != null ? b.npc() : b.spawn();
    }

    /** One item to spawn for a thing: its item, a weighted pick (the instance's own dice), or a match's first item. */
    public static String pickItem(Instance in, Binding.ThingBinding b) {
        if (b.item() != null) return b.item();
        if (b.pick() != null && !b.pick().isEmpty()) {
            long total = 0;
            for (Binding.Pick p : b.pick()) total += p.weight();
            long r = in.roll(total);
            for (Binding.Pick p : b.pick()) {
                r -= p.weight();
                if (r <= 0) return p.item();
            }
            return b.pick().get(0).item();
        }
        if (b.match() != null) {
            for (Binding.Match m : b.match()) {
                if (m.item() != null) return m.item();
            }
        }
        return null;
    }

    /** A spot within {@code within} blocks of a centre, as {x, z}, from the instance's own random numbers. */
    public static double[] scatter(Instance in, Pos c, double within) {
        if (within <= 0) return new double[] {c.x(), c.z()};
        double a = (in.roll(1_000_000) / 1_000_000.0) * 2 * Math.PI;
        double r = Math.sqrt(in.roll(1_000_000) / 1_000_000.0) * within;
        return new double[] {c.x() + r * Math.cos(a), c.z() + r * Math.sin(a)};
    }

    /** A location alias's {@code offset}, as {dx, dy, dz} (missing ones repeat the last, or are 0). */
    public static double[] offset(Node a) {
        return three(a.fields().get("offset"));
    }

    /** How far {@code spawn_items} scatters in an area: its radius, or half its size's first side; 8 with no area. */
    public static double radius(Node area) {
        if (area == null) return 8;
        if (area.fields().get("radius") instanceof Number r) return r.doubleValue();
        return three(area.fields().get("size"))[0] / 2;
    }

    /** Whether a position is inside an {@code area} alias centred at {@code c}: a sphere, a cylinder or a box. */
    public static boolean inside(Node a, Pos c, double[] pos) {
        double dx = pos[0] - c.x(), dy = pos[1] - c.y(), dz = pos[2] - c.z();
        return switch (String.valueOf(a.text("shape"))) {
            case "sphere" -> Math.sqrt(dx * dx + dy * dy + dz * dz) <= num(a.fields().get("radius"));
            case "cylinder" -> Math.sqrt(dx * dx + dz * dz) <= num(a.fields().get("radius")) && dy >= 0 && dy <= num(a.fields().get("height"));
            default -> {
                double[] size = three(a.fields().get("size"));
                yield Math.abs(dx) <= size[0] / 2 && Math.abs(dy) <= size[1] / 2 && Math.abs(dz) <= size[2] / 2;
            }
        };
    }

    private static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    /** Three numbers from a list: missing ones repeat the last, or are 0. */
    static double[] three(Object o) {
        double[] out = new double[3];
        int n = 0;
        if (o instanceof java.util.List<?> l) {
            for (Object e : l) {
                if (n == 3) break;
                out[n++] = num(e);
            }
        }
        for (int k = n; k < 3; k++) out[k] = k == 0 ? 0 : out[k - 1];
        return out;
    }

    /** A quest's kit id, qualified: a bare id is the quest's own mod's. */
    public static String kit(Instance in, String kit) {
        return kit.indexOf('/') < 0 ? in.quest.mod() + "/" + kit : kit;
    }

    /** A quest's effect id, qualified: a bare id is the quest's own mod's ({@code "rebel"}, section 14). */
    public static String effect(Instance in, String effect) {
        return effect.indexOf('/') < 0 && effect.indexOf(':') < 0 ? in.quest.mod() + "/" + effect : effect;
    }
}
