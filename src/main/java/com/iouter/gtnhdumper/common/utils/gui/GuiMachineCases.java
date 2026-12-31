package com.iouter.gtnhdumper.common.utils.gui;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumChatFormatting;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.oredict.OreDictionary;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.iouter.gtnhdumper.GTNHDumper;

import cpw.mods.fml.common.registry.GameRegistry;
import gregtech.api.GregTechAPI;
import gregtech.api.covers.CoverRegistry;
import gregtech.api.enums.GTValues;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.MetaPipeEntity;
import gregtech.api.metatileentity.MetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.metatileentity.implementations.MTEBasicMachineBronze;
import gregtech.api.metatileentity.implementations.MTEHatchMaintenance;
import gregtech.api.metatileentity.implementations.MTEHatchMultiInput;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTETieredMachineBlock;
import gregtech.api.objects.GTItemStack;
import gregtech.common.tileentities.boilers.MTEBoiler;
import gregtech.common.tileentities.machines.MTEHatchCraftingInputME;
import gregtech.common.tileentities.machines.MTEHatchInputBusME;
import gregtech.common.tileentities.machines.MTEHatchInputME;
import gregtech.common.tileentities.machines.multi.nanochip.MTENanochipAssemblyModuleBase;
import gtPlusPlus.xmod.gregtech.api.metatileentity.implementations.base.MTEHatchCustomFluidBase;
import gtPlusPlus.xmod.gregtech.common.tileentities.machines.multi.storage.MTEPowerSubStation;
import kekztech.common.tileentities.MTELapotronicSuperCapacitor;
import tectech.thing.metaTileEntity.multi.godforge.MTEBaseModule;
import tectech.thing.metaTileEntity.multi.godforge.MTEForgeOfGods;
import tectech.thing.metaTileEntity.multi.godforge.upgrade.ForgeOfGodsUpgrade;

/**
 * One case per GregTech machine item: place it and right click it. Options are {@code from} and {@code to} (machine
 * ids), {@code metas} (only these ids), {@code states} (also step every button through its states), {@code stride}
 * (take every n-th, for a sample run), {@code skip} (ids), {@code settle} (ticks), {@code covers} (true for every
 * cover with a screen, or a list of item ids with damage) and {@code basicTiersOnly} (of each single block machine,
 * only the steam and the electric version of the lowest tier, and one of each higher tier that has another number of
 * slots).
 */
final class GuiMachineCases {

    private static final String BLOCK = "gregtech:gt.blockmachines";
    /** Lets the controller finish being placed before its state is set. */
    private static final int PLACED_TICKS = 10;
    /** The basic electrolyzer, which holds both items and fluids, for covers to sit on. */
    private static final int COVER_HOST = 371;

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
        Set<Integer> basic = options.has("basicTiersOnly") && options.get("basicTiersOnly")
            .getAsBoolean() ? lowestTiers() : null;
        int seen = 0;
        for (int meta = Math.max(1, from); meta <= to && meta < GregTechAPI.METATILEENTITIES.length; meta++) {
            IMetaTileEntity machine = GregTechAPI.METATILEENTITIES[meta];
            // Cables and pipes have no screen of their own.
            if (machine == null || machine instanceof MetaPipeEntity || skip.contains(meta)) continue;
            if (!only.isEmpty() && !only.contains(meta)) continue;
            if (multiblocksOnly && !(machine instanceof MTEMultiBlockBase)) continue;
            if (basic != null && !(machine instanceof MTEMultiBlockBase) && !basic.contains(meta)) continue;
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
        if (options.has("covers")) covers(cases, options.get("covers"), number(options, "settle", 12), states);
    }

