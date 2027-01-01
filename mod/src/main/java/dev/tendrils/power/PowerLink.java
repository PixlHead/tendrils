package dev.tendrils.power;

import dev.tendrils.Config;
import dev.tendrils.Settings;
import dev.tendrils.Tendrils;
import dev.tendrils.server.TendrilsServer;
import dev.tendrils.travel.HomeWorld;
import java.util.List;
import java.util.UUID;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Connects {@link PowerFlow} to the running server. Without Powah it does nothing. */
public final class PowerLink {
    private static PowerPort port;
    private static PowerFlow flow;

    private PowerLink() {}

    public static void register(IEventBus bus) {
        bus.addListener(EventPriority.LOW, (ServerStartedEvent e) -> {       // after TendrilsServer
            TendrilsServer server = TendrilsServer.get();
            if (server == null) return;
            if (!ModList.get().isLoaded("powah")) {
                Tendrils.LOGGER.info("Powah isn't installed, so there's no power link.");
                return;
            }
            port = new PowahPort(e.getServer());
            flow = new PowerFlow(server.ledger(), port, server.settings().isHub(), Tendrils.LOGGER::warn);
            server.handleLinks(PowerFlow.PREFIX, flow.endpoint());
        });
        bus.addListener((ServerStoppedEvent e) -> { flow = null; port = null; });
        bus.addListener((ServerTickEvent.Post e) -> { if (flow != null) tick(e.getServer().getTickCount()); });
    }

    private static void tick(int now) {
        TendrilsServer server = TendrilsServer.get();
        long perSecond = Config.POWER_PER_SECOND.get();
        if (server.settings().isHub()) {
            flow.receive();
            if (now % 200 == 0) prepareChannels(server, perSecond);
        } else if (now % 20 == 10) {
            UUID owner = HomeWorld.owner();
            if (owner != null) flow.send(owner, server.transfers(), Settings.HUB, perSecond);
        }
    }

    /** For everyone who has a home, also while they're away. */
    private static void prepareChannels(TendrilsServer server, long perSecond) {
        server.db(() -> server.homes().owners(), (owners, error) -> {
            if (error != null || flow == null) return;     // tried again in a few seconds
            for (UUID owner : owners) flow.prepare(owner, perSecond, Config.POWER_HUB_BUFFER.get());
        });
    }

    /** For a click on a portal. */
    public static List<String> describe(UUID player) {
        TendrilsServer server = TendrilsServer.get();
        if (flow == null) return List.of("There's no power link: Powah isn't installed.");
        String link = PowerFlow.link(player);
        String frozen = server.transfers().frozenLinks().get(link);
        if (frozen != null) return List.of("Your power link is frozen. Tell the server owner: " + frozen);
        String stored = String.format("%,d FE", port.stored(player));
        if (server.settings().isHub()) {
            return List.of("Your power in the hub: " + stored + ", room for " + String.format("%,d FE more.", port.room(player)),
                    "Use an Ender Cell or Ender Gate on channel 1 to get it.");
        }
        if (!player.equals(HomeWorld.owner())) return List.of("Only a home's owner sends power from it.");
        return List.of("Waiting here on channel 1: " + stored + ". On its way to the hub: "
                + String.format("%,d FE.", server.transfers().inTransit(link)),
                "Everything on channel 1 goes to the hub, up to " + String.format("%,d FE", Config.POWER_PER_SECOND.get())
                        + " per second. Use another channel for power you want to keep here.");
    }
}
