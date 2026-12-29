package com.iouter.gtnhdumper.common.utils.gui;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.nio.IntBuffer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.shader.Framebuffer;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.MinecraftForge;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import com.iouter.gtnhdumper.common.utils.IconRenderClock;

/** Renders the open screen alone into an offscreen buffer with a transparent background. */
public final class GuiCapture {

    private static boolean capturing;

    private GuiCapture() {}

    /** While true, the world dimming behind a screen is not drawn. */
    public static boolean capturing() {
        return capturing;
    }

    public static final class Image {

        public final BufferedImage image;
        /** Position of the cropped image inside the scaled screen, in screen pixels times scale. */
        public final Rectangle crop;

        private Image(BufferedImage image, Rectangle crop) {
            this.image = image;
            this.crop = crop;
        }
    }

    /**
     * Draws the screen over black and over white and solves for alpha, so the result does not depend on the blend
     * functions individual mods use. Returns null when nothing was drawn.
     */
    public static Image capture(GuiScreen screen) {
        Minecraft mc = Minecraft.getMinecraft();
        int width = mc.displayWidth;
        int height = mc.displayHeight;
        Framebuffer buffer = new Framebuffer(width, height, true);
        IconRenderClock.freezeTime();
        try {
            int[] black = draw(mc, screen, buffer, 0f);
            int[] white = draw(mc, screen, buffer, 1f);
            return solve(black, white, width, height);
        } finally {
            IconRenderClock.releaseTime();
            buffer.deleteFramebuffer();
            mc.getFramebuffer()
                .bindFramebuffer(true);
        }
    }

    private static int[] draw(Minecraft mc, GuiScreen screen, Framebuffer buffer, float grey) {
        buffer.setFramebufferColor(grey, grey, grey, 1f);
        buffer.framebufferClear();
        buffer.bindFramebuffer(true);
        mc.entityRenderer.setupOverlayRendering();
        GL11.glColor4f(1f, 1f, 1f, 1f);
        capturing = true;
        try {
            // Some frameworks (ModularUI 2) paint from these events and cancel the vanilla call.
            if (!MinecraftForge.EVENT_BUS.post(new GuiScreenEvent.DrawScreenEvent.Pre(screen, -10000, -10000, 1f))) {
                screen.drawScreen(-10000, -10000, 1f);
            }
            MinecraftForge.EVENT_BUS.post(new GuiScreenEvent.DrawScreenEvent.Post(screen, -10000, -10000, 1f));
        } finally {
            capturing = false;
        }
        IntBuffer pixels = BufferUtils.createIntBuffer(buffer.framebufferWidth * buffer.framebufferHeight);
        buffer.bindFramebuffer(true);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        GL11.glReadPixels(
            0,
            0,
            buffer.framebufferWidth,
            buffer.framebufferHeight,
            GL12.GL_BGRA,
            GL12.GL_UNSIGNED_INT_8_8_8_8_REV,
            pixels);
        int[] result = new int[pixels.capacity()];
        pixels.get(result);
        return result;
    }

    private static Image solve(int[] black, int[] white, int width, int height) {
        BufferedImage full = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int minX = width, minY = height, maxX = -1, maxY = -1;
        for (int row = 0; row < height; row++) {
            // OpenGL rows start at the bottom.
            int y = height - 1 - row;
            for (int x = 0; x < width; x++) {
                int b = black[row * width + x];
                int w = white[row * width + x];
                int difference = (((w >> 16 & 255) - (b >> 16 & 255)) + ((w >> 8 & 255) - (b >> 8 & 255))
                    + ((w & 255) - (b & 255))) / 3;
                int alpha = Math.max(0, Math.min(255, 255 - difference));
                if (alpha == 0) continue;
                int red = Math.min(255, (b >> 16 & 255) * 255 / alpha);
                int green = Math.min(255, (b >> 8 & 255) * 255 / alpha);
                int blue = Math.min(255, (b & 255) * 255 / alpha);
                full.setRGB(x, y, alpha << 24 | red << 16 | green << 8 | blue);
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
            }
        }
        if (maxX < 0) return null;
        Rectangle crop = new Rectangle(minX, minY, maxX - minX + 1, maxY - minY + 1);
        return new Image(full.getSubimage(crop.x, crop.y, crop.width, crop.height), crop);
    }
}
