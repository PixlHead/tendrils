package dev.tendrils.sync;

import com.mojang.serialization.Codec;
import com.refinedmods.refinedstorage.common.api.RefinedStorageApi;
import com.refinedmods.refinedstorage.common.api.storage.SerializableStorage;
import com.refinedmods.refinedstorage.common.api.storage.StorageRepository;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.neoforged.fml.ModList;
import net.p3pp3rf1y.sophisticatedbackpacks.backpack.BackpackStorage;
import net.p3pp3rf1y.sophisticatedstorage.block.ItemContentsStorage;

/**
 * Some items only hold an ID, and the world keeps what's inside them. Those contents have to travel
 * along. What's left here afterwards is an old copy that nothing uses, and it's replaced on return.
 */
interface Contents {
    /** The data component that holds the ID. */
    String component();

    /** A copy, or null if this world has nothing for it. */
    Tag get(UUID id);

    /** Replaces what this world had. */
    void put(UUID id, Tag contents);

    /** This world may still have contents from an earlier visit. Without this, emptying a bag elsewhere would duplicate them. */
    void remove(UUID id);

    /** For the mods that are installed, each under a name that is saved in the database. */
    static Map<String, Contents> installed(MinecraftServer server) {
        Map<String, Contents> all = new LinkedHashMap<>();
        // Each in its own class, so that nothing looks for a mod that isn't there.
        if (ModList.get().isLoaded("sophisticatedbackpacks")) all.put("backpacks", new Backpacks());
        if (ModList.get().isLoaded("sophisticatedstorage")) all.put("storages", new PackedStorages());
        if (ModList.get().isLoaded("refinedstorage")) all.put("disks", new Disks(server));
        return all;
    }

    final class Backpacks implements Contents {
        @Override
        public String component() {
            return "sophisticatedcore:storage_uuid";
        }

        @Override
        public Tag get(UUID id) {
            return BackpackStorage.get().getBackpackContents(id).map(CompoundTag::copy).orElse(null);
        }

        @Override
        public void put(UUID id, Tag contents) {
            // Setting alone would keep old parts that the new contents don't have.
            remove(id);
            BackpackStorage.get().setBackpackContents(id, (CompoundTag) contents);
        }

        @Override
        public void remove(UUID id) {
            BackpackStorage.get().removeBackpackContents(id);
        }
    }

    /** Chests, barrels and shulker boxes of Sophisticated Storage that were picked up with their contents. */
    final class PackedStorages implements Contents {
        @Override
        public String component() {
            return "sophisticatedcore:storage_uuid";
        }

        @Override
        public Tag get(UUID id) {
            return ItemContentsStorage.get().getStorageContents(id).map(CompoundTag::copy).orElse(null);
        }

        @Override
        public void put(UUID id, Tag contents) {
            ItemContentsStorage.get().setStorageContents(id, (CompoundTag) contents);
        }

        @Override
        public void remove(UUID id) {
            ItemContentsStorage.get().removeStorageContents(id);
        }
    }

    /** Also for mods that add their own disks to Refined Storage. */
    final class Disks implements Contents {
        private final MinecraftServer server;

        Disks(MinecraftServer server) {
            this.server = server;
        }

        private StorageRepository repository() {
            return RefinedStorageApi.INSTANCE.getStorageRepository(server.overworld());
        }

        private Codec<SerializableStorage> codec() {
            StorageRepository repository = repository();
            return RefinedStorageApi.INSTANCE.getStorageTypeRegistry().codec()
                    .dispatch(SerializableStorage::getType, type -> type.getMapCodec(repository::markAsChanged));
        }

        @Override
        public String component() {
            return "refinedstorage:storage_reference";
        }

        @Override
        public Tag get(UUID id) {
            return repository().get(id).map(storage -> codec()
                    .encodeStart(server.registryAccess().createSerializationContext(NbtOps.INSTANCE), storage).getOrThrow()).orElse(null);
        }

        @Override
        public void put(UUID id, Tag contents) {
            SerializableStorage storage = codec()
                    .parse(server.registryAccess().createSerializationContext(NbtOps.INSTANCE), contents).getOrThrow();
            remove(id);
            repository().set(id, storage);
        }

        @Override
        public void remove(UUID id) {
            repository().remove(id);
        }
    }
}
