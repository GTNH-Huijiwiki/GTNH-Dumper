package com.iouter.gtnhdumper.common.utils.ocapi;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.iouter.gtnhdumper.CommonProxy;
import com.iouter.gtnhdumper.GTNHDumper;

import codechicken.nei.ItemList;
import cpw.mods.fml.common.discovery.ASMDataTable;
import li.cil.oc.api.Driver;
import li.cil.oc.api.network.Environment;
import li.cil.oc.api.network.EnvironmentHost;
import li.cil.oc.api.network.ManagedEnvironment;
import li.cil.oc.api.network.SidedEnvironment;

/**
 * OpenComputers functions and the components exposing them, written to {@code ocapi.json}:
 * {@code {"format": 1, "methods": {...}, "components": [...], "values": [...], "problems": [...]}}. Runs on the server
 * thread of the disposable export world: it places blocks and creates environments for items.
 */
public final class OcApiExport {

    private static final String BLOCK_LIST = "/assets/gtnhdumper/ocapi_blocks.json";
    /** Mods whose own blocks are components, so every one of them is placed; other blocks come from the list. */
    private static final String[] COMPONENT_MODS = { "OpenComputers", "computronics", "opensecurity", "openprinter" };
    private static final String AE_PART_ITEM = "appeng.api.parts.IPartItem";
    private static final String AE_CABLE = "appliedenergistics2:item.ItemMultiPart:16";
    private static final int HEIGHT = 100;
    /** How far the machines that host upgrades stand from the block under test, outside the area it clears. */
    private static final int MACHINE_DISTANCE = 6;

    private final World world;
    private final EntityPlayerMP player;
    private final int x;
    private final int y = HEIGHT;
    private final int z;
    private final CallbackScanner scanner = new CallbackScanner();
    private final ComponentCollector components = new ComponentCollector(scanner);
    private final Map<String, Map<String, Object>> problems = new TreeMap<>();
    /** OpenComputers' block drivers, and the class names of those that matched a placed block. */
    private final List<Object> blockDrivers = new ArrayList<>();
    private final TreeSet<String> usedDrivers = new TreeSet<>();
    private final TreeSet<String> registeredDrivers = new TreeSet<>();
    /** Keys of the blocks and parts already placed. */
    private final TreeSet<String> collected = new TreeSet<>();
    /** Set while trying blocks that are not expected to have a component. */
    private boolean quiet;

    private OcApiExport(EntityPlayerMP player) {
        this.player = player;
        this.world = player.worldObj;
        this.x = (int) Math.floor(player.posX) + 6;
        this.z = (int) Math.floor(player.posZ) + 6;
    }

    public static void write(File file, EntityPlayerMP player) throws Exception {
        new OcApiExport(player).export(file);
    }

    private void export(File file) throws Exception {
        scanAnnotations();
        readDrivers();
        floor();
        try {
            collectItems();
            collectModBlocks();
            collectListedBlocks();
            collectOtherBlocks();
            collectDevices();
        } finally {
            clear();
        }
        if (components.isEmpty()) throw new IllegalStateException("No OpenComputers components found");

        List<Map<String, Object>> values = collectValues();
        TreeSet<String> referenced = components.referenced();
        for (Map<String, Object> value : values) {
            @SuppressWarnings("unchecked")
            Map<String, String> methods = (Map<String, String>) value.get("methods");
            referenced.addAll(methods.values());
        }
        Map<String, Object> methods = new LinkedHashMap<>();
        for (Map.Entry<String, CallbackScanner.MethodInfo> entry : scanner.methods.entrySet()) {
            methods.put(
                entry.getKey(),
                entry.getValue()
                    .toJson());
            if (!referenced.contains(entry.getKey())) {
                String owner = entry.getKey()
                    .substring(
                        0,
                        entry.getKey()
                            .indexOf('#'));
                if (unregisteredDriver(owner))
                    problem("uncovered", entry.getKey(), "loadable", loadable(owner), "registered", false);
                else problem("uncovered", entry.getKey(), "loadable", loadable(owner));
            }
        }
        for (Object driver : blockDrivers) {
            String name = driver.getClass()
                .getName();
            if (!usedDrivers.contains(name)) problem("unusedDriver", name);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("format", 1);
        result.put("methods", methods);
        result.put("components", components.toJson());
        result.put("values", values);
        result.put("problems", new ArrayList<>(problems.values()));
        Files.write(
            file.toPath(),
            GTNHDumper.GSON.toJson(result)
                .getBytes(StandardCharsets.UTF_8));
        GTNHDumper.info(
            "ocapi: " + methods.size()
                + " functions, "
                + components.toJson()
                    .size()
                + " components, "
                + values.size()
                + " values, "
                + problems.size()
                + " problems");
    }

    private void problem(String type, String subject, Object... details) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", type);
        map.put("subject", subject);
        for (int i = 0; i + 1 < details.length; i += 2) map.put((String) details[i], details[i + 1]);
        problems.put(type + '\n' + subject + '\n' + map, map);
    }

