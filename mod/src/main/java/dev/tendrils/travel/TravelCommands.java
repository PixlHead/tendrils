package dev.tendrils.travel;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.RootCommandNode;
import dev.tendrils.Config;
import dev.tendrils.Settings;
import dev.tendrils.Tendrils;
import dev.tendrils.homes.HomeStore;
import dev.tendrils.power.PowerLink;
import dev.tendrils.server.TendrilsServer;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * /home, /visit and /hub. They work the same on every server.
 *
 * /home itself only takes operators anywhere. Everyone else has to earn the way: see
 * {@link dev.tendrils.rift.Portals}.
 */
public final class TravelCommands {
    private TravelCommands() {}

    /** Something to tell the player instead of doing what they asked. */
    private static final class Refusal extends Exception {
        Refusal(String message) {
            super(message);
        }
    }

    private interface Task {
        Runnable run(TendrilsServer server, ServerPlayer player) throws Exception;
    }

    /** Must run after other mods have registered theirs. FTB Essentials has a /home too. */
    public static void register(RegisterCommandsEvent event) {
        // In single player, leave other mods' /home alone.
        if (event.getCommandSelection() == Commands.CommandSelection.INTEGRATED) return;
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();
        takeOver(d, literal("home").executes(c -> run(c, TravelCommands::goHome))
                .then(literal("invite").then(player().executes(c -> run(c, invite(name(c))))))
                .then(literal("trust").then(player().executes(c -> run(c, trust(name(c))))))
                .then(literal("untrust").then(player().executes(c -> run(c, untrust(name(c))))))
                .then(literal("guests").executes(c -> run(c, TravelCommands::guests)))
                .then(literal("power").executes(c -> run(c, (server, player) ->
                        () -> PowerLink.describe(player.getUUID()).forEach(line -> say(player, line)))))
                .then(literal("spot").executes(c -> run(c, TravelCommands::spot))));
        takeOver(d, literal("visit").then(player().executes(c -> run(c, visit(name(c))))));
        takeOver(d, literal("hub").executes(c -> run(c, (server, player) -> {
            if (server.settings().isHub()) throw new Refusal("You're already in the hub.");
            return () -> ProxyLink.connect(player, Settings.HUB);
        })));
    }

    private static Runnable goHome(TendrilsServer server, ServerPlayer player) throws Exception {
        String home = homeOf(server, player);
        if (home.equals(server.settings().server())) throw new Refusal("You're already home.");
        return () -> {
            if (server.minecraft().getPlayerList().isOp(player.getGameProfile())) ProxyLink.connect(player, home);
            else say(player, "The only way home is through a portal in the shared world. Make a Rift Key to open one.");
        };
    }

    private static Task visit(String name) {
        return (server, player) -> {
            HomeStore.Player owner = find(server, name);
            String home = server.homes().homeOf(owner.id())
                    .orElseThrow(() -> new Refusal(owner.name() + " doesn't have a home yet."));
            if (home.equals(server.settings().server())) throw new Refusal("You're already there.");
            // The home checks again. This is only to say no without a loading screen.
            if (!server.homes().mayVisit(owner.id(), player.getUUID())) {
                throw new Refusal("You need an invitation from " + owner.name() + ".");
            }
            // Or two friends could skip the work by living in each other's worlds.
            if (!server.homes().hasPortal(owner.id())) {
                throw new Refusal(owner.name() + " hasn't opened a portal to their world yet.");
            }
            return () -> ProxyLink.connect(player, home);
        };
    }

    private static Task invite(String name) {
        return (server, player) -> {
            homeOf(server, player);
            HomeStore.Player guest = findOther(server, player, name);
            int minutes = Config.INVITE_MINUTES.get();
            server.homes().invite(player.getUUID(), guest.id(), minutes);
            return () -> {
                say(player, "Invited " + guest.name() + " for " + minutes + " minutes.");
                tellGuest(player, guest, "invited you to their home. Type /visit " + player.getGameProfile().getName());
            };
        };
    }

    private static Task trust(String name) {
        return (server, player) -> {
            homeOf(server, player);
            HomeStore.Player guest = findOther(server, player, name);
            server.homes().trust(player.getUUID(), guest.id());
            return () -> {
                say(player, guest.name() + " can now visit you at any time, also when you're away.");
                tellGuest(player, guest, "trusts you with their home. Type /visit " + player.getGameProfile().getName());
            };
        };
    }

