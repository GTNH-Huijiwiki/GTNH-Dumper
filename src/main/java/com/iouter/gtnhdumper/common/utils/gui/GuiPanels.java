package com.iouter.gtnhdumper.common.utils.gui;

import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;

import com.cleanroommc.modularui.api.IMuiScreen;
import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.widget.AbstractScrollWidget;
import com.cleanroommc.modularui.widget.Widget;
import com.cleanroommc.modularui.widget.sizer.Area;
import com.cleanroommc.modularui.widgets.ListWidget;
import com.cleanroommc.modularui.widgets.TextWidget;

import gregtech.common.modularui2.widget.CoverTickRateButton;

/**
 * A panel that a button opens over a screen: its picture on its own, its tooltips and its words. The words are read
 * from the widgets, so those scrolled out of sight are kept.
 */
final class GuiPanels {

    private GuiPanels() {}

    /**
     * Where the controls of a screen sit. Words and containers are left out, as a longer name only moves the edges, so
     * that the tiers of one cover come out alike.
     */
    static String shape(GuiScreen screen) {
        StringBuilder found = new StringBuilder();
        if (screen instanceof IMuiScreen mui) {
            for (ModularPanel panel : mui.getScreen()
                .getPanelManager()
                .getOpenPanels()) shape(panel, panel, found);
        }
        return found.toString();
    }

    private static void shape(ModularPanel panel, IWidget widget, StringBuilder found) {
        if (!widget.isEnabled()) return;
        if (widget.getChildren()
            .isEmpty() && !(widget instanceof TextWidget<?>)
            && !(widget instanceof CoverTickRateButton)) {
            found.append(' ')
                .append(
                    widget.getClass()
                        .getName())
                .append(',')
                .append(widget.getArea().x - panel.getArea().x)
                .append(',')
                .append(widget.getArea().y - panel.getArea().y)
                .append(',')
                .append(widget.getArea().width)
                .append(',')
                .append(widget.getArea().height);
        }
        for (IWidget child : widget.getChildren()) shape(panel, child, found);
    }

    static Map<String, Object> read(GuiScreen screen, List<ModularPanel> open, ModularPanel panel, int scale,
        File directory, String name) throws IOException {
        Map<String, Object> result = new LinkedHashMap<>();
        List<ModularPanel> hidden = new ArrayList<>();
        for (ModularPanel other : open) {
            if (other != panel && other.isEnabled()) {
                other.setEnabled(false);
                hidden.add(other);
            }
        }
        List<List<Widget<?>>> lists = new ArrayList<>();
        List<Integer> overflows = new ArrayList<>();
        overflowing(panel, new ArrayList<>(), lists, overflows);
        Runnable restore = null;
        try {
            GuiCapture.Image image;
            int grown = 0;
            if (lists.isEmpty()) {
                image = GuiCapture.capture(screen);
            } else {
                GuiCapture.Image empty = empty(screen, panel);
                Area area = panel.getArea();
                // Where the picture starts from the panel, which moves as the screen grows.
                int left = empty == null ? 0 : empty.crop.x - area.x * scale;
                int top = empty == null ? 0 : empty.crop.y - area.y * scale;
                int height = area.height;
                restore = expand(screen, scale, lists, overflows);
                grown = (panel.getArea().height - height) * scale;
                if (empty == null) {
                    image = GuiCapture.capture(screen);
                } else {
                    GuiCapture.Image content = content(screen, panel);
                    Rectangle crop = new Rectangle(
                        panel.getArea().x * scale + left,
                        panel.getArea().y * scale + top,
                        empty.crop.width,
                        empty.crop.height + grown);
                    BufferedImage picture = lengthen(empty.image, grown, scale);
                    if (content != null) {
                        Graphics2D graphics = picture.createGraphics();
                        graphics.drawImage(content.image, content.crop.x - crop.x, content.crop.y - crop.y, null);
                        graphics.dispose();
                    }
                    image = new GuiCapture.Image(picture, crop);
                }
            }
            if (image != null) {
                ImageIO.write(image.image, "png", new File(directory, name));
                result.put("file", name);
                result.put("size", new int[] { image.crop.width, image.crop.height });
                result.put("tooltips", GuiTooltips.read(panel, scale, image.crop));
                if (grown > 0) result.put("expanded", grown);
            }
        } finally {
            if (restore != null) restore.run();
            for (ModularPanel other : hidden) other.setEnabled(true);
        }
        List<Map<String, Object>> texts = new ArrayList<>();
        texts(panel, false, texts);
        result.put("texts", texts);
        return result;
    }

    /**
     * The lists that hold more than they show, each with the widgets around it from the panel inwards, and by how much.
     */
    private static void overflowing(IWidget widget, List<Widget<?>> path, List<List<Widget<?>>> lists,
        List<Integer> overflows) {
        if (!widget.isEnabled() || !(widget instanceof Widget<?>self)) return;
        path.add(self);
        if (widget instanceof AbstractScrollWidget<?, ?>list && list.getScrollArea()
            .getScrollY() != null) {
            int overflow = list.getScrollArea()
                .getScrollY()
                .getScrollSize()
                - list.getScrollArea()
                    .getScrollY()
                    .getVisibleSize(list.getScrollArea());
            if (overflow > 0) {
                lists.add(new ArrayList<>(path));
                overflows.add(overflow);
            }
        }
        for (IWidget child : widget.getChildren()) overflowing(child, path, lists, overflows);
        path.remove(path.size() - 1);
    }

