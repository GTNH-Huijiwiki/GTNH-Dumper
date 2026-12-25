package com.iouter.gtnhdumper.common.dumper;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.bdew.neiaddons.forestry.BaseBreedingRecipeHandler;
import net.bdew.neiaddons.forestry.BaseProduceRecipeHandler;
import net.minecraft.util.ChatComponentTranslation;

import com.emoniph.witchery.integration.NEICauldronRecipeHandler;
import com.google.common.base.Objects;
import com.google.gson.JsonObject;
import com.gtnewhorizon.cropsnh.compatibility.NEI.NEICropsNHCropHandler;
import com.gtnewhorizons.aspectrecipeindex.nei.AlchemyRecipeHandler;
import com.gtnewhorizons.aspectrecipeindex.nei.AspectCombinationHandler;
import com.gtnewhorizons.aspectrecipeindex.nei.InfusionRecipeHandler;
import com.gtnewhorizons.aspectrecipeindex.nei.arcaneworkbench.ShapedArcaneRecipeHandler;
import com.gtnewhorizons.aspectrecipeindex.nei.arcaneworkbench.ShapelessArcaneRecipeHandler;
import com.iouter.gtnhdumper.CommonProxy;
import com.iouter.gtnhdumper.GTNHDumper;
import com.iouter.gtnhdumper.common.base.FilteredDataDumper;
import com.iouter.gtnhdumper.common.recipe.AvaExtremeShapedHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.BloodMagicHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.BotaniaHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.CarpenterHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.CropsNHHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.ForestryHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.GTDefaultHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.GTOreVeinHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.GTSmallOreVeinHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.GTUndergroundFluidHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.GasSiphonHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.GeneralHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.MobHandlerFishingRecipe;
import com.iouter.gtnhdumper.common.recipe.MobHandlerInfernalRecipe;
import com.iouter.gtnhdumper.common.recipe.MobHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.NEIDisplayHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.QuestHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.ShapedCraftingHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.SpacePumpModuleHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.TCHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.VendingMachineHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.WitcheryCauldronHandlerRecipe;
import com.iouter.gtnhdumper.common.recipe.base.BaseHandlerRecipe;
import com.iouter.gtnhdumper.common.utils.ModFilter;
import com.iouter.gtnhdumper.common.utils.NameSelection;
import com.iouter.gtnhdumper.common.utils.RecipeFiles;
import com.iouter.gtnhdumper.common.utils.RecipeItemVariants;
import com.iouter.gtnhdumper.common.utils.Utils;
import com.kuba6000.mobsinfo.nei.MobHandler;
import com.kuba6000.mobsinfo.nei.MobHandlerInfernal;

import codechicken.nei.NEIClientUtils;
import codechicken.nei.recipe.GuiRecipeTab;
import codechicken.nei.recipe.GuiUsageRecipe;
import codechicken.nei.recipe.HandlerInfo;
import codechicken.nei.recipe.IRecipeHandler;
import codechicken.nei.recipe.TemplateRecipeHandler;
import forestry.factory.recipes.nei.NEIHandlerCarpenter;
import fox.spiteful.avaritia.compat.nei.ExtremeShapedRecipeHandler;
import gregtech.nei.GTNEIDefaultHandler;
import gtneioreplugin.plugin.gregtech5.PluginGT5SmallOreStat;
import gtneioreplugin.plugin.gregtech5.PluginGT5UndergroundFluid;
import gtneioreplugin.plugin.gregtech5.PluginGT5VeinStat;
import gtnhintergalactic.nei.GasSiphonRecipeHandler;
import gtnhintergalactic.nei.SpacePumpModuleRecipeHandler;

public class RecipesDumper extends FilteredDataDumper {

    public RecipesDumper() {
        super("tools.dump.gtnhdumper.recipe");
    }

