package dev.tendrils.rift;

import dev.tendrils.Tendrils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * The portal in a home that leads back to the hub. There's always exactly one, in the overworld.
 * Visitors arrive in it, and have no other way out. The owner can move it with a Rift Key.
 */
public final class WayBack {
    private WayBack() {}

    /** Puts the portal back if it's missing, for example in a new world. */
    public static BlockPos ensure(ServerLevel overworld) {
        Data data = Data.of(overworld);
        if (data.pos != null && Portals.stands(overworld, data.pos)) return data.pos;
        BlockPos pos = data.pos != null ? data.pos : findPlace(overworld);
        Portals.place(overworld, pos, Direction.Axis.X);
        data.set(pos);
        Tendrils.LOGGER.info("The way back to the hub is at {} {} {}", pos.getX(), pos.getY(), pos.getZ());
        return pos;
    }

    /** Puts a player in the portal. It doesn't take them along until they step out and in again. */
    public static void bring(ServerPlayer player) {
        ServerLevel level = player.server.overworld();
        BlockPos pos = ensure(level);
        player.stopRiding();
        player.teleportTo(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, player.getYRot(), 0);
        player.resetFallDistance();
    }

    static void move(ServerLevel overworld, BlockPos to, Direction.Axis axis) {
        BlockPos old = ensure(overworld);
        Portals.remove(overworld, old);
        Portals.place(overworld, to, axis);
        Data.of(overworld).set(to);
    }

    private static BlockPos findPlace(ServerLevel level) {
        BlockPos spawn = level.getSharedSpawnPos();
        for (int ring = 0; ring <= 16; ring++) {
            for (int x = -ring; x <= ring; x++) {
                for (int z = -ring; z <= ring; z += Math.abs(x) == ring ? 1 : 2 * ring) {
                    BlockPos pos = surface(level, spawn.offset(x, 0, z));
                    if (level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
                            && Portals.hasRoom(level, pos)) return pos;
                }
            }
        }
        // Water, or nothing at all: bring a floor.
        BlockPos pos = surface(level, spawn);
        if (pos.getY() <= level.getMinBuildHeight() + 1) pos = spawn;
        BlockState floor = Blocks.OBSIDIAN.defaultBlockState();
        for (BlockPos p : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, -1, 1))) level.setBlock(p, floor, Block.UPDATE_ALL);
        return pos;
    }

    private static BlockPos surface(ServerLevel level, BlockPos pos) {
        level.getChunk(pos);      // the height of a chunk that isn't loaded would be wrong
        return level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos);
    }

    private static final class Data extends SavedData {
        private static final Factory<Data> FACTORY = new Factory<>(Data::new, (tag, r) -> new Data(tag));
        private BlockPos pos;

        private Data() {}

        private Data(CompoundTag tag) {
            if (tag.contains("pos")) pos = BlockPos.of(tag.getLong("pos"));
        }

        static Data of(ServerLevel overworld) {
            return overworld.getDataStorage().computeIfAbsent(FACTORY, "tendrils_way_back");
        }

        void set(BlockPos now) {
            pos = now.immutable();
            setDirty();
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            if (pos != null) tag.putLong("pos", pos.asLong());
            return tag;
        }
    }
}
