package com.iouter.gtnhdumper.common.utils.books;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import net.minecraft.block.Block;
import net.minecraft.entity.EntityList;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.util.ResourceLocation;

import com.iouter.gtnhdumper.common.utils.ThaumonomiconAssets;

import codechicken.nei.ItemList;
import cpw.mods.fml.common.registry.GameRegistry;

/**
 * Botania's Lexica Botania, read from the lexicon registry in the order the book lists it. Botania is not a compile
 * dependency, so everything is reflective.
 * <p>
 * {@code displayItems} are the items an entry's pages show; {@code linkedItems} are the further items for which the
 * game opens that entry ({@code LexiconRecipeMappings}).
 */
final class BotaniaBooks {

    private static final String LEXICON = "vazkii.botania.api.lexicon.";

    private BotaniaBooks() {}

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> read(BookText text, ThaumonomiconAssets assets, List<String> problems)
        throws ReflectiveOperationException {
        Class<?> api = Class.forName("vazkii.botania.api.BotaniaAPI");
        List<Comparable<Object>> categories = new ArrayList<>(
            (List<Comparable<Object>>) api.getMethod("getAllCategories")
                .invoke(null));
        Collections.sort(categories);
        Map<Object, List<ItemStack>> linked = linkedItems(problems);

        Map<String, Object> book = BookExport
            .book(text, "botania", new ItemStack(GameRegistry.findItem("Botania", "lexicon")));
        List<Map<String, Object>> categoryRecords = new ArrayList<>();
        List<Map<String, Object>> entryRecords = new ArrayList<>();
        Map<Object, Boolean> seen = new IdentityHashMap<>();
        for (Object category : categories) {
            String categoryKey = (String) call(category, "getUnlocalizedName");
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("key", categoryKey);
            text.translate(record, "name", categoryKey);
            record.put("icon", assets.add((ResourceLocation) call(category, "getIcon")));
            categoryRecords.add(record);
            List<Comparable<Object>> entries = new ArrayList<>((List<Comparable<Object>>) field(category, "entries"));
            Collections.sort(entries);
            for (Object entry : entries) {
                seen.put(entry, true);
                entryRecords.add(entry(text, assets, entry, categoryKey, linked.get(entry), problems));
            }
        }
        for (Object entry : (List<?>) api.getMethod("getAllEntries")
            .invoke(null)) {
            if (!seen.containsKey(entry))
                problems.add("botania entry in no category: " + call(entry, "getUnlocalizedName"));
        }
        book.put("categories", categoryRecords);
        book.put("entries", entryRecords);
        return Collections.singletonList(book);
    }

