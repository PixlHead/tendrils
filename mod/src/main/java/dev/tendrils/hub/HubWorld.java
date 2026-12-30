package dev.tendrils.hub;

import dev.tendrils.Tendrils;
import dev.tendrils.server.TendrilsServer;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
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
 * The hub is one barren world, with a small platform at spawn. Players can't leave it for
 * another dimension: only the proxy takes them elsewhere, through {@link dev.tendrils.rift.Portals}.
 * What the world is made of is in data/tendrils/worldgen.
 */
public final class HubWorld {
    private static final ResourceKey<NoiseGeneratorSettings> BARRENS = ResourceKey.create(Registries.NOISE_SETTINGS,
            ResourceLocation.fromNamespaceAndPath(Tendrils.MOD_ID, "barrens"));
    private static final int PLATFORM = 8;
    private static final int HEADROOM = 12;
    private static final int FOUNDATION = 12;
    private static final String WELCOMED = "tendrils_welcomed";

    private static final Map<UUID, Integer> lastTold = new HashMap<>();
    private static BlockPos spawn = new BlockPos(0, 65, 0);

    private HubWorld() {}

    public static boolean active() {
        TendrilsServer server = TendrilsServer.get();
        return server != null && server.settings().isHub();
    }

    /** The block that players stand in when they arrive. */
    public static BlockPos spawn() {
        return spawn;
    }

    public static boolean isHubWorld(Level level) {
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
        e.getSettings().setSpawn(flatPlace(level), 0);
        e.setCanceled(true);
    }

    /** The nearest place to 0, 0 that's flat enough to walk away from, and neither in a basin nor on a peak. */
    private static BlockPos flatPlace(ServerLevel level) {
        BlockPos best = new BlockPos(0, 65, 0);
        int bestSpread = Integer.MAX_VALUE;
        for (int ring = 0; ring <= 24; ring++) {
            for (int x = -ring; x <= ring; x++) {
                for (int z = -ring; z <= ring; z += Math.abs(x) == ring ? 1 : 2 * ring) {
                    int middle = height(level, x * 32, z * 32);
                    if (middle < 60 || middle > 110) continue;
                    int spread = spread(level, x * 32, z * 32, middle, bestSpread);
                    if (spread >= bestSpread) continue;
                    bestSpread = spread;
                    best = new BlockPos(x * 32, middle, z * 32);
                    if (spread <= 3) return best;
                }
            }
        }
        return best;
    }

    /** The difference between the highest and lowest point around here. Stops looking once it's too much: heights are slow. */
    private static int spread(ServerLevel level, int x, int z, int middle, int tooMuch) {
        int low = middle, high = middle;
        for (int reach : new int[] {2 * PLATFORM, PLATFORM}) {
            for (int[] side : new int[][] {{1, 1}, {-1, -1}, {1, -1}, {-1, 1}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int y = height(level, x + side[0] * reach, z + side[1] * reach);
                low = Math.min(low, y);
                high = Math.max(high, y);
                if (high - low >= tooMuch) return tooMuch;
            }
        }
        return high - low;
    }

    private static int height(ServerLevel level, int x, int z) {
        return level.getChunkSource().getGenerator().getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, level,
                level.getChunkSource().randomState());
    }

    private static void started(ServerStartedEvent e) {
        if (!active()) return;
        MinecraftServer server = e.getServer();
        ServerLevel level = server.overworld();
        if (!(level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator noise) || !noise.stable(BARRENS)) {
            Tendrils.LOGGER.error("The hub's world isn't the barren one. It was made by an older version, or without "
                    + "level-type=tendrils:hub. There's no Rift Ore in it, so players can't get home.");
        }
        Built platform = level.getDataStorage().computeIfAbsent(Built.FACTORY, "tendrils_hub");
        platform.buildOnce(level);
        spawn = platform.spawn;
        level.setDefaultSpawnPos(spawn, 0);
        Tendrils.LOGGER.info("The hub's spawn is at {} {} {}", spawn.getX(), spawn.getY(), spawn.getZ());
        level.getGameRules().getRule(GameRules.RULE_SPAWN_RADIUS).set(0, server);   // or players could start outside the protected part
    }

    /** Remembers where the platform was built, so a redesigned spawn isn't built over. */
    private static final class Built extends SavedData {
        static final Factory<Built> FACTORY = new Factory<>(Built::new, (tag, r) ->
                tag.contains("spawn") ? new Built(BlockPos.of(tag.getLong("spawn"))) : new Built());
        private BlockPos spawn;

        Built() {}

        Built(BlockPos spawn) {
            this.spawn = spawn;
        }

        void buildOnce(ServerLevel level) {
            if (spawn != null) return;
            spawn = level.getSharedSpawnPos();
            for (int x = -PLATFORM; x <= PLATFORM; x++) {
                for (int z = -PLATFORM; z <= PLATFORM; z++) {
                    BlockPos floor = spawn.offset(x, -1, z);
                    level.setBlock(floor, floor(x, z), Block.UPDATE_ALL);
                    for (int up = 1; up <= HEADROOM; up++) level.setBlock(floor.above(up), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    for (int down = 1; down <= FOUNDATION && !level.getBlockState(floor.below(down)).isSolid(); down++) {
                        level.setBlock(floor.below(down), Blocks.END_STONE.defaultBlockState(), Block.UPDATE_ALL);
                    }
                }
            }
            // What's left of an older place: a broken pillar on each corner, with a light that keeps monsters away.
            int[][] pillars = {{-1, -1, 5}, {1, -1, 3}, {1, 1, 4}, {-1, 1, 2}};
            for (int[] p : pillars) {
                BlockPos foot = spawn.offset(p[0] * PLATFORM, 0, p[1] * PLATFORM);
                for (int y = 0; y < p[2]; y++) level.setBlockAndUpdate(foot.above(y), Blocks.DEEPSLATE_BRICKS.defaultBlockState());
                level.setBlockAndUpdate(foot.above(p[2]), Blocks.SOUL_LANTERN.defaultBlockState());
            }
            setDirty();
        }

        private static BlockState floor(int x, int z) {
            if (x % 4 == 0 && z % 4 == 0 && Math.max(Math.abs(x), Math.abs(z)) < PLATFORM) return Blocks.SEA_LANTERN.defaultBlockState();
            return (Math.max(Math.abs(x), Math.abs(z)) == PLATFORM ? Blocks.POLISHED_DEEPSLATE : Blocks.END_STONE_BRICKS).defaultBlockState();
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            if (spawn != null) tag.putLong("spawn", spawn.asLong());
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
        tell(e.getEntity(), "You can't leave this world that way. Only a Rift Key opens the way to your own.");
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
            player.sendSystemMessage(Component.literal("Welcome to the barrens. Everyone shares this world, and little survives in it."));
            player.sendSystemMessage(Component.literal("Your own world is a portal away. Find Rift Ore in the deepslate far below, "
                    + "and make a Rift Key."));
            if (error == null && home.isEmpty()) {
                player.sendSystemMessage(Component.literal("The server owner still has to give you a world. Ask them before you open a portal."));
            }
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
        return new DimensionTransition(server.overworld(), spawn.getBottomCenter(), Vec3.ZERO, 0, 0, missingBed,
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
