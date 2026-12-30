package dev.tendrils.server;

import dev.tendrils.Tendrils;
import dev.tendrils.transfer.WorldLedger;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.IOUtilities;

/** Keeps the {@link WorldLedger} in the world folder, as data/tendrils_ledger.dat. */
final class LedgerFile extends SavedData {
    static final String NAME = "tendrils_ledger";

    private final WorldLedger world;
    private Consumer<WorldLedger.Snapshot> onDisk = s -> { };     // called from the disk thread

    private LedgerFile(WorldLedger.Snapshot from) {
        world = new WorldLedger(from, this::setDirty);
    }

    static Factory<LedgerFile> factory() {
        return new Factory<>(() -> new LedgerFile(WorldLedger.Snapshot.EMPTY), (tag, registries) -> new LedgerFile(read(tag)));
    }

    WorldLedger world() {
        return world;
    }

    void onDisk(Consumer<WorldLedger.Snapshot> listener) {
        onDisk = listener;
    }

    /**
     * Like the original, but it reports when the file is really on disk. It uses the same
     * queue as every other SavedData, so they're written together and in order.
     */
    @Override
    public void save(File file, HolderLookup.Provider registries) {
        if (!isDirty()) return;
        WorldLedger.Snapshot snapshot = world.nextSave();
        CompoundTag root = new CompoundTag();
        root.put("data", write(snapshot));
        NbtUtils.addCurrentDataVersion(root);
        setDirty(false);
        IOUtilities.withIOWorker(() -> {
            try {
                IOUtilities.writeNbtCompressed(root, file.toPath());
                onDisk.accept(snapshot);
            } catch (IOException e) {
                // The IDs in it aren't reported as saved, so nothing is finished too early.
                Tendrils.LOGGER.error("Could not save the transfer ledger", e);
                setDirty(true);
            }
        });
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        return tag.merge(write(world.snapshot()));
    }

    static CompoundTag write(WorldLedger.Snapshot s) {
        CompoundTag tag = new CompoundTag();
        tag.putLong("epoch", s.epoch());
        tag.putLong("ackedEpoch", s.ackedEpoch());
        CompoundTag applied = new CompoundTag();
        s.applied().forEach((id, link) -> applied.putString(id.toString(), link));
        tag.put("applied", applied);
        CompoundTag balances = new CompoundTag();
        s.balances().forEach(balances::putLong);
        tag.put("balances", balances);
        return tag;
    }

    static WorldLedger.Snapshot read(CompoundTag tag) {
        Map<UUID, String> applied = new LinkedHashMap<>();
        CompoundTag a = tag.getCompound("applied");
        for (String id : a.getAllKeys()) applied.put(UUID.fromString(id), a.getString(id));
        Map<String, Long> balances = new HashMap<>();
        CompoundTag b = tag.getCompound("balances");
        for (String account : b.getAllKeys()) balances.put(account, b.getLong(account));
        return new WorldLedger.Snapshot(tag.getLong("epoch"), tag.getLong("ackedEpoch"), applied, balances);
    }
}