    private static boolean loadable(String className) {
        try {
            Class.forName(className, false, Launch.classLoader)
                .getDeclaredMethods();
            return true;
        } catch (ClassNotFoundException | LinkageError | RuntimeException error) {
            return false;
        }
    }

    private void readDrivers() throws ReflectiveOperationException {
        Object registry = Class.forName("li.cil.oc.server.driver.Registry$", true, Launch.classLoader)
            .getField("MODULE$")
            .get(null);
        for (String kind : new String[] { "sidedBlocks", "blocks", "items" }) {
            Object buffer = call(registry, kind);
            Method get = buffer.getClass()
                .getMethod("apply", int.class);
            int size = (Integer) call(buffer, "size");
            for (int i = 0; i < size; i++) {
                Object driver = get.invoke(buffer, i);
                registeredDrivers.add(
                    driver.getClass()
                        .getName());
                if (!kind.equals("items")) blockDrivers.add(driver);
            }
        }
    }

    /** Whether the functions belong to a driver the pack's configuration or mod list left out. */
    private boolean unregisteredDriver(String owner) {
        int nested = owner.indexOf('$');
        String outer = nested < 0 ? owner : owner.substring(0, nested);
        if (!outer.substring(outer.lastIndexOf('.') + 1)
            .startsWith("Driver")) return false;
        String next = registeredDrivers.ceiling(outer);
        return next == null || !next.startsWith(outer);
    }

    /** Every annotated method of every mod, so that functions no component exposes show up as uncovered. */
    private void scanAnnotations() {
        ASMDataTable table = CommonProxy.asmData;
        if (table == null) throw new IllegalStateException("Forge annotation data is missing");
        int found = 0;
        for (ASMDataTable.ASMData data : table.getAll("li.cil.oc.api.machine.Callback")) {
            int split = data.getObjectName()
                .indexOf('(');
            // Scala copies the annotation onto a trait's implementation class; the trait itself is resolved already.
            if (split < 0 || data.getClassName()
                .endsWith("$class")) continue;
            found++;
            try {
                scanner.resolve(
                    data.getClassName(),
                    data.getObjectName()
                        .substring(0, split),
                    data.getObjectName()
                        .substring(split));
            } catch (IOException | RuntimeException error) {
                problem("unreadable", data.getClassName() + "#" + data.getObjectName(), "error", error.toString());
            }
        }
        if (found == 0) throw new IllegalStateException("No @Callback methods in the Forge annotation data");
    }

    // Items: cards and upgrades create their environment for the host they are installed in.

