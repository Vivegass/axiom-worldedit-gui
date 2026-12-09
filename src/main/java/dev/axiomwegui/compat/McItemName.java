package dev.axiomwegui.compat;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * Names an item stack the way every supported Minecraft version understands. MC 1.21.1 replaced
 * {@code ItemStack#setHoverName} with the data component {@code DataComponents.CUSTOM_NAME}.
 */
public final class McItemName {
    private McItemName() {
    }

    public static void setCustomName(ItemStack stack, Component name) {
        //? if >=1.21.1
        stack.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, name);
        //? else
        //stack.setHoverName(name);
    }
}