    private static Task untrust(String name) {
        return (server, player) -> {
            HomeStore.Player guest = findOther(server, player, name);
            boolean had = server.homes().untrust(player.getUUID(), guest.id());
            return () -> {
                say(player, had ? guest.name() + " can't visit you anymore." : guest.name() + " wasn't a guest.");
                // If they're in another home, or this isn't that home, its own regular check does this.
                ServerPlayer here = server.minecraft().getPlayerList().getPlayer(guest.id());
                if (here != null && HomeWorld.active() && HomeWorld.isOwner(player)) HomeWorld.recheck(here);
            };
        };
    }

    private static Runnable guests(TendrilsServer server, ServerPlayer player) throws Exception {
        Map<HomeStore.Player, Long> guests = server.homes().guests(player.getUUID());
        return () -> {
            if (guests.isEmpty()) say(player, "Nobody can visit you yet. Use /home invite or /home trust.");
            guests.forEach((g, minutes) -> say(player, g.name() + (minutes < 0 ? ": trusted" : ": invited, " + minutes + " min left")));
        };
    }

    private static Runnable spot(TendrilsServer server, ServerPlayer player) throws Exception {
        if (!homeOf(server, player).equals(server.settings().server())) throw new Refusal("Go to your own home first.");
        return () -> {
            HomeWorld.setVisitorSpot(player);
            say(player, "Visitors will arrive here.");
        };
    }

    // ---- helpers ----

    private static String homeOf(TendrilsServer server, ServerPlayer player) throws Exception {
        return server.homes().homeOf(player.getUUID())
                .orElseThrow(() -> new Refusal("You don't have your own world yet. Ask the server owner for one."));
    }

    private static HomeStore.Player find(TendrilsServer server, String name) throws Exception {
        return server.homes().find(name).orElseThrow(() -> new Refusal("Nobody called " + name + " has played here."));
    }

    private static HomeStore.Player findOther(TendrilsServer server, ServerPlayer player, String name) throws Exception {
        HomeStore.Player other = find(server, name);
        if (other.id().equals(player.getUUID())) throw new Refusal("That's you.");
        return other;
    }

    private static void tellGuest(ServerPlayer owner, HomeStore.Player guest, String text) {
        ProxyLink.tell(owner, guest.name(), owner.getGameProfile().getName() + " " + text);
    }

    private static void say(ServerPlayer player, String text) {
        player.sendSystemMessage(Component.literal(text));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> player() {
        return argument("player", StringArgumentType.word()).suggests((c, builder) ->
                SharedSuggestionProvider.suggest(c.getSource().getOnlinePlayerNames(), builder));
    }

    private static String name(CommandContext<CommandSourceStack> c) {
        return StringArgumentType.getString(c, "player");
    }

    /** Does the database part on its own thread, and the rest on the main thread. */
    private static int run(CommandContext<CommandSourceStack> c, Task task) throws CommandSyntaxException {
        ServerPlayer player = c.getSource().getPlayerOrException();
        TendrilsServer server = TendrilsServer.get();
        if (server == null) {
            say(player, "This only works on a Tendrils server.");
            return 0;
        }
        server.db(() -> task.run(server, player), (action, error) -> {
            if (player.hasDisconnected()) return;
            if (error == null) {
                action.run();
            } else if (error instanceof Refusal) {
                c.getSource().sendFailure(Component.literal(error.getMessage()));
            } else {
                Tendrils.LOGGER.warn("A command from {} failed: {}", player.getGameProfile().getName(), error.toString());
                c.getSource().sendFailure(Component.literal("That didn't work: the database can't be reached. Try again in a minute."));
            }
        });
        return 1;
    }

    /**
     * Registers a command, even if another mod already has one with the same name. The other
     * mod's subcommands keep working, but its permission rules must not hide ours: without
     * /home there'd be no way home.
     */
    private static void takeOver(CommandDispatcher<CommandSourceStack> d, LiteralArgumentBuilder<CommandSourceStack> ours) {
        RootCommandNode<CommandSourceStack> root = d.getRoot();
        CommandNode<CommandSourceStack> theirs = root.getChild(ours.getLiteral());
        if (theirs != null) {
            CommandNode<CommandSourceStack> built = ours.build();
            for (CommandNode<CommandSourceStack> child : theirs.getChildren()) {
                if (built.getChild(child.getName()) == null) ours.then(child);
            }
            try {
                for (String map : new String[] {"children", "literals"}) {
                    Field field = CommandNode.class.getDeclaredField(map);
                    field.setAccessible(true);
                    ((Map<?, ?>) field.get(root)).remove(ours.getLiteral());
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                Tendrils.LOGGER.error("Another mod also has /{}, and it couldn't be replaced", ours.getLiteral(), e);
            }
        }
        d.register(ours);
    }
}
