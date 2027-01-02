package dev.tendrils.server;

import dev.tendrils.Settings;
import dev.tendrils.Tendrils;
import dev.tendrils.db.Database;
import dev.tendrils.db.JdbcLedger;
import dev.tendrils.homes.HomeStore;
import dev.tendrils.sync.PlayerSync;
import dev.tendrils.sync.SyncStore;
import dev.tendrils.transfer.Endpoint;
import dev.tendrils.transfer.TransferEngine;
import dev.tendrils.transfer.WorldLedger;
import dev.tendrils.version.Versions;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Everything Tendrils keeps while a hub or home is running. There's none in single player. */
public final class TendrilsServer {
    private static final int ONLINE_TICKS = 200;
    private static volatile TendrilsServer current;

    /** Work for the database thread. */
    public interface DbTask<T> {
        T run() throws Exception;
    }

    private final MinecraftServer minecraft;
    private final Settings settings;
    private final Versions versions;
    private final Database database;
    private final HomeStore homes;
    private final PlayerSync sync;
    private final ExecutorService dbThread;
    private final Queue<Runnable> mainTasks = new ConcurrentLinkedQueue<>();
    private final Map<String, Endpoint> endpoints = new ConcurrentHashMap<>();
    private LedgerFile file;
    private TransferEngine transfers;

    private TendrilsServer(MinecraftServer minecraft, Settings settings) {
        this.minecraft = minecraft;
        this.settings = settings;
        this.versions = new Versions(settings.packVersion(), Tendrils.version());
        this.database = new Database(settings.dbUrl(), settings.dbUser(), settings.dbPassword());
        this.homes = new HomeStore(database);
        this.sync = new PlayerSync(this, new SyncStore(database, settings.server()));
        this.dbThread = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "Tendrils database");
            t.setDaemon(true);
            return t;
        });
    }

    /** Null in single player, and before the server has started. */
    public static TendrilsServer get() {
        return current;
    }

    public static void register(IEventBus bus) {
        bus.addListener((ServerAboutToStartEvent e) -> {
            if (!e.getServer().isDedicatedServer() && !System.getenv().containsKey("TENDRILS_SERVER")) return;
            current = new TendrilsServer(e.getServer(), Settings.read(System.getenv()));
            Tendrils.LOGGER.info("Starting as {}", current.settings);
        });
        bus.addListener((ServerStartedEvent e) -> { if (current != null) current.started(); });
        bus.addListener((ServerTickEvent.Post e) -> { if (current != null) current.tick(); });
        bus.addListener((ServerStoppedEvent e) -> {
            if (current != null) current.stopped();
            current = null;
        });
        bus.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (current != null && e.getEntity() instanceof ServerPlayer p) current.joined(p);
        });
    }

    public MinecraftServer minecraft() {
        return minecraft;
    }

    public Settings settings() {
        return settings;
    }

    public Versions versions() {
        return versions;
    }

    /** Use it on the database thread only: see {@link #db}. */
    public HomeStore homes() {
        return homes;
    }

    public PlayerSync sync() {
        return sync;
    }

    /** Null until the server has started. */
    public TransferEngine transfers() {
        return transfers;
    }

    public WorldLedger ledger() {
        return file.world();
    }

    /** Sets what handles links whose name starts with the prefix. Call before or while the server starts. */
    public void handleLinks(String prefix, Endpoint endpoint) {
        endpoints.put(prefix, endpoint);
    }

    /** Runs work on the database thread, then gives the result to the main thread. */
    public <T> void db(DbTask<T> task, BiConsumer<T, Exception> then) {
        dbThread.execute(() -> {
            try {
                T result = task.run();
                mainTasks.add(() -> then.accept(result, null));
            } catch (Exception e) {
                mainTasks.add(() -> then.accept(null, e));
            }
        });
    }

    private void started() {
        file = minecraft.overworld().getDataStorage().computeIfAbsent(LedgerFile.factory(), LedgerFile.NAME);
        String instance = UUID.randomUUID().toString();
        transfers = new TransferEngine(settings.server(), file.world(), new JdbcLedger(database, settings.server(), instance),
                dbThread, mainTasks::add, this::endpoint, new TransferEngine.Listener() {
                    @Override
                    public void info(String message) {
                        Tendrils.LOGGER.info(message);
                    }

                    @Override
                    public void alert(String message) {
                        Tendrils.LOGGER.error(message);
                        for (ServerPlayer p : minecraft.getPlayerList().getPlayers()) {
                            if (minecraft.getPlayerList().isOp(p.getGameProfile())) p.sendSystemMessage(alertText(message));
                        }
                    }
                });
        file.onDisk(snapshot -> mainTasks.add(() -> transfers.savedToDisk(snapshot)));
        sync.started();
    }

    private Endpoint endpoint(String link) {
        for (var e : endpoints.entrySet()) if (link.startsWith(e.getKey())) return e.getValue();
        return null;
    }

    private void tick() {
        runMainTasks();
        if (transfers != null && minecraft.getTickCount() % 20 == 0) transfers.tick();
        if (minecraft.getTickCount() % ONLINE_TICKS == 0) reportOnline();
        sync.tick();
    }

    /** So that every server knows who is online. If it fails, the next one is soon. */
    private void reportOnline() {
        List<UUID> players = minecraft.getPlayerList().getPlayers().stream().map(ServerPlayer::getUUID).toList();
        if (!players.isEmpty()) db(() -> { homes.online(players); return null; }, (x, e) -> { });
    }

    private void runMainTasks() {
        // Only what's there now, so that a task that adds another can't hold up the tick.
        for (int i = mainTasks.size(); i > 0; i--) {
            Runnable task = mainTasks.poll();
            if (task != null) task.run();
        }
    }

    private void joined(ServerPlayer player) {
        UUID id = player.getUUID();
        String name = player.getGameProfile().getName();
        db(() -> {
            homes.seen(id, name);
            if (settings.isHub()) homes.visitOver(id);      // whoever is here has left the home they were in
            return null;
        }, (x, e) -> {
            if (e != null) Tendrils.LOGGER.warn("Could not record that {} joined: {}", name, e.toString());
        });
        if (transfers == null || !minecraft.getPlayerList().isOp(player.getGameProfile())) return;
        if (transfers.frozenReason() != null) player.sendSystemMessage(alertText("All links here are frozen: " + transfers.frozenReason()));
        transfers.frozenLinks().forEach((link, reason) -> player.sendSystemMessage(alertText("Link " + link + " is frozen: " + reason)));
    }

    private static Component alertText(String message) {
        return Component.literal("[Tendrils] " + message).withStyle(ChatFormatting.RED);
    }

    /** The world has been saved for the last time. Tell the database, but don't wait forever. */
    private void stopped() {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        sync.stopped();
        while (transfers != null && !(sync.idle() & transfers.idle()) && System.nanoTime() < end) {
            runMainTasks();
            transfers.reportIfReady();
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                break;
            }
        }
        dbThread.execute(database::close);
        dbThread.shutdown();
    }
}
