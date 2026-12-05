package com.iouter.gtnhdumper.common.utils.books;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IResource;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.StatCollector;

import com.emoniph.witchery.Witchery;
import com.emoniph.witchery.client.gui.GuiScreenWitchcraftBook;
import com.emoniph.witchery.crafting.DistilleryRecipes;
import com.emoniph.witchery.crafting.KettleRecipes;
import com.emoniph.witchery.infusion.infusions.symbols.EffectRegistry;
import com.emoniph.witchery.infusion.infusions.symbols.SymbolEffect;
import com.emoniph.witchery.item.ItemGeneral;
import com.iouter.gtnhdumper.common.utils.ThaumonomiconAssets;

import cpw.mods.fml.common.registry.GameRegistry;

/**
 * Witchery's books other than the two biome books (those are part of {@code biomes}).
 * <ul>
 * <li>The seven books of {@code GuiScreenWitchcraftBook}: their pages are built by constructing the screen (never
 * shown). One entry per page. The Symbology book hides symbols the player has not learned, so its pages come from the
 * symbol registry.</li>
 * <li>Witches' Brews and Observations of an Immortal: markup pages stored in the language files. One entry per page id,
 * in the order the links reach them; the templates they use are listed separately.</li>
 * </ul>
 */
final class WitcheryBooks {

    private WitcheryBooks() {}

    static List<Map<String, Object>> read(BookText text, ThaumonomiconAssets assets, List<String> problems)
        throws ReflectiveOperationException, IOException {
        ItemGeneral generic = Witchery.Items.GENERIC;
        List<Map<String, Object>> books = new ArrayList<>();
        books.add(screenBook(text, assets, "witchery.oven", generic.itemBookOven.createStack(), null));
        books.add(
            screenBook(
                text,
                assets,
                "witchery.distilling",
                generic.itemBookDistilling.createStack(),
                distilleryOutputs()));
        books.add(screenBook(text, assets, "witchery.rites", generic.itemBookCircleMagic.createStack(), null));
        books.add(screenBook(text, assets, "witchery.brews", generic.itemBookInfusions.createStack(), kettleOutputs()));
        books.add(screenBook(text, assets, "witchery.herbology", generic.itemBookHerbology.createStack(), null));
        books.add(symbology(text, generic.itemBookWands.createStack()));
        books.add(screenBook(text, assets, "witchery.burning", generic.itemBookBurning.createStack(), null));
        books.add(markupBook(text, assets, "cauldronbook", problems));
        books.add(markupBook(text, assets, "vampirebook", problems));
        return books;
    }

    private static List<List<ItemStack>> distilleryOutputs() {
        List<List<ItemStack>> outputs = new ArrayList<>();
        for (DistilleryRecipes.DistilleryRecipe recipe : DistilleryRecipes.instance().recipes) {
            List<ItemStack> stacks = new ArrayList<>();
            Collections.addAll(stacks, recipe.outputs);
            outputs.add(stacks);
        }
        return outputs;
    }

    private static List<List<ItemStack>> kettleOutputs() {
        List<List<ItemStack>> outputs = new ArrayList<>();
        for (KettleRecipes.KettleRecipe recipe : KettleRecipes.instance().recipes) {
            if (recipe.inBook) outputs.add(Collections.singletonList(recipe.output));
        }
        return outputs;
    }

    private static List<NBTTagCompound> screenPages(ItemStack book) {
        try {
            GuiScreenWitchcraftBook screen = new GuiScreenWitchcraftBook(
                Minecraft.getMinecraft().thePlayer,
                book.copy());
            Field field = GuiScreenWitchcraftBook.class.getDeclaredField("bookPages");
            field.setAccessible(true);
            NBTTagList list = (NBTTagList) field.get(screen);
            List<NBTTagCompound> pages = new ArrayList<>();
            for (int i = 0; i < list.tagCount(); i++) pages.add(list.getCompoundTagAt(i));
            return pages;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot read a Witchery book", e);
        }
    }