    private void collectItems() {
        Map<String, Object> hosts = new LinkedHashMap<>();
        addHost(hosts, "adapter", "li.cil.oc.api.internal.Adapter");
        addHost(hosts, "case", "li.cil.oc.api.internal.Case", redstone());
        addHost(hosts, "tablet", "li.cil.oc.api.internal.Tablet");
        addMachineHosts(hosts);
        addHost(hosts, "server", "li.cil.oc.api.internal.Server");
        addHost(hosts, "rack", "li.cil.oc.api.internal.Rack");

        Map<String, String> drivers = new TreeMap<>();
        TreeSet<String> productive = new TreeSet<>();
        for (ItemStack stack : new ArrayList<>(ItemList.items)) {
            if (stack == null || stack.getItem() == null) continue;
            Map<String, String> reference = ComponentCollector.reference(stack);
            try {
                li.cil.oc.api.driver.Item any = Driver.driverFor(stack.copy());
                if (any == null) continue;
                drivers.putIfAbsent(
                    any.getClass()
                        .getName(),
                    reference.get("key"));
                for (Map.Entry<String, Object> host : hosts.entrySet()) {
                    collectItem(stack, reference, host.getKey(), (EnvironmentHost) host.getValue(), productive);
                }
                if (any.getClass()
                    .getName()
                    .endsWith("DriverFileSystem$")) {
                    ItemStack drive = unmanaged(stack);
                    Map<String, String> unmanaged = ComponentCollector.reference(drive);
                    for (Map.Entry<String, Object> host : hosts.entrySet()) {
                        collectItem(drive, unmanaged, host.getKey(), (EnvironmentHost) host.getValue(), productive);
                    }
                }
            } catch (Exception | LinkageError | AssertionError error) {
                problem("item", reference.get("key"), "error", error.toString());
            }
        }
        for (Map.Entry<String, String> driver : drivers.entrySet()) {
            if (!productive.contains(driver.getKey()))
                problem("noComponent", driver.getKey(), "item", driver.getValue());
        }
        removeMachineHosts();
    }

    /**
     * Several upgrade drivers ask for the robot, microcontroller or drone class itself, not its API interface, so these
     * three hosts are real ones.
     */
    private void addMachineHosts(Map<String, Object> hosts) {
        try {
            hosts.put("robot", call(placeMachine("robot", z + MACHINE_DISTANCE), "robot"));
        } catch (Exception | LinkageError error) {
            problem("host", "robot", "error", error.toString());
        }
        try {
            hosts.put("microcontroller", placeMachine("microcontroller", z - MACHINE_DISTANCE));
        } catch (Exception | LinkageError error) {
            problem("host", "microcontroller", "error", error.toString());
        }
        try {
            hosts.put("drone", drone());
        } catch (Exception | LinkageError error) {
            problem("host", "drone", "error", error.toString());
        }
    }

    private TileEntity placeMachine(String name, int pz) {
        world.setBlock(x, y - 1, pz, Blocks.stone, 0, 2);
        use(
            li.cil.oc.api.Items.get(name)
                .createItemStack(1),
            x,
            y - 1,
            pz,
            1);
        TileEntity tile = world.getTileEntity(x, y, pz);
        if (tile == null) throw new IllegalStateException("Could not place the " + name);
        return tile;
    }

    private void removeMachineHosts() {
        world.setBlock(x, y, z + MACHINE_DISTANCE, Blocks.air, 0, 2);
        world.setBlock(x, y, z - MACHINE_DISTANCE, Blocks.air, 0, 2);
    }

    private Entity drone() throws ReflectiveOperationException {
        Entity drone = (Entity) Class.forName("li.cil.oc.common.entity.Drone", true, Launch.classLoader)
            .getConstructor(World.class)
            .newInstance(world);
        drone.setPosition(x + 0.5, y + 0.5, z + 0.5);
        return drone;
    }

    private void collectItem(ItemStack stack, Map<String, String> reference, String hostName, EnvironmentHost host,
        TreeSet<String> productive) {
        try {
            li.cil.oc.api.driver.Item driver = Driver.driverFor(stack.copy(), host.getClass());
            if (driver == null) return;
            ManagedEnvironment environment = driver.createEnvironment(stack.copy(), host);
            if (environment != null && components.add("item", environment.node(), hostName, reference)) productive.add(
                driver.getClass()
                    .getName());
        } catch (Exception | LinkageError | AssertionError error) {
            problem("item", reference.get("key"), "host", hostName, "error", error.toString());
        }
    }

