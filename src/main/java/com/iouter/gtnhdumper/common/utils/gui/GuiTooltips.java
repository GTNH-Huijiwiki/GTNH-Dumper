package com.iouter.gtnhdumper.common.utils.gui;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.gui.GuiScreen;

import com.cleanroommc.modularui.api.IMuiScreen;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.drawable.text.RichText;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.RichTooltip;
import com.gtnewhorizons.modularui.api.drawable.Text;
import com.gtnewhorizons.modularui.api.screen.ModularWindow;
import com.gtnewhorizons.modularui.api.widget.IWidgetParent;
import com.gtnewhorizons.modularui.api.widget.Widget;
import com.gtnewhorizons.modularui.common.internal.wrapper.ModularGui;

/**
 * Reads the tooltips of a ModularUI screen from its widgets, so they can be published next to the image instead of
 * being drawn into it. A button that has several states reports the tooltip of the one it is in. Screens built from
 * vanilla buttons draw their tooltips while rendering and are not covered.
 */
final class GuiTooltips {

    private GuiTooltips() {}

    /** Positions and sizes are pixels of the saved image. */
    static List<Map<String, Object>> read(GuiScreen screen, int scale, Rectangle crop) {
        List<Map<String, Object>> found = new ArrayList<>();
        if (screen instanceof IMuiScreen mui) {
            for (ModularPanel panel : mui.getScreen()
                .getPanelManager()
                .getOpenPanels()) {
                walk(panel, scale, crop, found);
            }
        } else if (screen instanceof ModularGui gui) {
            for (ModularWindow window : gui.getContext()
                .getOpenWindows()) {
                for (Widget widget : window.getChildren()) walk(widget, scale, crop, found);
            }
        }
        return found;
    }

    /** The tooltips of one panel. Positions and sizes are pixels of the saved image. */
    static List<Map<String, Object>> read(ModularPanel panel, int scale, Rectangle crop) {
        List<Map<String, Object>> found = new ArrayList<>();
        walk(panel, scale, crop, found);
        return found;
    }

    private static void walk(IWidget widget, int scale, Rectangle crop, List<Map<String, Object>> found) {
        if (!widget.isEnabled()) return;
        if (widget instanceof com.cleanroommc.modularui.widget.Widget<?>own) {
            List<String> lines = lines(own);
            if (!lines.isEmpty()) {
                add(
                    found,
                    widget.getClass(),
                    widget.getArea().x,
                    widget.getArea().y,
                    widget.getArea().width,
                    widget.getArea().height,
                    lines,
                    scale,
                    crop);
            }
        }
        for (IWidget child : widget.getChildren()) walk(child, scale, crop, found);
    }

    /** The tooltip a ModularUI 2 widget would show now; empty when it has none. */
    static List<String> lines(com.cleanroommc.modularui.widget.Widget<?> widget) {
        RichTooltip tooltip = widget.getTooltip();
        if (tooltip == null) return new ArrayList<>();
        tooltip.markDirty();
        tooltip.buildTooltip();
        if (tooltip.isEmpty() || !(tooltip.getRichText() instanceof RichText text)) return new ArrayList<>();
        return new ArrayList<>(text.getAsStrings());
    }

    private static void walk(Widget widget, int scale, Rectangle crop, List<Map<String, Object>> found) {
        if (!widget.isEnabled()) return;
        if (widget.hasTooltip()) {
            List<String> lines = new ArrayList<>();
            for (Text line : widget.getTooltip()) lines.add(line.getFormatted());
            add(
                found,
                widget.getClass(),
                widget.getAbsolutePos().x,
                widget.getAbsolutePos().y,
                widget.getSize().width,
                widget.getSize().height,
                lines,
                scale,
                crop);
        }
        if (widget instanceof IWidgetParent parent) {
            for (Widget child : parent.getChildren()) walk(child, scale, crop, found);
        }
    }

    private static void add(List<Map<String, Object>> found, Class<?> type, int x, int y, int width, int height,
        List<String> lines, int scale, Rectangle crop) {
        if (lines.stream()
            .allMatch(
                line -> line.trim()
                    .isEmpty()))
            return;
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("type", type.getName());
        item.put("x", x * scale - crop.x);
        item.put("y", y * scale - crop.y);
        item.put("width", width * scale);
        item.put("height", height * scale);
        item.put("tooltip", lines);
        found.add(item);
    }
}
