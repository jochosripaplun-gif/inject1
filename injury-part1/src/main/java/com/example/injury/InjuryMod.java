package com.example.injury;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.util.Identifier;

public class InjuryMod implements ModInitializer {
    public static final Item BANDAGE = new BandageItem(new Item.Settings().maxCount(16));

    @Override
    public void onInitialize() {
        Registry.register(Registries.ITEM, new Identifier("injury", "bandage"), BANDAGE);
        ItemGroupEvents.modifyEntriesEvent(ItemGroups.TOOLS).register(e -> e.add(BANDAGE));
        Injuries.register();
    }
}
