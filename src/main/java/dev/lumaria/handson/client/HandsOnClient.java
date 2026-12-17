package dev.lumaria.handson.client;

import dev.lumaria.handson.HandsOn;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;

@EventBusSubscriber(modid = HandsOn.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class HandsOnClient {
    @SubscribeEvent
    static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(HandsOn.PLACED_ITEM.get(), PlacedItemRenderer::new);
    }

    @SubscribeEvent
    static void reloads(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new BookStyles());
    }

    /** Every model in assets/handson/models/book (and a resource pack's) can be named by books.json. */
    @SubscribeEvent
    static void bookModels(ModelEvent.RegisterAdditional event) {
        var found = net.minecraft.client.Minecraft.getInstance().getResourceManager()
            .listResources("models/book", name -> name.getPath().endsWith(".json"));
        for (var name : found.keySet()) {
            String path = name.getPath().substring("models/".length(), name.getPath().length() - ".json".length());
            event.register(BookStyles.modelKey(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(name.getNamespace(), path)));
        }
    }
}
