package dev.tendrils.mixin;

import dev.tendrils.hub.SpawnProtection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Stops water and lava from flowing into the hub's spawn. There's no event for it. */
@Mixin(FlowingFluid.class)
abstract class FlowingFluidMixin {
    @Inject(method = "spreadTo", at = @At("HEAD"), cancellable = true)
    private void tendrils$keepOutOfSpawn(LevelAccessor level, BlockPos pos, BlockState state, Direction direction,
                                         FluidState fluid, CallbackInfo ci) {
        BlockPos from = pos.relative(direction.getOpposite());
        if (SpawnProtection.covers(level, pos) && !SpawnProtection.covers(level, from)) ci.cancel();
    }
}
