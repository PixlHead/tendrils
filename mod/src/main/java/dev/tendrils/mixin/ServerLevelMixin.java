package dev.tendrils.mixin;

import dev.tendrils.hub.SpawnProtection;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The question vanilla spawn protection answers. Items such as buckets rely on it alone. */
@Mixin(ServerLevel.class)
abstract class ServerLevelMixin {
    @Inject(method = "mayInteract", at = @At("HEAD"), cancellable = true)
    private void tendrils$protectSpawn(Player player, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (SpawnProtection.forbidsUse((ServerLevel) (Object) this, pos, player)) cir.setReturnValue(false);
    }
}
