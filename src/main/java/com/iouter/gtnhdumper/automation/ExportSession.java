package com.iouter.gtnhdumper.automation;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;

import com.google.gson.JsonObject;
import com.iouter.gtnhdumper.CommonProxy;
import com.iouter.gtnhdumper.GTNHDumper;
import com.iouter.gtnhdumper.Tags;
import com.iouter.gtnhdumper.common.base.WikiDumper;
import com.iouter.gtnhdumper.common.dumper.AdvItemPanelDumper;
import com.iouter.gtnhdumper.common.dumper.FluidsDumper;
import com.iouter.gtnhdumper.common.dumper.GTMaterialDumper;
import com.iouter.gtnhdumper.common.dumper.GTNHDimensionDumper;
import com.iouter.gtnhdumper.common.dumper.ItemIconDumper;
import com.iouter.gtnhdumper.common.dumper.OreDictionaryDumper;
import com.iouter.gtnhdumper.common.dumper.RecipesDumper;
import com.iouter.gtnhdumper.common.dumper.TC4ThaumonomiconDumper;
import com.iouter.gtnhdumper.common.dumper.TICMaterialDumper;
import com.iouter.gtnhdumper.common.utils.IconRenderClock;
import com.iouter.gtnhdumper.common.utils.ModFilter;
import com.iouter.gtnhdumper.common.utils.RecipeCoverage;
import com.iouter.gtnhdumper.common.utils.RecipeItemVariants;
import com.iouter.gtnhdumper.common.utils.gui.GuiSampleExport;

import codechicken.nei.ItemList;
import codechicken.nei.recipe.GuiUsageRecipe;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.registry.GameRegistry;
import cpw.mods.fml.relauncher.ReflectionHelper;
import thaumcraft.api.ThaumcraftApiHelper;
import thaumcraft.api.research.ResearchCategories;
import thaumcraft.api.research.ResearchCategoryList;
import thaumcraft.common.Thaumcraft;

/** One fresh world and one export per process. Game state stays on its owning thread. */
public final class ExportSession {

    private static ExportSession active;
    private volatile boolean exporting;
    private final File runDirectory;
    private final File output;
    private final String runId;
    private final ExportOptions options;
    private final ExportOutput directories;
    private final ModFilter filter;
    private final boolean managedByRunner;
    private final boolean keepWorld;
    private final boolean exitGame;
    private final Path worldDirectory;
    private boolean worldCreated;
    private volatile boolean closingWorld;
    private volatile boolean lifecycleComplete;
    private final boolean imageDiagnostics;
    private final Set<String> imageKeys = new LinkedHashSet<>();
    private final Set<String> recipeHandlers = new LinkedHashSet<>();
    private final long seed;
    private final File imageMetadata;
    private final File imageResume;
    private final File pngCacheDirectory;
    private final File englishNamesFile;
    private final com.iouter.gtnhdumper.common.utils.EnglishNames englishNames;
    private final List<String> researchKeys = new ArrayList<>();
    private final List<String> completed = new ArrayList<>();
    private final List<String> failed = new ArrayList<>();
    private final Map<String, String> skipped = new LinkedHashMap<>();
    private final List<ExportTask> tasks = new ArrayList<>();
    private final Map<String, Long> taskMillis = new LinkedHashMap<>();
    private final AtomicInteger loggedErrors = new AtomicInteger();
    private final long deadline = System.currentTimeMillis() + 7200000L;
    private volatile FutureTask<Void> serverJob;
    /** The task waiting for the server thread, with its job; null while no such task runs. */
    private ExportTask serverExport;
    private FutureTask<Void> serverResult;
    private volatile GuiSampleExport guis;
    private ExportTask guiTask;
    private long taskStarted;
    private long nextServerReport;
    private int errorsBefore;
    private volatile boolean prepared;
    private volatile Throwable preparationError;
    private boolean preparationStarted;
    private volatile String stage = "WAIT_MENU";
    private int nextTask;
    private int readyTicks;
    private long nextHeartbeat;
    private volatile boolean finished;
    private final AtomicBoolean exitScheduled = new AtomicBoolean();
    private ClientSettings originalSettings;

