package dev.tendrils.proxy;

import com.google.inject.Inject;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.PlayerChooseInitialServerEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.configuration.PlayerEnteredConfigurationEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.network.ProtocolState;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.player.TabList;
import com.velocitypowered.api.proxy.player.TabListEntry;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

/**
 * Makes the worlds feel like one server, where only the proxy knows enough to do it:
 * - Whoever joins starts where they logged out. Homes still decide for themselves who may come in: if a home
 *   refuses, or isn't running, the player joins the hub instead.
 * - The player list shows everyone, in every world.
 * - Everyone hears when someone joins or leaves the network. The servers don't say it any more.
 *
 * It also removes Velocity's /server command, which lets anyone try to enter any home. Players use
 * portals instead, which ask first. Nothing here listens to what a player's game sends. ci/unit.py builds this.
 */
public final class TendrilsProxy {
    /**
     * A home may take 20 seconds to refuse someone, and so may the hub. A player's game gives up after 30 without
     * news. So whoever was refused after this long isn't sent on, but reads why.
     */
    private static final long PATIENCE = Duration.ofSeconds(8).toNanos();
    /** A home that never answered in this time hangs. Then they can join the hub next time. */
    private static final long HANGS = Duration.ofSeconds(25).toNanos();
    private static final Component NOT_RUNNING = Component.text("The one you were in isn't running.");
    private static final Duration LIST_EVERY = Duration.ofMillis(500);
    private static final int PING_EVERY = 20;      // times the list is looked at

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path file;
    /** The server that each player was on last. */
    private final Properties last = new Properties();
    /** Who has got into a world since they joined. */
    private final Set<UUID> online = new HashSet<>();
    /** Who is being sent back to a home, and since when, until it lets them in. */
    private final Map<UUID, Long> returning = new HashMap<>();
    /** Who joins the hub, because the home they were in isn't running. */
    private final Set<UUID> notRunning = new HashSet<>();
    private int rounds;

    @Inject
    public TendrilsProxy(ProxyServer proxy, Logger logger, @DataDirectory Path folder) {
        this.proxy = proxy;
        this.logger = logger;
        this.file = folder.resolve("last-worlds.properties");
    }

    @Subscribe
    public void start(ProxyInitializeEvent event) {
        proxy.getCommandManager().unregister("server");
        logger.info("Removed the /server command.");
        load();
        proxy.getScheduler().buildTask(this, this::fillLists).repeat(LIST_EVERY).schedule();
    }

    // ---- where players start ----

    @Subscribe
    public synchronized EventTask choose(PlayerChooseInitialServerEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        Optional<RegisteredServer> there = Optional.ofNullable(last.getProperty(id.toString())).flatMap(proxy::getServer);
        if (there.isEmpty() || there.equals(event.getInitialServer())) return null;
        // While a server starts, it takes connections, but lets them wait. It only answers this when it's done.
        return EventTask.resumeWhenComplete(there.get().ping().orTimeout(5, TimeUnit.SECONDS).handle((pong, error) -> {
            synchronized (this) {
                if (error != null) {
                    notRunning.add(id);
                } else {
                    returning.put(id, System.nanoTime());
                    event.setInitialServer(there.get());
                }
            }
            return null;
        }));
    }

    /** The home has let them in, and their game has started to load it. */
    @Subscribe
    public synchronized void loading(PlayerEnteredConfigurationEvent event) {
        returning.remove(event.player().getUniqueId());
    }

    /** They couldn't go back. Velocity tries the hub next, because that's all there is in "try". */
    @Subscribe
    public synchronized void refused(KickedFromServerEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        // If there's nowhere else to go, it was the hub that refused them, and Velocity shows why.
        if (online.contains(id) || !(event.getResult() instanceof KickedFromServerEvent.RedirectPlayer next)) return;
        Long since = returning.remove(id);
        Optional<Component> reason = event.getServerKickReason();
        if (since == null || reason.isPresent() && System.nanoTime() - since > PATIENCE) {
            // Once their game has started to load a world, it can't start with another one.
            event.setResult(KickedFromServerEvent.DisconnectPlayer.create(reason.orElse(Component.text("That world has stopped. Join again."))));
        } else {
            event.setResult(KickedFromServerEvent.RedirectPlayer.create(next.getServer(), inHub(reason.orElse(NOT_RUNNING))));
        }
    }

