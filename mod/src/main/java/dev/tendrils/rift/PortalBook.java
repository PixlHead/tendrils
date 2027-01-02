package dev.tendrils.rift;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/** Where each player's portal stands in the hub. Everyone has one: a new one closes the old one. */
final class PortalBook extends SavedData {
    record Place(BlockPos pos, UUID rift) {}

    private static final Factory<PortalBook> FACTORY = new Factory<>(PortalBook::new, (tag, r) -> new PortalBook(tag));
    private final Map<UUID, Place> places = new HashMap<>();

    private PortalBook() {}

    private PortalBook(CompoundTag tag) {
        for (Tag each : tag.getList("portals", Tag.TAG_COMPOUND)) {
            CompoundTag t = (CompoundTag) each;
            places.put(t.getUUID("owner"), new Place(BlockPos.of(t.getLong("pos")), t.getUUID("rift")));
        }
    }

    static PortalBook of(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, "tendrils_portals");
    }

    Place get(UUID owner) {
        return places.get(owner);
    }

    void put(UUID owner, Place place) {
        if (!place.equals(places.put(owner, place))) setDirty();
    }

    void remove(UUID owner, UUID rift) {
        if (places.containsKey(owner) && places.get(owner).rift().equals(rift)) {
            places.remove(owner);
            setDirty();
        }
    }

    Map<UUID, UUID> riftsByOwner() {
        Map<UUID, UUID> rifts = new HashMap<>();
        places.forEach((owner, place) -> rifts.put(owner, place.rift()));
        return rifts;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        places.forEach((owner, place) -> {
            CompoundTag t = new CompoundTag();
            t.putUUID("owner", owner);
            t.putLong("pos", place.pos().asLong());
            t.putUUID("rift", place.rift());
            list.add(t);
        });
        tag.put("portals", list);
        return tag;
    }
}