    /** The panel with nothing on it. */
    private static GuiCapture.Image empty(GuiScreen screen, ModularPanel panel) {
        List<IWidget> shown = new ArrayList<>();
        for (IWidget child : panel.getChildren()) {
            if (child.isEnabled()) {
                child.setEnabled(false);
                shown.add(child);
            }
        }
        try {
            return GuiCapture.capture(screen);
        } finally {
            for (IWidget child : shown) child.setEnabled(true);
        }
    }

    /** What is on the panel, without its background. */
    private static GuiCapture.Image content(GuiScreen screen, ModularPanel panel) {
        IDrawable background = panel.getBackground();
        boolean themeless = panel.isDisableThemeBackground();
        panel.background(IDrawable.EMPTY);
        try {
            return GuiCapture.capture(screen);
        } finally {
            panel.background(background == null ? new IDrawable[0] : new IDrawable[] { background });
            panel.disableThemeBackground(themeless);
        }
    }

    /**
     * Makes an empty panel taller by repeating its middle, so that a picture behind a list is not stretched. An odd
     * number of copies, every other one mirrored, meets both ends without a seam.
     */
    private static BufferedImage lengthen(BufferedImage empty, int grown, int scale) {
        int width = empty.getWidth();
        int height = empty.getHeight();
        int edge = Math.min(height / 4, 32 * scale);
        int band = height - 2 * edge;
        int length = band + grown;
        int copies = 2 * (int) Math.round((length / (double) band - 1) / 2) + 1;
        BufferedImage result = new BufferedImage(width, height + grown, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = result.createGraphics();
        graphics.drawImage(empty, 0, 0, width, edge, 0, 0, width, edge, null);
        for (int copy = 0; copy < copies; copy++) {
            boolean mirrored = copy % 2 == 1;
            graphics.drawImage(
                empty,
                0,
                edge + length * copy / copies,
                width,
                edge + length * (copy + 1) / copies,
                0,
                mirrored ? height - edge : edge,
                width,
                mirrored ? edge : height - edge,
                null);
        }
        graphics
            .drawImage(empty, 0, height + grown - edge, width, height + grown, 0, height - edge, width, height, null);
        graphics.dispose();
        return result;
    }

    /**
     * Makes the panel tall enough for its lists to show all they hold, on a screen made as tall as that takes. The
     * window keeps its size, as only the offscreen picture is drawn this large. Returns what undoes it.
     */
    private static Runnable expand(GuiScreen screen, int scale, List<List<Widget<?>>> lists, List<Integer> overflows) {
        Minecraft mc = Minecraft.getMinecraft();
        int displayHeight = mc.displayHeight;
        int guiScale = mc.gameSettings.guiScale;
        Map<Widget<?>, Integer> heights = new LinkedHashMap<>();
        for (List<Widget<?>> path : lists) {
            for (Widget<?> widget : path) heights.put(widget, widget.getArea().height);
        }
        // A panel may hang from one side of the screen, so there is room for it to grow from either.
        mc.gameSettings.guiScale = scale;
        mc.displayHeight += (2 * Collections.max(overflows) + 400) * scale;
        resize(mc, screen);
        List<Runnable> undo = new ArrayList<>();
        for (int i = 0; i < lists.size(); i++) {
            // Outer widgets first, as the inner ones may follow their size.
            for (Widget<?> widget : lists.get(i)) {
                int height = heights.get(widget);
                int target = height + overflows.get(i);
                if (widget.getArea().height >= target) continue;
                // A list with a size limit takes that for its size, whatever height it is given.
                if (widget instanceof ListWidget<?, ?>list) {
                    list.maxSize(target);
                    undo.add(() -> list.maxSize(height));
                } else {
                    widget.height(target);
                    undo.add(() -> widget.height(height));
                }
                resize(mc, screen);
            }
        }
        return () -> {
            undo.forEach(Runnable::run);
            mc.displayHeight = displayHeight;
            mc.gameSettings.guiScale = guiScale;
            resize(mc, screen);
        };
    }

    /**
     * Lays the whole screen out again. A widget enabled after the screen opened, such as the shard ejection button of
     * the Forge of the Gods, is drawn in its place but keeps its old absolute position, which tooltips are read from,
     * until then.
     */
    static void resize(Minecraft mc, GuiScreen screen) {
        ScaledResolution size = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight);
        screen.setWorldAndResolution(mc, size.getScaledWidth(), size.getScaledHeight());
    }

    private static void texts(IWidget widget, boolean hidden, List<Map<String, Object>> found) {
        boolean concealed = hidden || !widget.isEnabled();
        if (widget instanceof TextWidget<?>text) {
            String line = text.getKey()
                .getFormatted();
            if (!line.trim()
                .isEmpty()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("text", line);
                if (text.getColor() != null) item.put(
                    "color",
                    String.format(
                        "#%06X",
                        text.getColor()
                            .getAsInt() & 0xFFFFFF));
                if (concealed) item.put("hidden", true);
                found.add(item);
            }
        }
        for (IWidget child : widget.getChildren()) texts(child, concealed, found);
    }
}
