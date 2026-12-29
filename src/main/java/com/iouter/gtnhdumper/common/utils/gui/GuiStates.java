package com.iouter.gtnhdumper.common.utils.gui;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.util.StatCollector;

import com.cleanroommc.modularui.api.IMuiScreen;
import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.api.widget.Interactable;
import com.cleanroommc.modularui.drawable.DrawableStack;
import com.cleanroommc.modularui.drawable.DynamicDrawable;
import com.cleanroommc.modularui.drawable.Icon;
import com.cleanroommc.modularui.drawable.UITexture;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.widget.Widget;
import com.cleanroommc.modularui.widgets.AbstractCycleButtonWidget;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.iouter.gtnhdumper.GTNHDumper;

import cpw.mods.fml.relauncher.ReflectionHelper;

/**
 * Steps every button of a ModularUI 2 screen through its states, recording the tooltip and the picture of each. A
 * button is clicked until it reads and looks as it did at first. A button that opens a window or another screen is
 * noted as doing so.
 */
final class GuiStates {

    /** Ticks for a click to reach the server and its values to come back. */
    private static final int SYNC_TICKS = 8;
    private static final int CLICK_LIMIT = 32;

    private static final class State {

        private final List<String> tooltip;
        private final List<String> textures;
        private final BufferedImage icon;
        private final int[] pixels;

        private State(List<String> tooltip, List<String> textures, BufferedImage icon) {
            this.tooltip = tooltip;
            this.textures = textures;
            this.icon = icon;
            this.pixels = icon.getRGB(0, 0, icon.getWidth(), icon.getHeight(), null, 0, icon.getWidth());
        }

        private boolean same(State other) {
            return tooltip.equals(other.tooltip) && Arrays.equals(pixels, other.pixels);
        }
    }

    private final File directory;
    private final String prefix;
    private final GuiScreen screen;
    private final int scale;
    private final List<Widget<?>> buttons = new ArrayList<>();
    private final List<ModularPanel> panels = new ArrayList<>();
    private final List<Map<String, Object>> found = new ArrayList<>();

    private final List<State> states = new ArrayList<>();
    private Map<String, Object> entry;
    private ModularPanel opened;
    private int index;
    private int clicks;
    private int wait;
    private boolean closed;

    GuiStates(Minecraft mc, File directory, String prefix) {
        this.directory = directory;
        this.prefix = prefix;
        this.screen = mc.currentScreen;
        this.scale = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor();
        if (screen instanceof IMuiScreen mui) {
            panels.addAll(
                mui.getScreen()
                    .getPanelManager()
                    .getOpenPanels());
            for (ModularPanel panel : panels) collect(panel);
        }
    }

    /** True when the screen went away, leaving buttons unprobed, without another taking its place. */
    boolean screenClosed() {
        return closed;
    }

    List<Map<String, Object>> result() {
        return found;
    }

    /** Advances by one client tick. Returns true once every button has been probed. */
    boolean tick(Minecraft mc) throws IOException {
        if (wait > 0) {
            wait--;
            return false;
        }
        if (index >= buttons.size()) return true;
        if (mc.currentScreen != screen) {
            closed = mc.currentScreen == null;
            if (entry != null) {
                entry.put("opens", "screen");
                entry.put("unprobed", buttons.size() - index - 1);
                done();
            }
            return true;
        }
        if (opened != null) {
            opened.closeIfOpen();
            opened = null;
            done();
            wait = SYNC_TICKS;
            return false;
        }
        Widget<?> button = buttons.get(index);
        try {
            if (entry == null) start(button);
            else step(button);
        } catch (RuntimeException | LinkageError error) {
            GTNHDumper.LOG.warn("GUI {} button {} failed", prefix, index, error);
            if (entry == null) entry = new LinkedHashMap<>();
            entry.put("error", error.toString());
            done();
        }
        return false;
    }

    private void start(Widget<?> button) {
        if (!button.isValid() || !button.isEnabled()) {
            index++;
            return;
        }
        GuiCapture.Image image = GuiCapture.capture(screen);
        Rectangle area = image == null ? null : area(button, image);
        if (area == null) {
            index++;
            return;
        }
        entry = new LinkedHashMap<>();
        entry.put(
            "type",
            button.getClass()
                .getName());
        entry.put("x", button.getArea().x * scale - image.crop.x);
        entry.put("y", button.getArea().y * scale - image.crop.y);
        entry.put("width", button.getArea().width * scale);
        entry.put("height", button.getArea().height * scale);
        states.add(state(button, image, area));
        clicks = 0;
        click(button);
    }

    private void step(Widget<?> button) {
        for (ModularPanel panel : ((IMuiScreen) screen).getScreen()
            .getPanelManager()
            .getOpenPanels()) {
            if (!panels.contains(panel)) {
                entry.put("opens", panel.getName());
                opened = panel;
                wait = SYNC_TICKS;
                return;
            }
        }
        GuiCapture.Image image = GuiCapture.capture(screen);
        Rectangle area = image == null ? null : area(button, image);
        if (area == null || !button.isValid()) {
            entry.put("returns", false);
            done();
            return;
        }
        State now = state(button, image, area);
        if (now.same(states.get(0))) {
            entry.put("returns", true);
            done();
        } else if (now.same(states.get(states.size() - 1)) || clicks >= CLICK_LIMIT) {
            // An action that stays done, or a value that never comes round again.
            entry.put("returns", false);
            done();
        } else {
            states.add(now);
            click(button);
        }
    }