    /** Asks the game for the entry of every item NEI lists. */
    private static Map<Object, List<ItemStack>> linkedItems(List<String> problems) throws ReflectiveOperationException {
        Class<?> mappings = Class.forName(LEXICON + "LexiconRecipeMappings");
        java.lang.reflect.Method lookup = mappings.getMethod("getDataForStack", ItemStack.class);
        Map<Object, List<ItemStack>> linked = new IdentityHashMap<>();
        Set<String> failed = new TreeSet<>();
        for (ItemStack stack : ItemList.items) {
            if (stack == null || stack.getItem() == null) continue;
            try {
                Object data = lookup.invoke(null, stack);
                if (data != null) linked.computeIfAbsent(field(data, "entry"), entry -> new ArrayList<>())
                    .add(stack);
            } catch (java.lang.reflect.InvocationTargetException e) {
                failed.add(String.valueOf(net.minecraft.item.Item.itemRegistry.getNameForObject(stack.getItem())));
            }
        }
        for (String name : failed) problems.add("botania lexicon lookup failed for " + name);
        return linked;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> entry(BookText text, ThaumonomiconAssets assets, Object entry, String category,
        List<ItemStack> linked, List<String> problems) throws ReflectiveOperationException {
        String key = (String) call(entry, "getUnlocalizedName");
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("key", key);
        record.put("category", category);
        text.translate(record, "title", key);
        text.translate(record, "tagline", (String) call(entry, "getTagline"));
        Object knowledge = call(entry, "getKnowledgeType");
        if (knowledge != null) {
            record.put("knowledge", field(knowledge, "id"));
            text.translate(record, "knowledgeName", (String) call(knowledge, "getUnlocalizedName"));
        }
        if (!(Boolean) call(entry, "isVisible")) record.put("hidden", true);
        record.put("icon", BookText.item((ItemStack) call(entry, "getIcon")));
        List<Map<String, Object>> display = BookText.items((List<ItemStack>) call(entry, "getDisplayedRecipes"));
        record.put("displayItems", display);
        List<Map<String, Object>> extra = BookText.items(linked);
        if (extra != null && display != null) extra.removeAll(display);
        if (extra != null && !extra.isEmpty()) record.put("linkedItems", extra);
        List<Map<String, Object>> pages = new ArrayList<>();
        for (Object page : (List<?>) field(entry, "pages")) pages.add(page(text, assets, page, problems));
        record.put("pages", pages);
        return record;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> page(BookText text, ThaumonomiconAssets assets, Object page,
        List<String> problems) throws ReflectiveOperationException {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("type", type(page.getClass()));
        text.translate(record, "text", (String) call(page, "getUnlocalizedName"));
        if (Class.forName(LEXICON + "ITwoNamedPage")
            .isInstance(page)) text.translate(record, "secondText", (String) call(page, "getSecondUnlocalizedName"));
        record.put("items", BookText.items((List<ItemStack>) call(page, "getDisplayedRecipes")));
        Object resource = optionalField(page, "resource");
        if (resource instanceof ResourceLocation location) record.put("image", assets.add(location));
        Object entity = optionalField(page, "entityConstructor");
        if (entity instanceof Constructor<?>constructor)
            record.put("entity", EntityList.classToStringMapping.get(constructor.getDeclaringClass()));
        Object dropped = optionalField(page, "shedStack");
        if (dropped instanceof ItemStack stack) record.put("droppedItem", BookText.item(stack));
        Object set = optionalField(page, "set");
        if (set != null && set.getClass()
            .getName()
            .endsWith("MultiblockSet")) multiblock(record, set, problems);
        return record;
    }

    /** The structure a multiblock page draws, in its unrotated form. */
    private static void multiblock(Map<String, Object> record, Object set, List<String> problems)
        throws ReflectiveOperationException {
        Object multiblock = set.getClass()
            .getMethod("getForIndex", int.class)
            .invoke(set, 0);
        @SuppressWarnings("unchecked")
        List<ItemStack> materials = (List<ItemStack>) field(multiblock, "materials");
        List<Map<String, Object>> counted = new ArrayList<>();
        for (ItemStack stack : materials) {
            Map<String, Object> item = BookText.item(stack);
            if (item == null) continue;
            if (stack.stackSize != 1) item.put("amount", stack.stackSize);
            counted.add(item);
        }
        record.put("materials", counted);
        List<Map<String, Object>> blocks = new ArrayList<>();
        for (Object component : (List<?>) field(multiblock, "components")) {
            Block block = (Block) field(component, "block");
            ChunkCoordinates position = (ChunkCoordinates) field(component, "relPos");
            Map<String, Object> placed = new LinkedHashMap<>();
            placed.put("x", position.posX);
            placed.put("y", position.posY);
            placed.put("z", position.posZ);
            placed.put("block", Block.blockRegistry.getNameForObject(block));
            int meta = (Integer) field(component, "meta");
            if (meta != 0) placed.put("meta", meta);
            blocks.add(placed);
        }
        record.put("structure", blocks);
    }

    /** {@code PageCraftingRecipe} → {@code craftingRecipe}. */
    static String type(Class<?> page) {
        String name = page.getSimpleName();
        if (name.startsWith("Page") && name.length() > 4) name = name.substring(4);
        return name.isEmpty() ? "page" : Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    private static Object call(Object target, String method) throws ReflectiveOperationException {
        return target.getClass()
            .getMethod(method)
            .invoke(target);
    }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        Field field = find(target.getClass(), name);
        if (field == null) throw new NoSuchFieldException(
            target.getClass()
                .getName() + "."
                + name);
        return field.get(target);
    }

    private static Object optionalField(Object target, String name) throws ReflectiveOperationException {
        Field field = find(target.getClass(), name);
        return field == null ? null : field.get(target);
    }

    private static Field find(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) if (field.getName()
                .equals(name)) {
                    field.setAccessible(true);
                    return field;
                }
        }
        return null;
    }
}
