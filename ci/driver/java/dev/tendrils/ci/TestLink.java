package dev.tendrils.ci;

import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.tendrils.server.TendrilsServer;
import dev.tendrils.transfer.BalanceEndpoint;
import dev.tendrils.transfer.WorldLedger;
import dev.tendrils.travel.ProxyLink;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * A link that needs no other mods: each home makes something out of nothing and sends it to
 * the hub, which uses it up. Every amount is counted in the same world file, so a script can
 * add up whether anything was lost or duplicated.
 */
final class TestLink {
    private static long perSecond;

    private TestLink() {}

    static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (ServerStartedEvent e) -> {
            TendrilsServer server = TendrilsServer.get();
            server.handleLinks("test/", new BalanceEndpoint(server.ledger(), () -> 50_000));
        });
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> {
            TendrilsServer server = TendrilsServer.get();
            if (server == null || server.transfers() == null || e.getServer().getTickCount() % 10 != 0) return;
            WorldLedger world = server.ledger();
            if (server.settings().isHub()) {
                world.balances().forEach((account, amount) -> {
                    if (!account.startsWith("test/") || amount <= 0) return;
                    long use = Math.min(amount, 700);
                    world.add(account, -use);
                    world.add("used", use);
                });
            } else if (perSecond > 0) {
                String link = "test/" + server.settings().server();
                world.add(link, perSecond / 2);
                world.add("made", perSecond / 2);
                long ready = Math.min(world.balance(link), 2_000);
                if (ready > 0) server.transfers().send(link, "hub", "test", ready);
            }
        });
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> e.getDispatcher().register(Commands.literal("citest")
                .then(Commands.literal("make").then(Commands.argument("perSecond", LongArgumentType.longArg(0)).executes(c -> {
                    perSecond = LongArgumentType.getLong(c, "perSecond");
                    System.out.println("CITEST making " + perSecond);
                    return 1;
                })))
                // What a mistake in the hub or the proxy would do: send someone without asking.
                .then(Commands.literal("connect").then(Commands.argument("player", EntityArgument.player())
                        .then(Commands.argument("server", StringArgumentType.word()).executes(c -> {
                            ProxyLink.connect(EntityArgument.getPlayer(c, "player"), StringArgumentType.getString(c, "server"));
                            return 1;
                        }))))
                .then(Commands.literal("report").executes(c -> {
                    TendrilsServer server = TendrilsServer.get();
                    JsonObject o = new JsonObject();
                    server.ledger().balances().forEach(o::addProperty);
                    o.addProperty("status", server.transfers().status().toString());
                    o.addProperty("frozen", server.transfers().frozenLinks().toString());
                    System.out.println("CITEST report " + o);
                    return 1;
                }))));
    }
}
