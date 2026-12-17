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
        if (shape.kind() == dev.lumaria.handson.api.ObjectShape.Kind.BOOK) {
            drawBook(entity, pose, buffers, light);
            pose.popPose();
            super.render(entity, yaw, partialTick, pose, buffers, light);
            return;
        }
        pose.scale(shape.size(), shape.size(), shape.size());
        // The disc is drawn half a pixel off the middle of its texture.
        pose.translate(-shape.shift(), 0f, 0f);
        items.renderStatic(entity.getItem(), ItemDisplayContext.FIXED, light, OverlayTexture.NO_OVERLAY,
            pose, buffers, entity.level(), entity.getId());
        pose.popPose();
        super.render(entity, yaw, partialTick, pose, buffers, light);
    }

    /** A book is a box like the ones in a shelf, the spine (the front, +z) out, drawn from the book styles. */
    private void drawBook(PlacedItem entity, PoseStack pose, MultiBufferSource buffers, int light) {
        BookStyles styles = BookStyles.get();
        BookStyles.Style style = styles.styleFor(entity.getItem());
        float[] half = styles.half();
        float[] shift = styles.offset();
        float hx = half[0], hy = half[1], hz = half[2];
        int r = (style.tint() >> 16) & 255, g = (style.tint() >> 8) & 255, b = style.tint() & 255;
        var buffer = buffers.getBuffer(net.minecraft.client.renderer.RenderType.entityCutout(styles.texture()));
        pose.pushPose();
        pose.translate(shift[0], shift[1], shift[2]);
        var last = pose.last();
        // Each face: its name, a corner, the way across, the way up, its normal, and how bright it is.
        Object[][] faces = {
            {"front", new float[] {-hx, -hy, hz, 2 * hx, 0, 0, 0, 2 * hy, 0, 0, 0, 1}, 1f},
            {"back", new float[] {hx, -hy, -hz, -2 * hx, 0, 0, 0, 2 * hy, 0, 0, 0, -1}, 0.8f},
            {"right", new float[] {hx, -hy, hz, 0, 0, -2 * hz, 0, 2 * hy, 0, 1, 0, 0}, 0.85f},
            {"left", new float[] {-hx, -hy, -hz, 0, 0, 2 * hz, 0, 2 * hy, 0, -1, 0, 0}, 0.85f},
            {"top", new float[] {-hx, hy, hz, 2 * hx, 0, 0, 0, 0, -2 * hz, 0, 1, 0}, 0.95f},
            {"bottom", new float[] {-hx, -hy, -hz, 2 * hx, 0, 0, 0, 0, 2 * hz, 0, -1, 0}, 0.65f},
        };
        for (Object[] face : faces) {
            float[] f = (float[]) face[1];
            float shade = (float) face[2];
            float[] uv = styles.uv((String) face[0], style);
            float[][] corners = {
                {f[0], f[1], f[2]},
                {f[0] + f[3], f[1] + f[4], f[2] + f[5]},
                {f[0] + f[3] + f[6], f[1] + f[4] + f[7], f[2] + f[5] + f[8]},
                {f[0] + f[6], f[1] + f[7], f[2] + f[8]}};
            float[][] corner = {{uv[0], uv[3]}, {uv[2], uv[3]}, {uv[2], uv[1]}, {uv[0], uv[1]}};
            for (int i = 0; i < 4; i++) {
                buffer.addVertex(last, corners[i][0], corners[i][1], corners[i][2])
                    .setColor((int) (r * shade), (int) (g * shade), (int) (b * shade), 255)
                    .setUv(corner[i][0], corner[i][1]).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                    .setNormal(last, f[9], f[10], f[11]);
            }
        }
        pose.popPose();
    }

    @Override
    @SuppressWarnings("deprecation")
    public ResourceLocation getTextureLocation(PlacedItem entity) {
        return TextureAtlas.LOCATION_BLOCKS;
    }
}
