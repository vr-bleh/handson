package dev.lumaria.handson.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.lumaria.handson.PlacedItem;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;

/** Draws the item lying flat, using the item's own model. */
public class PlacedItemRenderer extends EntityRenderer<PlacedItem> {
    private final ItemRenderer items;

    public PlacedItemRenderer(EntityRendererProvider.Context context) {
        super(context);
        items = context.getItemRenderer();
    }

    @Override
    public void render(PlacedItem entity, float yaw, float partialTick, PoseStack pose, MultiBufferSource buffers, int light) {
        pose.pushPose();
        pose.translate(0, 0.02, 0);
        pose.mulPose(Axis.YP.rotationDegrees(-entity.getYRot()));
        // Tumble while in the air, lie flat once it has landed.
        float tumble = entity.isAirborne() ? (entity.tickCount + partialTick) * 35f : 0f;
        pose.mulPose(Axis.XP.rotationDegrees(90 + tumble));
        pose.scale(0.5f, 0.5f, 0.5f);
        items.renderStatic(entity.getItem(), ItemDisplayContext.FIXED, light, OverlayTexture.NO_OVERLAY,
            pose, buffers, entity.level(), entity.getId());
        pose.popPose();
        super.render(entity, yaw, partialTick, pose, buffers, light);
    }

    @Override
    @SuppressWarnings("deprecation")
    public ResourceLocation getTextureLocation(PlacedItem entity) {
        return TextureAtlas.LOCATION_BLOCKS;
    }
}