    private void click(Widget<?> button) {
        Interactable target = (Interactable) button;
        if (target.onMousePressed(0) == Interactable.Result.IGNORE) target.onMouseTapped(0);
        clicks++;
        wait = SYNC_TICKS;
    }

    private void done() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (int i = 0; i < states.size(); i++) {
            String name = prefix + "-b" + index + "-" + i + ".png";
            try {
                ImageIO.write(states.get(i).icon, "png", new File(directory, name));
            } catch (IOException error) {
                throw new IllegalStateException(error);
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("tooltip", states.get(i).tooltip);
            item.put("icon", name);
            item.put("textures", states.get(i).textures);
            list.add(item);
        }
        entry.put("states", list);
        found.add(entry);
        states.clear();
        entry = null;
        index++;
    }

    private State state(Widget<?> button, GuiCapture.Image image, Rectangle area) {
        BufferedImage icon = image.image.getSubimage(area.x, area.y, area.width, area.height);
        return new State(GuiTooltips.lines(button), textures(button), icon);
    }

    /** The resource paths of what the button draws on top of its background in its present state. */
    private List<String> textures(Widget<?> button) {
        IDrawable overlay = button.getOverlay();
        if (button instanceof AbstractCycleButtonWidget<?>cycle) {
            IDrawable[] each = ReflectionHelper.getPrivateValue(AbstractCycleButtonWidget.class, cycle, "overlay");
            int state = state(cycle);
            if (each != null && state < each.length && each[state] != null) overlay = each[state];
        }
        List<String> names = new ArrayList<>();
        name(overlay, names);
        return names;
    }

    private static int state(AbstractCycleButtonWidget<?> button) {
        try {
            Method method = AbstractCycleButtonWidget.class.getDeclaredMethod("getState");
            method.setAccessible(true);
            return (Integer) method.invoke(button);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Could not read the state of a button", error);
        }
    }

    private void name(IDrawable drawable, List<String> names) {
        if (drawable == null) return;
        if (drawable instanceof UITexture texture) {
            String name = texture.location.toString();
            if (texture.u0 != 0 || texture.v0 != 0 || texture.u1 != 1 || texture.v1 != 1) {
                name += "#" + texture.u0 + "," + texture.v0 + "," + texture.u1 + "," + texture.v1;
            }
            names.add(name);
            save(texture, name);
        } else if (drawable instanceof Icon icon) {
            name(icon.getWrappedDrawable(), names);
        } else if (drawable instanceof DrawableStack stack) {
            for (IDrawable child : stack.getDrawables()) name(child, names);
        } else if (drawable instanceof DynamicDrawable dynamic) {
            name(
                dynamic.getSupplier()
                    .get(),
                names);
        } else {
            names.add(
                "?" + drawable.getClass()
                    .getName());
        }
    }

    /** Writes the texture as the game's resources hold it, once, under textures/&lt;mod&gt;/&lt;path&gt;. */
    private void save(UITexture texture, String name) {
        File file = new File(directory, "textures/" + name.replace(':', '/') + (name.indexOf('#') < 0 ? "" : ".png"));
        if (file.isFile()) return;
        try (InputStream input = Minecraft.getMinecraft()
            .getResourceManager()
            .getResource(texture.location)
            .getInputStream()) {
            BufferedImage image = ImageIO.read(input);
            int x = Math.round(texture.u0 * image.getWidth());
            int y = Math.round(texture.v0 * image.getHeight());
            image = image.getSubimage(
                x,
                y,
                Math.round(texture.u1 * image.getWidth()) - x,
                Math.round(texture.v1 * image.getHeight()) - y);
            Files.createDirectories(
                file.getParentFile()
                    .toPath());
            ImageIO.write(image, "png", file);
        } catch (IOException error) {
            throw new IllegalStateException("Could not save the texture " + name, error);
        }
    }

    /** The part of the captured image the button covers, or null when it lies outside. */
    private Rectangle area(Widget<?> button, GuiCapture.Image image) {
        Rectangle wanted = new Rectangle(
            button.getArea().x * scale - image.crop.x,
            button.getArea().y * scale - image.crop.y,
            button.getArea().width * scale,
            button.getArea().height * scale);
        Rectangle inside = wanted.intersection(new Rectangle(0, 0, image.image.getWidth(), image.image.getHeight()));
        return inside.isEmpty() ? null : inside;
    }

    private void collect(IWidget widget) {
        if (!widget.isEnabled()) return;
        if ((widget instanceof ButtonWidget<?> || widget instanceof AbstractCycleButtonWidget<?>)
            && widget instanceof Widget<?>button) {
            List<String> lines = GuiTooltips.lines(button);
            // Rechecking the structure would undo the stand-in state of a multiblock.
            if (!lines.isEmpty()
                && !lines.contains(StatCollector.translateToLocal("GT5U.gui.button.structure_update"))) {
                buttons.add(button);
            }
        }
        for (IWidget child : widget.getChildren()) collect(child);
    }
}