    /** One case for every cover with a screen when {@code wanted} is true, else for the covers it lists. */
    private static void covers(JsonArray cases, JsonElement wanted, int settle, boolean states) {
        Set<String> only = new HashSet<>();
        if (wanted.isJsonArray()) {
            for (JsonElement name : wanted.getAsJsonArray()) only.add(name.getAsString());
        } else if (!wanted.getAsBoolean()) return;
        Map<?, ?> registered = (Map<?, ?>) get(null, CoverRegistry.class, "covers");
        // By voltage then id, as the registry keeps no order and the lowest tier of a cover stands for the others.
        Map<String, JsonObject> found = new TreeMap<>();
        for (Object entry : registered.keySet()) {
            GTItemStack key = (GTItemStack) entry;
            if (key.mItem == null) continue;
            int meta = key.mMetaData == OreDictionary.WILDCARD_VALUE ? 0 : key.mMetaData;
            String item = String.valueOf(GameRegistry.findUniqueIdentifierFor(key.mItem));
            if (!only.isEmpty() && !only.contains(item + ":" + meta)) continue;
            int voltage;
            try {
                ItemStack stack = new ItemStack(key.mItem, 1, meta);
                if (!CoverRegistry.buildCover(stack, ForgeDirection.UP, null)
                    .hasCoverGUI()) continue;
                voltage = voltage(stack.getDisplayName());
            } catch (RuntimeException | LinkageError error) {
                GTNHDumper.LOG.warn("Could not ask the cover {}:{} for a screen", item, meta, error);
                continue;
            }
            found.put(String.format("%02d:%s:%05d", voltage + 1, item, meta), cover(item, meta, settle, states));
        }
        GTNHDumper.LOG.info("GUI covers with a screen: {} of {}", found.size(), registered.size());
        for (JsonObject entry : found.values()) cases.add(entry);
    }

    /** The voltage a name ends with, such as 1 for "(LV)", or -1. Item ids do not follow the tiers. */
    private static int voltage(String name) {
        String plain = EnumChatFormatting.getTextWithoutFormattingCodes(name);
        for (int tier = 0; tier < GTValues.VN.length; tier++) {
            String voltage = GTValues.VN[tier];
            if (plain.endsWith("(" + voltage + ")") || plain.endsWith("（" + voltage + "）")) return tier;
        }
        return -1;
    }

    /** Attaches the cover to a machine and opens its screen as a shift right click with an empty hand does. */
    private static JsonObject cover(String item, int meta, int settle, boolean states) {
        JsonObject entry = new JsonObject();
        entry.addProperty("id", "cover-" + item.replace(':', '_') + "-" + meta);
        entry.addProperty("fast", true);
        entry.addProperty("settle", settle);
        JsonArray steps = new JsonArray();
        steps.add(step("place", BLOCK, COVER_HOST));
        steps.add(step("wait", PLACED_TICKS));
        steps.add(step("cover", item, meta));
        steps.add(step("wait", PLACED_TICKS));
        steps.add(step("openCover"));
        steps.add(step("capture", "main"));
        if (states) steps.add(step("states"));
        entry.add("steps", steps);
        return entry;
    }

    /**
     * The single block machine of the lowest tier in each family. A family is a class with its recipe map and number
     * of slots, so the steam and the electric version of a machine are two families; the bronze and the steel version
     * are one.
     */
    private static Set<Integer> lowestTiers() {
        Map<String, Integer> lowest = new HashMap<>();
        for (int meta = 1; meta < GregTechAPI.METATILEENTITIES.length; meta++) {
            IMetaTileEntity machine = GregTechAPI.METATILEENTITIES[meta];
            if (machine == null || machine instanceof MetaPipeEntity || machine instanceof MTEMultiBlockBase) continue;
            Integer best = lowest.get(family(machine));
            if (best == null || tier(machine) < tier(GregTechAPI.METATILEENTITIES[best])) {
                lowest.put(family(machine), meta);
            }
        }
        GTNHDumper.LOG.info("GUI single block machines taken: {}", lowest.size());
        lowest.values()
            .stream()
            .sorted()
            .forEach(
                meta -> GTNHDumper.LOG.info(
                    "GUI single block {} {} ({})",
                    meta,
                    GregTechAPI.METATILEENTITIES[meta].getStackForm(1)
                        .getDisplayName(),
                    family(GregTechAPI.METATILEENTITIES[meta])));
        for (int meta = 1; meta < GregTechAPI.METATILEENTITIES.length; meta++) {
            IMetaTileEntity machine = GregTechAPI.METATILEENTITIES[meta];
            if (machine == null || machine instanceof MetaPipeEntity || machine instanceof MTEMultiBlockBase) continue;
            int taken = lowest.get(family(machine));
            if (taken == meta) continue;
            GTNHDumper.LOG.info("GUI single block left out {} {} for {}", meta, name(meta), name(taken));
        }
        return new HashSet<>(lowest.values());
    }

