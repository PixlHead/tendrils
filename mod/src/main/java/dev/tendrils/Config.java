package dev.tendrils;

import java.util.List;
import net.neoforged.neoforge.common.ModConfigSpec;

/** Settings that are the same on every server: config/tendrils-common.toml. */
public final class Config {
    private static final ModConfigSpec.Builder B = new ModConfigSpec.Builder();

    public static final ModConfigSpec.IntValue SPAWN_RADIUS = B
            .comment("Blocks around the hub's spawn, in every direction, that players can't change.",
                    "Operators in creative mode can.")
            .defineInRange("hub.protectedSpawnRadius", 16, 0, 1000);

    public static final ModConfigSpec.BooleanValue RAIDS = B
            .comment("Whether anyone who reaches a player's portal can go through it while that player is online.",
                    "If not, it takes a Rift Charm from them. Only the hub's setting counts.",
                    "Back up first: raiders can break everything that isn't claimed.")
            .define("home.raids", false);

    public static final ModConfigSpec.IntValue RAID_MINUTES = B
            .comment("How many minutes raiders can stay after the owner has left the network. Each home has its own setting.")
            .defineInRange("home.raidMinutesAfterOwnerLeft", 5, 1, 24 * 60);

    public static final ModConfigSpec.LongValue POWER_PER_SECOND = B
            .comment("The most power (FE) that one home sends to the hub per second. 20 ticks are a second.")
            .defineInRange("power.maxPerSecond", 20_000_000L, 1L, 1_000_000_000_000L);

    public static final ModConfigSpec.LongValue POWER_HUB_BUFFER = B
            .comment("How much power (FE) the hub keeps for each player, for when their home is offline.",
                    "At least twice power.maxPerSecond.")
            .defineInRange("power.hubBuffer", 1_000_000_000L, 1L, 1_000_000_000_000_000L);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> STAYS_BEHIND = B
            .comment("Items that can't leave a world, by item ID or by the name of a data component on them. They wait there for the player.",
                    "For mods that keep an item's contents in the world, when Tendrils can't take those along.")
            .defineListAllowEmpty("sync.staysBehind", List.of(
                    "sophisticatedcore:linked_storage_endpoint",       // one inventory, shared with others in this world
                    "mekanism:storage_id",                              // personal chests and barrels
                    "industrialforegoing:infinity_backpack_id",
                    "actuallyadditions:uuid",                           // sacks
                    "rftoolsstorage:storage_module_data",
                    "pocketstorage:psu_uuid"), () -> "", o -> o instanceof String s && s.contains(":"));

    public static final ModConfigSpec SPEC = B.build();

    private Config() {}
}
