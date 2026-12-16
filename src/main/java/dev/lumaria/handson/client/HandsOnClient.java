package dev.lumaria.handson.client;

import dev.lumaria.handson.HandsOn;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = HandsOn.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class HandsOnClient {
    @SubscribeEvent
    static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(HandsOn.PLACED_ITEM.get(), PlacedItemRenderer::new);
    }
}
