package dev.tendrils.ci;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.tendrils.server.TendrilsServer;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import owmii.powah.block.ender.AbstractEnderTile;
import owmii.powah.block.ender.EnderNetwork;
import owmii.powah.lib.logistics.energy.Energy;

/** A generator at home and a machine in the hub, both connected to a real Powah Ender Cell. */
final class TestPower {
    private static final BlockPos CELL = new BlockPos(60, 100, 60);
    private static UUID owner;
    private static long perTick;

    private TestPower() {}

    /** /citest cell (owner) (capacity): puts down an Ender Cell. A capacity of 0 leaves it as Powah made it. */
    static LiteralArgumentBuilder<CommandSourceStack> cell() {
        return Commands.literal("cell").then(Commands.argument("owner", UuidArgument.uuid())
                .then(Commands.argument("capacity", LongArgumentType.longArg(0)).executes(c -> {
                    MinecraftServer server = c.getSource().getServer();
                    ServerLevel level = server.overworld();
                    owner = UuidArgument.getUuid(c, "owner");
                    level.setChunkForced(CELL.getX() >> 4, CELL.getZ() >> 4, true);
                    var id = ResourceLocation.fromNamespaceAndPath("powah", "ender_cell_nitro");
                    if (!(level.getBlockEntity(CELL) instanceof AbstractEnderTile<?>)) {
                        level.setBlockAndUpdate(CELL, BuiltInRegistries.BLOCK.get(id).defaultBlockState());
                    }
                    ((AbstractEnderTile<?>) level.getBlockEntity(CELL)).setOwner(new GameProfile(owner, "Alex"));
                    long capacity = LongArgumentType.getLong(c, "capacity");
                    if (capacity > 0) channel(server).setCapacity(capacity);       // what extenders in the cell do
                    System.out.println("CITEST cell ready, capacity " + channel(server).getCapacity());
                    return 1;
                })));
    }

    /** /citest flow (perTick): how much the generator makes, or the machine can use. */
    static LiteralArgumentBuilder<CommandSourceStack> flow() {
        return Commands.literal("flow").then(Commands.argument("perTick", LongArgumentType.longArg(0)).executes(c -> {
            perTick = LongArgumentType.getLong(c, "perTick");
            System.out.println("CITEST flow " + perTick);
            return 1;
        }));
    }

    static void tick(MinecraftServer server) {
        if (owner == null || perTick == 0) return;
        IEnergyStorage cell = server.overworld().getCapability(Capabilities.EnergyStorage.BLOCK, CELL, Direction.UP);
        if (cell == null) throw new IllegalStateException("the Ender Cell has no energy connection");
        TendrilsServer tendrils = TendrilsServer.get();
        int amount = (int) (perTick / 2 + server.overworld().random.nextInt((int) perTick));
        if (tendrils.settings().isHub()) {
            count(server, cell.extractEnergy(amount, false));
        } else {
            count(server, cell.receiveEnergy(amount, false));
        }
    }

    static void report(MinecraftServer server, JsonObject o) {
        if (owner == null) return;
        o.addProperty("channel", channel(server).getStored());
        o.addProperty(TendrilsServer.get().settings().isHub() ? "used" : "made", counter(server).getStored());
    }

    /** What was made or used. It's in the same file as the channel, so that a crash takes both back. */
    private static Energy counter(MinecraftServer server) {
        return EnderNetwork.get(server).getEnergy(new UUID(0, 1), 0);
    }

    private static void count(MinecraftServer server, long amount) {
        counter(server).setCapacity(Long.MAX_VALUE).setStored(counter(server).getStored() + amount);
    }

    private static Energy channel(MinecraftServer server) {
        return EnderNetwork.get(server).getEnergy(owner, 0);
    }
}