    private static BaseHandlerRecipe dumpRecipes(IRecipeHandler recipeHandler) {
        final String clazz = Utils.getAfterLastDot(recipeHandler.getHandlerId())
            .replace(".", "_");
        if (CommonProxy.isGTLoaded) {
            if (recipeHandler instanceof PluginGT5VeinStat) {
                return new GTOreVeinHandlerRecipe(recipeHandler);
            }
            if (recipeHandler instanceof PluginGT5SmallOreStat) {
                return new GTSmallOreVeinHandlerRecipe(recipeHandler);
            }
            if (recipeHandler instanceof PluginGT5UndergroundFluid) {
                return new GTUndergroundFluidHandlerRecipe(recipeHandler);
            }
            if (recipeHandler instanceof GasSiphonRecipeHandler) {
                return new GasSiphonHandlerRecipe(recipeHandler);
            }
            if (recipeHandler instanceof SpacePumpModuleRecipeHandler) {
                return new SpacePumpModuleHandlerRecipe(recipeHandler);
            }
            if (recipeHandler instanceof GTNEIDefaultHandler) {
                return new GTDefaultHandlerRecipe((GTNEIDefaultHandler) recipeHandler);
            }
        }
        if (CommonProxy.isTCLoaded) {
            if (recipeHandler.getClass()
                .getName()
                .equals("com.gtnewhorizons.aspectrecipeindex.nei.ItemsContainingAspectHandler"))
                return new com.iouter.gtnhdumper.common.recipe.AspectItemsHandlerRecipe(recipeHandler);

            if (recipeHandler instanceof AspectCombinationHandler
                || recipeHandler.getClass() == ShapedArcaneRecipeHandler.class
                || recipeHandler.getClass() == ShapelessArcaneRecipeHandler.class
                || recipeHandler instanceof AlchemyRecipeHandler
                || recipeHandler.getClass() == InfusionRecipeHandler.class) {
                return new TCHandlerRecipe(recipeHandler);
            }
        }
        if (CommonProxy.isAvaritiaLoaded) {
            if (recipeHandler instanceof ExtremeShapedRecipeHandler) {
                return new AvaExtremeShapedHandlerRecipe(recipeHandler);
            }
        }
        if (CommonProxy.isFRLoaded) {
            if (recipeHandler instanceof NEIHandlerCarpenter) {
                return new CarpenterHandlerRecipe(recipeHandler);
            }
            if (CommonProxy.isNEIAddonLoaded) {
                if (recipeHandler instanceof BaseBreedingRecipeHandler
                    || recipeHandler instanceof BaseProduceRecipeHandler) {
                    return new ForestryHandlerRecipe(recipeHandler);
                }
            }
        }
        if (CommonProxy.isMobsInfoLoaded) {
            if (recipeHandler.getClass()
                .getName()
                .equals("com.kuba6000.mobsinfo.nei.MobHandlerFishing")) {
                return new MobHandlerFishingRecipe(recipeHandler);
            }
            if (recipeHandler instanceof MobHandler) {
                return new MobHandlerRecipe((MobHandler) recipeHandler);
            }
            if (recipeHandler instanceof MobHandlerInfernal) {
                return new MobHandlerInfernalRecipe((MobHandlerInfernal) recipeHandler);
            }
        }
        if (com.iouter.gtnhdumper.common.recipe.WorldgenLootHandlerRecipe.supports(recipeHandler)) {
            return new com.iouter.gtnhdumper.common.recipe.WorldgenLootHandlerRecipe(recipeHandler);
        }
        if (CommonProxy.isWitcheryLoaded && recipeHandler instanceof NEICauldronRecipeHandler) {
            return new WitcheryCauldronHandlerRecipe(recipeHandler);
        }
        if (CommonProxy.isCropsNHLoaded && recipeHandler instanceof NEICropsNHCropHandler cropsNHHandler) {
            return new CropsNHHandlerRecipe(cropsNHHandler);
        }
        if (recipeHandler instanceof TemplateRecipeHandler templateHandler
            && "vendingmachine".equals(templateHandler.getOverlayIdentifier())) {
            return new VendingMachineHandlerRecipe(recipeHandler);
        }
        if (ShapedCraftingHandlerRecipe.supports(recipeHandler.getClass())) {
            return new ShapedCraftingHandlerRecipe(recipeHandler);
        }
        String source = recipeHandler.getClass()
            .getName();
        if (source.equals(com.iouter.gtnhdumper.common.recipe.AE2WorldCraftingHandlerRecipe.HANDLER))
            return new com.iouter.gtnhdumper.common.recipe.AE2WorldCraftingHandlerRecipe(recipeHandler);
        if (source.startsWith("crazypants.enderio.nei.") || source.equals("codechicken.nei.recipe.FuelRecipeHandler")
            || source.equals("forestry.factory.recipes.nei.NEIHandlerMoistener")
            || source.equals("forestry.factory.recipes.nei.NEIHandlerSqueezer")
            || source.equals("forestry.factory.recipes.nei.NEIHandlerBottler")
            || source.equals("forestry.factory.recipes.nei.NEIHandlerFabricator")
            || source.equals("thaumic.tinkerer.client.nei.NEIInfusedSeedRecipeHandler")
            || source.equals("buildcraft.compat.nei.RecipeHandlerRefinery")
            || source.equals("eu.usrv.enhancedlootbags.integration.nei.LootBagRecipeHandler")
            || source.equals("com.gtnewhorizon.cropsnh.compatibility.NEI.NEICropsNHCropstickBreedingHandler")
            || source.equals("com.gtnewhorizon.cropsnh.compatibility.NEI.NEICropsNHMutationPoolHandler")) {
            return new NEIDisplayHandlerRecipe(recipeHandler);
        }
        if (source.equals("vazkii.botania.client.integration.nei.recipe.RecipeHandlerBrewery")
            || source.equals("vazkii.botania.client.integration.nei.recipe.RecipeHandlerManaPool")
            || source.equals("vazkii.botania.client.integration.nei.recipe.RecipeHandlerRunicAltar")
            || source.equals("vazkii.botania.client.integration.nei.recipe.RecipeHandlerLexicaBotania")) {
            return new BotaniaHandlerRecipe(recipeHandler);
        }
        if (source.equals("bq_standard.integration.nei.QuestRecipeHandler"))
            return new QuestHandlerRecipe(recipeHandler);
        if (source.equals("WayofTime.alchemicalWizardry.client.nei.NEIAltarRecipeHandler")
            || source.equals("WayofTime.alchemicalWizardry.client.nei.NEIMeteorRecipeHandler")) {
            return new BloodMagicHandlerRecipe(recipeHandler);
        }
        return new GeneralHandlerRecipe(recipeHandler);
    }

