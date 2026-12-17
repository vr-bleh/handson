package dev.lumaria.handson.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.lumaria.handson.HandsOn;
import dev.lumaria.handson.PlacedItem;
import dev.lumaria.handson.api.PhysicsEntity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;

/** Draws the item turned the way its physics has it, using the item's own model. */
public class PlacedItemRenderer extends EntityRenderer<PlacedItem> {
    private final ItemRenderer items;

    public PlacedItemRenderer(EntityRendererProvider.Context context) {
        super(context);
        items = context.getItemRenderer();
    }

    @Override
    public void render(PlacedItem entity, float yaw, float partialTick, PoseStack pose, MultiBufferSource buffers, int light) {
        // Held here as a tool or food: Visor draws the real item in the hand, so this is not drawn as well.
        if (HeldDiscPose.realItemShownFor(entity)) return;
        pose.pushPose();
        // In this player's hand, or just thrown by them, it is drawn from what this computer knows.
        PhysicsEntity.Pose here = entity.drawnHere(partialTick);
        if (here != null) {
            Vec3 move = here.position().subtract(entity.getPosition(partialTick));
            pose.translate(move.x, move.y, move.z);
            pose.mulPose(here.turn());
        } else {
            pose.mulPose(entity.getOrientation(partialTick));
        }
        var shape = entity.shape();
        pose.scale(shape.size(), shape.size(), shape.size());
        // The disc is drawn half a pixel off the middle of its texture.
        pose.translate(-shape.shift(), 0f, 0f);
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
