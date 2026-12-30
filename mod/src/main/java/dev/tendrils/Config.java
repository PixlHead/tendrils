package dev.tendrils;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Settings that are the same on every server: config/tendrils-common.toml. */
public final class Config {
    private static final ModConfigSpec.Builder B = new ModConfigSpec.Builder();

    public static final ModConfigSpec.IntValue SPAWN_RADIUS = B
            .comment("Blocks around the hub's spawn, in every direction, that players can't change.",
                    "Operators in creative mode can.")
            .defineInRange("hub.protectedSpawnRadius", 48, 0, 1000);

    public static final ModConfigSpec.IntValue INVITE_MINUTES = B
            .comment("How long an invitation to a home lasts. Trusted players can always come in.")
            .defineInRange("home.inviteMinutes", 60, 1, 7 * 24 * 60);

    public static final ModConfigSpec.LongValue POWER_PER_SECOND = B
            .comment("The most power (FE) that one home sends to the hub per second. 20 ticks are a second.")
            .defineInRange("power.maxPerSecond", 20_000_000L, 1L, 1_000_000_000_000L);

    public static final ModConfigSpec.LongValue POWER_HUB_BUFFER = B
            .comment("How much power (FE) the hub keeps for each player, for when their home is offline.",
                    "At least twice power.maxPerSecond.")
            .defineInRange("power.hubBuffer", 1_000_000_000L, 1L, 1_000_000_000_000_000L);

    public static final ModConfigSpec SPEC = B.build();

    private Config() {}
}
