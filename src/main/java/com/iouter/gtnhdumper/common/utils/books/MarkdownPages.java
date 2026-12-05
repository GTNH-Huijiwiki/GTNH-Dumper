package com.iouter.gtnhdumper.common.utils.books;

import java.util.ArrayDeque;
import java.util.Deque;

/** The two things the OpenComputers manual reads from a page's text besides rendering it. */
final class MarkdownPages {

    private static final String REDIRECT = "#redirect ";

    private MarkdownPages() {}

    /** The first level-one heading, or null. */
    static String title(String content) {
        if (content == null) return null;
        for (String line : content.split("\n")) {
            if (line.startsWith("# ")) return line.substring(2)
                .trim();
        }
        return null;
    }

    /** The page a {@code #redirect target} first line points to, resolved against {@code path}; null otherwise. */
    static String redirect(String path, String content) {
        if (content == null) return null;
        String first = content.split("\n", 2)[0].trim();
        if (!first.regionMatches(true, 0, REDIRECT, 0, REDIRECT.length())) return null;
        return resolve(
            path,
            first.substring(REDIRECT.length())
                .trim());
    }

    static String resolve(String path, String target) {
        Deque<String> parts = new ArrayDeque<>();
        if (!target.startsWith("/")) {
            String[] folders = path.split("/");
            for (int i = 0; i < folders.length - 1; i++) parts.addLast(folders[i]);
        }
        for (String part : target.split("/")) {
            if (part.equals("..")) parts.pollLast();
            else if (!part.isEmpty() && !part.equals(".")) parts.addLast(part);
        }
        return String.join("/", parts);
    }
}