    /** Visit all adapters without writing recipe files; item ownership is filtered afterwards. */
    public static void collectItemVariants() {
        com.iouter.gtnhdumper.common.utils.ScanTiming.reset();
        long fluidStart = System.nanoTime();
        // GT流体展示物品可能未出现在NEI列表中；与FluidsDumper按同一注册ID收集。
        // 补齐现有物品图标渠道，不创建独立的流体纹理导出。
        if (com.iouter.gtnhdumper.CommonProxy.isGTLoaded) {
            net.minecraft.item.Item displayItem = gregtech.api.enums.ItemList.Display_Fluid.getItem();
            java.util.Set<Integer> visibleFluidIds = new java.util.HashSet<>();
            for (net.minecraft.item.ItemStack stack : codechicken.nei.ItemList.items) {
                if (stack.getItem() == displayItem)
                    visibleFluidIds.add(codechicken.lib.inventory.InventoryUtils.actualDamage(stack));
            }
            for (net.minecraftforge.fluids.Fluid fluid : net.minecraftforge.fluids.FluidRegistry.getRegisteredFluids()
                .values()) {
                if (visibleFluidIds.contains(fluid.getID())) continue;
                RecipeItemVariants.capture(new net.minecraft.item.ItemStack(displayItem, 1, fluid.getID()));
            }
        }
        com.iouter.gtnhdumper.common.utils.ScanTiming.add("fluidDisplay", null, System.nanoTime() - fluidStart);
        // 任务奖励常带专门的 NBT（改名的工具、任务用纸），配方里看不到，单独补扫。
        if (com.iouter.gtnhdumper.CommonProxy.isBQLoaded) {
            long questStart = System.nanoTime();
            com.iouter.gtnhdumper.common.utils.QuestItems.capture();
            com.iouter.gtnhdumper.common.utils.ScanTiming.add("questItems", null, System.nanoTime() - questStart);
        }
        // 研究图标与扫描物品常是 NEI 不列出的状态（未充电的电动工具、只当图标用的占位物品），同样补扫。
        if (com.iouter.gtnhdumper.CommonProxy.isTCLoaded) {
            long researchStart = System.nanoTime();
            com.iouter.gtnhdumper.common.utils.ResearchItems.capture();
            com.iouter.gtnhdumper.common.utils.ScanTiming.add("researchItems", null, System.nanoTime() - researchStart);
        }
        // Recipe pages leave out disabled bee species, whose combs are registered items all the same.
        if (com.iouter.gtnhdumper.CommonProxy.isFRLoaded) {
            try {
                com.iouter.gtnhdumper.common.utils.BeeExport.captureItems();
            } catch (RuntimeException | LinkageError e) {
                RecipeItemVariants.reportFailure("bee products", e);
            }
        }
        for (IRecipeHandler handler : GuiUsageRecipe.usagehandlers) {
            // NEI initializes lazy caches (including furnace fuels) when creating a query instance.
            String timingName = handler.getClass()
                .getName();
            long phaseStart = System.nanoTime();
            if (handler instanceof TemplateRecipeHandler prototype)
                handler = com.iouter.gtnhdumper.common.utils.NEIHandlerInstances.create(prototype);
            com.iouter.gtnhdumper.common.utils.ScanTiming
                .add("createInstance", timingName, System.nanoTime() - phaseStart);
            TemplateRecipeHandler template = handler instanceof TemplateRecipeHandler ? (TemplateRecipeHandler) handler
                : null;
            List<TemplateRecipeHandler.CachedRecipe> previous = template == null ? null
                : new ArrayList<>(template.arecipes);
            try {
                phaseStart = System.nanoTime();
                com.google.gson.JsonObject built = dumpRecipes(handler).build();
                com.iouter.gtnhdumper.common.utils.ScanTiming
                    .add("convertRecipes", timingName, System.nanoTime() - phaseStart);
                if (built != null && built.has("recipes")
                    && built.get("recipes")
                        .isJsonArray())
                    com.iouter.gtnhdumper.common.utils.ScanTiming.recipes(
                        timingName,
                        built.getAsJsonArray("recipes")
                            .size());
                phaseStart = System.nanoTime();
                RecipeItemVariants.captureDependencies(built);
                com.iouter.gtnhdumper.common.utils.ScanTiming
                    .add("captureDependencies", timingName, System.nanoTime() - phaseStart);
            } catch (Exception | LinkageError e) {
                RecipeItemVariants.reportFailure(
                    handler.getClass()
                        .getName(),
                    e);
            } finally {
                if (template != null) {
                    phaseStart = System.nanoTime();
                    int recipeIndex = 0;
                    for (TemplateRecipeHandler.CachedRecipe recipe : template.arecipes) {
                        RecipeItemVariants.captureCachedRecipe(
                            recipe,
                            handler.getClass()
                                .getName() + " #"
                                + recipeIndex++);
                    }
                    template.arecipes.clear();
                    template.arecipes.addAll(previous);
                    com.iouter.gtnhdumper.common.utils.ScanTiming
                        .add("captureCachedRecipes", timingName, System.nanoTime() - phaseStart);
                }
            }
        }
    }

