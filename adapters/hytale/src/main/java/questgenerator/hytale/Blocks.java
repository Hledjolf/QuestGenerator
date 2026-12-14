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

    /** Which way the block faces, as the game's rotation index; 0 when its chunk isn't loaded. */
    static int facing(World w, int x, int y, int z) {
        try {
            Ref<ChunkStore> sec = section(w, x, y, z);
            BlockSection bs = sec == null ? null : w.getChunkStore().getStore().getComponent(sec, BlockSection.getComponentType());
            return bs == null ? 0 : bs.getRotationIndex(x, y, z);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /**
     * A facing as the game's rotation index for this block: digits as given, or the turn (yaw first, then pitch) that
     * brings the block's front round to that face. A model's front is its +z side, so a block drawn unturned faces south. -1 when the block's rotation
     * settings don't allow it, or the block or name is unknown.
     */
    static int facingOf(String id, String facing) {
        try {
            BlockType t = BlockType.getAssetMap().getAsset(id);
            if (t == null || facing == null) return -1;
            com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple want = null;
            if (!facing.isEmpty() && Character.isDigit(facing.charAt(0))) {
                int n = Integer.parseInt(facing);
                if (n < 0 || n > 63) return -1;
                want = com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple.get(n);
            } else {
                want = turnTo(com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockFace.valueOf(facing.toUpperCase(java.util.Locale.ROOT)), t.getVariantRotation().getRotations());
            }
            return want == null ? -1 : want.index();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** The first turn, yaw before pitch, that brings a front facing south (unturned) round to {@code face}; null when none is allowed. */
    static com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple turnTo(
            com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockFace face, com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple[] rotations) {
        // The game's list leaves out the unturned block, which every block allows.
        var allowed = new java.util.ArrayList<>(java.util.List.of(rotations));
        allowed.add(com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple.NONE);
        for (var pitch : com.hypixel.hytale.server.core.asset.type.blocktype.config.Rotation.VALUES) {
            for (var yaw : com.hypixel.hytale.server.core.asset.type.blocktype.config.Rotation.VALUES) {
                if (com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockFace.rotate(
                        com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockFace.SOUTH, yaw, pitch) != face) continue;
                var r = com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple.of(yaw, pitch);
                if (allowed.contains(r)) return r;
            }
        }
        return null;
    }

    /** Sets a block by id; false when the id is unknown or the chunk isn't loaded. */
    static boolean set(World w, int x, int y, int z, String id) {
        return set(w, x, y, z, id, 0);
    }

    /** The same, facing a way ({@link #facing}). */
    static boolean set(World w, int x, int y, int z, String id, int facing) {
        try {
            Ref<ChunkStore> sec = section(w, x, y, z);
            String key = id == null || EMPTY.equals(id) ? BlockType.EMPTY_KEY : id;
            int index = BlockType.getAssetMap().getIndex(key);
            BlockType t = BlockType.getAssetMap().getAsset(index);
            if (sec == null || index == Integer.MIN_VALUE || index < 0 || t == null) return false;
            return BlockOperations.setBlock(w.getChunkStore(), sec, x, y, z, index, t, facing, 0, 0);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The container at a block, or null when it isn't one. World thread. */
    static com.hypixel.hytale.server.core.inventory.container.ItemContainer container(World w, int x, int y, int z) {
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
            return box == null ? null : box.getItemContainer();
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    /**
     * Empties the container at a block, if it is one, so taking the block away doesn't spill what's in it (2026-11-17
     * playtest, s5.2: a stopped quest's filled chest dropped its treasure). The number of stacks taken. World thread.
     */
    static int emptyContainer(World w, int x, int y, int z) {
        try {
            com.hypixel.hytale.server.core.inventory.container.ItemContainer c = container(w, x, y, z);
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
