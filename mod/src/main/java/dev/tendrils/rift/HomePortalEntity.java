package dev.tendrils.rift;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Whose home a portal leads to. */
final class HomePortalEntity extends BlockEntity {
    private UUID owner;
    private String ownerName = "";

    HomePortalEntity(BlockPos pos, BlockState state) {
        super(RiftContent.PORTAL_ENTITY.get(), pos, state);
    }

    /** Null if a command placed the portal. */
    UUID owner() {
        return owner;
    }

    String ownerName() {
        return ownerName;
    }

    void owner(UUID id, String name) {
        owner = id;
        ownerName = name;
        setChanged();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (owner == null) return;
        tag.putUUID("owner", owner);
        tag.putString("ownerName", ownerName);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        owner = tag.hasUUID("owner") ? tag.getUUID("owner") : null;
        ownerName = tag.getString("ownerName");
    }

    // The owner's game has to know that it's their portal, or it won't let them break it.

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveCustomOnly(registries);
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
