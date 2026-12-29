package dev.tendrils;

import com.mojang.logging.LogUtils;
import dev.tendrils.server.AdminCommands;
import dev.tendrils.server.TendrilsServer;
import dev.tendrils.version.VersionGate;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

@Mod(Tendrils.MOD_ID)
public final class Tendrils {
    /** Saved into worlds. Never change it. */
    public static final String MOD_ID = "tendrils";
    public static final Logger LOGGER = LogUtils.getLogger();

    private static String version = "";

    public Tendrils(IEventBus modBus, ModContainer container) {
        version = container.getModInfo().getVersion().toString();
        modBus.addListener(VersionGate::announce);
        TendrilsServer.register(NeoForge.EVENT_BUS);
        NeoForge.EVENT_BUS.addListener(AdminCommands::register);
    }

    public static String version() {
        return version;
    }
}
