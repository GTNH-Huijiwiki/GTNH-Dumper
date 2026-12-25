package com.iouter.gtnhdumper.common.utils;

import net.minecraft.item.ItemStack;
import net.minecraftforge.oredict.OreDictionary;

import thaumcraft.api.research.ResearchCategories;
import thaumcraft.api.research.ResearchCategoryList;
import thaumcraft.api.research.ResearchItem;

/**
 * Item stacks the Thaumonomicon shows: research icons and item scan triggers. Many of them are states NEI does not
 * list (the uncharged form of an electric tool, a dummy item that only carries an icon, a hidden metadata), so the
 * item scan adds them to get an item record and an icon.
 * <p>
 * Only call when Thaumcraft is loaded.
 */
public final class ResearchItems {

    private ResearchItems() {}

    /** Adds every research icon and item trigger to the running item scan. */
    public static void capture() {
        try {
            for (ResearchCategoryList category : ResearchCategories.researchCategories.values()) {
                for (ResearchItem research : category.research.values()) {
                    captureShown(research.icon_item);
                    ItemStack[] triggers = research.getItemTriggers();
                    if (triggers == null) continue;
                    for (ItemStack stack : triggers) captureShown(stack);
                }
            }
        } catch (Exception | LinkageError e) {
            RecipeItemVariants.reportFailure("research items", e);
        }
    }

    /**
     * A wildcard stack shows one picture here, not every subtype, and the wiki looks it up without a metadata value:
     * add metadata 0 instead of expanding it (expanding also fails for items without any listed subtype).
     */
    private static void captureShown(ItemStack stack) {
        if (stack == null || stack.getItem() == null) return;
        if (codechicken.lib.inventory.InventoryUtils.actualDamage(stack) == OreDictionary.WILDCARD_VALUE) {
            ItemStack base = stack.copy();
            base.setItemDamage(0);
            RecipeItemVariants.capture(base);
            return;
        }
        RecipeItemVariants.capture(stack);
    }
}
