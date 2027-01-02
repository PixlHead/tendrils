package dev.tendrils.rift;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Two blocks high. The lower one remembers whose home it leads to. {@link Portals} does the rest.
 *
 * Its hardness is that of bedrock, so that machines, area tools and other players can't break it.
 * Only {@link #getDestroyProgress} makes an exception, for the owner.
 */
final class HomePortalBlock extends BaseEntityBlock {
    private static final MapCodec<HomePortalBlock> CODEC = simpleCodec(HomePortalBlock::new);
    /** The same with any tool, and long enough that nobody does it by accident. */
    private static final float TICKS_TO_BREAK = 60;
    private static final VoxelShape ALONG_X = Block.box(0, 0, 6, 16, 16, 10);
    private static final VoxelShape ALONG_Z = Block.box(6, 0, 0, 10, 16, 16);

    HomePortalBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(BlockStateProperties.HORIZONTAL_AXIS, Direction.Axis.X)
                .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER));
    }

    @Override
    protected MapCodec<HomePortalBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_AXIS, BlockStateProperties.DOUBLE_BLOCK_HALF);
    }

    BlockState half(Direction.Axis axis, DoubleBlockHalf half) {
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_AXIS, axis)
                .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, half);
    }

    static boolean isLower(BlockState state) {
        return state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return isLower(state) ? new HomePortalEntity(pos, state) : null;
    }

    /** The entity of the portal that this half belongs to, or null. */
    static HomePortalEntity portal(BlockGetter level, BlockPos pos, BlockState state) {
        return level.getBlockEntity(isLower(state) ? pos : pos.below()) instanceof HomePortalEntity e ? e : null;
    }

    private static boolean owns(Player player, BlockGetter level, BlockPos pos, BlockState state) {
        HomePortalEntity portal = portal(level, pos, state);
        return portal != null && player.getUUID().equals(portal.owner());
    }

    /** Both the client and the server ask this, so the client has to know the owner too. */
    @Override
    protected float getDestroyProgress(BlockState state, Player player, BlockGetter level, BlockPos pos) {
        return owns(player, level, pos, state) ? 1 / TICKS_TO_BREAK : super.getDestroyProgress(state, player, level, pos);
    }

    @Override
    protected void attack(BlockState state, Level level, BlockPos pos, Player player) {
        if (player instanceof ServerPlayer && owns(player, level, pos, state)) {
            player.displayClientMessage(Component.literal("Hold to break your portal. You get the Rift Key back, locked to you."), true);
        }
    }

    /** Only here, and not whenever the block goes: something that moves blocks would duplicate the key. */
    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player,
                                       boolean willHarvest, FluidState fluid) {
        HomePortalEntity portal = portal(level, pos, state);      // it's gone afterwards
        boolean broken = super.onDestroyedByPlayer(state, level, pos, player, willHarvest, fluid);
        if (broken && portal != null && portal.owner() != null && level instanceof ServerLevel l) Portals.closed(l, portal);
        if (broken && portal != null && portal.owner() != null && player instanceof ServerPlayer p && !p.isCreative()) {
            Portals.returnKey(p, pos, new KeyOwner(portal.owner(), portal.ownerName()));
        }
        return broken;
    }

    /** If one half goes, the other one goes too. */
    @Override
    protected BlockState updateShape(BlockState state, Direction side, BlockState neighbor, LevelAccessor level,
                                     BlockPos pos, BlockPos neighborPos) {
        Direction other = isLower(state) ? Direction.UP : Direction.DOWN;
        return side == other && !neighbor.is(this) ? Blocks.AIR.defaultBlockState() : state;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.getMainHandItem().isEmpty()) return InteractionResult.PASS;      // it may be a charm
        if (player instanceof ServerPlayer p) Portals.describe(p, pos);
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(BlockStateProperties.HORIZONTAL_AXIS) == Direction.Axis.X ? ALONG_X : ALONG_Z;
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        level.addParticle(ParticleTypes.REVERSE_PORTAL, pos.getX() + random.nextDouble(), pos.getY() + random.nextDouble(),
                pos.getZ() + random.nextDouble(), (random.nextDouble() - 0.5) * 0.1, 0.03, (random.nextDouble() - 0.5) * 0.1);
    }
}