    /** A hard disk in unmanaged mode is a {@code drive} component instead of a file system. */
    private static ItemStack unmanaged(ItemStack stack) throws ReflectiveOperationException {
        ItemStack copy = stack.copy();
        Object data = Class.forName("li.cil.oc.common.item.data.DriveData$", true, Launch.classLoader)
            .getField("MODULE$")
            .get(null);
        data.getClass()
            .getMethod("setUnmanaged", ItemStack.class, boolean.class)
            .invoke(data, copy, true);
        return copy;
    }

    private static String[] redstone() {
        return new String[] { "li.cil.oc.common.tileentity.traits.RedstoneAware",
            "li.cil.oc.common.tileentity.traits.BundledRedstoneAware" };
    }

    private void addHost(Map<String, Object> hosts, String name, String type, String... extra) {
        try {
            hosts.put(name, host(name, type, extra));
        } catch (ClassNotFoundException | LinkageError | IllegalArgumentException error) {
            problem("host", name, "error", error.toString());
        }
    }

    /** A stand-in host: drivers only look at its interfaces, and constructors at its world and position. */
    private Object host(String name, String type, String... extra) throws ClassNotFoundException {
        List<Class<?>> interfaces = new ArrayList<>();
        interfaces.add(Class.forName(type, false, Launch.classLoader));
        interfaces.add(EnvironmentHost.class);
        for (String other : extra) {
            try {
                interfaces.add(Class.forName(other, false, Launch.classLoader));
            } catch (ClassNotFoundException | LinkageError absent) {
                // Bundled redstone traits need their mod.
                problem("host", name, "missing", other);
            }
        }
        InvocationHandler handler = (proxy, method, arguments) -> {
            switch (method.getName()) {
                case "world":
                    return world;
                case "xPosition":
                    return x + 0.5;
                case "yPosition":
                    return y + 0.5;
                case "zPosition":
                    return z + 0.5;
                case "equals":
                    return proxy == arguments[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "toString":
                    return "virtual " + name + " host";
                default:
                    break;
            }
            Class<?> result = method.getReturnType();
            if (result == boolean.class) return false;
            if (result == byte.class) return (byte) 0;
            if (result == short.class) return (short) 0;
            if (result == char.class) return (char) 0;
            if (result == int.class) return 0;
            if (result == long.class) return 0L;
            if (result == float.class) return 0F;
            if (result == double.class) return 0D;
            if (result == ForgeDirection.class) return ForgeDirection.SOUTH;
            return null;
        };
        return Proxy.newProxyInstance(Launch.classLoader, interfaces.toArray(new Class<?>[0]), handler);
    }

    // Blocks: placed for real, then read as a tile entity and through the adapter drivers.

    private void collectModBlocks() {
        for (ItemStack stack : new ArrayList<>(ItemList.items)) {
            if (stack == null || !(stack.getItem() instanceof ItemBlock)) continue;
            String name = Item.itemRegistry.getNameForObject(stack.getItem());
            if (name == null) continue;
            String mod = name.substring(0, Math.max(0, name.indexOf(':')));
            for (String wanted : COMPONENT_MODS) {
                if (!wanted.equalsIgnoreCase(mod)) continue;
                collectBlock(stack, null, 1);
                break;
            }
        }
    }

    /**
     * Every other block with a tile entity and every cable part, so that the providers of a component are all the
     * blocks it can be read from rather than a sample. Most of them have no component, which is not reported.
     */
    private void collectOtherBlocks() throws ClassNotFoundException {
        Class<?> partItem = loaded(AE_PART_ITEM);
        ItemStack cable = stack(AE_CABLE);
        int count = 0;
        quiet = true;
        try {
            for (ItemStack stack : new ArrayList<>(ItemList.items)) {
                if (stack == null || stack.getItem() == null
                    || collected.contains(
                        ComponentCollector.reference(stack)
                            .get("key")))
                    continue;
                if (partItem != null && partItem.isInstance(stack.getItem())) {
                    if (cable == null) continue;
                    collectBlock(stack, cable, 2);
                } else if (stack.getItem() instanceof ItemBlock && hasTileEntity(stack)) {
                    collectBlock(stack, null, 1);
                } else continue;
                count++;
            }
        } finally {
            quiet = false;
        }
        GTNHDumper.info("ocapi: tried " + count + " further blocks and parts");
    }

    private boolean hasTileEntity(ItemStack stack) {
        try {
            return Block.getBlockFromItem(stack.getItem())
                .hasTileEntity(
                    stack.getItem()
                        .getMetadata(stack.getItemDamage()));
        } catch (Exception | LinkageError | AssertionError error) {
            problem(
                "block",
                ComponentCollector.reference(stack)
                    .get("key"),
                "error",
                error.toString());
            return false;
        }
    }

    private static Class<?> loaded(String name) {
        try {
            return Class.forName(name, false, Launch.classLoader);
        } catch (ClassNotFoundException absent) {
            return null;
        }
    }

    private void collectListedBlocks() throws IOException {
        JsonArray list;
        try (InputStream stream = OcApiExport.class.getResourceAsStream(BLOCK_LIST)) {
            if (stream == null) throw new IOException("Missing " + BLOCK_LIST);
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                list = new JsonParser().parse(reader)
                    .getAsJsonArray();
            }
        }
        for (JsonElement element : list) {
            JsonObject entry = element.getAsJsonObject();
            String key = entry.get("key")
                .getAsString();
            if (entry.has("all")) {
                collectVariants(key);
                continue;
            }
            ItemStack stack = stack(key);
            if (stack == null) {
                problem("missingItem", key);
                continue;
            }
            if (entry.has("nbt")) {
                try {
                    stack.setTagCompound(
                        (NBTTagCompound) JsonToNBT.func_150315_a(
                            entry.get("nbt")
                                .getAsString()));
                } catch (Exception error) {
                    problem("listEntry", key, "error", error.toString());
                    continue;
                }
            }
            ItemStack base = null;
            if (entry.has("on")) {
                base = stack(
                    entry.get("on")
                        .getAsString());
                if (base == null) {
                    problem(
                        "missingItem",
                        entry.get("on")
                            .getAsString());
                    continue;
                }
            }
            if (entry.has("blockMeta")) {
                collectState(
                    stack,
                    entry.get("blockMeta")
                        .getAsInt());
                continue;
            }
            collectBlock(
                stack,
                base,
                entry.has("face") ? entry.get("face")
                    .getAsInt() : base == null ? 1 : 2);
        }
    }

