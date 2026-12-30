package dev.tendrils.rift;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;

/** Opens a portal home. See {@link Portals#open}. */
final class RiftKeyItem extends DescribedItem {
    RiftKeyItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (context.getPlayer() instanceof ServerPlayer player) {
            BlockPos clicked = context.getClickedPos();
            boolean inside = context.getLevel().getBlockState(clicked).canBeReplaced(new BlockPlaceContext(context));
            Portals.open(player, context.getHand(), inside ? clicked : clicked.relative(context.getClickedFace()),
                    context.getHorizontalDirection().getClockWise().getAxis());
        }
        return InteractionResult.sidedSuccess(context.getLevel().isClientSide());
    }
}
