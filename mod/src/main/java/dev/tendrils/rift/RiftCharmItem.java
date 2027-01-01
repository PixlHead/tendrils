package dev.tendrils.rift;

import java.util.List;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;

/**
 * Whoever carries it may go through one portal at any time. An owner makes them for friends. It
 * asks for no name, so it can be lent, lost and stolen. A new portal makes the old charms useless.
 */
final class RiftCharmItem extends DescribedItem {
    RiftCharmItem(Properties properties) {
        super(properties);
    }

    static boolean carries(Player player, UUID rift) {
        return player.getInventory().contains(stack -> {
            Attuned to = stack.get(RiftContent.ATTUNED.get());
            return to != null && to.rift().equals(rift);
        });
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (!context.getLevel().getBlockState(context.getClickedPos()).is(RiftContent.HOME_PORTAL.get())) return InteractionResult.PASS;
        if (context.getPlayer() instanceof ServerPlayer player) Portals.attune(player, context.getItemInHand(), context.getClickedPos());
        return InteractionResult.sidedSuccess(context.getLevel().isClientSide());
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return stack.has(RiftContent.ATTUNED.get());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        Attuned to = stack.get(RiftContent.ATTUNED.get());
        if (to == null) super.appendHoverText(stack, context, lines, flag);
        else lines.add(Component.translatable(getDescriptionId() + ".attuned", to.owner()).withStyle(ChatFormatting.AQUA));
    }
}
