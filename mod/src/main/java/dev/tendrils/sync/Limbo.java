package dev.tendrils.sync;

/**
 * Between two servers. The player has left this world as if they had logged out, so nothing can change
 * what they carry, but their connection is still open: the proxy needs it until the next server lets them in.
 * Added to Minecraft's connection handler by {@link dev.tendrils.mixin.ServerGameMixin}.
 */
public interface Limbo {
    void tendrils$leaveWorld();
}
