package dev.axiomwegui.compat;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/**
 * Inventory access that reads the same on every supported Minecraft version. MC 1.21.8 moved the
 * selected slot behind {@code getSelectedItem/setSelectedItem}; before that the slot index lived in
 * the public {@code selected} field next to {@code getItem/setItem}. {@code INVENTORY_SIZE},
 * {@code isHotbarSlot} and {@code getSelected()} exist on all supported versions.
 */
public final class McInventory {
    private McInventory() {
    }

    /** The stack the player is holding in the selected slot. */
    public static ItemStack selected(Inventory inventory) {
        //? if >=1.21.8
        return inventory.getSelectedItem();
        //? else
        //return inventory.getItem(inventory.selected);
    }

    /** Replaces the stack the player is holding in the selected slot. */
    public static void setSelected(Inventory inventory, ItemStack stack) {
        //? if >=1.21.8
        inventory.setSelectedItem(stack);
        //? else
        //inventory.setItem(inventory.selected, stack);
    }

    /** The first free slot: hotbar first, then the main inventory; -1 when everything is full. */
    public static int firstFreeSlot(Inventory inventory) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            if (inventory.getItem(i).isEmpty()) {
                return i;
            }
        }
        return -1;
    }
}
