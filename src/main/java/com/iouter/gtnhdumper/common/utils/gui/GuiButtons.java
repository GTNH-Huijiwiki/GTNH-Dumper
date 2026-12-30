package com.iouter.gtnhdumper.common.utils.gui;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

import com.cleanroommc.modularui.api.IMuiScreen;
import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.drawable.DrawableStack;
import com.cleanroommc.modularui.drawable.DynamicDrawable;
import com.cleanroommc.modularui.drawable.Icon;
import com.cleanroommc.modularui.drawable.ItemDrawable;
import com.cleanroommc.modularui.drawable.UITexture;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.widget.Widget;
import com.cleanroommc.modularui.widgets.AbstractCycleButtonWidget;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.gtnewhorizons.modularui.api.drawable.Text;
import com.gtnewhorizons.modularui.api.screen.ModularWindow;
import com.gtnewhorizons.modularui.api.widget.IWidgetParent;
import com.gtnewhorizons.modularui.common.internal.wrapper.ModularGui;
import com.gtnewhorizons.modularui.common.widget.CycleButtonWidget;
import com.iouter.gtnhdumper.GTNHDumper;

import cpw.mods.fml.common.registry.GameRegistry;
import cpw.mods.fml.relauncher.ReflectionHelper;

/**
 * Lists every button of a screen with the textures it can draw, in all of its states, and writes each texture out as
 * the game's resources hold it. Buttons the screen is not showing at the moment are listed too, marked as hidden.
 */
final class GuiButtons {

    private final File directory;
    private final List<Map<String, Object>> found = new ArrayList<>();

    private GuiButtons(File directory) {
        this.directory = directory;
    }

    static List<Map<String, Object>> read(GuiScreen screen, File directory) {
        GuiButtons buttons = new GuiButtons(directory);
        if (screen instanceof IMuiScreen mui) {
            for (ModularPanel panel : mui.getScreen()
                .getPanelManager()
                .getOpenPanels()) {
                buttons.walk(panel, false);
            }
        } else if (screen instanceof ModularGui gui) {
            for (ModularWindow window : gui.getContext()
                .getOpenWindows()) {
                for (com.gtnewhorizons.modularui.api.widget.Widget widget : window.getChildren()) {
                    buttons.walk(widget, false);
                }
            }
        }
        return buttons.found;
    }

    /** The buttons of one panel, for a panel that only exists while it is open. */
    static List<Map<String, Object>> read(ModularPanel panel, File directory) {
        GuiButtons buttons = new GuiButtons(directory);
        buttons.walk(panel, false);
        return buttons.found;
    }

    /** Names what a ModularUI 2 drawable draws, saving the textures among them. */
    static void name(IDrawable drawable, List<String> names, File directory) {
        if (drawable == null) return;
        if (drawable instanceof UITexture texture) {
            names.add(save(directory, texture.location, texture.u0, texture.v0, texture.u1, texture.v1));
        } else if (drawable instanceof Icon icon) {
            name(icon.getWrappedDrawable(), names, directory);
        } else if (drawable instanceof DrawableStack stack) {
            for (IDrawable child : stack.getDrawables()) name(child, names, directory);
        } else if (drawable instanceof DynamicDrawable dynamic) {
            name(
                dynamic.getSupplier()
                    .get(),
                names,
                directory);
        } else if (drawable instanceof ItemDrawable item) {
            item(item.getItem(), names);
        } else {
            names.add(
                "?" + drawable.getClass()
                    .getName());
        }
    }

    private static void item(ItemStack stack, List<String> names) {
        Item item = stack == null ? null : stack.getItem();
        if (item != null) names.add("item:" + GameRegistry.findUniqueIdentifierFor(item) + ":" + stack.getItemDamage());
    }

    /** A button with neither a picture nor words is left out. */
    private void add(Map<String, Object> entry) {
        if (empty(entry.get("tooltip")) && empty(entry.get("textures"))
            && empty(entry.get("background"))
            && !entry.containsKey("error")) return;
        found.add(entry);
    }

    private static boolean empty(Object list) {
        return list == null || ((List<?>) list).isEmpty();
    }

    private void walk(IWidget widget, boolean hidden) {
        boolean concealed = hidden || !widget.isEnabled();
        if ((widget instanceof ButtonWidget<?> || widget instanceof AbstractCycleButtonWidget<?>)
            && widget instanceof Widget<?>button) {
            Map<String, Object> entry = entry(button.getClass(), concealed);
            try {
                entry.put("tooltip", GuiTooltips.lines(button));
                List<String> textures = new ArrayList<>();
                List<String> background = new ArrayList<>();
                if (button instanceof AbstractCycleButtonWidget<?>cycle) {
                    states(cycle, "overlay", textures);
                    states(cycle, "background", background);
                }
                if (textures.isEmpty()) name(button.getOverlay(), textures, directory);
                if (background.isEmpty()) name(button.getBackground(), background, directory);
                entry.put("textures", textures);
                entry.put("background", background);
            } catch (RuntimeException | LinkageError error) {
                failed(entry, error);
            }
            add(entry);
        }
        for (IWidget child : widget.getChildren()) walk(child, concealed);
    }

