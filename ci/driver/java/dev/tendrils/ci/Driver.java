package dev.tendrils.ci;

import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Lets the scripts in ci/ control real servers and a real client. Never deployed. */
@Mod("tendrils_ci")
public final class Driver {
    /** Stands in for the hundreds of mods that NeoForge compares on every join. */
    private record Required() implements CustomPacketPayload {
        static final Type<Required> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("tendrils_ci", "required"));

        @Override
        public Type<Required> type() {
            return TYPE;
        }
    }

    public Driver(IEventBus modBus) {
        modBus.addListener((RegisterPayloadHandlersEvent e) -> e.registrar(System.getProperty("tendrils.ci.channel", "1"))
                .playToClient(Required.TYPE, StreamCodec.unit(new Required()), (payload, context) -> { }));
        if (FMLEnvironment.dist == Dist.CLIENT) ClientDriver.start();
        else if (ModList.get().isLoaded("tendrils")) TestLink.register();
    }
}
