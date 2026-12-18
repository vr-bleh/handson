package dev.lumaria.handson;

import dev.lumaria.handson.api.HeldGrip;
import dev.lumaria.handson.api.PhysicsWorld;
import java.util.function.Consumer;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(HandsOn.MODID)
public class HandsOn {
    public static final String MODID = "handson";

    /** How big a disc is, as a fraction of a block, in the hand and in the world. */
    public static final float DISC_SIZE = 0.26f;

    /** A held item's middle is this far in front of the hand, which holds it by the rim. */
    public static final float HELD_AT_RIM = DISC_SIZE * 0.36f;

    /** Items that stay where they are put instead of becoming ordinary drops. */
    public static final TagKey<Item> PLACEABLE =
        TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(MODID, "placeable"));

    /** Items that are never objects, whatever else says they are: the tag wins over everything. */
    public static final TagKey<Item> NOT_OBJECTS =
        TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(MODID, "not_objects"));

    /**
     * Whether an item can be a physical object: what the tag lists, and also every block, every food and every bow or
     * crossbow, so that placing, eating and shooting work with a held object too.
     */
    public static boolean canBeObject(ItemStack stack) {
        if (stack.isEmpty() || stack.is(NOT_OBJECTS)) return false;
        return stack.is(PLACEABLE) || stack.getItem() instanceof net.minecraft.world.item.BlockItem
            || stack.has(net.minecraft.core.component.DataComponents.FOOD)
            || stack.getItem() instanceof net.minecraft.world.item.ProjectileWeaponItem;
    }

    /** Items that may not be kept as decoration (so a valuable cannot be made to outlast a death). */
    public static final TagKey<Item> NO_DECO =
        TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(MODID, "no_deco"));

    public static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(Registries.ENTITY_TYPE, MODID);

    public static final DeferredRegister.DataComponents COMPONENTS =
        DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, MODID);

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<HeldGrip>> GRIP =
        COMPONENTS.registerComponentType("grip",
            type -> type.persistent(HeldGrip.CODEC).networkSynchronized(HeldGrip.STREAM_CODEC));

    public static final DeferredHolder<EntityType<?>, EntityType<PlacedItem>> PLACED_ITEM = ENTITIES.register("placed_item",
        () -> EntityType.Builder.<PlacedItem>of(PlacedItem::new, MobCategory.MISC)
            .sized(0.4f, 0.125f).clientTrackingRange(8).updateInterval(1)
            .build("placed_item"));

    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MODID);
    public static final DeferredHolder<Item, StatsItem> STATS_ITEM =
        ITEMS.register("stats", () -> new StatsItem(new Item.Properties().stacksTo(1)));

    public static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MODID);
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = TABS.register("handson",
        () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.handson"))
            .icon(() -> new ItemStack(STATS_ITEM.get()))
            .displayItems((parameters, output) -> output.accept(STATS_ITEM.get()))
            .build());

    public HandsOn(IEventBus modBus) {
        HandsConfig.load();
        ENTITIES.register(modBus);
        COMPONENTS.register(modBus);
        ITEMS.register(modBus);
        TABS.register(modBus);
        Stats.register(modBus);
        modBus.addListener(Grip::register);
        modBus.addListener(Flight::register);
        modBus.addListener(Hold::register);
        modBus.addListener(Choice::register);
        Hold.registerEvents();
        PhysicsWorld.register();
        Eject.register();
        NeoForge.EVENT_BUS.addListener(HandsOn::onToss);
    }

    /** VR players: letting go leaves the item at the hand. Flat screen: sneak and drop to place it where you look. */
    static void onToss(ItemTossEvent event) {
        if (!(event.getPlayer() instanceof ServerPlayer player)) return;
        ItemStack stack = event.getEntity().getItem();
        if (!canBeObject(stack)) return;

        Vec3 spot = ModList.get().isLoaded("visor") ? VisorHands.activeHandPosition(player) : null;
        if (spot == null) {
            if (!player.isShiftKeyDown()) return;
            spot = lookedAt(player).add(0, 0.03, 0);
        }

        event.setCanceled(true);
        // What falls from a dying player is ordinary loot: it despawns, and cannot be kept as decoration.
        boolean dying = player.isDeadOrDying();
        place(player, stack, spot, placed -> {
            if (dying) placed.setNoDeco(true);
        });
    }

    /** The spot the player is looking at, for players without tracked hands. */
    static Vec3 lookedAt(ServerPlayer player) {
        HitResult hit = player.pick(4.5, 1f, false);
        Vec3 spot = hit.getLocation();
        // Step back a little so the item does not start inside the block that was hit.
        return hit.getType() == HitResult.Type.MISS ? spot : spot.add(player.getViewVector(1f).scale(-0.2));
    }

    static void place(ServerPlayer player, ItemStack stack, Vec3 spot) {
        place(player, stack, spot, placed -> {});
    }

    /** {@code setUp} runs before it joins the world, so players never see it any other way. */
    static void place(ServerPlayer player, ItemStack stack, Vec3 spot, Consumer<PlacedItem> setUp) {
        PlacedItem placed = new PlacedItem(PLACED_ITEM.get(), player.level());
        ItemStack lying = stack.copy();
        lying.remove(GRIP.get());
        placed.setItem(lying);
        placed.moveTo(spot.x, spot.y, spot.z, player.getYRot(), 0f);
        placed.layFlat();
        setUp.accept(placed);
        player.level().addFreshEntity(placed);
    }
}
