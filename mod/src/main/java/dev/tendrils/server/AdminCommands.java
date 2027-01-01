package dev.tendrils.server;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.tendrils.Settings;
import dev.tendrils.homes.HomeStore;
import dev.tendrils.transfer.TransferEngine;
import java.util.Optional;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** /tendrils, for operators and the console. */
public final class AdminCommands {
    private AdminCommands() {}

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("tendrils").requires(s -> s.hasPermission(3))
                .then(Commands.literal("status").executes(AdminCommands::status))
                .then(Commands.literal("go")
                        .then(Commands.literal("hub").executes(c -> go(c, true)))
                        .then(Commands.literal("home").executes(c -> go(c, false))))
                .then(Commands.literal("home")
                        .then(Commands.literal("list").executes(AdminCommands::listHomes))
                        .then(Commands.literal("assign").then(Commands.argument("home", StringArgumentType.word())
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .executes(AdminCommands::assignHome))))
                        .then(Commands.literal("release").then(Commands.argument("home", StringArgumentType.word())
                                .executes(AdminCommands::releaseHome))))
                .then(Commands.literal("link").then(Commands.literal("reset")
                        .then(Commands.argument("link", StringArgumentType.string())
                                .executes(c -> needsConfirm(c, "This writes off everything unfinished on that link."))
                                .then(Commands.literal("confirm").executes(AdminCommands::resetLink)))))
                .then(Commands.literal("unlock").then(Commands.argument("player", StringArgumentType.word())
                        .executes(c -> needsConfirm(c, "Use this only if the server that has this player's items won't start again. "
                                + "They get what they had when they last arrived there, and whatever they moved there since may be lost or doubled."))
                        .then(Commands.literal("confirm").executes(AdminCommands::unlock))))
                .then(Commands.literal("accept-world")
                        .executes(c -> needsConfirm(c, "This writes off every unfinished transfer of this server. "
                                + "Use it only after restoring a backup."))
                        .then(Commands.literal("confirm").executes(AdminCommands::acceptWorld))));
    }

    /** Commands exist in single player too, where there's nothing to manage. */
    static TendrilsServer server(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        TendrilsServer server = TendrilsServer.get();
        if (server == null) {
            throw new com.mojang.brigadier.exceptions.SimpleCommandExceptionType(
                    Component.literal("This only works on a Tendrils server.")).create();
        }
        return server;
    }

    private static void say(CommandContext<CommandSourceStack> c, String text) {
        c.getSource().sendSuccess(() -> Component.literal(text), false);
    }

    private static int status(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        TendrilsServer server = server(c);
        TransferEngine t = server.transfers();
        say(c, server.settings().server() + ", ATM10 " + server.versions().pack() + ", Tendrils " + server.versions().mod());
        say(c, "Transfers: " + t.status() + (t.frozenReason() == null ? "" : ", " + t.frozenReason()));
        server.ledger().balances().forEach((link, amount) -> say(c, link + ": " + amount + " here, "
                + t.inTransit(link) + " on its way"));
        t.frozenLinks().forEach((link, reason) -> say(c, "FROZEN " + link + ": " + reason));
        return 1;
    }

    /** A shortcut for testing. Players use portals. */
    private static int go(CommandContext<CommandSourceStack> c, boolean toHub) throws CommandSyntaxException {
        TendrilsServer server = server(c);
        ServerPlayer player = c.getSource().getPlayerOrException();
        server.db(() -> toHub ? Optional.of(Settings.HUB) : server.homes().homeOf(player.getUUID()), (to, e) -> {
            if (player.hasDisconnected()) return;
            if (e != null) c.getSource().sendFailure(Component.literal("Failed: " + e.getMessage()));
            else if (to.isEmpty()) c.getSource().sendFailure(Component.literal("You don't have your own world yet."));
            else if (to.get().equals(server.settings().server())) c.getSource().sendFailure(Component.literal("You're already there."));
            else server.sync().send(player, to.get(), true);
        });
        return 1;
    }

    private static int listHomes(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        TendrilsServer server = server(c);
        server.db(() -> server.homes().all(), (homes, e) -> {
            if (e != null) c.getSource().sendFailure(Component.literal("Failed: " + e.getMessage()));
            else if (homes.isEmpty()) say(c, "No homes have an owner yet.");
            else homes.forEach((home, owner) -> say(c, home + ": " + owner));
        });
        return 1;
    }

    private static int assignHome(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        TendrilsServer server = server(c);
        String home = StringArgumentType.getString(c, "home");
        String name = StringArgumentType.getString(c, "player");
        if (home.equals(Settings.HUB)) {
            c.getSource().sendFailure(Component.literal("The hub can't belong to anyone."));
            return 0;
        }
        server.db(() -> {
            // Not Minecraft's own lookup: these servers run in offline mode, where it makes up an
            // ID for a name it doesn't know. Ours holds the IDs that the proxy has verified.
            HomeStore.Player player = server.homes().find(name).orElseThrow(() ->
                    new IllegalStateException(name + " has to join the hub once first"));
            server.homes().assign(home, player.id());
            return player.name();
        }, (owner, e) -> done(c, e, home + " now belongs to " + owner + "."));
        return 1;
    }

    private static int releaseHome(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        TendrilsServer server = server(c);
        String home = StringArgumentType.getString(c, "home");
        server.db(() -> { server.homes().release(home); return null; },
                (x, e) -> done(c, e, home + " has no owner now. Its world wasn't changed."));
        return 1;
    }

    private static int unlock(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        TendrilsServer server = server(c);
        String name = StringArgumentType.getString(c, "player");
        server.db(() -> server.sync().unlock(server.homes().find(name)
                        .orElseThrow(() -> new IllegalStateException("nobody called " + name + " has ever joined")).id()),
                (from, e) -> done(c, e, from == null ? "No server has " + name + "'s items, so there's nothing to unlock."
                        : name + "'s items were locked by " + from + ", and are free now."));
        return 1;
    }

    private static int resetLink(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        server(c).transfers().resetLink(StringArgumentType.getString(c, "link"));
        say(c, "Resetting. Check with /tendrils status.");
        return 1;
    }

    private static int acceptWorld(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        TransferEngine transfers = server(c).transfers();
        if (transfers.status() != TransferEngine.Status.FROZEN) {
            c.getSource().sendFailure(Component.literal("Nothing to accept: this server isn't frozen."));
            return 0;
        }
        transfers.acceptWorld();
        say(c, "Accepting. Check with /tendrils status.");
        return 1;
    }

    private static int needsConfirm(CommandContext<CommandSourceStack> c, String warning) {
        c.getSource().sendFailure(Component.literal(warning + " Add 'confirm' to go ahead."));
        return 0;
    }

    private static void done(CommandContext<CommandSourceStack> c, Exception e, String text) {
        if (e == null) say(c, text);
        else c.getSource().sendFailure(Component.literal("Failed: " + e.getMessage()));
    }
}
