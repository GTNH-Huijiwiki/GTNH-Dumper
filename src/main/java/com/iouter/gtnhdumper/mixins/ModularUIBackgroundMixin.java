package com.iouter.gtnhdumper.mixins;

import net.minecraft.client.gui.GuiScreen;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.cleanroommc.modularui.screen.ClientScreenHandler;
import com.iouter.gtnhdumper.common.utils.gui.GuiCapture;

/** ModularUI 2 dims the world with its own method instead of the vanilla one. */
@Mixin(value = ClientScreenHandler.class, remap = false)
public class ModularUIBackgroundMixin {

    @Inject(method = "drawDarkBackground", at = @At("HEAD"), cancellable = true)
    private static void gtnhdumper$transparentBackground(GuiScreen screen, int tint, CallbackInfo callback) {
        if (GuiCapture.capturing()) callback.cancel();
    }
}
