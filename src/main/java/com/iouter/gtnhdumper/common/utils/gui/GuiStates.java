package com.iouter.gtnhdumper.common.utils.gui;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.util.StatCollector;

import com.cleanroommc.modularui.api.IMuiScreen;
import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.api.widget.Interactable;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.widget.Widget;
import com.cleanroommc.modularui.widgets.AbstractCycleButtonWidget;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.iouter.gtnhdumper.GTNHDumper;

import cpw.mods.fml.relauncher.ReflectionHelper;
import gregtech.common.modularui2.widget.CoverTickRateButton;

/**
 * Steps every button of a ModularUI 2 screen through its states, recording the tooltip and the picture of each. A
 * button is clicked until it reads and looks as it did at first. A button that opens a window or another screen is
 * noted as doing so.
 */
final class GuiStates {

    /** Ticks for a click to reach the server and its values to come back. */
    private static final int SYNC_TICKS = 8;
    private static final int CLICK_LIMIT = 32;
    /** The button that opens a panel to the right mouse button and does something else to the left one. */
    private static final String RIGHT_CLICK_OPENS = "GT5U.DTPF.convergencebutton";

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
    /** Places in {@code buttons} that are clicked with the right mouse button. */
    private final Set<Integer> rightClicks = new HashSet<>();
    private final List<ModularPanel> panels = new ArrayList<>();
    private final List<Map<String, Object>> found = new ArrayList<>();

    private final List<State> states = new ArrayList<>();
    private Map<String, Object> entry;
    private ModularPanel opened;
    /** Whether the current button has opened a panel once, and whether its second click is still to come. */
    private boolean reopening;
    private boolean clickDue;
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
            // Read once the panel has had time to get its values.
            if (!entry.containsKey("panel")) capture();
            opened.closeIfOpen();
            opened = null;
            // A warning shown only once stands in for the first click, so every such button gets a second one.
            if (reopening) {
                done();
            } else {
                reopening = true;
                clickDue = true;
            }
            wait = SYNC_TICKS;
            return false;
        }
        Widget<?> button = buttons.get(index);
        try {
            if (entry == null) start(button);
            else if (clickDue) {
                clickDue = false;
                click(button);
            } else step(button);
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
        if (rightClicks.contains(index)) entry.put("click", "right");
        states.add(state(button, image, area));
        clicks = 0;
        click(button);
    }

    private void capture() {
        try {
            entry.put(
                "panel",
                GuiPanels.read(
                    screen,
                    new ArrayList<>(
                        ((IMuiScreen) screen).getScreen()
                            .getPanelManager()
                            .getOpenPanels()),
                    opened,
                    scale,
                    directory,
                    prefix + "-b" + index + "-panel.png"));
        } catch (IOException | RuntimeException | LinkageError error) {
            GTNHDumper.LOG.warn("GUI {} panel of button {} failed", prefix, index, error);
            entry.put("panel", error.toString());
        }
    }

    private void step(Widget<?> button) {
        for (ModularPanel panel : ((IMuiScreen) screen).getScreen()
            .getPanelManager()
            .getOpenPanels()) {
            if (!panels.contains(panel)) {
                if (!entry.containsKey("opens")) {
                    entry.put("opens", panel.getName());
                    entry.put("controls", GuiButtons.read(panel, directory));
                }
                opened = panel;
                wait = SYNC_TICKS;
                return;
            }
        }
        // The right button is only used to open a panel, not to step through states.
        if (rightClicks.contains(index)) {
            done();
            return;
        }
        GuiCapture.Image image = GuiCapture.capture(screen);
        Rectangle area = image == null ? null : area(button, image);
        if (area == null || !button.isValid() || !button.isEnabled()) {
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
        int mouse = rightClicks.contains(index) ? 1 : 0;
        if (target.onMousePressed(mouse) == Interactable.Result.IGNORE) target.onMouseTapped(mouse);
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
        reopening = false;
        clickDue = false;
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
        GuiButtons.name(overlay, names, directory);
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
            && widget instanceof Widget<?>button
            // Every cover has it, and it goes through dozens of intervals.
            && !(widget instanceof CoverTickRateButton)) {
            List<String> lines = GuiTooltips.lines(button);
            // Rechecking the structure would undo the stand-in state of a multiblock.
            if (!lines.isEmpty()
                && !lines.contains(StatCollector.translateToLocal("GT5U.gui.button.structure_update"))) {
                buttons.add(button);
                if (lines.contains(StatCollector.translateToLocal(RIGHT_CLICK_OPENS))) {
                    rightClicks.add(buttons.size());
                    buttons.add(button);
                }
            }
        }
        for (IWidget child : widget.getChildren()) collect(child);
    }
}
