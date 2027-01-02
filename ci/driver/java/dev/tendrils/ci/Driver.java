package dev.tendrils.ci;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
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

    /** Stands in for the message that FTB Chunks sends to claim land. */
    record Claim() implements CustomPacketPayload {
        static final Type<Claim> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("ftbchunks", "ci_claim"));

        @Override
        public Type<Claim> type() {
            return TYPE;
        }
    }

    /** What only the proxy may send to a server, with any words in it. */
    static CustomPacketPayload fakeProxy(String... words) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            for (String word : words) out.writeUTF(word);
            Constructor<?> message = Class.forName("dev.tendrils.travel.ProxyLink$Message").getDeclaredConstructor(byte[].class);
            message.setAccessible(true);
            return (CustomPacketPayload) message.newInstance((Object) bytes.toByteArray());
        } catch (IOException | ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    public Driver(IEventBus modBus) {
        modBus.addListener((RegisterPayloadHandlersEvent e) -> e.registrar(System.getProperty("tendrils.ci.channel", "1"))
                .playToClient(Required.TYPE, StreamCodec.unit(new Required()), (payload, context) -> { }));
        modBus.addListener((RegisterPayloadHandlersEvent e) -> e.registrar("1").optional().playToServer(Claim.TYPE,
                StreamCodec.unit(new Claim()), (payload, context) ->
                        System.out.println("CITEST claim from " + context.player().getGameProfile().getName())));
        // Like a claim mod: whatever stands on gold is someone else's land.
        NeoForge.EVENT_BUS.addListener((BlockEvent.EntityPlaceEvent e) -> {
            if (e.getLevel().getBlockState(e.getPos().below()).is(Blocks.GOLD_BLOCK)) e.setCanceled(true);
        });
        if (FMLEnvironment.dist == Dist.CLIENT) ClientDriver.start();
        else if (ModList.get().isLoaded("tendrils")) TestLink.register();
    }
}
