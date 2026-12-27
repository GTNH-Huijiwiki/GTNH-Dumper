package com.iouter.gtnhdumper;

import com.iouter.gtnhdumper.common.utils.KeySimulator;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.discovery.ASMDataTable;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerAboutToStartEvent;
import cpw.mods.fml.common.event.FMLServerStartedEvent;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.event.FMLServerStoppedEvent;
import cpw.mods.fml.common.event.FMLServerStoppingEvent;

public class CommonProxy {

    /** Forge's annotation index of all mod classes, only handed out during pre-initialization. */
    public static ASMDataTable asmData;

    public static boolean isGTLoaded = Loader.isModLoaded("gregtech");
    public static boolean isTiCLoaded = Loader.isModLoaded("TConstruct");
    public static boolean isTCLoaded = Loader.isModLoaded("Thaumcraft");
    public static boolean isAutomagyLoaded = Loader.isModLoaded("Automagy");
    public static boolean isAvaritiaLoaded = Loader.isModLoaded("Avaritia");
    public static boolean isFRLoaded = Loader.isModLoaded("Forestry");
    public static boolean isNEIAddonLoaded = Loader.isModLoaded("NEIAddons");
    public static boolean isBQLoaded = Loader.isModLoaded("betterquesting");
    public static boolean isMobsInfoLoaded = Loader.isModLoaded("mobsinfo");
    public static boolean isKubaTechLoaded = Loader.isModLoaded("kubatech");
    public static boolean isWitcheryLoaded = Loader.isModLoaded("witchery");
    public static boolean isCropsNHLoaded = Loader.isModLoaded("cropsnh");

    // preInit "Run before anything else. Read your config, create blocks, items,
    // etc, and register them with the GameRegistry."
    public void preInit(FMLPreInitializationEvent event) {
        asmData = event.getAsmData();
        GTNHDumper.info(Tags.MODNAME + ": time for dump data");
    }

    // load "Do your mod setup. Build whatever data structures you care about. Register recipes."
    public void init(FMLInitializationEvent event) {}

    // postInit "Handle interaction with other mods, complete your setup based on this."
    public void postInit(FMLPostInitializationEvent event) {
        KeySimulator.test();
    }

    public void loadComplete(cpw.mods.fml.common.event.FMLLoadCompleteEvent event) {}

    public void serverAboutToStart(FMLServerAboutToStartEvent event) {}

    // register server commands in this event handler
    public void serverStarting(FMLServerStartingEvent event) {}

    public void serverStarted(FMLServerStartedEvent event) {}

    public void serverStopping(FMLServerStoppingEvent event) {}

    public void serverStopped(FMLServerStoppedEvent event) {}
}