    /** Every listed variant of an item, for blocks told apart by metadata or NBT, such as rails. */
    private void collectVariants(String name) {
        boolean found = false;
        for (ItemStack stack : new ArrayList<>(ItemList.items)) {
            if (stack == null || stack.getItem() == null
                || !name.equals(Item.itemRegistry.getNameForObject(stack.getItem()))) continue;
            found = true;
            collectBlock(stack, null, 1);
        }
        if (!found) problem("missingItem", name);
    }

    /** A block state that placing the item does not produce, such as the formed part of a multiblock. */
    private void collectState(ItemStack stack, int meta) {
        Map<String, String> reference = ComponentCollector.reference(stack);
        String key = reference.get("key");
        try {
            clear();
            world.setBlock(x, y, z, Block.getBlockFromItem(stack.getItem()), meta, 2);
            if (!collectPosition(x, y, z, reference)) problem("noBlockComponent", key);
        } catch (Exception | LinkageError | AssertionError error) {
            problem("block", key, "error", error.toString());
        }
    }

    private static ItemStack stack(String key) {
        int meta = 0;
        String name = key;
        int split = key.lastIndexOf(':');
        if (split > key.indexOf(':') && key.substring(split + 1)
            .matches("\\d+")) {
            meta = Integer.parseInt(key.substring(split + 1));
            name = key.substring(0, split);
        }
        Object item = Item.itemRegistry.getObject(name);
        return item instanceof Item ? new ItemStack((Item) item, 1, meta) : null;
    }

