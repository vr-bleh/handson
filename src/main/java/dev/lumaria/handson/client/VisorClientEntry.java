package dev.lumaria.handson.client;

import dev.lumaria.handson.HandsOn;
import dev.lumaria.handson.Stats;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;

@Mod(value = HandsOn.MODID, dist = Dist.CLIENT)
public class VisorClientEntry {
    public VisorClientEntry() {
        Stats.openMenu = () -> Minecraft.getInstance().setScreen(new StatsScreen());
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(ObjectHover::tick);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(PauseInInventory::add);
        dev.lumaria.handson.Menus.open = object -> Minecraft.getInstance().setScreen(new ObjectScreen(object));
        if (ModList.get().isLoaded("visor")) VisorGrab.register();
    }
}
