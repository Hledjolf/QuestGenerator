package questgenerator.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Transform;
import org.joml.Vector3d;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import questgenerator.run.Pos;

/**
 * Players and NPCs in worlds other than the one whose thread runs the quests. Hytale lets only a world's own thread
 * read its entities, and the quests run on the default world's: so each world's thread writes down here, several
 * times a second and before it hands an event over, what the quests read of its players (the item in hand, what
 * they carry) and where the NPCs the quests talk through stand. What the quests do to such a player (taking items)
 * is sent to the player's world to be done there. No world's thread ever waits for another's.
 */
final class Elsewhere {
    private Elsewhere() {}

    /** One player as their world's thread last saw them. */
    record Seen(String hand, List<Stack> items) {}

    /** A stack a player carries: what it is and how many. */
    record Stack(String item, int count) {}

    private static final Map<String, Seen> players = new ConcurrentHashMap<>();
    /** NPCs whose place the quests ask after (givers, the NPC a conversation is with): id to where it was seen. */
    private static final Map<String, Pos> npcs = new ConcurrentHashMap<>();
    private static final Set<String> watched = ConcurrentHashMap.newKeySet();
    /** The roles of the watched NPCs, as last seen. */
    private static final Map<String, String> roles = new ConcurrentHashMap<>();
    /** Spawns sent to another world that haven't been made there yet. */
    private static final Set<String> coming = ConcurrentHashMap.newKeySet();

    /** A spawn is on its way to another world: it counts as standing where it will, until its world has made it. */
    static void expect(String id, String role, Pos at) {
        coming.add(id);
        npcs.put(id, at);
        if (role != null) roles.put(id, role);
        watched.add(id);
    }

    /** Its world has made the spawn ({@code there}), or couldn't. */
    static void came(String id, boolean there) {
        coming.remove(id);
        if (!there) unwatch(id);
    }

    /** The role of a watched NPC in another world at the last look, or null. */
    static String role(String id) {
        return id == null || coming.contains(id) ? null : roles.get(id);
    }