    private static Component inHub(Component why) {
        return Component.text("You're in the shared world now. ").append(why);
    }

    private void load() {
        if (!Files.exists(file)) return;
        try (InputStream in = Files.newInputStream(file)) {
            last.load(in);
        } catch (IOException | IllegalArgumentException e) {
            logger.error("Can't read where players were last. They'll join the hub", e);
        }
    }

    /** In one step, so that a crash leaves either the old file or the new one. */
    private void save() {
        Path part = file.resolveSibling(file.getFileName() + ".part");
        try {
            Files.createDirectories(file.getParent());
            try (OutputStream out = Files.newOutputStream(part)) {
                last.store(out, "The world each player was in last");
            }
            Files.move(part, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            logger.error("Can't save where players are. After a restart, they may start somewhere else", e);
        }
    }

    // ---- who is here ----

    @Subscribe
    public synchronized void arrived(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        // Events can come late. Then they've left already.
        if (!player.isActive() || player.getCurrentServer().isEmpty()) return;
        String server = player.getCurrentServer().get().getServerInfo().getName();
        if (!server.equals(last.setProperty(id.toString(), server))) save();
        if (online.add(id)) tellOthers(player, "multiplayer.player.joined");
        if (notRunning.remove(id)) player.sendMessage(inHub(NOT_RUNNING));
    }

    @Subscribe
    public synchronized void left(DisconnectEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        notRunning.remove(id);
        Long since = returning.remove(id);
        if (since != null && System.nanoTime() - since > HANGS && last.remove(id.toString()) != null) save();
        if (!online.remove(id)) return;
        for (Player other : proxy.getAllPlayers()) other.getTabList().removeEntry(id);
        tellOthers(player, "multiplayer.player.left");
    }

    /** In everyone's own language, like Minecraft's own message. */
    private void tellOthers(Player player, String message) {
        Component text = Component.translatable(message, NamedTextColor.YELLOW, Component.text(player.getUsername()));
        for (Player other : proxy.getAllPlayers()) {
            if (online.contains(other.getUniqueId()) && !other.getUniqueId().equals(player.getUniqueId())) other.sendMessage(text);
        }
    }

    /**
     * Each server fills the list with its own players, and takes them out when they leave it. This adds the others.
     * It looks again and again, because nothing tells us when a server took someone out.
     */
    private synchronized void fillLists() {
        boolean pings = rounds++ % PING_EVERY == 0;
        for (Player viewer : proxy.getAllPlayers()) {
            if (!online.contains(viewer.getUniqueId()) || viewer.getProtocolState() != ProtocolState.PLAY) continue;
            TabList list = viewer.getTabList();
            for (Player player : proxy.getAllPlayers()) {
                UUID id = player.getUniqueId();
                if (!online.contains(id)) continue;
                if (!list.containsEntry(id)) list.addEntry(entry(list, player));
                else if (pings && !server(viewer).equals(server(player))) list.getEntry(id).ifPresent(e -> e.setLatency((int) player.getPing()));
            }
        }
    }

    private static Optional<ServerInfo> server(Player player) {
        return player.getCurrentServer().map(s -> s.getServerInfo());
    }

    /** How a player's own server shows them to themselves. */
    private static TabListEntry entry(TabList list, Player player) {
        Optional<TabListEntry> own = player.getTabList().getEntry(player.getUniqueId());
        return TabListEntry.builder().tabList(list).profile(player.getGameProfile()).latency((int) player.getPing())
                .gameMode(own.map(TabListEntry::getGameMode).filter(mode -> mode >= 0).orElse(0))
                .displayName(own.flatMap(TabListEntry::getDisplayNameComponent).orElse(null)).build();
    }
}
