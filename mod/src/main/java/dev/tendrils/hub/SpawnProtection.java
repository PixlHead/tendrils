package dev.tendrils.hub;

import dev.tendrils.Config;
import dev.tendrils.Tendrils;
import dev.tendrils.rift.RiftContent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.EntityMobGriefingEvent;
import net.neoforged.neoforge.event.entity.living.LivingDestroyBlockEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.BonemealEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.PistonEvent;

/** Keeps the area around the hub's spawn as it is. Only operators in creative mode can change it. */
public final class SpawnProtection {
    /** Blocks that anyone may use at spawn. Using one can't change it for good. */
    private static final TagKey<Block> USABLE = TagKey.create(Registries.BLOCK,
            ResourceLocation.fromNamespaceAndPath(Tendrils.MOD_ID, "usable_at_spawn"));
    public static final String NO_PORTAL = "Spawn is protected. Open your portal further out.";
    private static final int PISTON_REACH = 13;      // a piston and the 12 blocks it can push

    private SpawnProtection() {}

    static void register(IEventBus bus) {
        EventPriority first = EventPriority.HIGHEST;
        bus.addListener(first, (BlockEvent.BreakEvent e) -> guard(e, e.getLevel(), e.getPos(), e.getPlayer()));
        bus.addListener(first, (BlockEvent.EntityPlaceEvent e) -> guard(e, e.getLevel(), e.getPos(), e.getEntity()));
        bus.addListener(first, (BlockEvent.BlockToolModificationEvent e) -> guard(e, e.getLevel(), e.getPos(), e.getPlayer()));
        bus.addListener(first, (BlockEvent.FluidPlaceBlockEvent e) -> guard(e, e.getLevel(), e.getPos(), null));
        bus.addListener(first, (BlockEvent.FarmlandTrampleEvent e) -> guard(e, e.getLevel(), e.getPos(), null));
        bus.addListener(first, (BonemealEvent e) -> guard(e, e.getLevel(), e.getPos(), e.getPlayer()));
        bus.addListener(first, (LivingDestroyBlockEvent e) -> guard(e, e.getEntity().level(), e.getPos(), e.getEntity()));
        bus.addListener(first, SpawnProtection::piston);
        bus.addListener((ExplosionEvent.Detonate e) -> e.getAffectedBlocks().removeIf(pos -> covers(e.getLevel(), pos)));
        bus.addListener((EntityMobGriefingEvent e) -> {
            if (covers(e.getEntity().level(), e.getEntity().blockPosition())) e.setCanGrief(false);
        });
        bus.addListener(first, SpawnProtection::useBlock);
        bus.addListener(first, (PlayerInteractEvent.LeftClickBlock e) -> guard(e, e.getLevel(), e.getPos(), e.getEntity()));
        // Item frames, paintings and armor stands are decoration too.
        bus.addListener(first, (AttackEntityEvent e) -> guardEntity(e, e.getTarget(), e.getEntity()));
        bus.addListener(first, (PlayerInteractEvent.EntityInteract e) -> guardEntity(e, e.getTarget(), e.getEntity()));
        bus.addListener(first, (PlayerInteractEvent.EntityInteractSpecific e) -> guardEntity(e, e.getTarget(), e.getEntity()));
    }

    /** True if the block is part of the protected spawn. */
    public static boolean covers(LevelAccessor level, BlockPos pos) {
        if (!(level instanceof Level l) || !HubWorld.isHubWorld(l)) return false;
        int radius = Config.SPAWN_RADIUS.get();
        return radius > 0 && Math.abs(pos.getX() - HubWorld.spawn().getX()) <= radius
                && Math.abs(pos.getZ() - HubWorld.spawn().getZ()) <= radius;
    }

    /** True if this entity may not change this block. Machines and fake players count as strangers. */
    public static boolean forbids(LevelAccessor level, BlockPos pos, Entity who) {
        if (!covers(level, pos)) return false;
        return !(who instanceof ServerPlayer p && p.isCreative() && p.server.getPlayerList().isOp(p.getGameProfile()));
    }

    /** For {@link dev.tendrils.mixin.ServerLevelMixin}. Buckets and spawn eggs ask this and send no event. */
    public static boolean forbidsUse(Level level, BlockPos pos, Player player) {
        if (!forbids(level, pos, player) || level.getBlockState(pos).is(USABLE)) return false;
        if (player.isHolding(RiftContent.RIFT_KEY.get())) HubWorld.tell(player, NO_PORTAL);
        return true;
    }

    private static void guard(ICancellableEvent event, LevelAccessor level, BlockPos pos, Entity who) {
        if (!forbids(level, pos, who)) return;
        event.setCanceled(true);
        HubWorld.tell(who, "Spawn is protected. You can build further out.");
    }

    private static void guardEntity(ICancellableEvent event, Entity target, Player player) {
        if (target instanceof LivingEntity && !(target instanceof net.minecraft.world.entity.decoration.ArmorStand)) return;
        if (forbids(target.level(), target.blockPosition(), player)) event.setCanceled(true);
    }

    private static void useBlock(PlayerInteractEvent.RightClickBlock e) {
        if (!forbids(e.getLevel(), e.getPos(), e.getEntity())) {
            // From just outside, a block can still be placed inside. EntityPlaceEvent stops that.
            return;
        }
        e.setUseItem(TriState.FALSE);
        if (!e.getLevel().getBlockState(e.getPos()).is(USABLE)) e.setUseBlock(TriState.FALSE);
    }

    private static void piston(PistonEvent.Pre e) {
        BlockPos base = e.getPos();
        if (covers(e.getLevel(), base)) return;      // it's part of the spawn's own design
        for (int i = 1; i <= PISTON_REACH; i++) {
            if (covers(e.getLevel(), base.relative(e.getDirection(), i))) e.setCanceled(true);
        }
    }
}