    /**
     * Puts {@code stack} on the floor, or on the given face of {@code base} placed there first (bus parts on a cable,
     * a crop on farmland), and reads everything that appeared.
     */
    private void collectBlock(ItemStack stack, ItemStack base, int face) {
        Map<String, String> reference = ComponentCollector.reference(stack);
        String key = reference.get("key");
        collected.add(key);
        try {
            clear();
            if (base == null) use(stack, x, y - 1, z, 1);
            else {
                use(base, x, y - 1, z, 1);
                use(stack, x, y, z, face);
                attachPart(stack, face, key);
            }
            boolean placed = false;
            boolean found = false;
            for (int dx = -1; dx <= 1; dx++) for (int dy = 0; dy <= 2; dy++) for (int dz = -1; dz <= 1; dz++) {
                if (world.isAirBlock(x + dx, y + dy, z + dz)) continue;
                placed = true;
                found |= collectPosition(x + dx, y + dy, z + dz, reference);
            }
            if (quiet) return;
            if (!placed) problem("notPlaced", key);
            else if (!found) problem("noBlockComponent", key);
        } catch (Exception | LinkageError | AssertionError error) {
            problem("block", key, "error", error.toString());
        }
    }

    /** Some bus part items do not attach through item use; those are handed to the part host directly. */
    private void attachPart(ItemStack stack, int face, String key) throws ReflectiveOperationException {
        TileEntity tile = world.getTileEntity(x, y, z);
        Class<?> partItem;
        Class<?> partHost;
        try {
            partItem = Class.forName(AE_PART_ITEM, false, Launch.classLoader);
            partHost = Class.forName("appeng.api.parts.IPartHost", false, Launch.classLoader);
        } catch (ClassNotFoundException absent) {
            return;
        }
        if (!partItem.isInstance(stack.getItem()) || !partHost.isInstance(tile)) return;
        ForgeDirection side = ForgeDirection.getOrientation(face);
        Method part = partHost.getMethod("getPart", ForgeDirection.class);
        if (part.invoke(tile, side) != null) return;
        partHost.getMethod("addPart", ItemStack.class, ForgeDirection.class, EntityPlayer.class)
            .invoke(tile, stack.copy(), side, player);
        if (part.invoke(tile, side) == null && !quiet) problem("partNotAttached", key);
    }

