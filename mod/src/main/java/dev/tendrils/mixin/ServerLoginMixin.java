package dev.tendrils.mixin;

import com.mojang.authlib.GameProfile;
import dev.tendrils.travel.HomeWorld;
import net.minecraft.network.chat.Component;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Asks a home's door check where Minecraft checks bans. NeoForge has PlayerNegotiationEvent for
 * this, but 21.1 never sends it.
 */
@Mixin(ServerLoginPacketListenerImpl.class)
abstract class ServerLoginMixin {
    @Unique
    private HomeWorld.DoorCheck tendrils$door;

    @Shadow
    public abstract void disconnect(Component reason);

    /** Minecraft calls this every tick until the login moves on, so waiting is just not going on yet. */
    @Inject(method = "verifyLoginAndFinishConnectionSetup", at = @At("HEAD"), cancellable = true)
    private void tendrils$checkDoor(GameProfile profile, CallbackInfo ci) {
        if (!HomeWorld.active()) return;
        if (tendrils$door == null) tendrils$door = new HomeWorld.DoorCheck(profile);
        switch (tendrils$door.look()) {
            case OPEN -> { }
            case WAIT -> ci.cancel();
            case SHUT -> {
                disconnect(Component.literal(tendrils$door.refusal()));
                ci.cancel();
            }
        }
    }
}
