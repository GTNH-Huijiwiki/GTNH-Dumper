package com.iouter.gtnhdumper.common.utils.gui;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiGameOver;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemArmor;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.Display;

import com.cleanroommc.modularui.api.IMuiScreen;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.iouter.gtnhdumper.GTNHDumper;
import com.iouter.gtnhdumper.automation.ExportSession;

import codechicken.nei.ItemList;
import codechicken.nei.NEIClientConfig;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.registry.GameRegistry;
import cpw.mods.fml.relauncher.ReflectionHelper;
import gregtech.api.covers.CoverRegistry;
import gregtech.api.interfaces.tileentity.ICoverable;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;

/**
 * Opens GUIs through the same client actions a player uses and captures each one. Cases come from
 * {@code config/gtnhdumper-guis.json}; every case is a list of steps, one acted on per client tick.
 */
public final class GuiSampleExport {

    private static final int STEP_GAP = 10;
    private static final int SCREEN_TIMEOUT = 60;
    private static final int SETTLE = 30;
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 1024;
    private static final Gson LINES = new GsonBuilder().disableHtmlEscaping()
        .create();
    private static final int SPACING = 16;
    /** Client ticks one step may take before its case is given up. */
    private static final int STEP_LIMIT = 300;
    /** Generated cases wait for the client to show the block instead of pausing for a fixed time. */
    private static final int FAST_SCREEN_TIMEOUT = 20;
    private static final int FAST_BLOCK_TIMEOUT = 40;

    private final File directory;
    private final JsonArray cases;
    private final List<Map<String, Object>> results = new ArrayList<>();

    private boolean started;
    private GuiStates states;
    /** The first cover seen with each layout of its class: its case and its item. */
    private final Map<String, String[]> coverShapes = new HashMap<>();
    private boolean pauseReported;
    /** Key presses and clicks thrown away so far. */
    private int discarded;
    /** The current case as it was before any step added to it. */
    private String pristine;
    private boolean sneaking;
    /** Where the player was when the run began, which the cases are laid out from. */
    private volatile boolean anchored;
    private volatile int anchorX;
    private volatile int anchorZ;
    private int caseIndex = -1;
    private int stepIndex;
    private int wait;
    private int phase;
    private int screenWait;
    private int settle;
    private int serverWait;
    private int stepTicks;
    private int ground;
    private volatile Runnable serverAction;
    private volatile Throwable serverError;

    private int originalScale;
    private int originalWidth;
    private int originalHeight;
    private boolean originalHidden;