    private static String family(IMetaTileEntity machine) {
        String family = machine.getClass()
            .getName();
        if (machine instanceof MTEBasicMachineBronze || machine instanceof MTEBoiler) {
            family = family.replaceAll("(Bronze|Steel)$", "");
        }
        // The advanced boilers are a class for each voltage.
        family = family.replaceAll("(MTEAdvancedBoiler)_?(LV|MV|HV)$", "$1");
        if (machine instanceof MTEBasicMachine basic && basic.getRecipeMap() != null) {
            family += " " + basic.getRecipeMap().unlocalizedName;
        }
        // Tiers of one machine can have different numbers of slots, such as the outputs of a macerator, the contents of
        // a bus or the batteries of a buffer, and their screens differ by it.
        family += " " + slots(machine);
        if (machine instanceof MTEHatchMultiInput input) family += " " + input.getMaxType();
        // Variants of one class that do different things, and show controls for them.
        if (machine instanceof MTEHatchMaintenance hatch) family += " " + hatch.mAuto;
        if (machine instanceof MTEHatchInputBusME bus) family += " " + bus.autoPullAvailable;
        if (machine instanceof MTEHatchInputME input) family += " " + input.autoPullAvailable;
        if (machine instanceof MTEHatchCustomFluidBase hatch && hatch.mLockedFluid != null) {
            family += " " + hatch.mLockedFluid.getName();
        }
        if (machine instanceof MTEHatchCraftingInputME input) {
            family += " " + get(input, MTEHatchCraftingInputME.class, "supportFluids");
        }
        return family;
    }

    /** The array rather than getSizeInventory, which some machines answer by looking at the world around them. */
    private static int slots(IMetaTileEntity machine) {
        return machine instanceof MetaTileEntity entity && entity.mInventory != null ? entity.mInventory.length : 0;
    }

    private static String name(int meta) {
        ItemStack stack = GregTechAPI.METATILEENTITIES[meta].getStackForm(1);
        return stack == null || stack.getItem() == null ? "?" : stack.getDisplayName();
    }

    private static int tier(IMetaTileEntity machine) {
        return machine instanceof MTETieredMachineBlock tiered ? tiered.mTier : 0;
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
        // The capacitor bank shows its wireless buttons only with a capacitor that can use the network, and the
        // rebalance button once the network has been switched on.
        if (machine instanceof MTELapotronicSuperCapacitor capacitor) {
            ((int[]) get(capacitor, MTELapotronicSuperCapacitor.class, "capacitors"))[4] = 1;
            capacitor.setCanRebalance(true);
        }
        unlockForgeButtons(machine);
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
        unlockForgeButtons(machine);
        // The vending machine's screen takes an inactive controller for an incomplete one.
        if ("MTEVendingMachine".equals(
            machine.getClass()
                .getSimpleName()))
            base.setActive(true);
    }

    /** The Forge of the Gods shows its shard ejection button only with the last upgrade, on whichever side reads it. */
    private static void unlockForgeButtons(MTEMultiBlockBase machine) {
        if (machine instanceof MTEForgeOfGods forge) forge.getData()
            .getUpgrades()
            .unlockUpgrade(ForgeOfGodsUpgrade.END);
    }

    private static Object get(Object target, Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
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
