package dev.lumaria.handson.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.lumaria.handson.HandsOn;
import dev.lumaria.handson.PlacedItem;
import dev.lumaria.handson.api.PhysicsEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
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

    private static void emit(com.mojang.blaze3d.vertex.VertexConsumer buffer, PoseStack.Pose last, int[] vertices, Direction look,
                             net.minecraft.client.renderer.texture.TextureAtlasSprite sprite, int[] cell, int red, int green,
                             int blue, int light) {
        float du = (sprite.getU1() - sprite.getU0()) * cell[0] / sprite.contents().width();
        float dv = (sprite.getV1() - sprite.getV0()) * cell[1] / sprite.contents().height();
        for (int i = 0; i < 4; i++) {
            int at = i * 8;
            buffer.addVertex(last, Float.intBitsToFloat(vertices[at]), Float.intBitsToFloat(vertices[at + 1]),
                    Float.intBitsToFloat(vertices[at + 2]))
                .setColor(red, green, blue, 255)
                .setUv(Float.intBitsToFloat(vertices[at + 4]) + du, Float.intBitsToFloat(vertices[at + 5]) + dv)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                .setNormal(last, look.getStepX(), look.getStepY(), look.getStepZ());
        }
    }

    /** How bright each side of a model is drawn, the same as the game shades a block. */
    private static float shade(Direction side) {
        return switch (side) {
            case UP -> 1f;
            case DOWN -> 0.5f;
            case NORTH, SOUTH -> 0.8f;
            default -> 0.6f;
        };
    }

    /**
     * A book is its model (an ordinary block model with the spine to the south), drawn around its middle: the quads of the
     * model, their pixels moved to the cell of the picture the kind of book uses, the tinted faces in the book's colour.
     */
    private void drawBook(PlacedItem entity, PoseStack pose, MultiBufferSource buffers, int light) {
        try {
            drawBookModel(entity, pose, buffers, light);
        } catch (RuntimeException e) {
            // A broken model or picture must never crash the game: the book is just not drawn, and this says so once.
            if (!bookWarned) {
                bookWarned = true;
                com.mojang.logging.LogUtils.getLogger().warn("Hands On: could not draw a book from its model", e);
            }
        }
    }

    private static boolean bookWarned;

    private void drawBookModel(PlacedItem entity, PoseStack pose, MultiBufferSource buffers, int light) {
        BookStyles styles = BookStyles.get();
        BookStyles.Style style = styles.styleFor(entity.getItem(), entity.bookType());
        BakedModel model = Minecraft.getInstance().getModelManager().getModel(BookStyles.modelKey(style.model()));
        float[] shift = styles.offset();
        int[] cell = styles.cellShift(style);
        int r = (style.tint() >> 16) & 255, g = (style.tint() >> 8) & 255, b = style.tint() & 255;
        var buffer = buffers.getBuffer(RenderType.entityCutout(TextureAtlas.LOCATION_BLOCKS));
        pose.pushPose();
        pose.translate(shift[0], shift[1], shift[2]);
        float scale = dev.lumaria.handson.api.ObjectShape.BOOK_SCALE;
        pose.scale(scale, scale, scale);
        // A block model is drawn in the block around (0.5, 0.5, 0.5); this object's middle is that point.
        pose.translate(-0.5f, -0.5f, -0.5f);
        var last = pose.last();
        RandomSource random = RandomSource.create(42L);
        for (int side = -1; side < Direction.values().length; side++) {
            Direction face = side < 0 ? null : Direction.values()[side];
            for (BakedQuad quad : model.getQuads(null, face, random)) {
                var sprite = quad.getSprite();
                float du = (sprite.getU1() - sprite.getU0()) * cell[0] / sprite.contents().width();
                float dv = (sprite.getV1() - sprite.getV0()) * cell[1] / sprite.contents().height();
                Direction look = quad.getDirection();
                float brightness = shade(look);
                boolean tinted = quad.isTinted();
                int red = (int) ((tinted ? r : 255) * brightness), green = (int) ((tinted ? g : 255) * brightness),
                    blue = (int) ((tinted ? b : 255) * brightness);
                int[] vertices = quad.getVertices();
                emit(buffer, last, vertices, look, sprite, cell, red, green, blue, light);
                // The parts of a tinted face that must keep their own colour (the gold) are drawn again, untinted, from the overlay.
                if (tinted && style.hasOverlay()) {
                    int white = (int) (255 * brightness);
                    emit(buffer, last, vertices, look, sprite, styles.overlayShift(style), white, white, white, light);
                }
            }
        }
        pose.popPose();
    }

    /**
     * Light is read where the object is, and in a chiseled bookshelf (a solid block, dark inside) that is black. A thing
     * lying in a recess is lit by what the open front lets in, so inside a solid block the brightest of the six
     * neighbours is used.
     */
    @Override
    protected int getBlockLightLevel(PlacedItem entity, net.minecraft.core.BlockPos pos) {
        return brightest(entity, pos, net.minecraft.world.level.LightLayer.BLOCK, super.getBlockLightLevel(entity, pos));
    }

    @Override
    protected int getSkyLightLevel(PlacedItem entity, net.minecraft.core.BlockPos pos) {
        return brightest(entity, pos, net.minecraft.world.level.LightLayer.SKY, super.getSkyLightLevel(entity, pos));
    }

    private static int brightest(PlacedItem entity, net.minecraft.core.BlockPos pos, net.minecraft.world.level.LightLayer layer, int here) {
        var level = entity.level();
        if (!level.getBlockState(pos).isSolidRender(level, pos)) return here;
        int best = here;
        for (Direction side : Direction.values()) best = Math.max(best, level.getBrightness(layer, pos.relative(side)));
        return best;
    }

    @Override
    @SuppressWarnings("deprecation")
    public ResourceLocation getTextureLocation(PlacedItem entity) {
        return TextureAtlas.LOCATION_BLOCKS;
    }
}
