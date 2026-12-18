package dev.lumaria.handson.client;

import dev.lumaria.handson.HandsConfig;
import java.util.List;
import java.util.Map;
import me.phoenixra.atumvr.api.input.action.VRActionIdentifier;
import me.phoenixra.atumvr.api.input.profile.VRInteractionProfileType;
import me.phoenixra.atumvr.api.input.profile.types.OculusTouchProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import org.vmstudio.visor.api.VisorAPI;
import org.vmstudio.visor.api.client.gui.settings.VRSettingsPreset;
import org.vmstudio.visor.api.client.input.InputHelper;
import org.vmstudio.visor.api.client.input.action.ActionBinding;
import org.vmstudio.visor.api.client.input.action.VRAction;
import org.vmstudio.visor.api.client.input.action.VRActionSet;
import org.vmstudio.visor.api.client.input.action.framework.VRActionButton;
import org.vmstudio.visor.api.common.addon.VisorAddon;

/**
 * Hands On's own controls, on top of Visor's: a preset that sets the buttons the way this pack wants them (it shows in
 * Visor's presets menu, and is applied once by itself), its own actions (the left menu button opens the inventory),
 * and the two hands staying on the two end slots of the hotbar.
 */
final class HandsOnControls {
    private HandsOnControls() {}

    /** The right hand is held on the last hotbar slot, the left on the first. */
    private static final int RIGHT_SLOT = 8, LEFT_SLOT = 0;

    static void register(VisorAddon addon) {
        try {
            VisorAPI.addonManager().getRegistries().settingsPresets().registerComponent(new Layout(addon));
        } catch (RuntimeException e) {
            com.mojang.logging.LogUtils.getLogger().warn("Hands On: could not add its preset to Visor: {}", e.toString());
        }
    }

    /**
     * Visor reads the buttons of only one action set at a time, so Hands On has no set of its own. It borrows buttons that
     * nothing here uses: the middle click carries the right stick click (the radial hotbar) and the screenshot carries the
     * left menu button (the inventory). Returns true if it took the press, so the game's own action is not done.
     */
    static boolean handle(String id, boolean press) {
        if (HandsConfig.layoutVersion < HandsConfig.LAYOUT) return false;
        if (id.equals("mouse_middle_main")) {
            if (press) Radial.clicked();
            return true;
        }
        if (id.equals("screenshot")) {
            var key = Minecraft.getInstance().options.keyInventory.getKey().getValue();
            if (press) InputHelper.pressKey(key);
            else InputHelper.releaseKey(key);
            return true;
        }
        return false;
    }

    /** Called every client tick while in VR: the first time, apply the layout; always, keep the hands on their slots. */
    static void tick(LocalPlayer player) {
        if (HandsConfig.autoLayout && HandsConfig.layoutVersion < HandsConfig.LAYOUT) {
            if (applyLayout()) HandsConfig.markLayoutApplied();
        }
        keepHandsOnTheirSlots(player);
        var scroll = VisorAPI.client().getInputManager().getActionScrollMouse(org.vmstudio.visor.api.common.HandType.MAIN);
        if (scroll != null) Radial.stick(scroll.getState());
    }

    private static void keepHandsOnTheirSlots(LocalPlayer player) {
        var game = Minecraft.getInstance();
        if (!HandsConfig.fixedHandSlots || game.screen != null || game.getConnection() == null) return;
        var inventory = player.getInventory();
        if (inventory.selected != RIGHT_SLOT) {
            inventory.selected = RIGHT_SLOT;
            game.getConnection().send(new ServerboundSetCarriedItemPacket(RIGHT_SLOT));
        }
        var vr = VisorAPI.client().getVRLocalPlayer();
        if (vr != null && vr.getOffhandSlot() != LEFT_SLOT) vr.setOffhandSlot(LEFT_SLOT);
    }

    // ---- the layout -----------------------------------------------------------------------------------------------

