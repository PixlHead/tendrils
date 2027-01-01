package dev.tendrils.ci;

import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.p3pp3rf1y.sophisticatedstorage.block.ItemContentsStorage;

/** Sophisticated Storage keeps what's in a picked up box in a file of the world. A number there is enough to see it travel. */
final class TestStorage {
    private TestStorage() {}

    static boolean is(ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).toString().equals("sophisticatedstorage:shulker_box");
    }

    private static UUID id(ItemStack s) {
        return (UUID) s.get(BuiltInRegistries.DATA_COMPONENT_TYPE.get(ResourceLocation.parse("sophisticatedcore:storage_uuid")));
    }

    static void set(ItemStack s, int amount) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("test", amount);
        ItemContentsStorage.get().setStorageContents(id(s), tag);
    }

    static long get(ItemStack s) {
        return ItemContentsStorage.get().getStorageContents(id(s)).map(t -> t.getInt("test")).orElse(0);
    }
}
