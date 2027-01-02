package dev.tendrils.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.tendrils.server.TendrilsServer;
import dev.tendrils.travel.ServerChat;
import java.util.function.Predicate;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Makes the worlds feel like one server: one chat, and no messages about who changes worlds. */
@Mixin(PlayerList.class)
abstract class PlayerListMixin {
    /** Every chat message and /me passes here last, and so do items linked by mods. Without a player, it's the console. */
    @Inject(method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Ljava/util/function/Predicate;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V",
            at = @At("TAIL"))
    private void tendrils$chat(PlayerChatMessage message, Predicate<ServerPlayer> filter, ServerPlayer sender, ChatType.Bound type, CallbackInfo ci) {
        if (sender != null && TendrilsServer.get() != null) ServerChat.said(sender, message, type);
    }

    /** The proxy says who joins: see proxy/plugin. Here it only goes to the log. */
    @WrapOperation(method = "placeNewPlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V"))
    private void tendrils$joined(PlayerList list, Component message, boolean actionBar, Operation<Void> original) {
        if (TendrilsServer.get() != null) list.getServer().sendSystemMessage(message);
        else original.call(list, message, actionBar);
    }
}
