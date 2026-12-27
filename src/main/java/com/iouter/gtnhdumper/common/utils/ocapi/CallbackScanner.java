package com.iouter.gtnhdumper.common.utils.ocapi;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import net.minecraft.launchwrapper.Launch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import com.iouter.gtnhdumper.common.utils.ModClassOwner;

/**
 * Reads {@code @Callback} methods from class bytes. A function is identified by the class holding its code plus its Lua
 * name: Scala traits leave a one-line forwarder in every implementing class, which carries the annotation but never
 * changes, so both the id and the code hash follow it into the trait.
 */
final class CallbackScanner {

    private static final String ANNOTATION = "Lli/cil/oc/api/machine/Callback;";
    /** Scala closure classes are numbered in order of appearance, so their names say nothing about the code. */
    private static final Pattern CLOSURE = Pattern.compile("[\\w/$]*\\$\\$anonfun[\\w$]*");

    static final class MethodInfo {

        String doc;
        String codeHash;
        String mod;
        boolean direct;
        boolean getter;
        boolean setter;
        Integer limit;
        final Set<String> forwarders = new TreeSet<>();

        Map<String, Object> toJson() {
            Map<String, Object> map = new LinkedHashMap<>();
            if (doc != null) {
                map.put("doc", doc);
                map.put("docHash", hash(doc));
            }
            if (codeHash != null) map.put("codeHash", codeHash);
            if (direct) map.put("direct", true);
            if (limit != null) map.put("limit", limit);
            if (getter) map.put("getter", true);
            if (setter) map.put("setter", true);
            if (mod != null) map.put("mod", mod);
            if (!forwarders.isEmpty()) map.put("forwarders", forwarders);
            return map;
        }
    }

    final Map<String, MethodInfo> methods = new TreeMap<>();
    private final Map<String, ClassNode> classes = new HashMap<>();

    /**
     * @return the function id, or null when the class bytes carry no {@code @Callback} on that method
     */
    String resolve(String className, String methodName, String descriptor) throws IOException {
        ClassNode node = load(className);
        if (node == null) return null;
        MethodNode method = find(node, methodName, descriptor);
        if (method == null) return null;
        AnnotationNode annotation = annotation(method);
        if (annotation == null) return null;
        Map<String, Object> values = values(annotation);

        ClassNode owner = node;
        MethodNode code = method;
        if ((method.access & Opcodes.ACC_ABSTRACT) != 0) {
            // The trait's own interface method; the code is the static method of its implementation class.
            ClassNode implementation = load(node.name.replace('/', '.') + "$class");
            code = implementation == null ? null
                : find(implementation, methodName, "(L" + node.name + ";" + descriptor.substring(1));
        } else {
            MethodInsnNode target = forwardTarget(method);
            if (target != null) {
                String trait = target.owner.substring(0, target.owner.length() - "$class".length());
                ClassNode implementation = load(target.owner.replace('/', '.'));
                if (implementation != null) {
                    ClassNode traitNode = load(trait.replace('/', '.'));
                    if (traitNode != null) {
                        owner = traitNode;
                        code = find(implementation, target.name, target.desc);
                    }
                }
            }
        }

        Object declared = values.get("value");
        String name = declared == null || ((String) declared).trim()
            .isEmpty() ? methodName : (String) declared;
        String ownerName = owner.name.replace('/', '.');
        String id = ownerName + "#" + name;

        MethodInfo info = methods.get(id);
        if (info == null) {
            info = new MethodInfo();
            Object doc = values.get("doc");
            if (doc != null && !((String) doc).isEmpty()) info.doc = (String) doc;
            info.direct = Boolean.TRUE.equals(values.get("direct"));
            info.getter = Boolean.TRUE.equals(values.get("getter"));
            info.setter = Boolean.TRUE.equals(values.get("setter"));
            info.limit = (Integer) values.get("limit");
            if (code != null && (code.access & Opcodes.ACC_ABSTRACT) == 0) info.codeHash = codeHash(code);
            info.mod = modOf(ownerName);
            methods.put(id, info);
        }
        if (!ownerName.equals(className)) info.forwarders.add(className);
        return id;
    }

    /** Functions announced at runtime by a ManagedPeripheral have a name and nothing else. */
    String dynamic(String className, String name) {
        String id = className + "#" + name;
        if (!methods.containsKey(id)) {
            MethodInfo info = new MethodInfo();
            info.mod = modOf(className);
            methods.put(id, info);
        }
        return id;
    }

