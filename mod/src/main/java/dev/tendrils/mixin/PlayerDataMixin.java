package dev.tendrils.mixin;

import dev.tendrils.server.TendrilsServer;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Loads arriving players with what they carry, and not with the old copy that's in their file here. */
@Mixin(PlayerDataStorage.class)
abstract class PlayerDataMixin {
    @Inject(method = "load(Lnet/minecraft/world/entity/player/Player;Ljava/lang/String;)Ljava/util/Optional;", at = @At("RETURN"), cancellable = true)
    private void tendrils$bringItems(Player player, String suffix, CallbackInfoReturnable<Optional<CompoundTag>> cir) {
        if (TendrilsServer.get() == null || !(player instanceof ServerPlayer p)) return;
        CompoundTag arriving = TendrilsServer.get().sync().load(p, cir.getReturnValue().orElse(null));
        if (arriving != null) cir.setReturnValue(Optional.of(arriving));
    }
}
