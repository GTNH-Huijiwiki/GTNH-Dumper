package com.iouter.gtnhdumper.common.utils.books;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

import com.iouter.gtnhdumper.common.utils.ThaumonomiconAssets;

import codechicken.nei.ItemList;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;

/**
 * The OpenComputers manual and the pages Computronics adds to it: Markdown files, one entry each, read through the
 * resource manager so resource packs apply. {@code linkedItems} are the items whose manual key opens the page
 * ({@code li.cil.oc.api.Manual.pathFor}). OpenComputers is not a compile dependency.
 */
final class ManualBooks {

    private static final Pattern IMAGE = Pattern.compile("!\\[[^\\]]*\\]\\(([^)]+)\\)");

    private static final class Source {

        final String id;
        final String modId;
        final String domain;
        final String root;
        /** How {@code Manual.pathFor} starts a path of these pages. */
        final String manualPrefix;
        final Map<String, Map<String, Object>> entries = new LinkedHashMap<>();
        final Map<String, List<ItemStack>> items = new LinkedHashMap<>();

        Source(String id, String modId, String domain, String root, String manualPrefix) {
            this.id = id;
            this.modId = modId;
            this.domain = domain;
            this.root = root;
            this.manualPrefix = manualPrefix;
        }
    }

    private ManualBooks() {}

    static List<Map<String, Object>> read(BookText text, ThaumonomiconAssets assets, List<String> problems)
        throws IOException, ReflectiveOperationException {
        List<Source> sources = new ArrayList<>();
        sources.add(new Source("opencomputers", "OpenComputers", "opencomputers", "doc/", "%LANGUAGE%/"));
        if (Loader.isModLoaded("computronics")) sources.add(
            new Source(
                "computronics",
                "computronics",
                "computronics",
                "doc/opencomputers/computronics/",
                "computronics/%LANGUAGE%/"));
        ItemStack manual = manualItem();
        String language = Minecraft.getMinecraft()
            .getLanguageManager()
            .getCurrentLanguage()
            .getLanguageCode();
        for (Source source : sources) pages(source, language, assets, problems);
        link(sources, problems);

        List<Map<String, Object>> books = new ArrayList<>();
        for (Source source : sources) {
            Map<String, Object> book = BookExport.book(text, source.id, manual);
            Set<String> categories = new TreeSet<>();
            for (Map.Entry<String, Map<String, Object>> entry : source.entries.entrySet()) {
                Object category = entry.getValue()
                    .get("category");
                if (category != null) categories.add((String) category);
                entry.getValue()
                    .put("linkedItems", BookText.items(source.items.get(entry.getKey())));
            }
            List<Map<String, Object>> categoryRecords = new ArrayList<>();
            for (String category : categories) {
                Map<String, Object> record = new LinkedHashMap<>();
                record.put("key", category);
                categoryRecords.add(record);
            }
            book.put("categories", categoryRecords);
            book.put("entries", new ArrayList<>(source.entries.values()));
            books.add(book);
        }
        return books;
    }

    private static ItemStack manualItem() throws ReflectiveOperationException {
        Object info = Class.forName("li.cil.oc.api.Items")
            .getMethod("get", String.class)
            .invoke(null, "manual");
        Method create = Class.forName("li.cil.oc.api.detail.ItemInfo")
            .getMethod("createItemStack", int.class);
        return (ItemStack) create.invoke(info, 1);
    }

    private static void pages(Source source, String language, ThaumonomiconAssets assets, List<String> problems)
        throws IOException {
        Set<String> paths = new TreeSet<>();
        for (String code : new LinkedHashSet<>(Arrays.asList("en_US", language)))
            paths.addAll(list(source, source.root + code + "/"));
        if (paths.isEmpty()) problems.add(source.id + ": no manual pages found in the mod file");
        for (String path : paths) {
            String english = read(source, source.root + "en_US/" + path);
            String local = language.equals("en_US") ? english : read(source, source.root + language + "/" + path);
            // The game shows the English page when the language has none.
            if (local == null) local = english;
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("key", path);
            int slash = path.lastIndexOf('/');
            if (slash > 0) entry.put("category", path.substring(0, slash));
            entry.put("title", MarkdownPages.title(local));
            entry.put("titleEnglish", MarkdownPages.title(english));
            String redirect = MarkdownPages.redirect(path, english != null ? english : local);
            if (redirect != null) entry.put("redirect", redirect);
            else {
                Map<String, Object> page = new LinkedHashMap<>();
                page.put("type", "markdown");
                page.put("text", local);
                page.put("textEnglish", english);
                Set<String> images = new LinkedHashSet<>();
                for (String content : new String[] { local, english }) {
                    if (content == null) continue;
                    for (Matcher image = IMAGE.matcher(content); image.find();) images.add(image.group(1));
                }
                for (String image : images) {
                    // Texture images only; item:, block: and oredict: references are drawn from items.
                    if (image.startsWith(source.domain + ":") && image.endsWith(".png"))
                        assets.add(new ResourceLocation(image));
                }
                if (!images.isEmpty()) page.put("images", new ArrayList<>(images));
                List<Map<String, Object>> list = new ArrayList<>();
                list.add(page);
                entry.put("pages", list);
            }
            source.entries.put(path, entry);
        }
    }

