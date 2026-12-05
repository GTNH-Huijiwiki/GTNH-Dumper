package com.iouter.gtnhdumper.common.utils.books;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.StatCollector;

import com.iouter.gtnhdumper.common.utils.Utils;

/**
 * Collects the texts of the books in the current language and fills in the English ones in a single language switch at
 * the end, and records what has no translation.
 */
final class BookText {

    private static final Pattern ENGLISH_WORD = Pattern.compile("[A-Za-z]{3}");

    private final List<Runnable> english = new ArrayList<>();
    final Set<String> missingKeys = new TreeSet<>();
    final Set<String> untranslated = new TreeSet<>();

    /** Puts {@code field} and {@code fieldEnglish} for a translation key; nothing when the game has no text for it. */
    void translate(Map<String, Object> target, String field, String key) {
        if (key == null || key.isEmpty()) return;
        if (!StatCollector.canTranslate(key)) {
            missingKeys.add(key);
            return;
        }
        text(target, field, key, () -> StatCollector.translateToLocal(key));
    }

    /** Same for a text the game builds itself; {@code name} identifies it in the report. */
    void text(Map<String, Object> target, String field, String name, Supplier<String> source) {
        String local = source.get();
        if (local == null || local.isEmpty()) return;
        String englishField = field + "English";
        target.put(field, local);
        // Reserves the position next to the local text; Gson leaves out a null value.
        target.put(englishField, null);
        english.add(() -> {
            String value = source.get();
            target.put(englishField, value);
            if (local.equals(value) && ENGLISH_WORD.matcher(value)
                .find()) untranslated.add(name);
        });
    }

    void later(Runnable action) {
        english.add(action);
    }

    void fillEnglish() {
        Utils.getEnglishTranslation(() -> english.forEach(Runnable::run));
        english.clear();
    }

    /** An item as the recipe export writes it: registry name with damage, plus the NBT text when there is one. */
    static Map<String, Object> item(ItemStack stack) {
        if (stack == null || stack.getItem() == null) return null;
        if (Item.itemRegistry.getNameForObject(stack.getItem()) == null) return null;
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("key", Utils.getItemKey(stack));
        String nbt = Utils.getItemNBT(stack);
        if (nbt != null) item.put("nbt", nbt);
        return item;
    }

    /** Distinct items in the given order, or null when there are none. */
    static List<Map<String, Object>> items(Iterable<ItemStack> stacks) {
        if (stacks == null) return null;
        Map<String, Map<String, Object>> distinct = new LinkedHashMap<>();
        for (ItemStack stack : stacks) {
            Map<String, Object> item = item(stack);
            if (item != null) distinct.putIfAbsent(item.get("key") + "|" + item.get("nbt"), item);
        }
        return distinct.isEmpty() ? null : new ArrayList<>(distinct.values());
    }
}
