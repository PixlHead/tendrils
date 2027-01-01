package dev.tendrils.ci;

import java.util.Optional;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

/** Refined Storage keeps what's on a disk in a file of the world. By reflection, so the driver builds without it. */
final class TestDisk {
    private static final String RS = "com.refinedmods.refinedstorage.";

    private TestDisk() {}

    private static Object call(Class<?> type, Object on, String name, Object... args) throws ReflectiveOperationException {
        for (var m : type.getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == args.length) return m.invoke(on, args);
        }
        throw new NoSuchMethodException(type + "." + name);
    }

    private static Object repository(Level level) throws ReflectiveOperationException {
        Class<?> api = Class.forName(RS + "common.api.RefinedStorageApi");
        return call(api, api.getField("INSTANCE").get(null), "getStorageRepository", level);
    }

    private static Optional<?> storage(Level level, ItemStack disk) throws ReflectiveOperationException {
        Class<?> api = Class.forName(RS + "common.api.RefinedStorageApi");
        Object helper = call(api, api.getField("INSTANCE").get(null), "getStorageContainerItemHelper");
        return (Optional<?>) call(Class.forName(RS + "common.api.storage.StorageContainerItemHelper"), helper, "resolveStorage", repository(level), disk);
    }

    static void insert(Level level, ItemStack disk, long amount) {
        try {
            Object iron = Class.forName(RS + "common.support.resource.ItemResource").getConstructor(Item.class).newInstance(Items.IRON_INGOT);
            Class<?> storage = Class.forName(RS + "api.storage.Storage");
            Object execute = Class.forName(RS + "api.core.Action").getField("EXECUTE").get(null);
            Object actor = Class.forName(RS + "api.storage.Actor").getField("EMPTY").get(null);
            call(storage, storage(level, disk).orElseThrow(), "insert", iron, amount, execute, actor);
            call(Class.forName(RS + "common.api.storage.StorageRepository"), repository(level), "markAsChanged");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** -1 if this world doesn't know the disk. */
    static long stored(Level level, ItemStack disk) {
        try {
            Optional<?> s = storage(level, disk);
            return s.isEmpty() ? -1 : (long) call(Class.forName(RS + "api.storage.Storage"), s.get(), "getStored");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