    static String modOf(String className) {
        try {
            return ModClassOwner.find(Class.forName(className, false, Launch.classLoader));
        } catch (ClassNotFoundException | LinkageError | SecurityException error) {
            return null;
        }
    }

    private ClassNode load(String className) throws IOException {
        if (classes.containsKey(className)) return classes.get(className);
        byte[] bytes = Launch.classLoader.getClassBytes(className);
        ClassNode node = null;
        if (bytes != null) {
            node = new ClassNode();
            new ClassReader(bytes).accept(node, 0);
        }
        classes.put(className, node);
        return node;
    }

    @SuppressWarnings("unchecked")
    private static MethodNode find(ClassNode node, String name, String descriptor) {
        for (MethodNode method : (List<MethodNode>) node.methods) {
            if (method.name.equals(name) && method.desc.equals(descriptor)) return method;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static AnnotationNode annotation(MethodNode method) {
        if (method.visibleAnnotations == null) return null;
        for (AnnotationNode annotation : (List<AnnotationNode>) method.visibleAnnotations) {
            if (annotation.desc.equals(ANNOTATION)) return annotation;
        }
        return null;
    }

    private static Map<String, Object> values(AnnotationNode annotation) {
        Map<String, Object> map = new HashMap<>();
        if (annotation.values != null) for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
            map.put((String) annotation.values.get(i), annotation.values.get(i + 1));
        }
        return map;
    }

    /** {@code return Trait$class.name(this, context, arguments)} and nothing else. */
    private static MethodInsnNode forwardTarget(MethodNode method) {
        List<AbstractInsnNode> code = new ArrayList<>();
        for (AbstractInsnNode node = method.instructions.getFirst(); node != null; node = node.getNext()) {
            if (node.getOpcode() >= 0) code.add(node);
        }
        if (code.size() != 5 || code.get(4)
            .getOpcode() != Opcodes.ARETURN
            || code.get(3)
                .getOpcode() != Opcodes.INVOKESTATIC)
            return null;
        for (int i = 0; i < 3; i++) {
            if (!(code.get(i) instanceof VarInsnNode) || ((VarInsnNode) code.get(i)).var != i) return null;
        }
        MethodInsnNode call = (MethodInsnNode) code.get(3);
        return call.owner.endsWith("$class") && call.name.equals(method.name) ? call : null;
    }

    private String codeHash(MethodNode method) throws IOException {
        StringBuilder text = new StringBuilder();
        describe(text, method, new HashSet<>());
        return hash(text.toString());
    }

    /** Instructions without line numbers, frames or constant pool indexes, followed by the closures they create. */
    @SuppressWarnings("unchecked")
    private void describe(StringBuilder text, MethodNode method, Set<String> visited) throws IOException {
        Set<LabelNode> targets = new HashSet<>();
        for (AbstractInsnNode node = method.instructions.getFirst(); node != null; node = node.getNext()) {
            if (node instanceof JumpInsnNode) targets.add(((JumpInsnNode) node).label);
            else if (node instanceof TableSwitchInsnNode) {
                targets.add(((TableSwitchInsnNode) node).dflt);
                targets.addAll(((TableSwitchInsnNode) node).labels);
            } else if (node instanceof LookupSwitchInsnNode) {
                targets.add(((LookupSwitchInsnNode) node).dflt);
                targets.addAll(((LookupSwitchInsnNode) node).labels);
            }
        }
        for (TryCatchBlockNode block : (List<TryCatchBlockNode>) method.tryCatchBlocks) {
            targets.add(block.start);
            targets.add(block.end);
            targets.add(block.handler);
        }
        Map<LabelNode, Integer> labels = new IdentityHashMap<>();
        for (AbstractInsnNode node = method.instructions.getFirst(); node != null; node = node.getNext()) {
            if (node instanceof LabelNode && targets.contains(node)) labels.put((LabelNode) node, labels.size());
        }

        Set<String> closures = new LinkedHashSet<>();
        for (AbstractInsnNode node = method.instructions.getFirst(); node != null; node = node.getNext()) {
            if (node instanceof LabelNode) {
                if (labels.containsKey(node)) text.append('L')
                    .append(labels.get(node))
                    .append('\n');
                continue;
            }
            if (node.getOpcode() < 0) continue;
            StringBuilder line = new StringBuilder().append(node.getOpcode());
            if (node instanceof IntInsnNode) line.append(' ')
                .append(((IntInsnNode) node).operand);
            else if (node instanceof VarInsnNode) line.append(' ')
                .append(((VarInsnNode) node).var);
            else if (node instanceof TypeInsnNode) {
                String type = ((TypeInsnNode) node).desc;
                if (node.getOpcode() == Opcodes.NEW && type.contains("$$anonfun")) closures.add(type);
                line.append(' ')
                    .append(type);
            } else if (node instanceof FieldInsnNode) {
                FieldInsnNode field = (FieldInsnNode) node;
                line.append(' ')
                    .append(field.owner)
                    .append('.')
                    .append(field.name)
                    .append(field.desc);
            } else if (node instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) node;
                line.append(' ')
                    .append(call.owner)
                    .append('.')
                    .append(call.name)
                    .append(call.desc);
            } else if (node instanceof InvokeDynamicInsnNode) {
                InvokeDynamicInsnNode call = (InvokeDynamicInsnNode) node;
                line.append(' ')
                    .append(call.name)
                    .append(call.desc);
                for (Object argument : call.bsmArgs) line.append(' ')
                    .append(argument);
            } else if (node instanceof JumpInsnNode) line.append(" L")
                .append(labels.get(((JumpInsnNode) node).label));
            else if (node instanceof LdcInsnNode) {
                Object value = ((LdcInsnNode) node).cst;
                line.append(' ')
                    .append(
                        value instanceof String ? "\"" + value + "\""
                            : value instanceof Type ? ((Type) value).getDescriptor()
                                : value.getClass()
                                    .getSimpleName() + ":"
                                    + value);
            } else if (node instanceof IincInsnNode) line.append(' ')
                .append(((IincInsnNode) node).var)
                .append(' ')
                .append(((IincInsnNode) node).incr);
            else if (node instanceof TableSwitchInsnNode) {
                TableSwitchInsnNode table = (TableSwitchInsnNode) node;
                line.append(' ')
                    .append(table.min)
                    .append(' ')
                    .append(table.max)
                    .append(" L")
                    .append(labels.get(table.dflt));
                for (LabelNode label : (List<LabelNode>) table.labels) line.append(" L")
                    .append(labels.get(label));
            } else if (node instanceof LookupSwitchInsnNode) {
                LookupSwitchInsnNode lookup = (LookupSwitchInsnNode) node;
                line.append(' ')
                    .append(lookup.keys)
                    .append(" L")
                    .append(labels.get(lookup.dflt));
                for (LabelNode label : (List<LabelNode>) lookup.labels) line.append(" L")
                    .append(labels.get(label));
            } else if (node instanceof MultiANewArrayInsnNode) line.append(' ')
                .append(((MultiANewArrayInsnNode) node).desc)
                .append(' ')
                .append(((MultiANewArrayInsnNode) node).dims);
            text.append(
                CLOSURE.matcher(line)
                    .replaceAll("\\$\\$anonfun"))
                .append('\n');
        }
        for (TryCatchBlockNode block : (List<TryCatchBlockNode>) method.tryCatchBlocks) {
            text.append("try L")
                .append(labels.get(block.start))
                .append(" L")
                .append(labels.get(block.end))
                .append(" L")
                .append(labels.get(block.handler))
                .append(' ')
                .append(block.type)
                .append('\n');
        }

        for (String closure : closures) {
            if (!visited.add(closure)) continue;
            ClassNode node = load(closure.replace('/', '.'));
            if (node == null) continue;
            List<MethodNode> bodies = new ArrayList<>((List<MethodNode>) node.methods);
            bodies.removeIf(body -> body.name.startsWith("<"));
            bodies.sort(Comparator.comparing((MethodNode body) -> body.name + body.desc));
            for (MethodNode body : bodies) {
                text.append("closure ")
                    .append(body.name)
                    .append('\n');
                describe(text, body, visited);
            }
        }
    }

    /** First 12 hex digits of the SHA-1 of the UTF-8 text. */
    static String hash(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1")
                .digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 6; i++) hex.append(String.format("%02x", digest[i] & 0xff));
            return hex.toString();
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