    /** {@code recipeOutputs} belong to the pages after the introduction, in order. */
    private static Map<String, Object> screenBook(BookText text, ThaumonomiconAssets assets, String id, ItemStack item,
        List<List<ItemStack>> recipeOutputs) {
        Map<String, Object> book = BookExport.book(text, id, item);
        List<NBTTagCompound> pages = screenPages(item);
        if (recipeOutputs != null && recipeOutputs.size() != pages.size() - 1) throw new IllegalStateException(
            id + ": " + (pages.size() - 1) + " recipe pages but " + recipeOutputs.size() + " recipes");
        List<Map<String, Object>> records = new ArrayList<>();
        List<Map<String, Object>> entries = new ArrayList<>();
        for (int i = 0; i < pages.size(); i++) {
            NBTTagCompound page = pages.get(i);
            List<ItemStack> outputs = recipeOutputs == null || i == 0 ? null : recipeOutputs.get(i - 1);
            Map<String, Object> record = new LinkedHashMap<>();
            record.put(
                "type",
                page.hasKey("Image") ? "plant" : page.hasKey("Circles") ? "rite" : outputs != null ? "recipe" : "text");
            put(record, "text", page, "Summary");
            put(record, "circleText", page, "Summary2");
            if (page.hasKey("Circles")) {
                List<Integer> circles = new ArrayList<>();
                for (byte circle : page.getByteArray("Circles")) circles.add((int) circle);
                record.put("circles", circles);
            }
            put(record, "details", page, "Details");
            if (page.hasKey("Image")) record.put("image", assets.add(new ResourceLocation(page.getString("Image"))));
            record.put("items", BookText.items(outputs));
            records.add(record);
            entries.add(pageEntry(i, record, BookText.items(outputs)));
        }
        text.later(() -> {
            List<NBTTagCompound> english = screenPages(item);
            if (english.size() != pages.size())
                throw new IllegalStateException(id + ": page count changes by language");
            for (int i = 0; i < english.size(); i++) {
                Map<String, Object> record = records.get(i);
                put(record, "textEnglish", english.get(i), "Summary");
                put(record, "circleTextEnglish", english.get(i), "Summary2");
                put(record, "detailsEnglish", english.get(i), "Details");
                Map<String, Object> entry = entries.get(i);
                entry.put("titleEnglish", title((String) record.get("textEnglish")));
            }
        });
        book.put("entries", entries);
        return book;
    }

    private static void put(Map<String, Object> record, String field, NBTTagCompound page, String tag) {
        if (page.hasKey(tag) && !page.getString(tag)
            .isEmpty()) record.put(field, page.getString(tag));
    }

