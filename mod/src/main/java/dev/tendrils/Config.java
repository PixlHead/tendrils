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

    public static final ModConfigSpec SPEC = B.build();

    private Config() {}
}