    public GuiSampleExport(File output) throws IOException {
        directory = new File(output, "guis");
        Files.createDirectories(directory.toPath());
        File file = new File(Minecraft.getMinecraft().mcDataDir, "config/gtnhdumper-guis.json");
        if (!file.isFile()) throw new IOException("Missing GUI case file: " + file);
        JsonObject config = GTNHDumper.GSON
            .fromJson(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8), JsonObject.class);
        cases = config.has("cases") ? config.getAsJsonArray("cases") : new JsonArray();
        if (config.has("gtMachines")) GuiMachineCases.add(cases, config.getAsJsonObject("gtMachines"));
        GTNHDumper.LOG.info("GUI cases: {}", cases.size());
    }

    /** Server-side steps, run at the end of a server tick. */
    public void serverTick() {
        Runnable action = serverAction;
        if (action == null) return;
        try {
            action.run();
        } catch (RuntimeException | LinkageError error) {
            serverError = error;
        }
        serverAction = null;
    }

    /**
     * Throws away what was typed or clicked into the game window, which would open and close screens in the middle of
     * a case. Belongs at the start of a client tick, before the game reads its input.
     */
    public void discardInput() {
        if (!started) return;
        while (Keyboard.next()) if (Keyboard.getEventKeyState()) discarded++;
        while (Mouse.next()) if (Mouse.getEventButtonState()) discarded++;
    }

    /** Returns true once every case has run. */
    public boolean tick(Minecraft mc) throws IOException {
        if (!started) start(mc);
        if (mc.displayWidth != WIDTH || mc.displayHeight != HEIGHT) resize(mc, WIDTH, HEIGHT);
        mc.gameSettings.pauseOnLostFocus = false;
        if (mc.currentScreen instanceof GuiGameOver) throw new IllegalStateException("The player died");
        if (sneaking) sneak(mc, true);
        // Give up the mouse so that moving it cannot turn the player or click during the run.
        if (mc.inGameHasFocus) mc.setIngameNotInFocus();
        if (caseIndex >= 0 && stepIndex < steps().size() && ++stepTicks > STEP_LIMIT) {
            serverAction = null;
            fail(
                mc,
                new IllegalStateException("Timed out, screen=" + mc.currentScreen + ", paused=" + mc.isGamePaused()));
            return false;
        }
        if (serverAction != null) {
            // A screen that pauses the game, or the stale flag of an unfocused window, would stall the server.
            if (mc.currentScreen != null && ++serverWait > 20) mc.displayGuiScreen(null);
            if (serverWait > 0 && serverWait % 40 == 0) {
                GTNHDumper.LOG.info("GUI waiting for the server, screen={}", mc.currentScreen);
            }
            if (mc.currentScreen == null && mc.isGamePaused()) {
                ReflectionHelper.setPrivateValue(Minecraft.class, mc, false, "isGamePaused", "field_71445_n");
            }
            return false;
        }
        serverWait = 0;
        if (serverError != null) {
            Throwable error = serverError;
            serverError = null;
            fail(mc, error);
            return false;
        }
        if (wait > 0) {
            wait--;
            return false;
        }
        if (caseIndex < 0 || stepIndex >= steps().size()) {
            if (caseIndex + 1 >= cases.size()) {
                finish(mc);
                return true;
            }
            caseIndex++;
            stepIndex = 0;
            stepTicks = 0;
            phase = 0;
            reset(mc);
            return false;
        }
        try {
            JsonArray step = steps().get(stepIndex)
                .getAsJsonArray();
            if (phase == 0 && screenWait == 0 && settle == 0) {
                GTNHDumper.LOG.info("GUI {} step {} {}, screen={}", id(), stepIndex, step, mc.currentScreen);
            }
            step(mc, step);
        } catch (Exception | LinkageError error) {
            fail(mc, error);
        }
        return false;
    }

    private JsonObject current() {
        return cases.get(caseIndex)
            .getAsJsonObject();
    }

    private JsonArray steps() {
        return current().getAsJsonArray("steps");
    }

    private String id() {
        return current().get("id")
            .getAsString();
    }

    private boolean fast() {
        return current().has("fast");
    }

    /** The pause menu would stop the integrated server, and with it every server step. */
    @SubscribeEvent
    public void onGuiOpen(GuiOpenEvent event) {
        if (!(event.gui instanceof GuiIngameMenu)) return;
        event.setCanceled(true);
        if (pauseReported) return;
        pauseReported = true;
        GTNHDumper.LOG.info(
            "Kept the pause menu closed, pauseOnLostFocus={}, focused={}",
            Minecraft.getMinecraft().gameSettings.pauseOnLostFocus,
            Display.isActive(),
            new Throwable("pause menu opened from"));
    }

    private void start(Minecraft mc) {
        started = true;
        MinecraftForge.EVENT_BUS.register(this);
        originalScale = mc.gameSettings.guiScale;
        originalWidth = mc.displayWidth;
        originalHeight = mc.displayHeight;
        originalHidden = NEIClientConfig.getSetting("inventory.hidden")
            .getBooleanValue();
        NEIClientConfig.getSetting("inventory.hidden")
            .setBooleanValue(true);
        mc.gameSettings.guiScale = 2;
        resize(mc, WIDTH, HEIGHT);
        KeyBinding.unPressAllKeys();
    }

    private void finish(Minecraft mc) throws IOException {
        MinecraftForge.EVENT_BUS.unregister(this);
        closeScreen(mc);
        sneak(mc, false);
        NEIClientConfig.getSetting("inventory.hidden")
            .setBooleanValue(originalHidden);
        mc.gameSettings.guiScale = originalScale;
        resize(mc, originalWidth, originalHeight);
        if (discarded > 0) GTNHDumper.LOG.warn("Ignored {} key presses and clicks on the game window", discarded);
        write();
    }

    private void write() throws IOException {
        Files.write(
            new File(directory, "guis.json").toPath(),
            GTNHDumper.GSON.toJson(results)
                .getBytes(StandardCharsets.UTF_8));
    }

    private void fail(Minecraft mc, Throwable error) {
        GTNHDumper.LOG.warn("GUI case {} failed at step {}", id(), stepIndex, error);
        if (requeue(mc)) return;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("case", id());
        result.put("step", stepIndex);
        result.put("status", "error: " + error);
        identify(result);
        results.add(result);
        append(result);
        stepIndex = steps().size();
        closeScreen(mc);
    }

    /**
     * Runs a failed case once more after the others, so that one disturbance does not cost the machine. Returns false
     * for a case that has had its second run.
     */
    private boolean requeue(Minecraft mc) {
        if (current().has("again")) return false;
        String id = id();
        JsonObject copy = GTNHDumper.GSON.fromJson(pristine, JsonObject.class);
        copy.addProperty("again", true);
        cases.add(copy);
        results.removeIf(result -> id.equals(result.get("case")));
        GTNHDumper.LOG.warn(
            "GUI {} queued to run again, step {}, player at {} {} from its place, screen={}",
            id,
            stepIndex,
            mc.thePlayer.posX - (targetX() + 0.5),
            mc.thePlayer.posZ - (targetZ() - 1.5),
            mc.currentScreen);
        stepIndex = steps().size();
        states = null;
        screenWait = 0;
        settle = 0;
        closeScreen(mc);
        return true;
    }

    private void next() {
        stepIndex++;
        stepTicks = 0;
        phase = 0;
        wait = fast() ? 1 : STEP_GAP;
    }

    private int targetX() {
        return fast() ? anchorX : anchorX + caseIndex * SPACING;
    }

    private int targetZ() {
        return anchorZ;
    }

    private void reset(Minecraft mc) {
        pristine = current().toString();
        states = null;
        closeScreen(mc);
        sneaking = false;
        sneak(mc, false);
        mc.thePlayer.inventory.currentItem = 0;
        server((player, world) -> {
            if (!anchored) {
                anchorX = MathHelper.floor_double(player.posX);
                anchorZ = MathHelper.floor_double(player.posZ);
                anchored = true;
            }
            int x = targetX();
            int z = targetZ();
            ground = 4;
            player.closeScreen();
            player.setSneaking(false);
            player.setGameType(WorldSettings.GameType.SURVIVAL);
            // A run lasts for hours: keep monsters and weather from killing the player, after which every picture
            // would be of the death screen.
            player.capabilities.disableDamage = true;
            player.sendPlayerAbilities();
            world.getWorldInfo()
                .setRaining(false);
            world.getWorldInfo()
                .setThundering(false);
            world.getWorldInfo()
                .setRainTime(Integer.MAX_VALUE / 2);
            world.getWorldInfo()
                .setThunderTime(Integer.MAX_VALUE / 2);
            for (Object entity : new ArrayList<Object>(world.loadedEntityList)) {
                if (entity instanceof EntityLiving living) living.setDead();
            }
            clear(player.inventory.mainInventory);
            clear(player.inventory.armorInventory);
            for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++)
                for (int dy = 0; dy < 5; dy++) world.setBlockToAir(x + dx, ground + dy, z + dz);
            for (Object entity : world.getEntitiesWithinAABBExcludingEntity(
                player,
                AxisAlignedBB.getBoundingBox(x - 4, ground - 1, z - 4, x + 5, ground + 5, z + 5)))
                ((Entity) entity).setDead();
            player.playerNetServerHandler.setPlayerLocation(x + 0.5, ground, z - 1.5, 0f, 3.5f);
            player.inventory.currentItem = 0;
            player.inventoryContainer.detectAndSendChanges();
        });
        ExportSession.progress("guis " + (caseIndex + 1) + "/" + cases.size() + " " + id());
        // The first case starts as the world is still loading in, and its screen can miss the fast timeout.
        wait = fast() && caseIndex > 0 ? 2 : 60;
    }

    private void step(Minecraft mc, JsonArray step) throws Exception {
        String op = step.get(0)
            .getAsString();
        switch (op) {
            case "hold":
            case "inv": {
                boolean hold = op.equals("hold");
                int slot = hold ? 0
                    : step.get(1)
                        .getAsInt();
                ItemStack stack = stack(step, hold ? 1 : 2);
                server((player, world) -> {
                    player.inventory.mainInventory[slot] = stack.copy();
                    player.inventoryContainer.detectAndSendChanges();
                });
                next();
                break;
            }
            case "clearInventory":
                // With the screen open the change is synced to it, so whatever was held does not show.
                server((player, world) -> {
                    clear(player.inventory.mainInventory);
                    player.inventoryContainer.detectAndSendChanges();
                });
                next();
                break;
            case "standby":
                server(
                    (player, world) -> GuiMachineCases.standby(world.getTileEntity(targetX(), ground + 1, targetZ())));
                next();
                break;
            case "resume":
                GuiMachineCases.resume(mc.theWorld.getTileEntity(targetX(), ground + 1, targetZ()));
                next();
                break;
            case "emptyHand":
                server((player, world) -> {
                    player.inventory.mainInventory[0] = null;
                    player.inventoryContainer.detectAndSendChanges();
                });
                next();
                break;
            case "armor": {
                ItemStack stack = stack(step, 1);
                int slot = 3 - ((ItemArmor) stack.getItem()).armorType;
                server((player, world) -> {
                    player.inventory.armorInventory[slot] = stack.copy();
                    player.inventoryContainer.detectAndSendChanges();
                });
                next();
                break;
            }
            case "place": {
                if (fast() && phase++ < FAST_BLOCK_TIMEOUT && !mc.theWorld.isAirBlock(targetX(), ground + 1, targetZ()))
                    break;
                ItemStack stack = stack(step, 1);
                server((player, world) -> {
                    int x = targetX();
                    int z = targetZ();
                    world.setBlock(x, ground, z, Blocks.stone);
                    ItemStack placed = stack.copy();
                    player.rotationYaw = 0f;
                    placed.tryPlaceItemIntoWorld(player, world, x, ground, z, 1, 0.5f, 1f, 0.5f);
                    Block block = world.getBlock(x, ground + 1, z);
                    if (block.isAir(world, x, ground + 1, z)) {
                        throw new IllegalStateException("Could not place " + placed.getUnlocalizedName());
                    }
                });
                next();
                break;
            }
            case "cover": {
                ItemStack stack = stack(step, 1);
                current().addProperty(
                    "coverClass",
                    CoverRegistry.buildCover(stack, ForgeDirection.UP, null)
                        .getClass()
                        .getName());
                current().addProperty(
                    "coverKey",
                    GameRegistry.findUniqueIdentifierFor(stack.getItem()) + ":" + stack.getItemDamage());
                current().addProperty("coverName", stack.getDisplayName());
                server((player, world) -> {
                    ICoverable host = coverHost(world);
                    host.attachCover(CoverRegistry.buildCover(stack, ForgeDirection.UP, host));
                });
                next();
                break;
            }
            case "openCover":
                server((player, world) -> {
                    if (!coverHost(world).getCoverAtSide(ForgeDirection.UP)
                        .onCoverShiftRightClick(player)) {
                        throw new IllegalStateException("The cover has no screen");
                    }
                });
                next();
                break;
            case "useOnBlock": {
                if (fast() && !machineArrived(mc)) break;
                int side = step.get(1)
                    .getAsInt();
                double inset = step.size() > 2 ? step.get(2)
                    .getAsDouble() : 0;
                int x = targetX();
                int z = targetZ();
                double hitX = x + 0.5;
                double hitY = ground + 1.5;
                double hitZ = z + 0.5;
                if (side == 1) hitY = ground + 2 - inset;
                else if (side == 2) hitZ = z + inset;
                look(mc, 0f, 3.5f);
                mc.objectMouseOver = new MovingObjectPosition(
                    x,
                    ground + 1,
                    z,
                    side,
                    Vec3.createVectorHelper(hitX, hitY, hitZ),
                    true);
                invoke(mc, "rightClickMouse", "func_147121_ag");
                next();
                break;
            }
            case "useAir":
                // The server traces from the player's view, so look up first and click once it has that rotation.
                look(mc, 0f, -90f);
                if (phase++ < 5) break;
                mc.objectMouseOver = miss();
                applySneak(mc);
                invoke(mc, "rightClickMouse", "func_147121_ag");
                next();
                break;
            case "pick":
                mc.objectMouseOver = miss();
                applySneak(mc);
                invoke(mc, "middleClickMouse", "func_147112_ai");
                next();
                break;
            case "sneak":
                sneaking = step.get(1)
                    .getAsBoolean();
                sneak(mc, sneaking);
                boolean down = sneaking;
                server((player, world) -> player.setSneaking(down));
                next();
                break;
            case "key": {
                Object keybind = syncedKeybind(
                    mc,
                    step.get(1)
                        .getAsString());
                server((player, world) -> {
                    activate(keybind, true, player);
                    activate(keybind, false, player);
                });
                next();
                break;
            }
            case "spawn": {
                String name = step.get(1)
                    .getAsString();
                server((player, world) -> {
                    Entity entity = EntityList.createEntityByName(name, world);
                    if (entity == null) throw new IllegalStateException("Unknown entity " + name);
                    entity.setPosition(targetX() + 0.5, ground, targetZ() + 0.5);
                    if (entity instanceof EntityLiving living) living.tasks.taskEntries.clear();
                    world.spawnEntityInWorld(entity);
                });
                next();
                break;
            }
            case "useEntity": {
                Entity found = null;
                for (Object candidate : mc.theWorld.getEntitiesWithinAABBExcludingEntity(
                    mc.thePlayer,
                    AxisAlignedBB.getBoundingBox(
                        targetX() - 2,
                        ground - 1,
                        targetZ() - 1,
                        targetX() + 3,
                        ground + 3,
                        targetZ() + 3))) {
                    found = (Entity) candidate;
                    break;
                }
                if (found == null) throw new IllegalStateException("No entity to use");
                look(mc, 0f, 20f);
                mc.objectMouseOver = new MovingObjectPosition(found);
                invoke(mc, "rightClickMouse", "func_147121_ag");
                next();
                break;
            }
            case "inventory":
                mc.displayGuiScreen(new GuiInventory(mc.thePlayer));
                next();
                break;
            case "clickButton":
                click(
                    mc,
                    step.get(1)
                        .getAsString());
                next();
                break;
            case "shiftClickItem": {
                Item wanted = stack(step, 1).getItem();
                Slot source = null;
                for (Object entry : mc.thePlayer.openContainer.inventorySlots) {
                    Slot slot = (Slot) entry;
                    if (slot.getHasStack() && slot.getStack()
                        .getItem() == wanted) {
                        source = slot;
                        break;
                    }
                }
                if (source == null) throw new IllegalStateException("Item is not in the open container");
                mc.playerController
                    .windowClick(mc.thePlayer.openContainer.windowId, source.slotNumber, 0, 1, mc.thePlayer);
                next();
                break;
            }
            case "close":
                closeScreen(mc);
                next();
                break;
            case "wait":
                stepIndex++;
                stepTicks = 0;
                wait = step.get(1)
                    .getAsInt();
                break;
            case "states":
                states(mc);
                break;
            case "capture":
                capture(
                    mc,
                    step.get(1)
                        .getAsString());
                break;
            default:
                throw new IllegalArgumentException("Unknown step " + op);
        }
    }

    private void states(Minecraft mc) throws IOException {
        if (states == null) {
            if (mc.currentScreen == null) {
                next();
                return;
            }
            states = new GuiStates(mc, directory, id());
        }
        // Bounded by the number of buttons and clicks, so it is not held to the limit of one step.
        stepTicks = 0;
        if (!states.tick(mc)) return;
        if (states.screenClosed() && requeue(mc)) return;
        Map<String, Object> result = record("states", "ok", null);
        result.put("buttons", states.result());
        append(result);
        states = null;
        next();
    }

    private void capture(Minecraft mc, String label) throws Exception {
        if (mc.currentScreen == null) {
            settle = 0;
            if (++screenWait < (fast() ? FAST_SCREEN_TIMEOUT : SCREEN_TIMEOUT)) return;
            if (retryWithScrewdriver()) {
                screenWait = 0;
                next();
                return;
            }
            if (requeue(mc)) return;
            record(label, "no screen opened", null);
        } else {
            if (++settle < (current().has("settle") ? current().get("settle")
                .getAsInt() : SETTLE)) return;
            GuiScreen screen = mc.currentScreen;
            if (screen instanceof IMuiScreen) GuiPanels.resize(mc, screen);
            String same = sameCover(screen);
            if (same != null) {
                Map<String, Object> result = record(label, "same", null);
                result.put("same", same);
                append(result);
                screenWait = 0;
                settle = 0;
                stepIndex = steps().size();
                closeScreen(mc);
                return;
            }
            GuiCapture.Image image = GuiCapture.capture(screen);
            if (image == null) {
                record(label, "nothing drawn", null);
            } else {
                String name = id() + "-" + label + ".png";
                ImageIO.write(image.image, "png", new File(directory, name));
                Map<String, Object> result = record(label, "ok", screen);
                describe(mc, screen, image, result);
                result.put("file", name);
            }
        }
        screenWait = 0;
        settle = 0;
        append(results.get(results.size() - 1));
        next();
    }

    /**
     * The item of an earlier cover of the same class whose screen is laid out like this one, such as a lower tier, or
     * null.
     */
    private String sameCover(GuiScreen screen) {
        JsonObject entry = current();
        if (!entry.has("coverKey")) return null;
        String[] first = coverShapes.putIfAbsent(
            entry.get("coverClass")
                .getAsString() + GuiPanels.shape(screen),
            new String[] { id(), entry.get("coverKey")
                .getAsString() });
        return first == null || first[0].equals(id()) ? null : first[1];
    }

    /** Some machines, TecTech hatches among them, open their screen to a screwdriver only. */
    private boolean retryWithScrewdriver() {
        JsonObject entry = current();
        if (!entry.has("meta") || entry.has("retried")) return false;
        entry.addProperty("retried", true);
        steps().add(GuiMachineCases.step("hold", "gregtech:gt.metatool.01", 22));
        steps().add(GuiMachineCases.step("wait", 4));
        steps().add(GuiMachineCases.step("useOnBlock", 2));
        steps().add(GuiMachineCases.step("clearInventory"));
        steps().add(GuiMachineCases.step("capture", "screwdriver"));
        return true;
    }

    /** The block changes first and the machine inside it a little later; wait two ticks past both. */
    private boolean machineArrived(Minecraft mc) {
        if (!current().has("meta")) return true;
        TileEntity tile = mc.theWorld.getTileEntity(targetX(), ground + 1, targetZ());
        boolean there = tile instanceof IGregTechTileEntity machine && machine.getMetaTileID() == current().get("meta")
            .getAsInt();
        if (!there) {
            if (++phase < FAST_BLOCK_TIMEOUT) return false;
            throw new IllegalStateException("The client never received the placed machine");
        }
        if (screenWait++ < 2) return false;
        screenWait = 0;
        return true;
    }

    private ICoverable coverHost(WorldServer world) {
        TileEntity tile = world.getTileEntity(targetX(), ground + 1, targetZ());
        if (tile instanceof ICoverable host) return host;
        throw new IllegalStateException("Nothing to put a cover on");
    }

    private void identify(Map<String, Object> result) {
        JsonObject entry = current();
        if (entry.has("coverKey")) {
            result.put(
                "key",
                entry.get("coverKey")
                    .getAsString());
            result.put(
                "name",
                entry.get("coverName")
                    .getAsString());
            result.put("type", "cover");
            result.put(
                "coverClass",
                entry.get("coverClass")
                    .getAsString());
        }
        if (!entry.has("meta")) return;
        int meta = entry.get("meta")
            .getAsInt();
        result.put("key", "gregtech:gt.blockmachines:" + meta);
        result.put(
            "name",
            entry.get("name")
                .getAsString());
        result.put(
            "type",
            entry.get("type")
                .getAsString());
    }

    /** One line per result as it happens, so a crashed run keeps what it had. */
    private void append(Map<String, Object> result) {
        try {
            Files.write(
                new File(directory, "guis.jsonl").toPath(),
                (LINES.toJson(result) + "\n").getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    private Map<String, Object> record(String label, String status, GuiScreen screen) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("case", id());
        result.put("label", label);
        result.put("status", status);
        identify(result);
        if (screen != null) result.put(
            "screen",
            screen.getClass()
                .getName());
        results.add(result);
        return result;
    }

    /** Positions are pixels of the saved image. */
    private void describe(Minecraft mc, GuiScreen screen, GuiCapture.Image image, Map<String, Object> result)
        throws Exception {
        int scale = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor();
        result.put("size", new int[] { image.crop.width, image.crop.height });
        result.put("scale", scale);
        if (screen instanceof GuiContainer container) {
            int left = ReflectionHelper.getPrivateValue(GuiContainer.class, container, "guiLeft", "field_147003_i");
            int top = ReflectionHelper.getPrivateValue(GuiContainer.class, container, "guiTop", "field_147009_r");
            result.put(
                "container",
                container.inventorySlots.getClass()
                    .getName());
            List<Map<String, Object>> slots = new ArrayList<>();
            for (Object entry : container.inventorySlots.inventorySlots) {
                Slot slot = (Slot) entry;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("x", (left + slot.xDisplayPosition) * scale - image.crop.x);
                item.put("y", (top + slot.yDisplayPosition) * scale - image.crop.y);
                item.put(
                    "inventory",
                    slot.inventory == null ? null
                        : slot.inventory.getClass()
                            .getName());
                item.put("index", slot.getSlotIndex());
                item.put("player", slot.inventory == mc.thePlayer.inventory);
                slots.add(item);
            }
            result.put("slots", slots);
        }
        List<Map<String, Object>> buttons = new ArrayList<>();
        for (GuiButton button : buttons(screen)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put(
                "class",
                button.getClass()
                    .getName());
            item.put("text", button.displayString);
            item.put("x", button.xPosition * scale - image.crop.x);
            item.put("y", button.yPosition * scale - image.crop.y);
            item.put("visible", button.visible);
            buttons.add(item);
        }
        result.put("buttons", buttons);
        result.put("tooltips", GuiTooltips.read(screen, scale, image.crop));
        result.put("controls", GuiButtons.read(screen, directory));
    }

    private static List<GuiButton> buttons(GuiScreen screen) {
        return ReflectionHelper.getPrivateValue(GuiScreen.class, screen, "buttonList", "field_146292_n");
    }

    private static void click(Minecraft mc, String className) throws Exception {
        GuiScreen screen = mc.currentScreen;
        if (screen == null) throw new IllegalStateException("No screen to click in");
        List<String> seen = new ArrayList<>();
        for (GuiButton button : buttons(screen)) {
            String name = button.getClass()
                .getName();
            seen.add(name);
            if (!button.visible || !name.contains(className)) continue;
            Method method = ReflectionHelper.findMethod(
                GuiScreen.class,
                screen,
                new String[] { "mouseClicked", "func_73864_a" },
                int.class,
                int.class,
                int.class);
            method.invoke(screen, button.xPosition + 2, button.yPosition + 2, 0);
            return;
        }
        throw new IllegalStateException("No button matching " + className + " among " + seen);
    }

    private static ItemStack stack(JsonArray step, int at) {
        String name = step.get(at)
            .getAsString();
        int meta = step.size() > at + 1 ? step.get(at + 1)
            .getAsInt() : 0;
        int colon = name.indexOf(':');
        Item item = GameRegistry.findItem(name.substring(0, colon), name.substring(colon + 1));
        if (item == null) throw new IllegalStateException("Unknown item " + name);
        // NEI's list carries the NBT that items such as tools need.
        for (ItemStack candidate : ItemList.items) {
            if (candidate.getItem() == item && candidate.getItemDamage() == meta) {
                ItemStack copy = candidate.copy();
                copy.stackSize = 1;
                return copy;
            }
        }
        return new ItemStack(item, 1, meta);
    }

    private static Object syncedKeybind(Minecraft mc, String description) throws Exception {
        for (KeyBinding binding : mc.gameSettings.keyBindings) {
            if (!binding.getKeyDescription()
                .equals(description)) continue;
            Class<?> type = Class.forName("com.gtnewhorizon.gtnhlib.keybind.SyncedKeybind");
            java.lang.reflect.Field all = type.getDeclaredField("KEYBINDS");
            all.setAccessible(true);
            for (Object keybind : ((Map<?, ?>) all.get(null)).values()) {
                java.lang.reflect.Field field = type.getDeclaredField("keybinding");
                field.setAccessible(true);
                if (field.get(keybind) == binding) return keybind;
            }
        }
        throw new IllegalStateException("No synced key binding " + description);
    }

    private static void activate(Object keybind, boolean down, EntityPlayerMP player) {
        try {
            Method method = keybind.getClass()
                .getDeclaredMethod("serverActivate", boolean.class, EntityPlayerMP.class);
            method.setAccessible(true);
            method.invoke(keybind, down, player);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Could not press the key", error);
        }
    }

    private interface ServerStep {

        void run(EntityPlayerMP player, WorldServer world);
    }

    private void server(ServerStep step) {
        serverAction = () -> {
            EntityPlayerMP player = (EntityPlayerMP) MinecraftServer.getServer()
                .getConfigurationManager().playerEntityList.get(0);
            step.run(player, (WorldServer) player.worldObj);
        };
    }

    private static void clear(ItemStack[] stacks) {
        for (int i = 0; i < stacks.length; i++) stacks[i] = null;
    }

    private static void closeScreen(Minecraft mc) {
        EntityPlayer player = mc.thePlayer;
        if (mc.currentScreen != null) mc.thePlayer.closeScreen();
        if (mc.currentScreen != null) mc.displayGuiScreen(null);
        if (player.openContainer != player.inventoryContainer) mc.thePlayer.closeScreen();
    }

    private void applySneak(Minecraft mc) {
        if (sneaking) mc.thePlayer.movementInput.sneak = true;
        GTNHDumper.LOG.info("GUI {} sneaking={}, player={}", id(), sneaking, mc.thePlayer.isSneaking());
    }

    /** Sets the binding itself: looking it up by key code reaches whichever binding shares that key. */
    private static void sneak(Minecraft mc, boolean down) {
        ReflectionHelper
            .setPrivateValue(KeyBinding.class, mc.gameSettings.keyBindSneak, down, "pressed", "field_74513_e");
    }

    private static void look(Minecraft mc, float yaw, float pitch) {
        mc.thePlayer.rotationYaw = yaw;
        mc.thePlayer.rotationPitch = pitch;
        mc.thePlayer.prevRotationYaw = yaw;
        mc.thePlayer.prevRotationPitch = pitch;
    }

    private static MovingObjectPosition miss() {
        return new MovingObjectPosition(0, 255, 0, 0, Vec3.createVectorHelper(0, 255, 0), false);
    }

    private static void invoke(Minecraft mc, String name, String srg) throws Exception {
        ReflectionHelper.findMethod(Minecraft.class, mc, new String[] { name, srg })
            .invoke(mc);
    }

    private static void resize(Minecraft mc, int width, int height) {
        try {
            ReflectionHelper
                .findMethod(Minecraft.class, mc, new String[] { "resize", "func_71370_a" }, int.class, int.class)
                .invoke(mc, width, height);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Could not resize the game", error);
        }
    }
}