    private static final VRInteractionProfileType TOUCH = VRInteractionProfileType.OCULUS_TOUCH;
    private static final VRActionIdentifier NONE = ActionBinding.ID_EMPTY;

    private static void bind(VRActionSet set, String action, VRActionIdentifier rightHanded, VRActionIdentifier leftHanded) {
        VRAction found = set.getAction(action);
        if (found != null) found.setBinding(TOUCH, new ActionBinding(rightHanded, leftHanded));
    }

    /**
     * Quest controllers, right-handed (left-handed gets the mirror): move on the left stick (how hard it is pushed is the speed), X crouches, A jumps, B and Y place and use with either hand, the grips interact with
     * everything physical, the triggers stay as they were. The right stick is the radial hotbar (turning is gone), the left
     * menu button opens the inventory. Pause is on the left stick click until it has a button of its own.
     */
    static boolean applyLayout() {
        var sets = VisorAPI.addonManager().getRegistries().actionSets();
        VRActionSet game = sets.getComponent("game");
        if (game == null || game.getAction("jump") == null) return false;
        bind(game, "movement", OculusTouchProfile.VEC2_THUMBSTICK_LEFT, OculusTouchProfile.VEC2_THUMBSTICK_RIGHT);
        bind(game, "rotate", NONE, NONE);
        bind(game, "jump", OculusTouchProfile.BUTTON_A, OculusTouchProfile.BUTTON_X);
        bind(game, "shift", OculusTouchProfile.BUTTON_X, OculusTouchProfile.BUTTON_A);
        // How hard the left stick is pushed decides how fast you go, so there is no sprint button.
        bind(game, "sprint", NONE, NONE);
        bind(game, "mouse_right_main", OculusTouchProfile.BUTTON_B, OculusTouchProfile.BUTTON_Y);
        bind(game, "mouse_right_offhand", OculusTouchProfile.BUTTON_Y, OculusTouchProfile.BUTTON_B);
        // The right stick: its click (carried by the middle click) opens the radial hotbar, and its push (the scroll, which is
        // otherwise only the game's own hotbar scroll, held off) chooses. The left menu button (carried by the screenshot)
        // opens the inventory.
        bind(game, "mouse_middle_main", OculusTouchProfile.BUTTON_THUMBSTICK_RIGHT, OculusTouchProfile.BUTTON_THUMBSTICK_LEFT);
        bind(game, "mouse_middle_offhand", NONE, NONE);
        bind(game, "mouse_scroll_main", OculusTouchProfile.VEC2_THUMBSTICK_RIGHT, OculusTouchProfile.VEC2_THUMBSTICK_LEFT);
        bind(game, "mouse_scroll_offhand", NONE, NONE);
        bind(game, "screenshot", OculusTouchProfile.BUTTON_MENU, NONE);
        // Pause is on the left stick click until it has a button of its own; the right stick is the radial hotbar.
        bind(game, "menu", OculusTouchProfile.BUTTON_THUMBSTICK_LEFT, OculusTouchProfile.BUTTON_THUMBSTICK_RIGHT);
        game.save();
        var options = Minecraft.getInstance().options;
        options.toggleSprint().set(false);
        options.save();

        com.mojang.logging.LogUtils.getLogger().info("Hands On: controller layout applied");
        return true;
    }

    /** The preset in Visor's presets menu. */
    private static final class Layout extends VRSettingsPreset {
        Layout(VisorAddon owner) {
            super(owner);
        }

        @Override
        public void apply() {
            applyLayout();
        }

        @Override
        public String getId() {
            return "handson_layout";
        }

        @Override
        public Component getName() {
            return Component.literal("Hands On layout");
        }

        @Override
        public Component getDescription() {
            return Component.literal("Move on the left stick, crouch X, jump A, place and use on B and Y, grips for everything"
                + " physical, left menu button for the inventory, right stick free.");
        }
    }

}