    private void states(AbstractCycleButtonWidget<?> button, String field, List<String> names) {
        IDrawable[] each = ReflectionHelper.getPrivateValue(AbstractCycleButtonWidget.class, button, field);
        if (each == null) return;
        for (IDrawable drawable : each) name(drawable, names, directory);
    }

    private void walk(com.gtnewhorizons.modularui.api.widget.Widget widget, boolean hidden) {
        boolean concealed = hidden || !widget.isEnabled();
        boolean cycle = widget instanceof CycleButtonWidget;
        if (cycle || widget instanceof com.gtnewhorizons.modularui.common.widget.ButtonWidget) {
            Map<String, Object> entry = entry(widget.getClass(), concealed);
            try {
                List<String> tooltip = new ArrayList<>();
                for (Text line : widget.getTooltip()) tooltip.add(line.getFormatted());
                entry.put("tooltip", tooltip);
                List<String> textures = new ArrayList<>();
                List<String> background = new ArrayList<>();
                if (cycle) cycle((CycleButtonWidget) widget, textures, background);
                com.gtnewhorizons.modularui.api.drawable.IDrawable[] current = widget.getBackground();
                if (current != null) {
                    for (com.gtnewhorizons.modularui.api.drawable.IDrawable drawable : current) {
                        name(drawable, background);
                    }
                }
                entry.put("textures", textures);
                entry.put("background", background);
            } catch (RuntimeException | LinkageError error) {
                failed(entry, error);
            }
            add(entry);
        }
        if (widget instanceof IWidgetParent parent) {
            for (com.gtnewhorizons.modularui.api.widget.Widget child : parent.getChildren()) walk(child, concealed);
        }
    }

    private void cycle(CycleButtonWidget button, List<String> textures, List<String> background) {
        int length = ReflectionHelper.getPrivateValue(CycleButtonWidget.class, button, "length");
        java.util.function.Function<Integer, com.gtnewhorizons.modularui.api.drawable.IDrawable> texture = ReflectionHelper
            .getPrivateValue(CycleButtonWidget.class, button, "textureGetter");
        java.util.function.Function<Integer, com.gtnewhorizons.modularui.api.drawable.IDrawable[]> behind = ReflectionHelper
            .getPrivateValue(CycleButtonWidget.class, button, "backgroundGetter");
        for (int state = 0; state < length; state++) {
            if (texture != null) name(texture.apply(state), textures);
            if (behind == null) continue;
            com.gtnewhorizons.modularui.api.drawable.IDrawable[] each = behind.apply(state);
            if (each == null) continue;
            for (com.gtnewhorizons.modularui.api.drawable.IDrawable drawable : each) name(drawable, background);
        }
    }

    private void name(com.gtnewhorizons.modularui.api.drawable.IDrawable drawable, List<String> names) {
        if (drawable == null) return;
        if (drawable instanceof com.gtnewhorizons.modularui.api.drawable.UITexture texture) {
            names.add(save(directory, texture.location, texture.u0, texture.v0, texture.u1, texture.v1));
        } else {
            names.add(
                "?" + drawable.getClass()
                    .getName());
        }
    }

    private static Map<String, Object> entry(Class<?> type, boolean hidden) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", type.getName());
        if (hidden) entry.put("hidden", true);
        return entry;
    }

    private static void failed(Map<String, Object> entry, Throwable error) {
        GTNHDumper.LOG.warn("Could not read a button of type {}", entry.get("type"), error);
        entry.put("error", error.toString());
    }

    /**
     * Writes a texture once, under textures/&lt;mod&gt;/&lt;path&gt;, and returns its name. A part of a sheet is named
     * by its area. A texture the resources do not hold is named all the same.
     */
    private static String save(File directory, ResourceLocation location, float u0, float v0, float u1, float v1) {
        String name = location.toString();
        if (u0 != 0 || v0 != 0 || u1 != 1 || v1 != 1) name += "#" + u0 + "," + v0 + "," + u1 + "," + v1;
        File file = new File(directory, "textures/" + name.replace(':', '/') + (name.indexOf('#') < 0 ? "" : ".png"));
        if (file.isFile()) return name;
        try (InputStream input = Minecraft.getMinecraft()
            .getResourceManager()
            .getResource(location)
            .getInputStream()) {
            BufferedImage image = ImageIO.read(input);
            int x = Math.round(u0 * image.getWidth());
            int y = Math.round(v0 * image.getHeight());
            image = image
                .getSubimage(x, y, Math.round(u1 * image.getWidth()) - x, Math.round(v1 * image.getHeight()) - y);
            Files.createDirectories(
                file.getParentFile()
                    .toPath());
            ImageIO.write(image, "png", file);
        } catch (IOException | RuntimeException error) {
            GTNHDumper.LOG.warn("Could not save the texture {}", name, error);
        }
        return name;
    }
}
