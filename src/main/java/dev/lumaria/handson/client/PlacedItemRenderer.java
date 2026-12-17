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

    /** The six book faces of the bookshelf's own texture, as pixel boxes (u0, v0, u1, v1) of its 32 by 16 picture. */
    private static final int[][] SPINES = {
        {1, 9, 5, 15}, {6, 10, 10, 15}, {11, 9, 15, 15}, {1, 2, 5, 7}, {6, 1, 10, 7}, {11, 1, 15, 7}};

    /** A book is a box like the ones in a shelf: the spine (the front, +z) out, in the shelf's own colours. */
    private void drawBook(PlacedItem entity, PoseStack pose, MultiBufferSource buffers, int light) {
        var shape = entity.shape();
        float hx = (float) shape.halfWidth(), hy = (float) shape.halfHeight(), hz = (float) shape.halfThick();
        var sprite = net.minecraft.client.Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS)
            .apply(ResourceLocation.withDefaultNamespace("block/chiseled_bookshelf_occupied"));
        int[] box = SPINES[Math.floorMod(entity.getId(), SPINES.length)];
        float u0 = sprite.getU0() + (sprite.getU1() - sprite.getU0()) * box[0] / 32f;
        float u1 = sprite.getU0() + (sprite.getU1() - sprite.getU0()) * box[2] / 32f;
        float v0 = sprite.getV0() + (sprite.getV1() - sprite.getV0()) * box[1] / 16f;
        float v1 = sprite.getV0() + (sprite.getV1() - sprite.getV0()) * box[3] / 16f;
        var buffer = buffers.getBuffer(net.minecraft.client.renderer.RenderType.entityCutout(TextureAtlas.LOCATION_BLOCKS));
        var last = pose.last();
        // Each face: a corner, the way across, the way up, and its normal; the sides are a little darker.
        float[][] faces = {
            {-hx, -hy, hz, 2 * hx, 0, 0, 0, 2 * hy, 0, 0, 0, 1, 255},
            {hx, -hy, -hz, -2 * hx, 0, 0, 0, 2 * hy, 0, 0, 0, -1, 200},
            {hx, -hy, hz, 0, 0, -2 * hz, 0, 2 * hy, 0, 1, 0, 0, 215},
            {-hx, -hy, -hz, 0, 0, 2 * hz, 0, 2 * hy, 0, -1, 0, 0, 215},
            {-hx, hy, hz, 2 * hx, 0, 0, 0, 0, -2 * hz, 0, 1, 0, 235},
            {-hx, -hy, -hz, 2 * hx, 0, 0, 0, 0, 2 * hz, 0, -1, 0, 170},
        };
        for (float[] f : faces) {
            int c = (int) f[12];
            float[][] corners = {
                {f[0], f[1], f[2]},
                {f[0] + f[3], f[1] + f[4], f[2] + f[5]},
                {f[0] + f[3] + f[6], f[1] + f[4] + f[7], f[2] + f[5] + f[8]},
                {f[0] + f[6], f[1] + f[7], f[2] + f[8]}};
            float[][] uv = {{u0, v1}, {u1, v1}, {u1, v0}, {u0, v0}};
            for (int i = 0; i < 4; i++) {
                buffer.addVertex(last, corners[i][0], corners[i][1], corners[i][2]).setColor(c, c, c, 255)
                    .setUv(uv[i][0], uv[i][1]).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                    .setNormal(last, f[9], f[10], f[11]);
            }
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public ResourceLocation getTextureLocation(PlacedItem entity) {
        return TextureAtlas.LOCATION_BLOCKS;
    }
}