    /** One entry for one page, numbered from 1 like the book; the title is the page's first line. */
    private static Map<String, Object> pageEntry(int index, Map<String, Object> page, List<Map<String, Object>> items) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("key", String.valueOf(index + 1));
        entry.put("title", title((String) page.get("text")));
        entry.put("titleEnglish", null);
        entry.put("displayItems", items);
        entry.put("pages", Collections.singletonList(page));
        return entry;
    }

    /** The first non-empty line without formatting codes, unless it is running text. */
    static String title(String text) {
        if (text == null) return null;
        for (String line : text.split("\n")) {
            String plain = EnumChatFormatting.getTextWithoutFormattingCodes(line)
                .trim();
            if (!plain.isEmpty()) return plain.length() <= 60 ? plain : null;
        }
        return null;
    }

    private static List<String> symbolPages(ItemStack item) {
        List<String> texts = new ArrayList<>();
        texts.add(
            screenPages(item).get(0)
                .getString("Summary"));
        for (SymbolEffect effect : EffectRegistry.instance()
            .getEffects()) texts.add(effect.getDescription());
        return texts;
    }

    private static Map<String, Object> symbology(BookText text, ItemStack item) {
        Map<String, Object> book = BookExport.book(text, "witchery.wands", item);
        List<String> pages = symbolPages(item);
        List<Map<String, Object>> records = new ArrayList<>();
        List<Map<String, Object>> entries = new ArrayList<>();
        for (int i = 0; i < pages.size(); i++) {
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("type", i == 0 ? "text" : "symbol");
            record.put("text", pages.get(i));
            record.put("textEnglish", null);
            records.add(record);
            entries.add(pageEntry(i, record, null));
        }
        text.later(() -> {
            List<String> english = symbolPages(item);
            for (int i = 0; i < english.size(); i++) {
                records.get(i)
                    .put("textEnglish", english.get(i));
                entries.get(i)
                    .put("titleEnglish", title(english.get(i)));
            }
        });
        book.put("entries", entries);
        return book;
    }

    /** Page ids of a markup book: every key of its prefix in the language files. */
    private static Set<String> pageIds(String prefix) throws IOException {
        Set<String> ids = new TreeSet<>();
        String current = Minecraft.getMinecraft()
            .getLanguageManager()
            .getCurrentLanguage()
            .getLanguageCode();
        for (String language : new LinkedHashSet<>(java.util.Arrays.asList("en_US", current))) {
            ResourceLocation location = new ResourceLocation("witchery", "lang/" + language + ".lang");
            for (Object resource : Minecraft.getMinecraft()
                .getResourceManager()
                .getAllResources(location)) {
                try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(((IResource) resource).getInputStream(), StandardCharsets.UTF_8))) {
                    for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                        int equals = line.indexOf('=');
                        if (equals > 0 && line.startsWith(prefix)) ids.add(line.substring(prefix.length(), equals));
                    }
                }
            }
        }
        return ids;
    }

    private static Map<String, Object> markupBook(BookText text, ThaumonomiconAssets assets, String name,
        List<String> problems) throws IOException {
        String id = "witchery." + name;
        String prefix = "witchery:" + name + ".";
        Map<String, Object> book = BookExport.book(text, id, new ItemStack(GameRegistry.findItem("witchery", name)));
        Set<String> ids = pageIds(prefix);
        Set<String> templates = new TreeSet<>();
        for (String page : ids)
            templates.addAll(WitcheryMarkup.templates(StatCollector.translateToLocal(prefix + page)));

        // Reading order: the table of contents, then whatever its links reach.
        Set<String> order = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add("toc");
        while (!queue.isEmpty()) {
            String page = queue.removeFirst();
            if (!ids.contains(page) || !order.add(page)) continue;
            for (String target : WitcheryMarkup.links(StatCollector.translateToLocal(prefix + page))) {
                if (!ids.contains(target)) problems.add(id + ": link from " + page + " to missing page " + target);
                queue.add(target);
            }
        }
        Set<String> unlinked = new TreeSet<>(ids);
        unlinked.removeAll(order);
        unlinked.removeAll(templates);

        List<Map<String, Object>> entries = new ArrayList<>();
        List<String> all = new ArrayList<>(order);
        all.addAll(unlinked);
        for (String page : all) {
            String source = StatCollector.translateToLocal(prefix + page);
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("key", page);
            text.text(
                entry,
                "title",
                prefix + page,
                () -> WitcheryMarkup.heading(StatCollector.translateToLocal(prefix + page)));
            if (unlinked.contains(page)) entry.put("unlinked", true);
            List<ItemStack> stacks = new ArrayList<>();
            for (WitcheryMarkup.Stack reference : WitcheryMarkup
                .stacks(source, template -> StatCollector.translateToLocal(prefix + template))) {
                Item item = (Item) Item.itemRegistry.getObject(reference.name);
                if (item == null) problems.add(id + ": unknown item " + reference.name + " on page " + page);
                else stacks.add(new ItemStack(item, 1, reference.damage));
            }
            entry.put("displayItems", BookText.items(stacks));
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("type", "markup");
            text.translate(record, "text", prefix + page);
            record.put("items", BookText.items(stacks));
            images(assets, source);
            entry.put("pages", Collections.singletonList(record));
            entries.add(entry);
        }
        List<Map<String, Object>> templateRecords = new ArrayList<>();
        for (String template : templates) {
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("key", template);
            text.translate(record, "text", prefix + template);
            images(assets, StatCollector.translateToLocal(prefix + template));
            templateRecords.add(record);
        }
        book.put("entries", entries);
        book.put("templates", templateRecords);
        return book;
    }

    private static void images(ThaumonomiconAssets assets, String markup) {
        for (String image : WitcheryMarkup.images(markup)) assets.add(new ResourceLocation(image));
    }
}
