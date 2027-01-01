package dev.tendrils.rift;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Whose home a portal leads to. Portals in a home have no owner: they lead to the hub. */
final class HomePortalEntity extends BlockEntity {
    private UUID owner;
    private String ownerName = "";
    private UUID rift;

    HomePortalEntity(BlockPos pos, BlockState state) {
        super(RiftContent.PORTAL_ENTITY.get(), pos, state);
    }

    /** Null in a home, or if a command placed the portal. */
    UUID owner() {
        return owner;
    }

    String ownerName() {
        return ownerName;
    }

    /** Every portal that's opened gets a new one. Charms belong to it. */
    UUID rift() {
        return rift;
    }

    void owner(UUID id, String name, UUID rift) {
        owner = id;
        ownerName = name;
        this.rift = rift;
        setChanged();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (owner == null) return;
        tag.putUUID("owner", owner);
        tag.putString("ownerName", ownerName);
        tag.putUUID("rift", rift);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        owner = tag.hasUUID("owner") ? tag.getUUID("owner") : null;
        ownerName = tag.getString("ownerName");
        rift = tag.hasUUID("rift") ? tag.getUUID("rift") : owner;      // older portals had none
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
