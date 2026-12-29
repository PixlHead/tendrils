package dev.tendrils.mixin;

import dev.tendrils.version.VersionGate;
import java.util.Map;
import java.util.Set;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.protocol.configuration.ServerConfigurationPacketListener;
import net.neoforged.neoforge.network.payload.ModdedNetworkQueryComponent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Checks versions before NeoForge compares channels. See {@link VersionGate}. */
@Mixin(value = NetworkRegistry.class, remap = false)
abstract class NetworkRegistryMixin {
    @Inject(method = "initializeNeoForgeConnection(Lnet/minecraft/network/protocol/configuration/ServerConfigurationPacketListener;Ljava/util/Map;)V",
            at = @At("HEAD"), cancellable = true)
    private static void tendrils$checkVersions(ServerConfigurationPacketListener listener,
            Map<ConnectionProtocol, Set<ModdedNetworkQueryComponent>> channels, CallbackInfo ci) {
        if (VersionGate.refuse(listener, channels)) ci.cancel();
    }

    @Inject(method = "initializeOtherConnection(Lnet/minecraft/network/protocol/configuration/ServerConfigurationPacketListener;)Z",
            at = @At("HEAD"), cancellable = true)
    private static void tendrils$refuseVanilla(ServerConfigurationPacketListener listener, CallbackInfoReturnable<Boolean> cir) {
        if (VersionGate.refuse(listener, Map.of())) cir.setReturnValue(false);
    }
}
