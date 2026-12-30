package dev.tendrils.hub;

import dev.tendrils.Tendrils;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterDimensionSpecialEffectsEvent;

/**
 * The hub's sky, on the client: black at noon too, without clouds. The sun, moon and stars are
 * there, and day and night work as usual. The colors are in the biome, tendrils:barrens.
 */
@EventBusSubscriber(modid = Tendrils.MOD_ID, value = Dist.CLIENT)
final class BarrensSky extends DimensionSpecialEffects {
    private BarrensSky() {
        super(Float.NaN, true, SkyType.NORMAL, false, false);
    }

    @SubscribeEvent
    static void register(RegisterDimensionSpecialEffectsEvent e) {
        e.register(ResourceLocation.fromNamespaceAndPath(Tendrils.MOD_ID, "barrens"), new BarrensSky());
    }

    @Override
    public Vec3 getBrightnessDependentFogColor(Vec3 color, float brightness) {
        return color;
    }

    @Override
    public boolean isFoggyAt(int x, int z) {
        return false;
    }

    /** No glow on the horizon. */
    @Override
    public float[] getSunriseColor(float timeOfDay, float partialTicks) {
        return null;
    }
}
