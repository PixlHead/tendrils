package dev.tendrils.rift;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;

/** Opens a portal home. See {@link Portals#open}. */
final class RiftKeyItem extends DescribedItem {
    RiftKeyItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, context, lines, flag);
        KeyOwner owner = KeyOwner.of(stack);
        if (owner != null) {
            lines.add(Component.translatable(getDescriptionId() + ".locked", owner.name()).withStyle(ChatFormatting.AQUA));
        }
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
