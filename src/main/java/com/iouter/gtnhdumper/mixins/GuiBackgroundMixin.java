package com.iouter.gtnhdumper.mixins;

import net.minecraft.client.gui.GuiScreen;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.iouter.gtnhdumper.common.utils.gui.GuiCapture;

/** Leaves out the dimmed world behind a screen while it is captured. */
@Mixin(GuiScreen.class)
public class GuiBackgroundMixin {

    @Inject(method = "drawWorldBackground", at = @At("HEAD"), cancellable = true)
    private void gtnhdumper$transparentBackground(int tint, CallbackInfo callback) {
        if (GuiCapture.capturing()) callback.cancel();
    }
}
