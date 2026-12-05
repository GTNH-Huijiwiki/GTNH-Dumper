package com.iouter.gtnhdumper.common.utils.books;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.item.ItemStack;

import com.iouter.gtnhdumper.GTNHDumper;
import com.iouter.gtnhdumper.common.utils.ThaumonomiconAssets;

import cpw.mods.fml.common.Loader;

/**
 * The in-game books: Botania's lexicon, Witchery's books and the OpenComputers manual (with Computronics' pages).
 * <p>
 * Writes {@code books/<mod>.json} as {@code {"books": [...]}}, the images the pages refer to under
 * {@code books/assets/<domain>/<path>} and {@code books/report.json}. A book is
 * {@code {id, item, name, nameEnglish, categories[], entries[{key, category, title, pages[]}]}}; fields without
 * content are left out, texts keep their formatting codes and in-book links, and items are written like recipe items.
 */
public final class BookExport {

    private BookExport() {}

    /** Whether any mod with an exportable book is present. */
    public static boolean available() {
        return Loader.isModLoaded("Botania") || Loader.isModLoaded("witchery") || Loader.isModLoaded("OpenComputers");
    }

    public static void write(File directory) throws Exception {
        BookText text = new BookText();
        ThaumonomiconAssets assets = ThaumonomiconAssets.into(new File(directory, "assets"));
        List<String> problems = new ArrayList<>();
        Map<String, List<Map<String, Object>>> files = new LinkedHashMap<>();
        if (Loader.isModLoaded("Botania")) files.put("botania", BotaniaBooks.read(text, assets, problems));
        if (Loader.isModLoaded("witchery")) files.put("witchery", WitcheryBooks.read(text, assets, problems));
        if (Loader.isModLoaded("OpenComputers")) files.put("opencomputers", ManualBooks.read(text, assets, problems));
        text.fillEnglish();

        Map<String, Object> counts = new LinkedHashMap<>();
        for (List<Map<String, Object>> books : files.values()) for (Map<String, Object> book : books) {
            List<?> entries = (List<?>) book.get("entries");
            int pages = 0;
            for (Object entry : entries) {
                List<?> list = (List<?>) ((Map<?, ?>) entry).get("pages");
                if (list != null) pages += list.size();
            }
            if (pages == 0) throw new IllegalStateException("Book without pages: " + book.get("id"));
            Map<String, Object> count = new LinkedHashMap<>();
            count.put("entries", entries.size());
            count.put("pages", pages);
            counts.put((String) book.get("id"), count);
        }
        Files.createDirectories(directory.toPath());
        for (Map.Entry<String, List<Map<String, Object>>> file : files.entrySet()) {
            Map<String, Object> content = new LinkedHashMap<>();
            content.put("books", file.getValue());
            write(new File(directory, file.getKey() + ".json"), content);
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("books", counts);
        report.put("problems", problems);
        report.put("missingAssets", assets.missing());
        report.put("missingKeys", text.missingKeys);
        report.put("untranslated", text.untranslated);
        write(new File(directory, "report.json"), report);
        GTNHDumper.info("Books: " + counts.size() + " books, " + problems.size() + " problems");
    }

    private static void write(File file, Object content) throws IOException {
        Files.write(
            file.toPath(),
            GTNHDumper.GSON.toJson(content)
                .getBytes(StandardCharsets.UTF_8));
    }

    /** The common head of a book: id, the item that opens it and that item's name. */
    static Map<String, Object> book(BookText text, String id, ItemStack item) {
        Map<String, Object> book = new LinkedHashMap<>();
        book.put("id", id);
        book.put("item", BookText.item(item));
        if (item != null) text.text(book, "name", id + " name", item::getDisplayName);
        return book;
    }
}