    /**
     * NEI 的处理器信息有时登记成小写的模组 ID（如 forestry），哪一条生效每次启动不同；目录名统一用 FML 的模组 ID。
     */
    static String canonicalModId(String modId) {
        if (modId == null) return null;
        for (cpw.mods.fml.common.ModContainer mod : cpw.mods.fml.common.Loader.instance()
            .getModList()) {
            if (mod.getModId()
                .equalsIgnoreCase(modId)) return mod.getModId();
        }
        return modId;
    }

    @Override
    public String[] header() {
        return new String[] { "Recipe json" };
    }

    @Override
    public Iterable<String[]> dump(int mode) {
        List<String[]> recipesList = new ArrayList<>();
        ModFilter filter = ModFilter.current();
        Map<String, String> skipped = new LinkedHashMap<>();
        NameSelection selection = new NameSelection(com.iouter.gtnhdumper.automation.ExportSession.recipeHandlers());
        for (IRecipeHandler handler : GuiUsageRecipe.usagehandlers) {
            // Decide before creating a query instance, so unselected handlers load nothing.
            String handlerClass = handler.getClass()
                .getName();
            if (!selection.matches(
                handler.getHandlerId(),
                handler instanceof TemplateRecipeHandler ? handler.getOverlayIdentifier() : null,
                handlerClass,
                Utils.getAfterLastDot(handlerClass),
                handler.getRecipeName())) continue;
            if (handler instanceof TemplateRecipeHandler prototype)
                handler = com.iouter.gtnhdumper.common.utils.NEIHandlerInstances.create(prototype);
            final String name = handler.getRecipeName();
            if (filter.isActive() && !(CommonProxy.isGTLoaded && handler instanceof GTNEIDefaultHandler)) {
                skipped.put(
                    handler.getHandlerId(),
                    "Original registering mod is not recorded; matching item outputs are still exported");
            }
            final String handlerName = handler.getHandlerId();
            final String handlerId = Objects
                .firstNonNull(handler instanceof TemplateRecipeHandler ? handler.getOverlayIdentifier() : null, "null");
            HandlerInfo info = GuiRecipeTab.getHandlerInfo(handlerName, handlerId);
            String modID = canonicalModId(info != null ? info.getModId() : "Unknown");
            String id = Utils.getAfterLastDot(handlerId);
            if (java.util.Objects.equals(id, "name") && handlerId != null) {
                id = Utils.getAfterLastDot(handlerId.substring(0, handlerId.length() - ".name".length()));
            }
            String clazz = Utils.getAfterLastDot(handlerName);
            String fileName = "recipes/" + modID + "/" + clazz + "_" + id + ".json";
            fileName = Utils.replacePathIllegalChars(fileName);
            File file = filter.outputFile(fileName);
            try {
                JsonObject data = dumpRecipes(handler).build();
                filter.filterRecipes(data);
                if (data.has("sourceFilterUnsupported")) {
                    skipped.put(
                        handlerName,
                        "Custom recipe storage does not retain original owners; matching item outputs are still exported");
                } else if (data.has("recipesWithoutSource") && data.get("recipesWithoutSource")
                    .getAsLong() > 0) {
                        skipped.put(
                            handlerName,
                            data.get("recipesWithoutSource")
                                .getAsLong()
                                + " recipes have no original owner; matching item outputs are still exported; enable GregTech NEIRecipeOwner and restart for source matching");
                    }
                if (!RecipeFiles.prepare(file, data)) continue;
                try (FileWriter writer = new FileWriter(file)) {
                    GTNHDumper.GSON.toJson(data, writer);
                }
                recipesList.add(new String[] { name });
                GTNHDumper.info("已写入：" + file.getAbsolutePath());
            } catch (IOException e) {
                GTNHDumper.LOG.error(e);
            } catch (Exception e) {
                GTNHDumper.info("导出" + name + "时发生错误：" + e.getLocalizedMessage());
                GTNHDumper.LOG.error(e);
            }
        }
        // Logged as an error so the task fails: a mistyped handler name must not look like an empty export.
        if (!selection.unmatched()
            .isEmpty()) GTNHDumper.LOG.error("No recipe handler matches: " + selection.unmatched());
        if (filter.isActive()) {
            File report = filter.outputFile("recipes_filter_report.json");
            try {
                java.nio.file.Files.createDirectories(
                    report.getParentFile()
                        .toPath());
                try (FileWriter writer = new FileWriter(report)) {
                    GTNHDumper.GSON.toJson(skipped, writer);
                }
            } catch (IOException e) {
                GTNHDumper.LOG.error("Could not write recipe source filter report", e);
            }
            if (!skipped.isEmpty()) {
                NEIClientUtils.printChatMessage(
                    new ChatComponentTranslation(
                        "nei.options.tools.dump.gtnhdumper.modFilter.skipped",
                        skipped.size(),
                        report.getPath()));
            }
        }
        return recipesList;
    }

    @Override
    public ChatComponentTranslation dumpMessage(File file) {
        return new ChatComponentTranslation("nei.options.tools.dump.gtnhdumper.recipes.dumped", file.getPath());
    }

    @Override
    public int modeCount() {
        return 1;
    }
}
