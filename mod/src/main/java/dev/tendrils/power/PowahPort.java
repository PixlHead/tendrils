package dev.tendrils.power;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import owmii.powah.block.ender.EnderNetwork;
import owmii.powah.lib.logistics.energy.Energy;

/** Powah's ender network. Only load this class if Powah is installed. */
final class PowahPort implements PowerPort {
    /** The first one: the lowest tier of Ender Cells and Gates has no other. Players see it as 1. */
    private static final int CHANNEL = 0;

    private final MinecraftServer server;

    PowahPort(MinecraftServer server) {
        this.server = server;
    }

    private Energy energy(UUID player) {
        return EnderNetwork.get(server).getEnergy(player, CHANNEL);
    }

    @Override
    public long stored(UUID player) {
        return energy(player).getStored();
    }

    @Override
    public long room(UUID player) {
        return Math.max(0, energy(player).getEmpty());
    }

    @Override
    public void ensureCapacity(UUID player, long capacity) {
        Energy e = energy(player);
        if (e.getCapacity() >= capacity) return;
        e.setCapacity(capacity);
        EnderNetwork.get(server).setDirty();
    }

    /** Powah's file only holds players and their power. So the total is kept as the power of a player who doesn't exist. */
    private Energy counter(UUID player) {
        String name = "tendrils:moved:" + player;
        return EnderNetwork.get(server).getEnergy(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)), CHANNEL);
    }

    @Override
    public long moved(UUID player) {
        return counter(player).getStored();
    }

    @Override
    public void take(UUID player, long amount) {
        change(player, -amount);
    }

    @Override
    public void put(UUID player, long amount) {
        change(player, amount);
    }

    private void change(UUID player, long amount) {
        Energy e = energy(player);
        long after = Math.addExact(e.getStored(), amount);
        if (after < 0 || after > e.getCapacity()) {
            throw new IllegalArgumentException("can't change " + e.getStored() + " of " + e.getCapacity() + " by " + amount);
        }
        e.setStored(after);
        Energy counter = counter(player);
        counter.setCapacity(Long.MAX_VALUE);
        counter.setStored(Math.addExact(counter.getStored(), Math.abs(amount)));
        EnderNetwork.get(server).setDirty();
    }
}