    /** Markdown files under a directory of the mod's assets; the resource manager cannot list them. */
    private static Set<String> list(Source source, String directory) throws IOException {
        ModContainer mod = Loader.instance()
            .getIndexedModList()
            .get(source.modId);
        if (mod == null) throw new IOException("Mod container not found: " + source.modId);
        String prefix = "assets/" + source.domain + "/" + directory;
        Set<String> paths = new TreeSet<>();
        File file = mod.getSource();
        if (file.isDirectory()) {
            Path root = file.toPath()
                .resolve(prefix);
            if (!Files.isDirectory(root)) return paths;
            try (java.util.stream.Stream<Path> walk = Files.walk(root)) {
                walk.filter(Files::isRegularFile)
                    .map(
                        path -> root.relativize(path)
                            .toString()
                            .replace(File.separatorChar, '/'))
                    .filter(path -> path.endsWith(".md"))
                    .forEach(paths::add);
            }
            return paths;
        }
        try (ZipFile jar = new ZipFile(file)) {
            for (Enumeration<? extends ZipEntry> entries = jar.entries(); entries.hasMoreElements();) {
                String name = entries.nextElement()
                    .getName();
                if (name.startsWith(prefix) && name.endsWith(".md")) paths.add(name.substring(prefix.length()));
            }
        }
        return paths;
    }

    /** The file's content, or null when this language has no such page. */
    private static String read(Source source, String path) throws IOException {
        try (BufferedReader reader = new BufferedReader(
            new InputStreamReader(
                Minecraft.getMinecraft()
                    .getResourceManager()
                    .getResource(new ResourceLocation(source.domain, path))
                    .getInputStream(),
                StandardCharsets.UTF_8))) {
            StringBuilder content = new StringBuilder();
            for (String line = reader.readLine(); line != null; line = reader.readLine()) content.append(line)
                .append('\n');
            return content.toString();
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    /** Asks the game for the manual page of every item NEI lists, following redirects. */
    private static void link(List<Source> sources, List<String> problems) throws ReflectiveOperationException {
        Method pathFor = Class.forName("li.cil.oc.api.Manual")
            .getMethod("pathFor", ItemStack.class);
        Set<String> unknown = new TreeSet<>();
        Set<String> failed = new TreeSet<>();
        for (ItemStack stack : ItemList.items) {
            if (stack == null || stack.getItem() == null) continue;
            String path;
            try {
                path = (String) pathFor.invoke(null, stack);
            } catch (java.lang.reflect.InvocationTargetException e) {
                failed.add(String.valueOf(net.minecraft.item.Item.itemRegistry.getNameForObject(stack.getItem())));
                continue;
            }
            if (path == null) continue;
            Source source = null;
            // The longer prefix first: Computronics' pages sit in a folder of their own.
            for (Source candidate : sources) {
                if (path.startsWith(candidate.manualPrefix)
                    && (source == null || candidate.manualPrefix.length() > source.manualPrefix.length()))
                    source = candidate;
            }
            if (source == null) {
                unknown.add(path);
                continue;
            }
            String key = path.substring(source.manualPrefix.length());
            int anchor = key.indexOf('#');
            if (anchor >= 0) key = key.substring(0, anchor);
            for (int hop = 0; hop < 8 && source.entries.containsKey(key); hop++) {
                String redirect = (String) source.entries.get(key)
                    .get("redirect");
                if (redirect == null) break;
                key = redirect;
            }
            if (source.entries.containsKey(key)) source.items.computeIfAbsent(key, ignored -> new ArrayList<>())
                .add(stack);
            else unknown.add(path);
        }
        for (String path : unknown) problems.add("manual path without a page: " + path);
        for (String name : failed) problems.add("manual lookup failed for " + name);
    }
}
