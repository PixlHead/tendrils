package dev.tendrils.sync;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

/** Splits a player's saved data into what goes with them, and what belongs to one world. */
final class Luggage {
    /** Under this, mods keep what survives a player's death. */
    private static final String NEOFORGE = "NeoForgeData", PERSISTED = "PlayerPersisted";
    /** Our own notes are about one world. */
    private static final String OURS = "tendrils_";
    static final String STAY = "tendrils_stay";
    /** Set when the player has left. Then a file with it was written after that. */
    static final String LEFT = "tendrils_left";

    /**
     * Places, and what depends on them. Everything else travels, because a mod can keep items
     * anywhere. A horse stays too: it may carry a chest, and its world has saved it already.
     */
    private static final Set<String> LOCAL = Set.of("Pos", "Motion", "Rotation", "FallDistance", "OnGround", "PortalCooldown",
            "Dimension", "SpawnX", "SpawnY", "SpawnZ", "SpawnForced", "SpawnAngle", "SpawnDimension", "SleepingX", "SleepingY",
            "SleepingZ", "SleepTimer", "enteredNetherPosition", "RootVehicle", "Passengers", "LastDeathLocation",
            "current_explosion_impact_pos", "ignore_fall_damage_from_current_explosion",
            "current_impulse_context_reset_grace_time", "raid_omen_position", "warden_spawn_tracker",
            "spawn_extra_particles_on_fall", "FallFlying", "HurtByTimestamp", "Brain", "Invulnerable",
            "playerGameType", "previousPlayerGameType", "abilities");

    private Luggage() {}

    /** What goes with the player. Changes the tag. */
    static CompoundTag pack(CompoundTag player) {
        LOCAL.forEach(player::remove);
        CompoundTag kept = player.getCompound(NEOFORGE).getCompound(PERSISTED);
        for (String key : Set.copyOf(kept.getAllKeys())) if (key.startsWith(OURS)) kept.remove(key);
        return player;
    }

    /** The player as this world should load them. Changes the first tag. */
    static CompoundTag unpack(CompoundTag packed, CompoundTag here) {
        pack(packed);
        for (String key : LOCAL) if (here.contains(key)) packed.put(key, here.get(key));
        CompoundTag kept = here.getCompound(NEOFORGE).getCompound(PERSISTED);
        for (String key : kept.getAllKeys()) if (key.startsWith(OURS)) child(child(packed, NEOFORGE), PERSISTED).put(key, kept.get(key));
        return packed;
    }

    private static CompoundTag child(CompoundTag parent, String name) {
        if (!parent.contains(name, Tag.TAG_COMPOUND)) parent.put(name, new CompoundTag());
        return parent.getCompound(name);
    }

    /** The stay in which a player's file was saved, or null if there was none. */
    static UUID stay(CompoundTag player) {
        CompoundTag kept = player.getCompound(NEOFORGE).getCompound(PERSISTED);
        return kept.hasUUID(STAY) ? kept.getUUID(STAY) : null;
    }

    static boolean left(CompoundTag player) {
        return player.getCompound(NEOFORGE).getCompound(PERSISTED).getBoolean(LEFT);
    }

    /** Finds everything with this name that holds an ID, however deep: in a shulker box, in a cell, in a curio slot. */
    static void findIds(Tag in, Set<String> names, BiConsumer<String, UUID> found) {
        if (in instanceof CompoundTag tag) {
            for (String key : tag.getAllKeys()) {
                Tag value = tag.get(key);
                UUID id = names.contains(key) ? id(value) : null;
                if (id != null) found.accept(key, id);
                else findIds(value, names, found);
            }
        } else if (in instanceof ListTag list && (list.getElementType() == Tag.TAG_COMPOUND || list.getElementType() == Tag.TAG_LIST)) {
            for (Tag value : list) findIds(value, names, found);
        }
    }

    /** Takes every item out of the tag's lists that must stay, with whatever it's packed in, and returns them. */
    static List<CompoundTag> takeOut(Tag from, Predicate<CompoundTag> stays) {
        List<CompoundTag> taken = new ArrayList<>();
        takeOut(from, stays, taken);
        return taken;
    }

    private static void takeOut(Tag in, Predicate<CompoundTag> stays, List<CompoundTag> taken) {
        if (in instanceof CompoundTag tag) {
            for (String key : tag.getAllKeys()) if (!isItem(tag.get(key))) takeOut(tag.get(key), stays, taken);
        } else if (in instanceof ListTag list && (list.getElementType() == Tag.TAG_COMPOUND || list.getElementType() == Tag.TAG_LIST)) {
            for (int i = list.size() - 1; i >= 0; i--) {
                if (!isItem(list.get(i))) takeOut(list.get(i), stays, taken);
                else if (stays.test(list.getCompound(i))) taken.add((CompoundTag) list.remove(i));
            }
        }
    }

    private static boolean isItem(Tag tag) {
        return tag instanceof CompoundTag c && c.contains("id", Tag.TAG_STRING) && c.contains("count", Tag.TAG_ANY_NUMERIC);
    }

    /** True if any of these is the name of something in the tag, or the ID of an item in it. */
    static boolean mentions(Tag in, Set<String> names) {
        if (in instanceof CompoundTag tag) {
            for (String key : tag.getAllKeys()) {
                if (names.contains(key) || key.equals("id") && names.contains(tag.getString(key)) || mentions(tag.get(key), names)) return true;
            }
        } else if (in instanceof ListTag list && (list.getElementType() == Tag.TAG_COMPOUND || list.getElementType() == Tag.TAG_LIST)) {
            for (Tag value : list) if (mentions(value, names)) return true;
        }
        return false;
    }

    private static UUID id(Tag value) {
        if (value instanceof IntArrayTag ints && ints.getAsIntArray().length == 4) return NbtUtils.loadUUID(value);
        if (value instanceof StringTag text) {
            try {
                return UUID.fromString(text.getAsString());
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        return null;
    }

    static byte[] write(CompoundTag tag) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(tag, out);
        return out.toByteArray();
    }

    static CompoundTag read(byte[] data) throws IOException {
        return NbtIo.readCompressed(new ByteArrayInputStream(data), NbtAccounter.unlimitedHeap());
    }
}
