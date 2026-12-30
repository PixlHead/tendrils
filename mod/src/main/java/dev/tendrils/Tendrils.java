package dev.tendrils;

import com.mojang.logging.LogUtils;
import dev.tendrils.hub.HubWorld;
import dev.tendrils.power.PowerLink;
import dev.tendrils.rift.Portals;
import dev.tendrils.rift.RiftContent;
import dev.tendrils.server.AdminCommands;
import dev.tendrils.server.TendrilsServer;
import dev.tendrils.travel.HomeWorld;
import dev.tendrils.travel.ProxyLink;
import dev.tendrils.travel.TravelCommands;
import dev.tendrils.version.VersionGate;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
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
        modBus.addListener(ProxyLink::register);
        RiftContent.register(modBus);
        container.registerConfig(ModConfig.Type.COMMON, Config.SPEC);
        TendrilsServer.register(NeoForge.EVENT_BUS);
        HubWorld.register(NeoForge.EVENT_BUS);
        PowerLink.register(NeoForge.EVENT_BUS);
        Portals.register(NeoForge.EVENT_BUS);
        HomeWorld.register(NeoForge.EVENT_BUS);
        NeoForge.EVENT_BUS.addListener(AdminCommands::register);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, TravelCommands::register);
    }

    public static String version() {
        return version;
    }
}
