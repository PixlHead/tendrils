package dev.tendrils.mixin;

import com.mojang.authlib.GameProfile;
import dev.tendrils.server.TendrilsServer;
import dev.tendrils.sync.PlayerSync;
import dev.tendrils.travel.HomeWorld;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Asks whether a player may enter, and then gets what they carry, where Minecraft checks bans.
 * NeoForge has PlayerNegotiationEvent for this, but 21.1 never sends it.
 */
@Mixin(ServerLoginPacketListenerImpl.class)
abstract class ServerLoginMixin {
    @Shadow
    @Final
    Connection connection;
    @Unique
    private HomeWorld.DoorCheck tendrils$door;
    @Unique
    private PlayerSync.Arrival tendrils$arrival;

    @Shadow
    public abstract void disconnect(Component reason);

    /** Minecraft calls this every tick until the login moves on, so waiting is just not going on yet. */
    @Inject(method = "verifyLoginAndFinishConnectionSetup", at = @At("HEAD"), cancellable = true)
    private void tendrils$check(GameProfile profile, CallbackInfo ci) {
        if (TendrilsServer.get() == null) return;
        if (HomeWorld.active()) {
            if (tendrils$door == null) tendrils$door = new HomeWorld.DoorCheck(profile);
            switch (tendrils$door.look()) {
                case OPEN -> { }
                case WAIT -> {
                    ci.cancel();
                    return;
                }
                case SHUT -> {
                    disconnect(Component.literal(tendrils$door.refusal()));
                    ci.cancel();
                    return;
                }
            }
        }
        if (tendrils$arrival == null) tendrils$arrival = new PlayerSync.Arrival(TendrilsServer.get().sync(), connection, profile,
                tendrils$door == null ? 0 : tendrils$door.ticks());
        if (tendrils$arrival.look()) return;
        if (tendrils$arrival.refusal() != null) disconnect(Component.literal(tendrils$arrival.refusal()));
        ci.cancel();
    }
}