    private ExportSession(JsonObject request, File gameDirectory) throws IOException {
        runId = request.get("runId")
            .getAsString();
        if (!runId.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,100}")) {
            throw new IllegalArgumentException("Invalid export run ID");
        }
        managedByRunner = request.has("managedByRunner") && request.get("managedByRunner")
            .getAsBoolean();
        keepWorld = request.has("keepWorld") && request.get("keepWorld")
            .getAsBoolean();
        exitGame = !request.has("exitGame") || request.get("exitGame")
            .getAsBoolean();
        worldDirectory = gameDirectory.toPath()
            .toRealPath()
            .resolve("saves")
            .resolve("Dumper-" + runId);
        options = new ExportOptions(request);
        if (options.researchOnly && !CommonProxy.isTCLoaded) {
            throw new IllegalArgumentException("researchOnly requires Thaumcraft");
        }
        filter = ModFilter.resolve(options.modFilter);
        imageDiagnostics = request.has("imageDiagnostics") && request.get("imageDiagnostics")
            .getAsBoolean();
        readSelection(request, "imageKeys", imageKeys);
        readSelection(request, "recipeHandlers", recipeHandlers);
        // A selection writes a partial itemicon.json or recipe tree; it must never replace the reusable full export.
        if (options.latest() && !(imageKeys.isEmpty() && recipeHandlers.isEmpty()))
            throw new IllegalArgumentException("imageKeys and recipeHandlers require outputMode timestamp");
        seed = request.has("seed") ? request.get("seed")
            .getAsLong() : 290002L;
        imageMetadata = !options.noImages && request.has("imageMetadata") ? new File(
            request.get("imageMetadata")
                .getAsString())
            : null;
        if (imageMetadata != null && !imageMetadata.isFile())
            throw new IllegalArgumentException("Reference image metadata is missing");
        imageResume = !options.noImages && request.has("imageResume") ? new File(
            request.get("imageResume")
                .getAsString())
            : null;
        pngCacheDirectory = request.has("pngCacheDir") && !request.get("pngCacheDir")
            .getAsString()
            .isEmpty() ? new File(
                request.get("pngCacheDir")
                    .getAsString())
                : null;
        if (pngCacheDirectory != null && !pngCacheDirectory.isAbsolute())
            throw new IllegalArgumentException("pngCacheDir must be an absolute path");
        englishNamesFile = request.has("englishNames") && !request.get("englishNames")
            .getAsString()
            .isEmpty() ? new File(
                request.get("englishNames")
                    .getAsString())
                : null;
        if (englishNamesFile != null && (!englishNamesFile.isAbsolute() || !englishNamesFile.isFile()))
            throw new IllegalArgumentException("englishNames must be the absolute path of an existing file");
        englishNames = englishNamesFile == null ? null
            : com.iouter.gtnhdumper.common.utils.EnglishNames.read(englishNamesFile);
        directories = ExportOutput.create(gameDirectory.toPath(), runId, options.latest(), filter);
        runDirectory = directories.runDirectory.toFile();
        output = directories.outputDirectory.toFile();
        Files.write(
            new File(runDirectory, "request.json").toPath(),
            GTNHDumper.GSON.toJson(request)
                .getBytes(StandardCharsets.UTF_8));
        status("WAIT_MENU", "Waiting for main menu");
    }

    /** An optional non-empty list of names or {@code *} patterns that narrows one task to a few entries. */
    private static void readSelection(JsonObject request, String name, Set<String> target) {
        if (!request.has(name)) return;
        for (com.google.gson.JsonElement entry : request.getAsJsonArray(name)) {
            String value = entry.getAsString()
                .trim();
            if (value.isEmpty()) throw new IllegalArgumentException("Empty entry in " + name);
            target.add(value);
        }
        if (target.isEmpty()) throw new IllegalArgumentException(name + " must not be empty");
    }

    public static void register() {
        File game = Minecraft.getMinecraft().mcDataDir;
        File requestFile = new File(game, "config/gtnhdumper-autorun.json");
        try {
            JsonObject request = readRequest(requestFile.toPath(), GTNHDumper.GSON);
            if (request == null || !request.has("enabled")
                || !request.get("enabled")
                    .getAsBoolean())
                return;
            // Consume before any export side effects; a crash must not arm the next launch.
            request.addProperty("enabled", false);
            JsonObject consumed = request.deepCopy();
            consumed.remove("runId");
            consumed.remove("managedByRunner");
            consumed.remove("imageMetadata");
            consumed.remove("imageResume");
            consumed.remove("englishNames");
            File temporary = new File(requestFile.getParentFile(), "gtnhdumper-autorun.tmp");
            Files.write(
                temporary.toPath(),
                GTNHDumper.GSON.toJson(consumed)
                    .getBytes(StandardCharsets.UTF_8));
            Files.move(temporary.toPath(), requestFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            if (!request.has("runId")) {
                request.addProperty(
                    "runId",
                    java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
                        .withZone(java.time.ZoneOffset.UTC)
                        .format(java.time.Instant.now()) + "-"
                        + java.util.UUID.randomUUID()
                            .toString()
                            .substring(0, 8));
            }
            active = new ExportSession(request, game);
            FMLCommonHandler.instance()
                .bus()
                .register(active);
            AbstractAppender appender = new AbstractAppender("DumperExportErrors", null, null) {

                @Override
                public void append(LogEvent event) {
                    if ((active.exporting && Tags.MODID.equals(event.getLoggerName()) || active.closingWorld)
                        && (event.getLevel() == Level.ERROR || event.getLevel() == Level.FATAL)) {
                        active.loggedErrors.incrementAndGet();
                    }
                }
            };
            appender.start();
            ((org.apache.logging.log4j.core.Logger) LogManager.getRootLogger()).addAppender(appender);
        } catch (Exception error) {
            active = null;
            GTNHDumper.LOG.error("Cannot initialize automated export", error);
        }
    }

    /** Create an editable, disabled request on first launch; preserve an existing request verbatim. */
    static JsonObject readRequest(Path path, com.google.gson.Gson gson) throws IOException {
        if (!Files.exists(path)) {
            JsonObject defaults = new JsonObject();
            defaults.addProperty("enabled", false);
            defaults.addProperty("keepWorld", false);
            defaults.addProperty("exitGame", true);
            defaults.addProperty("outputMode", "timestamp");
            defaults.addProperty("noImages", true);
            defaults.addProperty("modFilter", "");
            defaults.addProperty("seed", 290002L);
            defaults.addProperty("smoke", false);
            defaults.addProperty("imagesOnly", false);
            defaults.addProperty("researchOnly", false);
            defaults.addProperty("imageDiagnostics", false);
            // Image capture is opt-in; runId is generated separately for each world, even with a fixed output path.
            Files.createDirectories(path.getParent());
            Files.write(
                path,
                gson.toJson(defaults)
                    .getBytes(StandardCharsets.UTF_8),
                java.nio.file.StandardOpenOption.CREATE_NEW);
            return defaults;
        }
        return gson.fromJson(new String(Files.readAllBytes(path), StandardCharsets.UTF_8), JsonObject.class);
    }

    public static boolean isExporting() {
        return active != null && active.exporting;
    }

    public static File outputDirectory() {
        return active.output;
    }

    /** Resolved once at startup; changing a saved NEI filter does not change this export's scope. */
    public static ModFilter modFilter() {
        return active.filter;
    }

    public static boolean legacyPng() {
        return isExporting() && active.options.legacyPng;
    }

    public static boolean imageDiagnostics() {
        return isExporting() && active.imageDiagnostics;
    }

    public static Set<String> imageKeys() {
        return isExporting() ? Collections.unmodifiableSet(active.imageKeys) : Collections.emptySet();
    }

    public static Set<String> recipeHandlers() {
        return isExporting() ? Collections.unmodifiableSet(active.recipeHandlers) : Collections.emptySet();
    }

    public static File imageMetadata() {
        return isExporting() ? active.imageMetadata : null;
    }

    public static File imageResume() {
        return isExporting() ? active.imageResume : null;
    }

    /**
     * Content-addressed PNG cache directory, or null when the cache is disabled. Priority: the autorun request's
     * {@code pngCacheDir}, then {@code -Dgtnhdumper.pngCacheDir}, then {@code <game directory>/dumper-cache/png}.
     * A cache outside the game directory survives instance replacement, so a new modpack version starts warm.
     */
    public static File pngCache() {
        if (!Boolean.parseBoolean(System.getProperty("gtnhdumper.pngCache", "true"))) return null;
        if (isExporting() && active.pngCacheDirectory != null) return active.pngCacheDirectory;
        String property = System.getProperty("gtnhdumper.pngCacheDir", "");
        if (!property.isEmpty()) return new File(property).getAbsoluteFile();
        return new File(Minecraft.getMinecraft().mcDataDir, "dumper-cache/png");
    }

    /** English names from an en_US launch (request {@code englishNames}), or null when none were supplied. */
    public static com.iouter.gtnhdumper.common.utils.EnglishNames englishNames() {
        return isExporting() ? active.englishNames : null;
    }

    public static void progress(String message) {
        if (active == null || !active.exporting) return;
        try {
            active.status("EXPORTING", message);
        } catch (IOException error) {
            throw new IllegalStateException("Could not write export progress", error);
        }
    }

    public static void serverStopped() {
        if (active == null) return;
        if (!active.finished && !active.stage.equals("WAIT_MENU")) {
            active.preparationError = new IllegalStateException(
                "Integrated server stopped before export completion; see FML log");
        }
    }

    private void scheduleExit() {
        if (exitGame && finished && lifecycleComplete && exitScheduled.compareAndSet(false, true)) {
            // Some mod workers outlive Minecraft's main loop. Exit only after the server has saved and stopped.
            Thread exit = new Thread(() -> {
                try {
                    Thread.sleep(5000L);
                    FMLCommonHandler.instance()
                        .exitJava(failed.isEmpty() ? 0 : 1, false);
                } catch (InterruptedException error) {
                    Thread.currentThread()
                        .interrupt();
                }
            }, "DumperAutoExit");
            exit.setDaemon(true);
            exit.start();
        }
    }

    /** Server-side cheat book use preserves Thaumcraft's normal research completion behavior. */
    @SubscribeEvent
    public void serverTick(TickEvent.ServerTickEvent event) {
        if (guis != null && event.phase == TickEvent.Phase.END) guis.serverTick();
        FutureTask<Void> job = serverJob;
        if (job != null && event.phase == TickEvent.Phase.END) {
            serverJob = null;
            job.run();
        }
        if (event.phase != TickEvent.Phase.END || finished || preparationStarted || !stage.equals("WAIT_WORLD")) return;
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null || server.getConfigurationManager().playerEntityList.isEmpty()) return;
        preparationStarted = true;
        try {
            EntityPlayerMP player = (EntityPlayerMP) server.getConfigurationManager().playerEntityList.get(0);
            player.setGameType(WorldSettings.GameType.CREATIVE);
            server.getCommandManager()
                .executeCommand(server, "gamerule doMobSpawning false");
            server.getCommandManager()
                .executeCommand(server, "gamerule doDaylightCycle false");
            if (CommonProxy.isTCLoaded && !options.researchOnly) {
                Item book = GameRegistry.findItem("Thaumcraft", "ItemThaumonomicon");
                if (book == null) throw new IllegalStateException("Thaumcraft cheat book missing");
                book.onItemRightClick(new ItemStack(book, 1, 42), player.worldObj, player);
                for (ResearchCategoryList category : ResearchCategories.researchCategories.values()) {
                    researchKeys.addAll(category.research.keySet());
                }
                String name = player.getCommandSenderName();
                for (String suffix : new String[] { "", " PERM", " TEMP" }) {
                    int result = server.getCommandManager()
                        .executeCommand(server, "tc warp " + name + " set 0" + suffix);
                    if (result <= 0) throw new IllegalStateException("Thaumcraft warp command failed: " + suffix);
                }
                if (Thaumcraft.proxy.getPlayerKnowledge()
                    .getWarpTotal(name) != 0) {
                    throw new IllegalStateException("Thaumcraft warp was not cleared");
                }
                for (String key : researchKeys) {
                    if (!ThaumcraftApiHelper.isResearchComplete(name, key)) {
                        throw new IllegalStateException("Cheat book did not complete research: " + key);
                    }
                }
            }
            prepared = true;
        } catch (Exception | LinkageError error) {
            preparationError = error;
        }
    }

    @SubscribeEvent
    public void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.START && guis != null) guis.discardInput();
        if (event.phase != TickEvent.Phase.END || finished) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (System.currentTimeMillis() > deadline) throw new IllegalStateException("Export timed out");
            if (preparationError != null) throw new IllegalStateException(
                prepared ? "Export world became unavailable" : "World preparation failed",
                preparationError);
            if (stage.equals("WAIT_MENU")) {
                if (!(mc.currentScreen instanceof GuiMainMenu)
                    && (mc.currentScreen == null || !mc.currentScreen.getClass()
                        .getName()
                        .equals("lumien.custommainmenu.gui.GuiCustom")))
                    return;
                originalSettings = new ClientSettings(mc.gameSettings);
                mc.gameSettings.pauseOnLostFocus = false;
                String world = "Dumper-" + runId;
                Files.createDirectories(worldDirectory.getParent());
                if (!worldDirectory.getParent()
                    .toRealPath()
                    .equals(worldDirectory.getParent()))
                    throw new IOException("Saves directory redirects outside its expected location");
                // Exclusive creation proves ownership; an existing world is never opened or removed.
                Files.createDirectory(worldDirectory);
                worldCreated = true;
                mc.gameSettings.difficulty = EnumDifficulty.PEACEFUL;
                status("WAIT_WORLD", "Creating creative flat world");
                mc.launchIntegratedServer(
                    world,
                    world,
                    new WorldSettings(seed, WorldSettings.GameType.CREATIVE, false, false, WorldType.FLAT)
                        .enableCommands());
                return;
            }
            if (stage.equals("WAIT_WORLD") && System.currentTimeMillis() >= nextHeartbeat) {
                nextHeartbeat = System.currentTimeMillis() + 10000L;
                status(
                    "WAIT_WORLD",
                    "world=" + (mc.theWorld != null)
                        + ", player="
                        + (mc.thePlayer != null)
                        + ", prepared="
                        + prepared
                        + ", NEI="
                        + ItemList.loadFinished);
            }
            if (mc.theWorld == null || mc.thePlayer == null) return;
            // Closing the cheat-book GUI also keeps the integrated server ticking while readiness is checked.
            if (guis == null && mc.currentScreen != null) mc.displayGuiScreen(null);
            if (!prepared) return;
            // Research is registered during mod loading; its export is independent of NEI and player unlocks.
            if (!options.researchOnly && (!ItemList.loadFinished || GuiUsageRecipe.usagehandlers.isEmpty())) return;
            if (stage.equals("WAIT_WORLD")) {
                for (String key : researchKeys) {
                    if (!ThaumcraftApiHelper.isResearchComplete(mc.thePlayer.getCommandSenderName(), key)) return;
                }
                // Allow pending client packets/render initialization to settle after explicit readiness checks.
                if (++readyTicks < 40) return;
                directories.clearData(options);
                planTasks();
                status(
                    "EXPORTING",
                    options.researchOnly ? "World prepared; research registry is ready"
                        : "World prepared; NEI and research are ready");
            }
            if (guis != null) {
                tickGuis(mc);
                return;
            }
            if (serverExport != null) {
                pollServerTask(mc);
                return;
            }
            if (nextTask < tasks.size()) {
                ExportTask task = tasks.get(nextTask);
                nextTask++;
                status("EXPORTING", task.name);
                errorsBefore = loggedErrors.get();
                taskStarted = System.nanoTime();
                exporting = true;
                if (task.name.equals("guis")) {
                    // Spans many ticks: screens open only after the server has answered.
                    guiTask = task;
                    guis = new GuiSampleExport(output);
                    return;
                }
                if (task.onServerThread) {
                    // The client must keep ticking: a paused integrated server only resumes once the client has
                    // closed the pause screen, so waiting here for the server thread would deadlock.
                    serverResult = new FutureTask<>(() -> {
                        task.action.run();
                        return null;
                    });
                    serverExport = task;
                    nextServerReport = System.currentTimeMillis() + 10000L;
                    serverJob = serverResult;
                    return;
                }
                // Dimension probing generates terrain and may time itself; everything else exports with a pinned clock.
                if (!task.name.equals("dimensionbiomes")) IconRenderClock.freezeTime();
                IconRenderClock.reseedSharedRandom(task.name.hashCode());
                Throwable failure = null;
                try {
                    task.action.run();
                } catch (Exception | LinkageError error) {
                    failure = error;
                }
                endTask(task, failure);
                return;
            }
            finish(mc);
        } catch (Exception | LinkageError error) {
            failed.add(error.toString());
            GTNHDumper.LOG.error("Automated export failed", error);
            try {
                status("FAILED", error.toString());
            } catch (IOException writeError) {
                GTNHDumper.LOG.error("Could not write export failure status", writeError);
            }
            finish(mc);
        }
    }

    private void tickGuis(Minecraft mc) {
        Throwable failure = null;
        try {
            if (!guis.tick(mc)) return;
        } catch (Exception | LinkageError error) {
            failure = error;
        }
        guis = null;
        try {
            endTask(guiTask, failure);
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    private void pollServerTask(Minecraft mc) throws IOException, InterruptedException {
        Throwable failure = null;
        if (!serverResult.isDone()) {
            if (System.nanoTime() - taskStarted < TimeUnit.MINUTES.toNanos(10)) {
                if (System.currentTimeMillis() >= nextServerReport) {
                    nextServerReport = System.currentTimeMillis() + 10000L;
                    // A paused server does not run the job; say what keeps it paused.
                    status(
                        "EXPORTING",
                        serverExport.name + " waiting for the server thread: paused="
                            + mc.isGamePaused()
                            + ", screen="
                            + mc.currentScreen);
                }
                // The flag is only recomputed with rendered frames: an unfocused window can leave it set after the
                // pause screen has closed, and the server would stay paused until someone touches the game.
                if (mc.currentScreen == null && mc.isGamePaused()) {
                    ReflectionHelper.setPrivateValue(Minecraft.class, mc, false, "isGamePaused", "field_71445_n");
                }
                return;
            }
            serverJob = null;
            serverResult.cancel(false);
            failure = new TimeoutException("The server thread did not finish " + serverExport.name);
            GTNHDumper.LOG.warn("Client screen at timeout: {}", mc.currentScreen);
            logServerThread();
        } else {
            try {
                serverResult.get();
            } catch (ExecutionException error) {
                failure = error.getCause();
            }
        }
        ExportTask task = serverExport;
        serverExport = null;
        serverResult = null;
        endTask(task, failure);
    }

    private static void logServerThread() {
        for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces()
            .entrySet()) {
            if (!entry.getKey()
                .getName()
                .equals("Server thread")) continue;
            Throwable trace = new Throwable(
                "Server thread, state " + entry.getKey()
                    .getState());
            trace.setStackTrace(entry.getValue());
            GTNHDumper.LOG.warn("Server thread at timeout", trace);
        }
    }

    /** Tasks write separate outputs. Keep later diagnostics/material dumps, but fail the run overall. */
    private void endTask(ExportTask task, Throwable failure) throws IOException {
        exporting = false;
        IconRenderClock.releaseTime();
        if (failure == null && loggedErrors.get() != errorsBefore)
            failure = new IllegalStateException("Dumper logged errors in " + task.name);
        if (failure == null) completed.add(task.name);
        else {
            failed.add("Automated export task failed: " + task.name + ": " + failure);
            GTNHDumper.LOG.error("Automated export task failed: " + task.name, failure);
        }
        taskMillis.put(task.name, (System.nanoTime() - taskStarted) / 1000000L);
        status("EXPORTING", (failure == null ? "Finished " : "Failed ") + task.name);
    }

    private void finish(Minecraft mc) {
        if (finished) return;
        finished = true;
        exporting = false;
        try {
            closingWorld = true;
            int before = loggedErrors.get();
            // loadWorld waits for the integrated server to save and stop, then flushes the save cache.
            mc.loadWorld(null);
            closingWorld = false;
            lifecycleComplete = true;
            if (loggedErrors.get() != before)
                throw new IOException("Errors while saving/stopping world; world retained");
            if (!managedByRunner && failed.isEmpty() && !keepWorld && worldCreated) {
                deleteOwnedWorld(worldDirectory);
            }
            status(
                failed.isEmpty() ? "EXPORTED" : "FAILED",
                managedByRunner ? "World stopped; external validation required"
                    : "World stopped; export lifecycle finished");
        } catch (Exception | LinkageError error) {
            failed.add(error.toString());
            GTNHDumper.LOG.error("Could not finish automated export; remaining world retained", error);
            try {
                status("FAILED", error.toString());
            } catch (IOException writeError) {
                GTNHDumper.LOG.error("Could not write export failure status", writeError);
            }
        } finally {
            closingWorld = false;
            if (originalSettings != null) originalSettings.restore(mc.gameSettings);
        }
        if (exitGame) {
            mc.shutdown();
            scheduleExit();
        } else if (lifecycleComplete) {
            mc.displayGuiScreen(new GuiMainMenu());
        }
    }

    /** Export-only settings are restored after world shutdown, including failures during preparation or capture. */
    static final class ClientSettings {

        private final boolean pauseOnLostFocus;
        private final EnumDifficulty difficulty;

        ClientSettings(GameSettings settings) {
            pauseOnLostFocus = settings.pauseOnLostFocus;
            difficulty = settings.difficulty;
        }

        void restore(GameSettings settings) {
            settings.pauseOnLostFocus = pauseOnLostFocus;
            settings.difficulty = difficulty;
            // World startup or other UI actions may have persisted the temporary values to options.txt.
            settings.saveOptions();
        }
    }

    /** Preflight redirected paths before deleting the directory exclusively created by this session. */
    static void deleteOwnedWorld(Path world) throws IOException {
        if (!world.toRealPath()
            .equals(world)
            || !world.getParent()
                .toRealPath()
                .equals(world.getParent()))
            throw new IOException("World directory redirects outside its expected location");
        Files.walkFileTree(world, new SimpleFileVisitor<Path>() {

            private void check(Path path, BasicFileAttributes attributes) throws IOException {
                if (attributes.isSymbolicLink() || attributes.isOther()
                    || !path.toRealPath()
                        .equals(path))
                    throw new IOException("World contains a redirected or special path: " + path);
            }

            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) throws IOException {
                check(dir, attributes);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                check(file, attributes);
                return FileVisitResult.CONTINUE;
            }
        });
        Files.walkFileTree(world, new SimpleFileVisitor<Path>() {

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
                if (error != null) throw error;
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void add(String name, WikiDumper dumper, int mode) {
        if (filter.isActive() && !dumper.supportsModFilter()) {
            skipped.put(name, "This data has no reliable per-entry mod ownership");
            return;
        }
        tasks.add(new ExportTask(name, () -> dumper.dumpTo(new File(output, name + ".json"), mode)));
    }

    private void addThaumcraft() {
        add("tc4thaumonomicon", new TC4ThaumonomiconDumper(), 0);
    }

    private void planTasks() {
        if (options.researchOnly) {
            addThaumcraft();
            return;
        }
        if (options.smoke) {
            add("ticmaterial", new TICMaterialDumper(), 1);
            return;
        }
        // Research synchronization makes gated recipes visible; successful scans stay cached until restart.
        tasks.add(new ExportTask("item-variants", () -> {
            RecipeItemVariants.get();
            Files.write(
                new File(runDirectory, "recipe-scan-failures.json").toPath(),
                GTNHDumper.GSON.toJson(RecipeItemVariants.failureDetails())
                    .getBytes(StandardCharsets.UTF_8));
            Files.write(
                new File(runDirectory, "item-variants-timing.json").toPath(),
                GTNHDumper.GSON.toJson(com.iouter.gtnhdumper.common.utils.ScanTiming.report())
                    .getBytes(StandardCharsets.UTF_8));
            if (!RecipeItemVariants.isComplete()) throw new IllegalStateException("Recipe item scan incomplete");
        }));
        if (!options.noImages) add("itemicon", new ItemIconDumper(), 0);
        else skipped.put("itemicon", "noImages: existing images and icon metadata are retained");
        if (options.imagesOnly) return;
        add("advitempanel", new AdvItemPanelDumper(), 0);
        // Only on request: it must run in a client started with en_US and is not part of the normal export.
        if (options.tasks.contains("englishnames")) tasks.add(
            new ExportTask(
                "englishnames",
                () -> com.iouter.gtnhdumper.common.utils.EnglishNames.write(new File(output, "englishnames.json"))));
        tasks.add(new ExportTask("recipes", () -> new RecipesDumper().dump(0)));
        add("oreDictionary", new OreDictionaryDumper(), 0);
        add("fluid", new FluidsDumper(), 0);
        if (CommonProxy.isGTLoaded) {
            add("gtmaterial", new GTMaterialDumper(), 1);
            add("gtnhdimension", new GTNHDimensionDumper(), 0);
        }
        if (CommonProxy.isTiCLoaded) add("ticmaterial", new TICMaterialDumper(), 1);
        if (CommonProxy.isTCLoaded) addThaumcraft();
        if (CommonProxy.isBQLoaded) {
            if (filter.isActive()) skipped.put("betterquesting", "The quest book belongs to the whole pack");
            else tasks.add(new ExportTask("betterquesting", () -> {
                com.iouter.gtnhdumper.common.utils.BetterQuestingFiles.copy(Minecraft.getMinecraft().mcDataDir, output);
                com.iouter.gtnhdumper.common.utils.QuestItems
                    .writeKeys(new File(output, "betterquesting/itemKeys.json"));
            }));
        }
        if (filter.isActive()) skipped.put("biomes", "Biomes belong to the whole pack");
        else tasks.add(
            new ExportTask(
                "biomes",
                () -> com.iouter.gtnhdumper.common.utils.BiomeExport.write(new File(output, "biomes.json"))));
        if (filter.isActive()) skipped.put("dimensionbiomes", "Dimensions belong to the whole pack");
        else tasks.add(
            new ExportTask(
                "dimensionbiomes",
                () -> com.iouter.gtnhdumper.common.utils.DimensionBiomeExport
                    .write(new File(output, "dimensionbiomes.json"))));
        if (filter.isActive()) skipped.put("achievements", "Achievements belong to the whole pack");
        else tasks.add(
            new ExportTask(
                "achievements",
                () -> com.iouter.gtnhdumper.common.utils.AchievementExport
                    .write(new File(output, "achievements.json"))));
        if (com.iouter.gtnhdumper.common.utils.books.BookExport.available()) {
            if (filter.isActive()) skipped.put("books", "Books are exported for the whole pack");
            else tasks.add(
                new ExportTask(
                    "books",
                    () -> com.iouter.gtnhdumper.common.utils.books.BookExport.write(new File(output, "books"))));
        }
        if (cpw.mods.fml.common.Loader.isModLoaded("OpenComputers")) {
            if (filter.isActive()) skipped.put("ocapi", "Components belong to the whole pack");
            else tasks.add(new ExportTask("ocapi", this::writeOcApi, true));
        }
        if (options.tasks.contains("guis")) tasks.add(new ExportTask("guis", () -> {}));
        if (filter.isActive()) skipped.put("entities", "Entities belong to the whole pack");
        else tasks.add(
            new ExportTask(
                "entities",
                () -> com.iouter.gtnhdumper.common.utils.EntityExport.write(new File(output, "entities.json"))));
        if (cpw.mods.fml.common.Loader.isModLoaded("Forestry")) {
            if (filter.isActive()) skipped.put("bees", "Bee data belongs to the whole pack");
            else tasks.add(
                new ExportTask(
                    "bees",
                    () -> com.iouter.gtnhdumper.common.utils.BeeExport.write(new File(output, "bees"))));
        }
        // Entity images only with images enabled, or when listed in tasks.
        if (filter.isActive()) skipped.put("entityimages", "Entities belong to the whole pack");
        else if (options.noImages && !options.tasks.contains("entityimages"))
            skipped.put("entityimages", "noImages: entity images are not rendered");
        else tasks.add(
            new ExportTask(
                "entityimages",
                () -> com.iouter.gtnhdumper.common.utils.EntityImages.write(output, options.entities)));
        if (!options.tasks.isEmpty()) keepSelectedTasks();
    }

    private void writeOcApi() throws Exception {
        com.iouter.gtnhdumper.common.utils.ocapi.OcApiExport.write(
            new File(output, "ocapi.json"),
            (EntityPlayerMP) MinecraftServer.getServer()
                .getConfigurationManager().playerEntityList.get(0));
    }

    /** Partial export: keep the requested tasks; the item scan only when items are enumerated. */
    private void keepSelectedTasks() {
        boolean itemsNeeded = options.tasks.contains("itemicon") || options.tasks.contains("advitempanel")
            || options.tasks.contains("englishnames");
        tasks.removeIf(task -> task.name.equals("item-variants") ? !itemsNeeded : !options.tasks.contains(task.name));
        skipped.keySet()
            .retainAll(options.tasks);
        for (String name : options.tasks) if (tasks.stream()
            .noneMatch(task -> task.name.equals(name)) && !skipped.containsKey(name))
            skipped.put(name, "Requested task is not available in this pack");
    }

    private void status(String newStage, String message) throws IOException {
        stage = newStage;
        JsonObject result = new JsonObject();
        result.addProperty("runId", runId);
        result.addProperty("stage", stage);
        result.addProperty("message", message);
        result.addProperty("updatedMillis", System.currentTimeMillis());
        result.addProperty("smoke", options.smoke);
        result.addProperty("imagesOnly", options.imagesOnly);
        result.addProperty("researchOnly", options.researchOnly);
        result.addProperty("outputMode", options.outputMode);
        result.addProperty("noImages", options.noImages);
        result.add("tasks", GTNHDumper.GSON.toJsonTree(options.tasks));
        result.addProperty("modFilter", filter.modId());
        result.addProperty("outputDirectory", output.getAbsolutePath());
        // Requested reuse is not a count or proof of complete image coverage.
        result.addProperty("imagesReused", !options.noImages && (imageMetadata != null || imageResume != null));
        result.addProperty("keepWorld", keepWorld);
        result.addProperty("exitGame", exitGame);
        result.addProperty("managedByRunner", managedByRunner);
        result.addProperty("seed", seed);
        result.addProperty("language", Minecraft.getMinecraft().gameSettings.language);
        if (englishNames != null) {
            JsonObject english = new JsonObject();
            english.addProperty("file", englishNamesFile.getAbsolutePath());
            english.addProperty("items", englishNames.itemCount());
            english.addProperty("fluids", englishNames.fluidCount());
            english.addProperty("itemsApplied", englishNames.appliedItems());
            english.addProperty("fluidsApplied", englishNames.appliedFluids());
            result.add("englishNames", english);
        }
        result.addProperty("researchCount", researchKeys.size());
        result.addProperty("handlerCount", GuiUsageRecipe.usagehandlers.size());
        result.add("completed", GTNHDumper.GSON.toJsonTree(completed));
        result.add("taskMillis", GTNHDumper.GSON.toJsonTree(taskMillis));
        result.add("failed", GTNHDumper.GSON.toJsonTree(failed));
        result.add("skipped", GTNHDumper.GSON.toJsonTree(skipped));
        result.add("unsupportedRecipeSources", GTNHDumper.GSON.toJsonTree(RecipeCoverage.unsupported()));
        File temporary = new File(runDirectory, "status.tmp");
        Files.write(
            temporary.toPath(),
            GTNHDumper.GSON.toJson(result)
                .getBytes(StandardCharsets.UTF_8));
        // Windows readers may briefly hold the destination without delete sharing.
        for (int attempt = 0;; attempt++) {
            try {
                Files.move(
                    temporary.toPath(),
                    new File(runDirectory, "status.json").toPath(),
                    StandardCopyOption.REPLACE_EXISTING);
                break;
            } catch (java.nio.file.FileSystemException error) {
                if (attempt >= 39) throw error;
                try {
                    Thread.sleep(50);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread()
                        .interrupt();
                    throw new IOException("Interrupted while publishing export status", interrupted);
                }
            }
        }
        GTNHDumper.info("Export " + runId + " " + stage + ": " + message);
    }

    @FunctionalInterface
    private interface ExportAction {

        void run() throws Exception;
    }

    private static final class ExportTask {

        private final String name;
        private final ExportAction action;
        /** Runs on the integrated server thread, for tasks that change the world. */
        private final boolean onServerThread;

        private ExportTask(String name, ExportAction action) {
            this(name, action, false);
        }

        private ExportTask(String name, ExportAction action, boolean onServerThread) {
            this.name = name;
            this.action = action;
            this.onServerThread = onServerThread;
        }
    }
}
