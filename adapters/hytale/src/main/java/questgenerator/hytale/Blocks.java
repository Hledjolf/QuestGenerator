package questgenerator.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

/**
 * Reading and setting one block, for {@code place_block} (quest-format.md, section 8) and putting it back at cleanup.
 * The pattern HytalePrefabBuilder and Hal's Mapper use: the chunk section's {@link BlockSection}, and
 * {@link BlockOperations#setBlock}. On the world's thread, in a loaded chunk.
 */
final class Blocks {
    private Blocks() {}

    static final String EMPTY = "Empty";

    private static Ref<ChunkStore> section(World w, int x, int y, int z) {
        if (y < 0 || y > 319) return null;
        Ref<ChunkStore> sec = w.getChunkStore().getChunkSectionReferenceAtBlock(x, y, z);
        return sec != null && sec.isValid() ? sec : null;
    }

    /**
     * Asks for the chunk holding a block to load, without waiting (no player may be near: a chest set before anyone
     * gets there, and headless runs). The caller tries again once it has.
     */
    static void load(World w, int x, int y, int z) {
        try {
            w.getChunkStore().getChunkSectionReferenceAtBlockAsync(x, Math.max(0, Math.min(319, y)), z);
        } catch (RuntimeException e) {
            // tried again later; a player walking near loads it anyway
        }
    }

    /** The block's id ({@value #EMPTY} for air), or null when its chunk isn't loaded. */
    static String get(World w, int x, int y, int z) {
        try {
            Ref<ChunkStore> sec = section(w, x, y, z);
            BlockSection bs = sec == null ? null : w.getChunkStore().getStore().getComponent(sec, BlockSection.getComponentType());
            if (bs == null) return null;
            BlockType bt = BlockType.getAssetMap().getAsset(bs.get(x, y, z));
            return bt == null ? EMPTY : bt.getId();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 1 when the block is solid (something to stand on, or that blocks the way), 0 when not, -1 when not loaded. */
    static int solid(World w, int x, int y, int z) {
        try {
            Ref<ChunkStore> sec = section(w, x, y, z);
            BlockSection bs = sec == null ? null : w.getChunkStore().getStore().getComponent(sec, BlockSection.getComponentType());
            if (bs == null) return -1;
            BlockType bt = BlockType.getAssetMap().getAsset(bs.get(x, y, z));
            return bt != null && bt.getMaterial() == com.hypixel.hytale.protocol.BlockMaterial.Solid ? 1 : 0;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** Sets a block by id; false when the id is unknown or the chunk isn't loaded. */
    static boolean set(World w, int x, int y, int z, String id) {
        try {
            Ref<ChunkStore> sec = section(w, x, y, z);
            String key = id == null || EMPTY.equals(id) ? BlockType.EMPTY_KEY : id;
            int index = BlockType.getAssetMap().getIndex(key);
            BlockType t = BlockType.getAssetMap().getAsset(index);
            if (sec == null || index == Integer.MIN_VALUE || index < 0 || t == null) return false;
            return BlockOperations.setBlock(w.getChunkStore(), sec, x, y, z, index, t, 0, 0, 0);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Empties the container at a block, if it is one, so taking the block away doesn't spill what's in it (2026-11-17
     * playtest, s5.2: a stopped quest's filled chest dropped its treasure). The number of stacks taken. World thread.
     */
    static int emptyContainer(World w, int x, int y, int z) {
        try {
            com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock box = com.hypixel.hytale.server.core.modules.block.BlockModule
                    .getComponent(com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock.getComponentType(), w, x, y, z);
            if (box == null) {
                Ref<ChunkStore> sec = section(w, x, y, z);
                com.hypixel.hytale.server.core.universe.world.chunk.section.BlockComponentSection bcs = sec == null ? null
                        : w.getChunkStore().getStore().getComponent(sec, com.hypixel.hytale.server.core.universe.world.chunk.section.BlockComponentSection.getComponentType());
                com.hypixel.hytale.component.Holder<ChunkStore> h = bcs == null ? null
                        : bcs.getBlockHolder(com.hypixel.hytale.math.util.ChunkUtil.indexBlock(x, y, z));
                box = h == null ? null : h.getComponent(com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock.getComponentType());
            }
            com.hypixel.hytale.server.core.inventory.container.ItemContainer c = box == null ? null : box.getItemContainer();
            if (c == null) return 0;
            int n = 0;
            for (short i = 0; i < c.getCapacity(); i++) {
                com.hypixel.hytale.server.core.inventory.ItemStack st = c.getItemStack(i);
                if (st != null && !st.isEmpty()) n++;
            }
            c.clear();
            return n;
        } catch (RuntimeException | LinkageError e) {
            return 0;
        }
    }

    /** Whether a block id exists in the game. */
    static boolean exists(String id) {
        try {
            return id != null && BlockType.fromString(id) != null;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
