package dev.tendrils.hub;

import dev.tendrils.Tendrils;
import dev.tendrils.server.TendrilsServer;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerRespawnPositionEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * The hub is one empty world with a spawn platform. Players can't leave it for another
 * dimension: only the proxy takes them elsewhere.
 */
public final class HubWorld {
    public static final BlockPos SPAWN = new BlockPos(0, 65, 0);
    private static final int PLATFORM = 12;
    private static final String WELCOMED = "tendrils_welcomed";

    private static final Map<UUID, Integer> lastTold = new HashMap<>();

    private HubWorld() {}

    public static boolean active() {
        TendrilsServer server = TendrilsServer.get();
        return server != null && server.settings().isHub();
    }

    static boolean isHubWorld(Level level) {
        return !level.isClientSide() && level.dimension() == Level.OVERWORLD && active();
    }

    public static void register(IEventBus bus) {
        bus.addListener(HubWorld::chooseSpawn);
        bus.addListener(HubWorld::started);
        // First, so that nothing else reacts to a trip that isn't going to happen.
        bus.addListener(EventPriority.HIGHEST, HubWorld::travel);
        bus.addListener(HubWorld::portal);
        bus.addListener(EventPriority.LOWEST, HubWorld::respawn);
        bus.addListener(HubWorld::joined);
        bus.addListener(HubWorld::tick);
        SpawnProtection.register(bus);
    }

    // ---- the world ----

    private static void chooseSpawn(LevelEvent.CreateSpawnPosition e) {
        if (!(e.getLevel() instanceof ServerLevel level) || !isHubWorld(level)) return;
        e.getSettings().setSpawn(SPAWN, 0);
        e.setCanceled(true);
    }

    private static void started(ServerStartedEvent e) {
        if (!active()) return;
        MinecraftServer server = e.getServer();
        ServerLevel level = server.overworld();
        if (!(level.getChunkSource().getGenerator() instanceof FlatLevelSource flat)
                || !flat.settings().getLayersInfo().isEmpty()) {
            Tendrils.LOGGER.error("The hub's world isn't empty. It was made before Tendrils, or without "
                    + "level-type=tendrils:hub. Spawn protection and the way out of the hub work, but there's terrain.");
        }
        level.setDefaultSpawnPos(SPAWN, 0);
        level.getGameRules().getRule(GameRules.RULE_SPAWN_RADIUS).set(0, server);   // or players could start over the void
        level.getDataStorage().computeIfAbsent(Built.FACTORY, "tendrils_hub").buildOnce(level);
    }

    /** Remembers that the platform was built, so a redesigned spawn isn't built over. */
    private static final class Built extends SavedData {
        static final Factory<Built> FACTORY = new Factory<>(() -> new Built(false), (tag, r) -> new Built(tag.getBoolean("built")));
        private boolean built;

        Built(boolean built) {
            this.built = built;
        }

        void buildOnce(ServerLevel level) {
            if (built) return;
            for (BlockPos pos : BlockPos.betweenClosed(SPAWN.offset(-PLATFORM, -1, -PLATFORM), SPAWN.offset(PLATFORM, -1, PLATFORM))) {
                int edge = Math.max(Math.abs(pos.getX()), Math.abs(pos.getZ()));
                BlockState block = pos.getX() % 6 == 0 && pos.getZ() % 6 == 0 ? Blocks.SEA_LANTERN.defaultBlockState()
                        : edge == PLATFORM ? Blocks.POLISHED_DEEPSLATE.defaultBlockState() : Blocks.SMOOTH_STONE.defaultBlockState();
                if (level.isEmptyBlock(pos)) level.setBlockAndUpdate(pos, block);
            }
            built = true;
            setDirty();
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.putBoolean("built", built);
            return tag;
        }
    }

    // ---- no way out ----

    /** True if this is a dimension of the hub that nothing may enter. */
    public static boolean forbids(ServerLevel level) {
        return active() && level.dimension() != Level.OVERWORLD;
    }

    private static void travel(EntityTravelToDimensionEvent e) {
        if (!active() || e.getDimension() == Level.OVERWORLD || e.getEntity().level().isClientSide()) return;
        e.setCanceled(true);
        tell(e.getEntity(), "You can't leave the hub this way. Use /home or /visit.");
    }

    private static void portal(BlockEvent.PortalSpawnEvent e) {
        if (e.getLevel() instanceof Level level && isHubWorld(level)) e.setCanceled(true);
    }

    private static void respawn(PlayerRespawnPositionEvent e) {
        if (!active() || !(e.getEntity() instanceof ServerPlayer player)) return;
        DimensionTransition to = e.getDimensionTransition();
        boolean hasBed = player.getRespawnPosition() != null && !to.missingRespawnBlock();
        if (to.newLevel().dimension() == Level.OVERWORLD && hasBed) return;
        e.setDimensionTransition(toSpawn(player.server, to.missingRespawnBlock()));
    }

    private static void joined(PlayerEvent.PlayerLoggedInEvent e) {
        if (!active() || !(e.getEntity() instanceof ServerPlayer player)) return;
        CompoundTag kept = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        if (!kept.getBoolean(WELCOMED)) {
            kept.putBoolean(WELCOMED, true);
            player.getPersistentData().put(Player.PERSISTED_NBT_TAG, kept);
            sendToSpawn(player);
            welcome(player);
        }
    }

    private static void welcome(ServerPlayer player) {
        TendrilsServer server = TendrilsServer.get();
        UUID id = player.getUUID();
        server.db(() -> server.homes().homeOf(id), (home, error) -> {
            if (player.hasDisconnected()) return;
            player.sendSystemMessage(Component.literal("Welcome to the hub. Everyone shares this place."));
            if (error != null) return;
            player.sendSystemMessage(Component.literal(home.isPresent()
                    ? "You have your own world. Type /home to go there."
                    : "You don't have your own world yet. Ask the server owner for one."));
        });
    }

    /** Catches what the events can't: mods that move players their own way, old saves, and falls. */
    private static void tick(ServerTickEvent.Post e) {
        if (!active()) return;
        for (ServerPlayer player : e.getServer().getPlayerList().getPlayers()) {
            boolean outside = player.level().dimension() != Level.OVERWORLD;
            boolean fell = player.getY() < player.level().getMinBuildHeight() - 16;
            if (!player.isAlive() || !(outside || fell)) continue;
            if (outside) {
                Tendrils.LOGGER.warn("{} got from the hub into {}. Sending them back.",
                        player.getGameProfile().getName(), player.level().dimension().location());
            }
            sendToSpawn(player);
        }
    }

    public static void sendToSpawn(ServerPlayer player) {
        player.stopRiding();
        player.changeDimension(toSpawn(player.server, false));
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
    }

    private static DimensionTransition toSpawn(MinecraftServer server, boolean missingBed) {
        return new DimensionTransition(server.overworld(), SPAWN.getBottomCenter(), Vec3.ZERO, 0, 0, missingBed,
                DimensionTransition.DO_NOTHING);
    }

    /** Standing in a portal would repeat this every tick. */
    static void tell(Entity entity, String text) {
        if (!(entity instanceof ServerPlayer player)) return;
        int now = player.server.getTickCount();
        Integer last = lastTold.put(player.getUUID(), now);
        if (last != null && now - last < 60 && now >= last) {
            lastTold.put(player.getUUID(), last);
            return;
        }
        player.displayClientMessage(Component.literal(text), true);
        player.sendSystemMessage(Component.literal(text));
    }
}
