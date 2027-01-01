package dev.tendrils.ci;

import com.google.gson.JsonObject;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.commands.arguments.item.ItemArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.EntityCapability;
import net.neoforged.neoforge.items.IItemHandler;

/** Counts a player's items, and moves some between them and a chest like a player would, in one tick. */
final class TestItems {
    private TestItems() {}

    static LiteralArgumentBuilder<CommandSourceStack> bag() {
        return Commands.literal("bag").then(Commands.argument("player", EntityArgument.player()).executes(c -> {
            System.out.println("CITEST bag " + describe(EntityArgument.getPlayer(c, "player")));
            return 1;
        }));
    }

    static LiteralArgumentBuilder<CommandSourceStack> count(CommandBuildContext context) {
        return Commands.literal("count").then(Commands.argument("chest", BlockPosArgument.blockPos())
                .then(Commands.argument("item", ItemArgument.item(context)).executes(c -> {
                    Container chest = HopperBlockEntity.getContainerAt(c.getSource().getLevel(), BlockPosArgument.getBlockPos(c, "chest"));
                    System.out.println("CITEST count " + (chest == null ? 0 : chest.countItem(ItemArgument.getItem(c, "item").getItem())));
                    return 1;
                })));
    }

    static LiteralArgumentBuilder<CommandSourceStack> move(CommandBuildContext context) {
        var item = Commands.argument("item", ItemArgument.item(context));
        for (String way : new String[] {"in", "out"}) {
            item.then(Commands.literal(way).executes(c -> {
                ServerPlayer player = EntityArgument.getPlayer(c, "player");
                BlockPos pos = BlockPosArgument.getBlockPos(c, "chest");
                Container chest = HopperBlockEntity.getContainerAt(player.level(), pos);
                Item what = ItemArgument.getItem(c, "item").getItem();
                boolean in = way.equals("in");
                System.out.println("CITEST moved " + move(in ? player.getInventory() : chest, in ? chest : player.getInventory(), what));
                return 1;
            }));
        }
        return Commands.literal("move").then(Commands.argument("player", EntityArgument.player())
                .then(Commands.argument("chest", BlockPosArgument.blockPos()).then(item)));
    }

    /** Puts 64 iron into everything the player carries that keeps its contents somewhere else. */
    static LiteralArgumentBuilder<CommandSourceStack> fill() {
        return Commands.literal("fill").then(Commands.argument("player", EntityArgument.player()).executes(c -> {
            ServerPlayer player = EntityArgument.getPlayer(c, "player");
            for (ItemStack s : player.getInventory().items) {
                IItemHandler handler = s.getCapability(Capabilities.ItemHandler.ITEM);
                if (handler != null) handler.insertItem(0, new ItemStack(Items.IRON_INGOT, 64), false);
                else if (isDisk(s)) TestDisk.insert(player.level(), s, 64);
                else if (TestStorage.is(s)) TestStorage.set(s, 64);
            }
            return 1;
        }));
    }

    /** Takes everything out of the player's bags again. */
    static LiteralArgumentBuilder<CommandSourceStack> empty() {
        return Commands.literal("empty").then(Commands.argument("player", EntityArgument.player()).executes(c -> {
            for (ItemStack s : EntityArgument.getPlayer(c, "player").getInventory().items) {
                IItemHandler handler = s.getCapability(Capabilities.ItemHandler.ITEM);
                if (handler != null) for (int i = 0; i < handler.getSlots(); i++) handler.extractItem(i, 64, false);
                else if (TestStorage.is(s)) TestStorage.set(s, 0);
            }
            return 1;
        }));
    }

    /** What's in there now. */
    static LiteralArgumentBuilder<CommandSourceStack> inside() {
        return Commands.literal("inside").then(Commands.argument("player", EntityArgument.player()).executes(c -> {
            ServerPlayer player = EntityArgument.getPlayer(c, "player");
            JsonObject o = new JsonObject();
            for (int i = 0; i < player.getInventory().items.size(); i++) {
                ItemStack s = player.getInventory().items.get(i);
                IItemHandler handler = s.getCapability(Capabilities.ItemHandler.ITEM);
                long count = 0;
                if (handler != null) for (int j = 0; j < handler.getSlots(); j++) count += handler.getStackInSlot(j).getCount();
                else if (isDisk(s)) count = TestDisk.stored(player.level(), s);
                else if (TestStorage.is(s)) count = TestStorage.get(s);
                else continue;
                o.addProperty(BuiltInRegistries.ITEM.getKey(s.getItem()).toString(), count);
            }
            // Curios offers everything a player wears like this. Nobody has it without Curios.
            IItemHandler worn = player.getCapability(EntityCapability.createVoid(ResourceLocation.parse("curios:item_handler"), IItemHandler.class));
            for (int i = 0; worn != null && i < worn.getSlots(); i++) {
                ItemStack s = worn.getStackInSlot(i);
                IItemHandler handler = s.getCapability(Capabilities.ItemHandler.ITEM);
                long count = 0;
                for (int j = 0; handler != null && j < handler.getSlots(); j++) count += handler.getStackInSlot(j).getCount();
                if (handler != null) o.addProperty("worn " + BuiltInRegistries.ITEM.getKey(s.getItem()), count);
            }
            System.out.println("CITEST inside " + o);
            return 1;
        }));
    }

    private static boolean isDisk(ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).toString().equals("refinedstorage:1k_storage_disk");
    }

    private static int move(Container from, Container to, Item item) {
        int moved = 0;
        for (int i = 0; i < from.getContainerSize(); i++) {
            if (!from.getItem(i).is(item)) continue;
            for (int j = 0; j < to.getContainerSize(); j++) {
                if (!to.getItem(j).isEmpty()) continue;
                ItemStack stack = from.removeItemNoUpdate(i);
                moved += stack.getCount();
                to.setItem(j, stack);
                break;
            }
        }
        from.setChanged();
        to.setChanged();
        return moved;
    }

    /** The hash covers every slot with all its data, and the total counts each kind of item. */
    private static JsonObject describe(ServerPlayer player) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        CompoundTag all = player.saveWithoutId(new CompoundTag());
        CompoundTag items = new CompoundTag();
        for (String key : new String[] {"Inventory", "EnderItems"}) items.put(key, all.get(key));
        Tag curios = all.getCompound("neoforge:attachments").get("curios:inventory");
        if (curios != null) items.put("curios", curios);
        Map<String, Integer> total = new TreeMap<>();
        for (Container c : new Container[] {player.getInventory(), player.getEnderChestInventory()}) {
            for (int i = 0; i < c.getContainerSize(); i++) {
                ItemStack s = c.getItem(i);
                if (!s.isEmpty()) total.merge(BuiltInRegistries.ITEM.getKey(s.getItem()).toString(), s.getCount(), Integer::sum);
            }
        }
        JsonObject o = new JsonObject();
        JsonObject t = new JsonObject();
        total.forEach(t::addProperty);
        o.add("total", t);
        o.addProperty("hash", hash(items.toString()));
        o.addProperty("nbt", items.toString());
        return o;
    }

    private static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
