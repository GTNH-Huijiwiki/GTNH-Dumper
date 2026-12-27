package com.iouter.gtnhdumper.common.utils.ocapi;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.Launch;

import org.objectweb.asm.Type;

import com.iouter.gtnhdumper.common.utils.Utils;

import li.cil.oc.api.network.Component;
import li.cil.oc.api.network.ManagedPeripheral;
import li.cil.oc.api.network.Node;
import scala.Tuple2;
import scala.collection.Iterator;
import scala.collection.Seq;

/** Component records, merged when the same component with the same functions comes from several providers. */
final class ComponentCollector {

    private static final class Record {

        String name;
        String kind;
        String type;
        List<String> environments;
        final Map<String, String> methods = new TreeMap<>();
        final Map<String, Map<String, String>> providers = new TreeMap<>();
        final TreeSet<String> hosts = new TreeSet<>();
    }

    private final CallbackScanner scanner;
    private final Map<String, Record> records = new TreeMap<>();

    ComponentCollector(CallbackScanner scanner) {
        this.scanner = scanner;
    }

    /** The item reference used by the other exports: registry name with meta, and NBT when present. */
    static Map<String, String> reference(ItemStack stack) {
        if (stack == null || stack.getItem() == null) return null;
        Map<String, String> map = new LinkedHashMap<>();
        map.put("key", Utils.getItemKey(stack));
        String nbt = Utils.getItemNBT(stack);
        if (nbt != null) map.put("nbt", nbt);
        return map;
    }

    /**
     * @return whether the node is a component
     */
    boolean add(String kind, Node node, String host, Map<String, String> provider) throws Exception {
        if (!(node instanceof Component)) return false;
        Object environment = node.host();
        Record record = new Record();
        record.name = ((Component) node).name();
        record.kind = kind;
        record.type = environment.getClass()
            .getName();
        record.environments = wrapped(environment);
        for (Map.Entry<String, Object> entry : callbacks("apply", Object.class, environment).entrySet()) {
            String id = id(entry.getValue(), environment, entry.getKey());
            if (id != null) record.methods.put(entry.getKey(), id);
        }

        String key = record.name + '\n'
            + record.type
            + '\n'
            + kind
            + '\n'
            + record.environments
            + '\n'
            + record.methods;
        Record existing = records.get(key);
        if (existing == null) {
            records.put(key, record);
            existing = record;
        }
        if (host != null) existing.hosts.add(host);
        if (provider != null) existing.providers.put(provider.get("key") + provider.get("nbt"), provider);
        return true;
    }

    /** The functions of a class, as OC reads them without an instance. */
    Map<String, String> classMethods(Class<?> type) throws Exception {
        Map<String, String> methods = new TreeMap<>();
        for (Map.Entry<String, Object> entry : callbacks("fromClass", Class.class, type).entrySet()) {
            String id = id(entry.getValue(), type, entry.getKey());
            if (id != null) methods.put(entry.getKey(), id);
        }
        return methods;
    }

    /** OC's own merge of annotated, inherited, whitelisted and dynamic functions: what component.methods lists. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> callbacks(String name, Class<?> parameter, Object argument) throws Exception {
        Class<?> callbacks = Class.forName("li.cil.oc.server.machine.Callbacks", true, Launch.classLoader);
        Object result;
        try {
            result = callbacks.getMethod(name, parameter)
                .invoke(null, argument);
        } catch (InvocationTargetException error) {
            throw new IllegalStateException("Callbacks." + name + " failed", error.getCause());
        }
        Map<String, Object> map = new TreeMap<>();
        Iterator<Tuple2<String, Object>> iterator = ((scala.collection.Map<String, Object>) result).iterator();
        while (iterator.hasNext()) {
            Tuple2<String, Object> entry = iterator.next();
            map.put(entry._1(), entry._2());
        }
        return map;
    }

    private String id(Object callback, Object environment, String name) throws IOException {
        Method method = null;
        try {
            method = (Method) callback.getClass()
                .getMethod("method")
                .invoke(callback);
        } catch (NoSuchMethodException dynamic) {
            // A PeripheralCallback: the function only exists as a name the environment reports.
        } catch (IllegalAccessException | InvocationTargetException error) {
            throw new IllegalStateException(error);
        }
        if (method == null) {
            Class<?> type = environment instanceof Class ? (Class<?>) environment : provider(environment, name);
            return scanner.dynamic(type.getName(), name);
        }
        String id = scanner.resolve(
            method.getDeclaringClass()
                .getName(),
            method.getName(),
            Type.getMethodDescriptor(method));
        // Annotations added to a class at runtime are not in its bytes.
        return id != null ? id
            : scanner.dynamic(
                method.getDeclaringClass()
                    .getName(),
                name);
    }

    /** The class announcing a runtime function: inside an adapter component, the merged environment that has it. */
    private static Class<?> provider(Object environment, String name) {
        try {
            for (Object merged : merged(environment)) {
                if (merged instanceof ManagedPeripheral && Arrays.asList(((ManagedPeripheral) merged).methods())
                    .contains(name)) return merged.getClass();
            }
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException(error);
        }
        return environment.getClass();
    }

    /** The environments inside an adapter component; none for any other environment. */
    private static List<Object> merged(Object environment) throws ReflectiveOperationException {
        List<Object> list = new ArrayList<>();
        if (!environment.getClass()
            .getName()
            .equals("li.cil.oc.server.driver.CompoundBlockEnvironment")) return list;
        @SuppressWarnings("unchecked")
        Seq<Tuple2<String, Object>> environments = (Seq<Tuple2<String, Object>>) environment.getClass()
            .getMethod("environments")
            .invoke(environment);
        Iterator<Tuple2<String, Object>> iterator = environments.iterator();
        while (iterator.hasNext()) list.add(
            iterator.next()
                ._2());
        return list;
    }

    /** Classes merged into one adapter component. */
    private static List<String> wrapped(Object environment) throws ReflectiveOperationException {
        TreeSet<String> names = new TreeSet<>();
        for (Object merged : merged(environment)) names.add(
            merged.getClass()
                .getName());
        return names.isEmpty() ? null : new ArrayList<>(names);
    }

    TreeSet<String> referenced() {
        TreeSet<String> ids = new TreeSet<>();
        for (Record record : records.values()) ids.addAll(record.methods.values());
        return ids;
    }

    boolean isEmpty() {
        return records.isEmpty();
    }

    List<Map<String, Object>> toJson() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Record record : records.values()) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("name", record.name);
            map.put("class", record.type);
            if (record.environments != null) map.put("environments", record.environments);
            map.put("kind", record.kind);
            if (!record.hosts.isEmpty()) map.put("hosts", record.hosts);
            map.put("providers", new ArrayList<>(record.providers.values()));
            map.put("methods", record.methods);
            list.add(map);
        }
        return list;
    }
}