    /** The world an entity's store belongs to. */
    static World worldOf(Ref<EntityStore> ref) {
        try {
            return ref == null || !ref.isValid() ? null : ref.getStore().getExternalData().getWorld();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The world a player is in, as Hytale records it on the player (any thread may ask). */
    static World worldOf(PlayerRef p) {
        Universe u = Universe.get();
        UUID w = p == null ? null : p.getWorldUuid();
        World found = w == null || u == null ? null : u.getWorld(w);
        return found != null ? found : worldOf(p == null ? null : p.getReference());
    }

    /** Whether this thread may read the entity: it's its world's thread. */
    static boolean here(Ref<EntityStore> ref) {
        World w = worldOf(ref);
        return w != null && w.isInThread();
    }

    /** The world whose thread this is, or null on any other thread. */
    static World current() {
        Universe u = Universe.get();
        if (u == null) return null;
        for (World w : u.getWorlds().values()) {
            if (w.isInThread()) return w;
        }
        return null;
    }

    /** Whether this is the thread of a world other than the default one. */
    static boolean onAnotherWorld() {
        World c = current();
        return c != null && c != HytaleHost.world();
    }

    /** Runs on the player's world's thread: at once if this is it, otherwise as its next task. */
    static void on(PlayerRef p, Runnable r) {
        World w = p == null ? null : worldOf(p.getReference());
        if (w == null) w = worldOf(p);
        if (w == null) return;
        if (w.isInThread()) r.run();
        else w.execute(r);
    }

    // ---- what each world writes down ---------------------------------------------------------------------

    /** The quests want to know where this NPC stands, whichever world it's in. */
    static void watch(String npc) {
        if (npc != null) watched.add(npc);
    }

    static void unwatch(String npc) {
        if (npc == null) return;
        watched.remove(npc);
        npcs.remove(npc);
        roles.remove(npc);
    }

    /** On a world's thread: writes down its players and the watched NPCs in it. */
    static void look(World w) {
        if (w == null || !w.isInThread()) return;
        for (PlayerRef p : w.getPlayerRefs()) look(p);
        for (String id : watched) {
            try {
                Ref<EntityStore> ref = w.getEntityRef(UUID.fromString(id));
                if (ref == null || !ref.isValid()) {
                    // Unloaded or gone from the world it was seen in: its place isn't known, as in the default world.
                    Pos was = npcs.get(id);
                    if (was != null && was.world().equals(w.getName()) && !coming.contains(id)) {
                        npcs.remove(id);
                        roles.remove(id);
                    }
                    continue;
                }
                TransformComponent t = ref.getStore().getComponent(ref, TransformComponent.getComponentType());
                if (t == null) continue;
                Vector3d v = t.getPosition();
                npcs.put(id, new Pos(w.getName(), v.x, v.y, v.z));
                String role = Signals.roleOf(ref.getStore(), ref);
                if (role != null) roles.put(id, role);
            } catch (RuntimeException e) {
                // not in this world, or gone
            }
        }
    }

    /** On the player's world's thread: what they hold and carry. */
    static void look(PlayerRef p) {
        Ref<EntityStore> ref = p == null ? null : p.getReference();
        if (ref == null || !ref.isValid() || !here(ref)) return;
        try {
            Store<EntityStore> s = ref.getStore();
            ItemStack hand = InventoryComponent.getItemInHand(s, ref);
            ItemContainer inv = InventoryComponent.getCombined(s, ref, InventoryComponent.EVERYTHING);
            List<Stack> items = new ArrayList<>();
            if (inv != null) {
                for (short k = 0; k < inv.getCapacity(); k++) {
                    ItemStack st = inv.getItemStack(k);
                    if (st != null && !st.isEmpty()) items.add(new Stack(st.getItemId(), st.getQuantity()));
                }
            }
            players.put(p.getUuid().toString(), new Seen(hand == null || hand.isEmpty() ? null : hand.getItemId(), List.copyOf(items)));
        } catch (RuntimeException e) {
            // between worlds: the last look stands
        }
    }

    /**
     * From any thread: asks every world but the default one to write down what it holds (the default world is read
     * directly), and to remove the NPCs waiting to go that stand in it (the default world's own tick does the same).
     */
    static void sweep(HytaleHost host) {
        Set<String> pendingRemoval = host.pendingRemoval;
        Afar.prune();
        Universe u = Universe.get();
        World home = HytaleHost.world();
        if (u == null) return;
        for (World w : u.getWorlds().values()) {
            if (w == home || w.getPlayerCount() == 0 && watched.isEmpty() && pendingRemoval.isEmpty() && !Afar.reading(w)) continue;
            try {
                w.execute(() -> {
                    look(w);
                    Afar.refresh(w);
                    host.sweepHere();
                    host.ownerPickups(w);
                });
            } catch (RuntimeException e) {
                // the world is stopping
            }
        }
    }

    static void forget(String player) {
        players.remove(player);
    }

    // ---- what the quests read ----------------------------------------------------------------------------

    static String hand(String player) {
        Seen s = players.get(player);
        return s == null ? null : s.hand();
    }

    /** How many matching items the player carried at the last look, or -1 if they haven't been seen. */
    static long count(String player, Predicate<String> item) {
        Seen s = players.get(player);
        if (s == null) return -1;
        long n = 0;
        for (Stack st : s.items()) {
            if (item.test(st.item())) n += st.count();
        }
        return n;
    }

    /**
     * Takes up to {@code want} matching items from a player in another world: as many as the last look says they
     * carry are counted as taken now, and their world takes them out of the inventory at its next task. -1 if
     * they haven't been seen.
     */
    static long take(PlayerRef p, Predicate<String> item, long want) {
        String id = p.getUuid().toString();
        Seen s = players.get(id);
        if (s == null) return -1;
        long left = want;
        List<Stack> after = new ArrayList<>();
        for (Stack st : s.items()) {
            if (left > 0 && item.test(st.item())) {
                int n = (int) Math.min(left, st.count());
                left -= n;
                if (st.count() > n) after.add(new Stack(st.item(), st.count() - n));
            } else {
                after.add(st);
            }
        }
        long took = want - left;
        if (took <= 0) return 0;
        players.put(id, new Seen(s.hand(), List.copyOf(after)));
        on(p, () -> {
            ItemContainer inv = HytaleHost.inventory(id);
            if (inv == null) return;
            long more = took;
            for (short k = 0; k < inv.getCapacity() && more > 0; k++) {
                ItemStack st = inv.getItemStack(k);
                if (st == null || st.isEmpty() || !item.test(st.getItemId())) continue;
                int n = (int) Math.min(more, st.getQuantity());
                inv.removeItemStack(new ItemStack(st.getItemId(), n));
                more -= n;
            }
            look(p);
        });
        return took;
    }

    /** Where a player is, from what Hytale keeps on the player (any thread may read it). */
    static Pos where(PlayerRef p) {
        World w = worldOf(p);
        Transform t = p.getTransform();
        if (w == null || t == null || t.getPosition() == null) return null;
        Vector3d v = t.getPosition();
        return new Pos(w.getName(), v.x, v.y, v.z);
    }

    /** Where a watched NPC in another world was at the last look, or null. */
    static Pos npc(String id) {
        return npcs.get(id);
    }
}
