package dev.tendrils.mixin;

import dev.tendrils.hub.HubWorld;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Moving anything but a player between dimensions this way sends no travel event. */
@Mixin(Entity.class)
abstract class EntityMixin {
    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FF)Z",
            at = @At("HEAD"), cancellable = true)
    private void tendrils$stayInHub(ServerLevel level, double x, double y, double z, Set<RelativeMovement> relative,
                                    float yaw, float pitch, CallbackInfoReturnable<Boolean> cir) {
        if (HubWorld.forbids(level)) cir.setReturnValue(false);
    }
}
