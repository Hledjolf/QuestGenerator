package questgenerator.hytale;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.component.system.HolderSystem;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.event.events.ecs.BreakBlockEvent;
import com.hypixel.hytale.server.core.event.events.ecs.CraftRecipeEvent;
import com.hypixel.hytale.server.core.event.events.ecs.DiscoverZoneEvent;
import com.hypixel.hytale.server.core.event.events.ecs.InventoryChangeEvent;
import com.hypixel.hytale.server.core.event.events.ecs.PlaceBlockEvent;
import com.hypixel.hytale.server.core.event.events.ecs.UseBlockEvent;
import com.hypixel.hytale.server.core.event.events.ecs.UseEntityEvent;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.MaterialQuantity;
import com.hypixel.hytale.server.core.inventory.transaction.ItemStackTransaction;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.event.KillFeedEvent;
import com.hypixel.hytale.server.core.modules.entity.item.ItemComponent;
import com.hypixel.hytale.server.core.modules.projectile.event.ProjectileLaunchEvent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.joml.Vector3d;
import org.joml.Vector3i;
import questgenerator.run.Event;

/**
 * Game events into the core (hytale.md, "Events and what they feed"; release-1.0.md's free triggers). Each system
 * reads what the event carries on the world thread it's raised on, then hands a {@link Event} (or a pickup, a
 * use, a spawn gone) to the plugin, which runs it on the default world's thread.
 */
final class Signals {
    private Signals() {
    }

    static void register(QuestGeneratorPlugin plugin) {
        var r = plugin.getEntityStoreRegistry();
        r.registerSystem(new Break(plugin));
        r.registerSystem(new Place(plugin));
        r.registerSystem(new UseBlock(plugin));
        r.registerSystem(new UseEntity(plugin));
        r.registerSystem(new Craft(plugin));
        r.registerSystem(new Inventory(plugin));
        r.registerSystem(new Killer(plugin));
        r.registerSystem(new Decedent(plugin));
        r.registerSystem(new ItemRemoval(plugin));
        r.registerSystem(new Hit(plugin));
        r.registerSystem(new Discover(plugin));
        r.registerSystem(new Shoot(plugin));
    }

    /** The player id of an entity, or null when it isn't a player. */
    static String playerId(Store<EntityStore> store, Ref<EntityStore> ref) {
        if (ref == null || !ref.isValid()) return null;
        PlayerRef p = store.getComponent(ref, PlayerRef.getComponentType());
        return p == null ? null : p.getUuid().toString();
    }

    static String uuid(Store<EntityStore> store, Ref<EntityStore> ref) {
        if (ref == null || !ref.isValid()) return null;
        UUIDComponent u = store.getComponent(ref, UUIDComponent.getComponentType());
        return u == null ? null : u.getUuid().toString();
    }

    static double[] pos(Store<EntityStore> store, Ref<EntityStore> ref) {
        if (ref == null || !ref.isValid()) return null;
        TransformComponent t = store.getComponent(ref, TransformComponent.getComponentType());
        if (t == null) return null;
        Vector3d v = t.getPosition();
        return new double[] { v.x, v.y, v.z };
    }

    static double[] pos(Vector3i b) {
        return b == null ? null : new double[] { b.x + 0.5, b.y + 0.5, b.z + 0.5 };
    }

    /** The world an event happened in. */
    static String world(Store<EntityStore> store) {
        return store.getExternalData().getWorld().getName();
    }

    /** What an entity is, for matching a thing: an NPC's role, or null. */
    static String roleOf(Store<EntityStore> store, Ref<EntityStore> ref) {
        if (ref == null || !ref.isValid()) return null;
        NPCComponent n = store.getComponent(ref, NPCComponent.getComponentType());
        return n == null ? null : n.getRoleName();
    }

    /** A hit's causes, as the format's {@code cause} lists name them: the game's damage cause, and "projectile". */
    static List<String> causes(Damage d) {
        List<String> out = new ArrayList<>();
        if (d == null) return out;
        try {
            DamageCause c = DamageCause.getAssetMap() == null ? null : DamageCause.getAssetMap().getAsset(d.getDamageCauseIndex());
            if (c != null && c.getId() != null) {
                out.add(c.getId());
                out.add(c.getId().toLowerCase(Locale.ROOT));
            }
        } catch (RuntimeException e) {
            // no cause
        }
        if (d.getSource() instanceof Damage.ProjectileSource) out.add("projectile");
        return out;
    }