    private boolean collectPosition(int px, int py, int pz, Map<String, String> reference) throws Exception {
        boolean found = false;
        TileEntity tile = world.getTileEntity(px, py, pz);
        if (tile instanceof Environment) {
            found |= components.add("block", ((Environment) tile).node(), null, reference);
        }
        if (tile instanceof SidedEnvironment) {
            for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
                found |= components.add("block", ((SidedEnvironment) tile).sidedNode(side), null, reference);
            }
        }
        // Relays, access points and microcontrollers keep one component per side that faces cables, not machines.
        if (tile != null) {
            try {
                for (Object node : (Object[]) call(tile, "componentNodes")) {
                    found |= components.add("block", (li.cil.oc.api.network.Node) node, null, reference);
                }
            } catch (NoSuchMethodException none) {
                // Most tiles have no such nodes.
            }
        }
        // A placed robot is a proxy around the robot, its computer and the component the robot itself sees.
        if (tile != null && tile.getClass()
            .getName()
            .equals("li.cil.oc.common.tileentity.RobotProxy")) {
            Object robot = call(tile, "robot");
            found |= components.add("device", (li.cil.oc.api.network.Node) call(robot, "node"), null, reference);
            Object bot = call(robot, "bot");
            if (bot instanceof Environment)
                found |= components.add("device", ((Environment) bot).node(), null, reference);
        }
        for (Object candidate : blockDrivers) {
            String name = candidate.getClass()
                .getName();
            if (!usedDrivers.contains(name) && worksWith(candidate, px, py, pz)) usedDrivers.add(name);
        }
        for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
            li.cil.oc.api.driver.SidedBlock driver = Driver.driverFor(world, px, py, pz, side);
            if (driver == null) continue;
            ManagedEnvironment environment = driver.createEnvironment(world, px, py, pz, side);
            if (environment != null) found |= components.add("adapter", environment.node(), null, reference);
        }
        return found;
    }

    private boolean worksWith(Object driver, int px, int py, int pz) {
        try {
            if (driver instanceof li.cil.oc.api.driver.SidedBlock) {
                for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
                    if (((li.cil.oc.api.driver.SidedBlock) driver).worksWith(world, px, py, pz, side)) return true;
                }
                return false;
            }
            return ((li.cil.oc.api.driver.Block) driver).worksWith(world, px, py, pz);
        } catch (Exception | LinkageError | AssertionError error) {
            problem(
                "driver",
                driver.getClass()
                    .getName(),
                "error",
                error.toString());
            return false;
        }
    }

    private static Object call(Object target, String method) throws ReflectiveOperationException {
        return target.getClass()
            .getMethod(method)
            .invoke(target);
    }

    private void use(ItemStack stack, int px, int py, int pz, int face) {
        ItemStack held = stack.copy();
        held.stackSize = 1;
        player.inventory.currentItem = 0;
        player.inventory.mainInventory[0] = held;
        try {
            if (!held.getItem()
                .onItemUseFirst(held, player, world, px, py, pz, face, 0.5F, 0.5F, 0.5F)) {
                held.getItem()
                    .onItemUse(held, player, world, px, py, pz, face, 0.5F, 0.5F, 0.5F);
            }
        } finally {
            player.inventory.mainInventory[0] = null;
        }
    }

    private void floor() {
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            world.setBlock(x + dx, y - 1, z + dz, Blocks.stone, 0, 2);
        }
    }

    private void clear() {
        for (int dy = 3; dy >= 0; dy--) for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            if (world.isAirBlock(x + dx, y + dy, z + dz)) continue;
            try {
                world.setBlock(x + dx, y + dy, z + dz, Blocks.air, 0, 2);
            } catch (Exception | LinkageError error) {
                problem(
                    "cleanup",
                    world.getBlock(x + dx, y + dy, z + dz)
                        .getUnlocalizedName(),
                    "error",
                    error.toString());
            }
        }
        for (Object entity : world.getEntitiesWithinAABBExcludingEntity(
            player,
            AxisAlignedBB.getBoundingBox(x - 3, y - 2, z - 3, x + 4, y + 5, z + 4))) {
            if (!(entity instanceof EntityPlayer)) ((Entity) entity).setDead();
        }
    }

    // Components that are not blocks or cards: the drone and the tablet themselves.

    private void collectDevices() {
        try {
            Object control = call(drone(), "control");
            components.add("device", ((Environment) control).node(), null, device("drone"));
        } catch (Exception | LinkageError error) {
            problem("device", "drone", "error", error.toString());
        }
        try {
            Class<?> type = Class.forName("li.cil.oc.server.component.Tablet", true, Launch.classLoader);
            Object tablet = type.getConstructors()[0].newInstance((Object) null);
            components.add("device", ((Environment) tablet).node(), null, device("tablet"));
        } catch (Exception | LinkageError error) {
            problem("device", "tablet", "error", error.toString());
        }
    }

    private static Map<String, String> device(String name) {
        li.cil.oc.api.detail.ItemInfo info = li.cil.oc.api.Items.get(name);
        return info == null ? null : ComponentCollector.reference(info.createItemStack(1));
    }

    /** Objects returned by functions, such as file handles or sockets, which have functions of their own. */
    private List<Map<String, Object>> collectValues() {
        TreeSet<String> classes = new TreeSet<>();
        for (Map.Entry<String, CallbackScanner.MethodInfo> entry : scanner.methods.entrySet()) {
            classes.add(
                entry.getKey()
                    .substring(
                        0,
                        entry.getKey()
                            .indexOf('#')));
            classes.addAll(entry.getValue().forwarders);
        }
        List<Map<String, Object>> values = new ArrayList<>();
        for (String name : classes) {
            try {
                Class<?> type = Class.forName(name, false, Launch.classLoader);
                if (type.isInterface() || !li.cil.oc.api.machine.Value.class.isAssignableFrom(type)
                    || Modifier.isPrivate(type.getModifiers()) && type.isSynthetic()) continue;
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("class", name);
                value.put("methods", components.classMethods(type));
                values.add(value);
            } catch (ClassNotFoundException | LinkageError absent) {
                // Integration of a mod that is not installed; its functions are reported as uncovered.
            } catch (Exception error) {
                problem("value", name, "error", error.toString());
            }
        }
        return values;
    }
}
