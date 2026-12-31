package questgenerator.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.heightmap.HeightmapColumn;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * A quest's work in a world other than the one whose thread runs the quests: its blocks, its ground, and questions
 * about what's in it. A world's chunks may only be looked up on its own thread, but a chunk section's blocks may be read
 * from any (it locks itself): so each world hands over the sections the quests ask about, and looks them up again about
 * once a second while they're wanted. What isn't handed over yet reads as not loaded, which the quests already wait
 * for. Changes are sent to the world to be made there, in the order they were asked for. No world's thread ever waits
 * for another's.
 */
final class Afar {
    private Afar() {}

    /** A chunk section, or with {@code cy} -1 a whole column. */
    private record Cell(String world, int cx, int cy, int cz) {
        Cell column() {
            return new Cell(world, cx, -1, cz);
        }
    }

    /** Sections in a column (the world is 320 blocks high). */
    private static final int HIGH = 10;
    /** How long a column nobody asks about is kept, and how often it's asked for while it isn't loaded. */
    private static final long KEEP_MILLIS = 60_000, ASK_MILLIS = 400, REFRESH_MILLIS = 1_000;

    private static final Map<Cell, BlockSection> sections = new ConcurrentHashMap<>();
    private static final Map<Cell, HeightmapColumn> heights = new ConcurrentHashMap<>();
    /** Columns the quests read: when last. */
    private static final Map<Cell, Long> used = new ConcurrentHashMap<>();
    private static final Map<Cell, Long> asked = new ConcurrentHashMap<>();
    private static final Map<String, Long> refreshed = new ConcurrentHashMap<>();

    /** Sends work to a world, to be done at its next task; false when the world is stopping. */
    static boolean send(World w, Runnable r) {
        try {
            w.execute(() -> {
                try {
                    r.run();
                } catch (RuntimeException | LinkageError e) {
                    System.getLogger("QuestGenerator").log(System.Logger.Level.WARNING, "[QuestGenerator] work in the world " + w.getName() + " failed: " + e);
                }
            });
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ---- blocks -------------------------------------------------------------------------------------------

    /** The section holding a block, from any thread; null until the world has handed it over, or when it isn't loaded. */
    static BlockSection section(World w, int x, int y, int z) {
        if (y < 0 || y >= HIGH * 32) return null;
        Cell c = new Cell(w.getName(), x >> 5, y >> 5, z >> 5);
        BlockSection s = sections.get(c);
        want(w, c.column(), s == null);
        return s;
    }

    /** The heights of the column holding a block, from any thread; null as {@link #section}. */
    static HeightmapColumn heights(World w, int x, int z) {
        Cell c = new Cell(w.getName(), x >> 5, -1, z >> 5);
        HeightmapColumn h = heights.get(c);
        want(w, c, h == null);
        return h;
    }

    private static void want(World w, Cell col, boolean missing) {
        long now = System.currentTimeMillis();
        used.put(col, now);
        if (!missing) return;
        Long last = asked.get(col);
        if (last != null && now - last < ASK_MILLIS) return;
        asked.put(col, now);
        // With the columns around it: a walk to a spot near an edge crosses into them.
        send(w, () -> {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) handOver(w, new Cell(col.world(), col.cx() + dx, -1, col.cz() + dz));
            }
        });
    }

    /** On the world's thread: hands over what's loaded of a column, and forgets what isn't any more. */
    private static void handOver(World w, Cell col) {
        ChunkStore cs = w.getChunkStore();
        used.putIfAbsent(col, System.currentTimeMillis());
        for (int cy = 0; cy < HIGH; cy++) {
            Cell c = new Cell(col.world(), col.cx(), cy, col.cz());
            Ref<ChunkStore> ref = cs.getChunkSectionReferenceAtBlock(col.cx() << 5, cy << 5, col.cz() << 5);
            BlockSection s = ref == null || !ref.isValid() ? null : cs.getStore().getComponent(ref, BlockSection.getComponentType());
            if (s == null) sections.remove(c);
            else sections.put(c, s);
        }
        HeightmapColumn h = cs.getChunkComponent(ChunkUtil.indexChunkFromBlock(col.cx() << 5, col.cz() << 5), HeightmapColumn.getComponentType());
        if (h == null) heights.remove(col);
        else heights.put(col, h);
    }

    private static void drop(Cell col) {
        used.remove(col);
        asked.remove(col);
        heights.remove(col);
        for (int cy = 0; cy < HIGH; cy++) sections.remove(new Cell(col.world(), col.cx(), cy, col.cz()));
    }

    /** On a world's thread, with its regular look: the columns the quests still read, looked up again. */
    static void refresh(World w) {
        long now = System.currentTimeMillis();
        Long last = refreshed.get(w.getName());
        if (last != null && now - last < REFRESH_MILLIS) return;
        refreshed.put(w.getName(), now);
        for (Map.Entry<Cell, Long> e : List.copyOf(used.entrySet())) {
            if (!e.getKey().world().equals(w.getName())) continue;
            if (now - e.getValue() > KEEP_MILLIS) drop(e.getKey());
            else handOver(w, e.getKey());
        }
    }

    /** From any thread: whether a world has anything to look up again. */
    static boolean reading(World w) {
        for (Cell c : used.keySet()) {
            if (c.world().equals(w.getName())) return true;
        }
        return false;
    }

    /** From any thread: forgets worlds that have stopped, and answers nobody asks for any more. */
    static void prune() {
        Universe u = Universe.get();
        if (u == null) return;
        for (Cell c : List.copyOf(used.keySet())) {
            if (u.getWorld(c.world()) == null) drop(c);
        }
        long now = System.currentTimeMillis();
        answers.values().removeIf(a -> now - a.at() > KEEP_MILLIS);
    }

    /** Does work in a world once the chunk holding a block has loaded (or hasn't, in twenty seconds). */
    static void whenLoaded(World w, double x, double y, double z, Runnable work) {
        send(w, () -> {
            var loading = Blocks.load(w, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
            if (loading == null) {
                work.run();
                return;
            }
            loading.handle((ref, problem) -> Boolean.TRUE).completeOnTimeout(Boolean.TRUE, 20, TimeUnit.SECONDS).thenRun(() -> send(w, work));
        });
    }

    // ---- questions ----------------------------------------------------------------------------------------

    /** How old an answer may be, and how old before the question is asked again. */
    private static final long ANSWER_MILLIS = 5_000, AGAIN_MILLIS = 500;

    private record Answered(Object value, long at) {}

    private static final Map<String, Answered> answers = new ConcurrentHashMap<>();
    private static final Set<String> asking = ConcurrentHashMap.newKeySet();

    /**
     * What a world answers to a question, from any thread: its latest answer, or {@code unknown} while there's none
     * from the last few seconds. The world is asked again each time, so whoever keeps asking keeps knowing.
     */
    @SuppressWarnings("unchecked")
    static <T> T ask(World w, String question, T unknown, Supplier<T> work) {
        String key = w.getName() + " " + question;
        Answered a = answers.get(key);
        long now = System.currentTimeMillis();
        if ((a == null || now - a.at() > AGAIN_MILLIS) && asking.add(key)) {
            boolean sent = send(w, () -> {
                try {
                    answers.put(key, new Answered(work.get(), System.currentTimeMillis()));
                } finally {
                    asking.remove(key);
                }
            });
            if (!sent) asking.remove(key);
        }
        return a == null || now - a.at() > ANSWER_MILLIS ? unknown : (T) a.value();
    }
}
