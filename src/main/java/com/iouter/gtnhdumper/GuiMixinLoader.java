package com.iouter.gtnhdumper;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import com.gtnewhorizon.gtnhmixins.ILateMixinLoader;
import com.gtnewhorizon.gtnhmixins.LateMixin;

/** Mixins that GUI capture needs in mods which draw their own screen backgrounds. */
@LateMixin
public final class GuiMixinLoader implements ILateMixinLoader {

    @Override
    public String getMixinConfig() {
        return "mixins.gtnhdumper.gui.json";
    }

    @Override
    public List<String> getMixins(Set<String> loadedMods) {
        return loadedMods.contains("modularui2") ? Collections.singletonList("ModularUIBackgroundMixin")
            : Collections.emptyList();
    }
}
