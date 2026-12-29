package com.iouter.gtnhdumper.common.utils.gui;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Set;

import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.MetaPipeEntity;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.common.tileentities.machines.multi.nanochip.MTENanochipAssemblyModuleBase;
import gtPlusPlus.xmod.gregtech.common.tileentities.machines.multi.storage.MTEPowerSubStation;
import tectech.thing.metaTileEntity.multi.godforge.MTEBaseModule;

/**
 * One case per GregTech machine item: place it and right click it. Options are {@code from} and {@code to} (machine
 * ids), {@code metas} (only these ids), {@code states} (also step every button through its states), {@code stride}
 * (take every n-th, for a sample run), {@code skip} (ids) and {@code settle} (ticks).
 */
final class GuiMachineCases {

    private static final String BLOCK = "gregtech:gt.blockmachines";
    /** Lets the controller finish being placed before its state is set. */
    private static final int PLACED_TICKS = 10;

    private GuiMachineCases() {}

    static void add(JsonArray cases, JsonObject options) {
        int from = number(options, "from", 1);
        int to = number(options, "to", GregTechAPI.METATILEENTITIES.length - 1);
        int stride = Math.max(1, number(options, "stride", 1));
        Set<Integer> skip = new HashSet<>();
        if (options.has("skip")) {
            for (JsonElement id : options.getAsJsonArray("skip")) skip.add(id.getAsInt());
        }
        Set<Integer> only = new HashSet<>();
        if (options.has("metas")) {
            for (JsonElement id : options.getAsJsonArray("metas")) only.add(id.getAsInt());
        }
        boolean states = options.has("states") && options.get("states")
            .getAsBoolean();
        boolean multiblocksOnly = options.has("multiblocksOnly") && options.get("multiblocksOnly")
            .getAsBoolean();
        int seen = 0;
        for (int meta = Math.max(1, from); meta <= to && meta < GregTechAPI.METATILEENTITIES.length; meta++) {
            IMetaTileEntity machine = GregTechAPI.METATILEENTITIES[meta];
            // Cables and pipes have no screen of their own.
            if (machine == null || machine instanceof MetaPipeEntity || skip.contains(meta)) continue;
            if (!only.isEmpty() && !only.contains(meta)) continue;
            if (multiblocksOnly && !(machine instanceof MTEMultiBlockBase)) continue;
            if (seen++ % stride != 0) continue;
            ItemStack stack = machine.getStackForm(1);
            if (stack == null || stack.getItem() == null) continue;

            JsonObject entry = new JsonObject();
            entry.addProperty("id", "gt-" + meta);
            entry.addProperty("fast", true);
            entry.addProperty("settle", number(options, "settle", 12));
            entry.addProperty("meta", meta);
            entry.addProperty("name", stack.getDisplayName());
            entry.addProperty(
                "type",
                machine.getClass()
                    .getName());
            JsonArray steps = new JsonArray();
            steps.add(step("place", BLOCK, meta));
            if (machine instanceof MTEMultiBlockBase) {
                steps.add(step("wait", PLACED_TICKS));
                steps.add(step("standby"));
                steps.add(step("wait", 4));
            }
            steps.add(step("useOnBlock", 2));
            steps.add(step("clearInventory"));
            if (machine instanceof MTEMultiBlockBase) {
                steps.add(step("wait", 6));
                steps.add(step("resume"));
            }
            steps.add(step("capture", "main"));
            if (states) steps.add(step("states"));
            entry.add("steps", steps);
            cases.add(entry);
        }
    }

    /**
     * Marks a controller as formed and maintained without building its structure, so that its screen shows an idle
     * machine rather than the errors of an incomplete one. Values read from the structure stay at their defaults.
     */
    static void standby(TileEntity tile) {
        if (!(tile instanceof IGregTechTileEntity base)
            || !(base.getMetaTileEntity() instanceof MTEMultiBlockBase machine)) return;
        machine.mMachine = true;
        machine.mWrench = true;
        machine.mScrewdriver = true;
        machine.mSoftMallet = true;
        machine.mHardHammer = true;
        machine.mSolderingTool = true;
        machine.mCrowbar = true;
        // Past start-up with no structure check pending. A countdown above -20 makes the screen's structure update
        // button request a check, and TecTech runs a periodic one once it has fallen much further.
        machine.mStartUpCheck = -1;
        machine.mUpdate = -20;
        // A module placed on its own reports that it has lost its main machine.
        if (machine instanceof MTEBaseModule module) module.connect();
        if (machine instanceof MTENanochipAssemblyModuleBase<?>module) module.connect(null);
        // The substation shows its charge as a share of its capacity, which is not a number without any cells.
        if (machine instanceof MTEPowerSubStation) set(machine, MTEPowerSubStation.class, "mBatteryCapacity", 1L);
    }

    /**
     * Shows the controller as switched on. Some, such as the XL turbines, switch themselves off again whenever they
     * have nothing to do, so this changes the client's copy only, which is what the screen reads.
     */
    static void resume(TileEntity tile) {
        if (!(tile instanceof IGregTechTileEntity base)
            || !(base.getMetaTileEntity() instanceof MTEMultiBlockBase machine)) return;
        if (!base.isAllowedToWork()) base.enableWorking();
        // The vending machine's screen takes an inactive controller for an incomplete one.
        if ("MTEVendingMachine".equals(
            machine.getClass()
                .getSimpleName()))
            base.setActive(true);
    }

    private static void set(Object target, Class<?> owner, String name, Object value) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int number(JsonObject options, String key, int fallback) {
        return options.has(key) ? options.get(key)
            .getAsInt() : fallback;
    }

    static JsonArray step(Object... parts) {
        JsonArray step = new JsonArray();
        for (Object part : parts) {
            step.add(part instanceof Number number ? new JsonPrimitive(number) : new JsonPrimitive((String) part));
        }
        return step;
    }
}
