package dev.tendrils.rift;

import dev.tendrils.Tendrils;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DropExperienceBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * The blocks and items for getting home: ore, shard, key, charm and portal. Their names are saved into
 * worlds, so never change them.
 *
 * The ore only generates in the hub's biome. It's in none of the common ore tags on purpose:
 * machines that make ores out of nothing go by those tags.
 */
public final class RiftContent {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Tendrils.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Tendrils.MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Tendrils.MOD_ID);
    private static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, Tendrils.MOD_ID);

    public static final DeferredBlock<Block> RIFT_ORE = BLOCKS.register("rift_ore", () ->
            new DropExperienceBlock(UniformInt.of(3, 7), BlockBehaviour.Properties.of().mapColor(MapColor.DEEPSLATE)
                    .strength(4.5F, 3F).requiresCorrectToolForDrops().sound(SoundType.DEEPSLATE).lightLevel(s -> 3)));

    /** Only its owner can break it, because it cost them an evening. See {@link HomePortalBlock}. */
    public static final DeferredBlock<HomePortalBlock> HOME_PORTAL = BLOCKS.register("home_portal", () ->
            new HomePortalBlock(BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_CYAN).strength(-1F, 3_600_000F)
                    .noCollission().noOcclusion().noLootTable().lightLevel(s -> 11).sound(SoundType.GLASS)
                    .pushReaction(PushReaction.BLOCK).isValidSpawn((state, level, pos, type) -> false)));

    public static final DeferredItem<BlockItem> RIFT_ORE_ITEM = ITEMS.registerSimpleBlockItem(RIFT_ORE);
    public static final DeferredItem<Item> RIFT_SHARD = ITEMS.register("rift_shard", () ->
            new DescribedItem(new Item.Properties().rarity(Rarity.UNCOMMON).fireResistant()));
    public static final DeferredItem<RiftKeyItem> RIFT_KEY = ITEMS.register("rift_key", () ->
            new RiftKeyItem(new Item.Properties().rarity(Rarity.RARE).stacksTo(1).fireResistant()));

    public static final DeferredItem<RiftCharmItem> RIFT_CHARM = ITEMS.register("rift_charm", () ->
            new RiftCharmItem(new Item.Properties().rarity(Rarity.UNCOMMON).stacksTo(1).fireResistant()));
    static final DeferredHolder<DataComponentType<?>, DataComponentType<Attuned>> ATTUNED = COMPONENTS.registerComponentType(
            "attuned", b -> b.persistent(Attuned.CODEC).networkSynchronized(Attuned.STREAM_CODEC));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<HomePortalEntity>> PORTAL_ENTITY =
            BLOCK_ENTITIES.register("home_portal", () ->
                    BlockEntityType.Builder.of(HomePortalEntity::new, HOME_PORTAL.get()).build(null));

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<KeyOwner>> KEY_OWNER =
            COMPONENTS.registerComponentType("key_owner", b ->
                    b.persistent(KeyOwner.CODEC).networkSynchronized(KeyOwner.STREAM_CODEC));

    private RiftContent() {}

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        COMPONENTS.register(modBus);
        modBus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.NATURAL_BLOCKS) e.accept(RIFT_ORE_ITEM);
            if (e.getTabKey() == CreativeModeTabs.INGREDIENTS) e.accept(RIFT_SHARD);
            if (e.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
                e.accept(RIFT_KEY);
                e.accept(RIFT_CHARM);
            }
        });
    }
}
