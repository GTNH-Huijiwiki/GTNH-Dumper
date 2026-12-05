package com.iouter.gtnhdumper.common.utils.books;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The parts of Witchery's book markup ({@code GuiScreenMarkupBook}) the export needs: {@code [tag=attribute text]}
 * with the tags {@code url}, {@code next}, {@code template}, {@code stack}, {@code img} and {@code h1}.
 */
final class WitcheryMarkup {

    private static final Pattern TAG = Pattern.compile("\\[([a-z0-9]+)(?:=([^\\s\\]]*))?(?:\\s+([^\\]]*))?\\]");
    /** In a template, the stack drawn right after the arrow is what the recipe makes. */
    private static final String ARROW = "arrowrightresult";

    static final class Stack {

        final String name;
        final int damage;

        Stack(String name, int damage) {
            this.name = name;
            this.damage = damage;
        }
    }

    private WitcheryMarkup() {}

    /** Page ids the page links to, in order; a link without an attribute is named by its text. */
    static List<String> links(String markup) {
        Set<String> links = new LinkedHashSet<>();
        for (Matcher tag = TAG.matcher(markup); tag.find();) {
            String name = tag.group(1);
            String attribute = tag.group(2) == null ? "" : tag.group(2);
            // Both tags may carry layout or order arguments after a bar.
            int bar = attribute.indexOf('|');
            if (bar >= 0) attribute = attribute.substring(0, bar);
            if (name.equals("next") && !attribute.isEmpty()) links.add(attribute);
            if (!name.equals("url")) continue;
            String target = attribute.isEmpty() && tag.group(3) != null ? tag.group(3) : attribute;
            target = target.toLowerCase(Locale.ROOT)
                .replace(" ", "");
            if (!target.isEmpty()) links.add(target);
        }
        return new ArrayList<>(links);
    }

    static Set<String> templates(String markup) {
        Set<String> templates = new LinkedHashSet<>();
        for (Matcher tag = TAG.matcher(markup); tag.find();) {
            if (tag.group(1)
                .equals("template") && tag.group(2) != null) templates.add(tag.group(2));
        }
        return templates;
    }

    static String heading(String markup) {
        for (Matcher tag = TAG.matcher(markup); tag.find();) {
            if (tag.group(1)
                .equals("h1") && tag.group(3) != null) return tag.group(3);
        }
        return null;
    }

    static List<String> images(String markup) {
        List<String> images = new ArrayList<>();
        for (Matcher tag = TAG.matcher(markup); tag.find();) {
            if (!tag.group(1)
                .equals("img") || tag.group(2) == null) continue;
            String path = tag.group(2)
                .split("\\|")[0];
            if (path.contains(":") && path.endsWith(".png")) images.add(path);
        }
        return images;
    }

    /**
     * The items a page is about: the stacks written on the page itself, and for every template use the argument that
     * stands for the recipe's result.
     */
    static List<Stack> stacks(String markup, UnaryOperator<String> template) {
        List<Stack> stacks = new ArrayList<>();
        for (Matcher tag = TAG.matcher(markup); tag.find();) {
            String name = tag.group(1);
            if (tag.group(2) == null) continue;
            if (name.equals("stack")) add(stacks, tag.group(2));
            if (name.equals("template") && tag.group(3) != null) {
                int result = resultArgument(template.apply(tag.group(2)));
                if (result < 0) continue;
                for (String argument : tag.group(3)
                    .split("\\s")) {
                    if (argument.startsWith(result + "=")) add(stacks, argument.substring(argument.indexOf('=') + 1));
                }
            }
        }
        return stacks;
    }

    /** The index of the {@code %s} that the arrow points at, or -1 when the template draws no result. */
    static int resultArgument(String template) {
        int arrow = template.indexOf(ARROW);
        if (arrow < 0) return -1;
        int stack = template.indexOf("[stack=%s", arrow);
        if (stack < 0) return -1;
        int index = 0;
        for (int at = template.indexOf("%s"); at >= 0 && at < stack; at = template.indexOf("%s", at + 2)) index++;
        return index;
    }

    /**
     * {@code name|damage|...}; the game reads a name without a mod prefix as vanilla's. {@code empty} and a {@code %s}
     * placeholder are no item.
     */
    private static void add(List<Stack> stacks, String value) {
        String[] parts = value.split("\\|");
        if (parts.length == 0 || parts[0].isEmpty() || parts[0].equals("empty") || parts[0].contains("%")) return;
        int damage = parts.length > 1 && parts[1].matches("\\d+") ? Integer.parseInt(parts[1]) : 0;
        stacks.add(new Stack(parts[0], damage));
    }
}
