package com.iouter.gtnhdumper.common.recipe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import com.iouter.gtnhdumper.common.recipe.base.BaseHandlerRecipe;
import com.iouter.gtnhdumper.common.utils.RecipeItemVariants;
import com.iouter.gtnhdumper.common.utils.Utils;

import codechicken.nei.ItemList;
import codechicken.nei.PositionedStack;
import codechicken.nei.recipe.ICraftingHandler;
import codechicken.nei.recipe.IRecipeHandler;

/**
 * AE2's "in world crafting" pages. The handler is not a TemplateRecipeHandler and the registered instance is empty: a
 * page only exists in the instance NEI creates when the recipe of one item is looked up. Every AE2 item is looked up
 * here, so the list of items follows the AE2 config. A record is the item and the text the page draws; there are no
 * ingredient slots.
 */
public class AE2WorldCraftingHandlerRecipe extends BaseHandlerRecipe {

    public static final String HANDLER = "appeng.integration.modules.NEIHelpers.NEIWorldCraftingHandler";
    private static final String MOD_PREFIX = "appliedenergistics2:";

    public AE2WorldCraftingHandlerRecipe(IRecipeHandler handler) {
        super(handler);
    }

    @Override
    public List<?> getRecipes(IRecipeHandler handler) {
        ICraftingHandler prototype = (ICraftingHandler) handler;
        // Keyed by item key: the order does not depend on NEI's item list.
        Map<String, ItemStack> targets = new TreeMap<>();
        for (ItemStack stack : ItemList.items) {
            if (stack == null || stack.getItem() == null) continue;
            String name = Item.itemRegistry.getNameForObject(stack.getItem());
            if (name == null || !name.startsWith(MOD_PREFIX)) continue;
            if (selection.isActive() && !selection.matches(stack)) continue;
            if (prototype.getRecipeHandler("item", stack)
                .numRecipes() > 0) targets.putIfAbsent(Utils.getItemStackShortKey(stack), stack);
        }
        List<Map<String, Object>> records = new ArrayList<>();
        for (ItemStack stack : targets.values()) {
            Map<String, Object> record = new LinkedHashMap<>();
            ICraftingHandler page = prototype.getRecipeHandler("item", stack);
            PositionedStack output = page.getResultStack(0);
            record.put("inputItems", new ArrayList<>());
            record.put("outputItems", Utils.getRecipeItems(output));
            record.put("description", description(page));
            records.add(record);
        }
        // The item scan only needs the stacks, and switching the language there would be wasted work.
        if (!RecipeItemVariants.isCollecting() && !records.isEmpty()) {
            Utils.getEnglishTranslation(() -> {
                int index = 0;
                for (ItemStack stack : targets.values()) {
                    records.get(index++)
                        .put("descriptionEnglish", description(prototype.getRecipeHandler("item", stack)));
                }
            });
        }
        return records;
    }

    /** The text drawn under the item, from the handler's {@code details} map. */
    private static String description(ICraftingHandler page) {
        try {
            Map<?, ?> details = (Map<?, ?>) field(page, "details");
            List<?> offsets = (List<?>) field(page, "offsets");
            return (String) details.get(offsets.get(0));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot read AE2 in-world crafting text", e);
        }
    }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass()
            .getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