    /** The item in an entity's hand, as the game spells it, or null (the event's held item). */
    static String held(Store<EntityStore> store, Ref<EntityStore> ref) {
        try {
            ItemStack hand = ref == null ? null : InventoryComponent.getItemInHand(store, ref);
            return hand == null || hand.isEmpty() ? null : hand.getItemId();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** A hit's owner chain, nearest first: a projectile's shooter. Empty when the attacker hit directly. */
    static String[] owners(Store<EntityStore> store, Damage d) {
        if (d == null || !(d.getSource() instanceof Damage.ProjectileSource ps)) return new String[0];
        String shooter = playerId(store, ps.getRef());
        if (shooter == null) shooter = uuid(store, ps.getRef());
        return shooter == null ? new String[0] : new String[] {shooter};
    }

    abstract static class OnPlayer<E extends com.hypixel.hytale.component.system.EcsEvent> extends EntityEventSystem<EntityStore, E> {
        final QuestGeneratorPlugin plugin;

        OnPlayer(QuestGeneratorPlugin plugin, Class<E> type) {
            super(type);
            this.plugin = plugin;
        }

        @Override
        public Query<EntityStore> getQuery() {
            return PlayerRef.getComponentType();
        }

        @Override
        public final void handle(int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store, CommandBuffer<EntityStore> cb, E e) {
            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            String player = playerId(store, ref);
            if (player == null) return;
            try {
                Event out = event(store, ref, player, e);
                if (out != null && out.held() == null) out = out.holding(held(store, ref));
                if (out != null && out.pos() != null) out = out.in(world(store));
                if (out != null) plugin.signal(out);
            } catch (RuntimeException ex) {
                plugin.warn("Reading " + e.getClass().getSimpleName() + " failed: " + ex);
            }
        }

        abstract Event event(Store<EntityStore> store, Ref<EntityStore> ref, String player, E e);
    }

    /**
     * An event about a block. A block in one of its states (a chest someone has opened) is another block type to the
     * game: the event is about the block itself, and carries the state's own id too, for a quest that names one.
     */
    private static Event block(String type, String player, com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType b) {
        String base = b.isState() ? b.getDefaultStateKey() : null;
        Event e = Event.of(type, player).withId(base == null ? b.getId() : base);
        return base == null ? e : e.named(b.getId());
    }

    static final class Break extends OnPlayer<BreakBlockEvent> {
        Break(QuestGeneratorPlugin p) {
            super(p, BreakBlockEvent.class);
        }

        @Override
        Event event(Store<EntityStore> store, Ref<EntityStore> ref, String player, BreakBlockEvent e) {
            if (e.isCancelled() || e.getBlockType() == null) return null;
            return block("break", player, e.getBlockType()).at(pos(e.getTargetBlock()));
        }
    }

    static final class Place extends OnPlayer<PlaceBlockEvent> {
        Place(QuestGeneratorPlugin p) {
            super(p, PlaceBlockEvent.class);
        }

        @Override
        Event event(Store<EntityStore> store, Ref<EntityStore> ref, String player, PlaceBlockEvent e) {
            ItemStack hand = e.getItemInHand();
            if (e.isCancelled() || hand == null || hand.isEmpty()) return null;
            return Event.of("place", player).withId(hand.getItemId()).at(pos(e.getTargetBlock()));
        }
    }

    static final class UseBlock extends OnPlayer<UseBlockEvent.Post> {
        UseBlock(QuestGeneratorPlugin p) {
            super(p, UseBlockEvent.Post.class);
        }

        @Override
        Event event(Store<EntityStore> store, Ref<EntityStore> ref, String player, UseBlockEvent.Post e) {
            if (e.getBlockType() == null) return null;
            questgenerator.run.Director d = plugin.director();
            if (d != null) {
                String world = world(store);
                d.touched(world, e.getTargetBlock().x, e.getTargetBlock().y, e.getTargetBlock().z);
                d.opened(player, world, e.getTargetBlock().x, e.getTargetBlock().y, e.getTargetBlock().z);
            }
            return block("use", player, e.getBlockType()).at(pos(e.getTargetBlock()));
        }
    }

    /** Using an NPC or a spawn: raised on the player, with the NPC as target (probe 4). */
    static final class UseEntity extends EntityEventSystem<EntityStore, UseEntityEvent.Post> {
        private final QuestGeneratorPlugin plugin;

        UseEntity(QuestGeneratorPlugin plugin) {
            super(UseEntityEvent.Post.class);
            this.plugin = plugin;
        }

        @Override
        public Query<EntityStore> getQuery() {
            return PlayerRef.getComponentType();
        }

        @Override
        public void handle(int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store, CommandBuffer<EntityStore> cb, UseEntityEvent.Post e) {
            String player = playerId(store, chunk.getReferenceTo(index));
            String target = uuid(store, e.getTargetEntity());
            if (player != null && target != null) plugin.used(player, target, roleOf(store, e.getTargetEntity()));
        }
    }

    static final class Craft extends OnPlayer<CraftRecipeEvent.Post> {
        Craft(QuestGeneratorPlugin p) {
            super(p, CraftRecipeEvent.Post.class);
        }

        @Override
        Event event(Store<EntityStore> store, Ref<EntityStore> ref, String player, CraftRecipeEvent.Post e) {
            if (e.getCraftedRecipe() == null) return null;
            MaterialQuantity out = e.getCraftedRecipe().getPrimaryOutput();
            if (out == null || out.getItemId() == null) return null;
            long made = (long) Math.max(1, e.getQuantity()) * Math.max(1, out.getQuantity());
            return Event.of("craft", player).withId(out.getItemId()).times(made).at(pos(store, ref));
        }
    }

    /** A quest spawn picked up: the stack that lands in a player's inventory carries the spawn's UUID (probe 3). */
    static final class Inventory extends EntityEventSystem<EntityStore, InventoryChangeEvent> {
        private final QuestGeneratorPlugin plugin;

        Inventory(QuestGeneratorPlugin plugin) {
            super(InventoryChangeEvent.class);
            this.plugin = plugin;
        }

        @Override
        public Query<EntityStore> getQuery() {
            return PlayerRef.getComponentType();
        }

        @Override
        public void handle(int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store, CommandBuffer<EntityStore> cb, InventoryChangeEvent e) {
            if (!(e.getTransaction() instanceof ItemStackTransaction t) || !t.succeeded() || t.getQuery() == null) return;
            String spawn = t.getQuery().getFromMetadataOrNull(HytaleHost.SPAWN_KEY, Codec.STRING);
            String player = playerId(store, chunk.getReferenceTo(index));
            if (spawn != null && player != null) plugin.pickedUp(player, spawn);
        }
    }

    /** A player killed something: raised on the killer, with the target (KillFeedEvent). */
    static final class Killer extends OnPlayer<KillFeedEvent.KillerMessage> {
        Killer(QuestGeneratorPlugin p) {
            super(p, KillFeedEvent.KillerMessage.class);
        }

        @Override
        Event event(Store<EntityStore> store, Ref<EntityStore> ref, String player, KillFeedEvent.KillerMessage e) {
            Ref<EntityStore> target = e.getTargetRef();
            String role = roleOf(store, target);
            String id = uuid(store, target);
            return Event.of("kill", player).withId(role).withRef(id).at(pos(store, target)).named(causes(e.getDamage()).toArray(String[]::new))
                    .ownedBy(owners(store, e.getDamage()));
        }
    }

    /** Something died. A player's death is {@code die}; a quest spawn's leaves its ledger (after the kill counts). */
    static final class Decedent extends EntityEventSystem<EntityStore, KillFeedEvent.DecedentMessage> {
        private final QuestGeneratorPlugin plugin;

        Decedent(QuestGeneratorPlugin plugin) {
            super(KillFeedEvent.DecedentMessage.class);
            this.plugin = plugin;
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }

        @Override
        public void handle(int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store, CommandBuffer<EntityStore> cb, KillFeedEvent.DecedentMessage e) {
            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            String player = playerId(store, ref);
            if (player != null) {
                Damage d = e.getDamage();
                String by = null;
                if (d != null && d.getSource() instanceof Damage.EntitySource es) by = roleOf(store, es.getRef());
                plugin.signal(Event.of("die", player).withId(by).at(pos(store, ref)).in(world(store)).named(causes(d).toArray(String[]::new)));
            } else {
                String id = uuid(store, ref);
                if (id != null) plugin.later(() -> plugin.engine().spawnGone(id));
            }
        }
    }

    /** A player's hit on something: raised on the one hit, with the attacker as its source ({@code damage}). */
    static final class Hit extends DamageEventSystem {
        private final QuestGeneratorPlugin plugin;

        Hit(QuestGeneratorPlugin plugin) {
            this.plugin = plugin;
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }

        @Override
        public void handle(int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store, CommandBuffer<EntityStore> cb, Damage d) {
            if (d.isCancelled() || d.getAmount() <= 0 || !(d.getSource() instanceof Damage.EntitySource es)) return;
            String player = playerId(store, es.getRef());
            if (player == null) return;
            Ref<EntityStore> target = chunk.getReferenceTo(index);
            String self = playerId(store, target);
            plugin.signal(Event.of("damage", player).withId(roleOf(store, target)).withRef(self != null ? self : uuid(store, target))
                    .times(Math.max(1, Math.round(d.getAmount()))).at(pos(store, target)).in(world(store)).named(causes(d).toArray(String[]::new))
                    .holding(held(store, es.getRef())).ownedBy(owners(store, d)));
        }
    }

    /** The game's "new zone" banner ({@code discover}). */
    static final class Discover extends OnPlayer<DiscoverZoneEvent.Display> {
        Discover(QuestGeneratorPlugin p) {
            super(p, DiscoverZoneEvent.Display.class);
        }

        @Override
        Event event(Store<EntityStore> store, Ref<EntityStore> ref, String player, DiscoverZoneEvent.Display e) {
            var info = e.getDiscoveryInfo();
            if (info == null) return null;
            List<String> names = new ArrayList<>();
            if (info.zoneName() != null) names.add(info.zoneName());
            if (info.regionName() != null) names.add(info.regionName());
            return Event.of("discover", player).at(pos(store, ref)).named(names.toArray(String[]::new));
        }
    }

    /** A projectile fired or thrown ({@code shoot}), with what the player held. */
    static final class Shoot extends OnPlayer<ProjectileLaunchEvent> {
        Shoot(QuestGeneratorPlugin p) {
            super(p, ProjectileLaunchEvent.class);
        }

        @Override
        Event event(Store<EntityStore> store, Ref<EntityStore> ref, String player, ProjectileLaunchEvent e) {
            String hand = held(store, ref);
            return Event.of("shoot", player).withId(hand).holding(hand).at(pos(store, ref));
        }
    }

    /** A quest spawn's item entity left the world other than by a pickup (destroyed, despawned, removed). */
    static final class ItemRemoval extends HolderSystem<EntityStore> {
        private final QuestGeneratorPlugin plugin;

        ItemRemoval(QuestGeneratorPlugin plugin) {
            this.plugin = plugin;
        }

        @Override
        public Query<EntityStore> getQuery() {
            return ItemComponent.getComponentType();
        }

        @Override
        public void onEntityAdd(Holder<EntityStore> holder, AddReason reason, Store<EntityStore> store) {
            // Spawns waiting for removal are swept on the next tick, once they're in the store.
        }

        @Override
        public void onEntityRemoved(Holder<EntityStore> holder, RemoveReason reason, Store<EntityStore> store) {
            if (reason != RemoveReason.REMOVE) return; // an unload isn't gone
            ItemComponent item = holder.getComponent(ItemComponent.getComponentType());
            if (item == null || item.getItemStack() == null || item.isRemovedByPlayerPickup()) return;
            String spawn = item.getItemStack().getFromMetadataOrNull(HytaleHost.SPAWN_KEY, Codec.STRING);
            if (spawn != null) plugin.later(() -> plugin.engine().spawnGone(spawn));
        }
    }
}
