package dev.joyel.zbyte.transformers.qprotect;

import dev.joyel.zbyte.executor.host.HostClassLoader;
import dev.joyel.zbyte.executor.host.LookupRecorder;
import dev.joyel.zbyte.executor.PartialEvaluator;
import java.lang.invoke.CallSite;
import java.lang.invoke.ConstantCallSite;
import java.lang.invoke.MethodType;
import java.lang.invoke.MutableCallSite;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.joyel.zbyte.config.TransformerConfig;
import dev.joyel.zbyte.transformers.Transformer;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

@TransformerConfig.ConfigOptions(configClass = ResolveTransformer.Config.class)
public class ResolveTransformer extends Transformer<ResolveTransformer.Config> {

    public static class Config extends TransformerConfig {
        private boolean allowExecution;

        public Config() {
            super(ResolveTransformer.class);
        }

        public boolean isAllowExecution() {
            return allowExecution;
        }

        public void setAllowExecution(boolean allowExecution) {
            this.allowExecution = allowExecution;
        }
    }

    private static final String CONDY = "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/Class;";
    private static final String INDY = "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/String;";

    private HostClassLoader sandbox;
    private int constants;
    private int calls;
    private int failures;

    @Override
    public boolean transform() {
        if (!getConfig().isAllowExecution()) {
            throw new IllegalStateException("ResolveTransformer runs the input jar's code in this JVM, where ZByte's sandbox can only block direct calls. "
                    + "Use a VM with no network and set allowExecution: true");
        }
        sandbox = new HostClassLoader(classes, readers);
        constants = calls = failures = 0;
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(sandbox);
        try {
            classNodes().forEach(this::initialize);
            for (ClassNode node : classNodes()) {
                for (MethodNode method : node.methods) {
                    for (AbstractInsnNode insn : method.instructions.toArray()) {
                        if (insn instanceof LdcInsnNode) {
                            resolve(node, method, insn, Map.of());
                        }
                    }
                }
            }
            int before;
            do {
                before = calls + constants;
                failures = 0;
                for (ClassNode node : classNodes()) {
                    for (MethodNode method : node.methods) {
                        Map<Integer, Object> keys = keys(node, method);
                        for (AbstractInsnNode insn : method.instructions.toArray()) {
                            resolve(node, method, insn, keys);
                        }
                    }
                }
            } while (calls + constants > before);
            classNodes().forEach(node -> node.methods.forEach(method -> inlineKeys(node, method)));
        } finally {
            thread.setContextClassLoader(previous);
        }
        logger.info("Resolved {} constants and {} hidden member accesses, {} failed", constants, calls, failures);
        removeUnused();
        return constants + calls > 0;
    }

    private void initialize(ClassNode node) {
        try {
            Class.forName(node.name.replace('/', '.'), true, sandbox);
        } catch (Throwable t) {
            logger.warn("Could not initialize {}", node.name, t);
        }
    }

    private void inlineKeys(ClassNode node, MethodNode method) {
        Map<Integer, Object> keys = null;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn instanceof MethodInsnNode call && call.desc.equals("(ILjava/lang/Object;[Ljava/lang/Object;I)Ljava/lang/Object;")
                    && insn.getPrevious() instanceof VarInsnNode load && load.getOpcode() == ILOAD) {
                if (keys == null) {
                    keys = keys(node, method);
                }
                if (keys.get(load.var) instanceof Integer key) {
                    method.instructions.set(load, new LdcInsnNode(key));
                }
            }
        }
    }

    private Map<Integer, Object> keys(ClassNode node, MethodNode method) {
        if (method.instructions.size() == 0) {
            return Map.of();
        }
        if (!method.desc.equals("([Ljava/lang/Object;)V") || (method.access & ACC_STATIC) == 0) {
            PartialEvaluator prologue = new PartialEvaluator(sandbox);
            prologue.run(method.instructions.getFirst(), null);
            return prologue.locals;
        }
        for (ClassNode callerClass : classNodes()) {
            for (MethodNode caller : callerClass.methods) {
                for (AbstractInsnNode insn : caller.instructions) {
                    if (insn instanceof MethodInsnNode call && call.owner.equals(node.name) && call.name.equals(method.name)
                            && call.desc.equals(method.desc)) {
                        Object argument = argument(insn);
                        if (argument != null) {
                            PartialEvaluator callee = new PartialEvaluator(sandbox);
                            callee.locals.put(0, argument);
                            callee.run(method.instructions.getFirst(), null);
                            return callee.locals;
                        }
                    }
                }
            }
        }
        return Map.of();
    }

    private Object argument(AbstractInsnNode call) {
        AbstractInsnNode start = call.getPrevious();
        for (int distance = 0; start != null && distance < 80; distance++, start = start.getPrevious()) {
            PartialEvaluator evaluator = new PartialEvaluator(sandbox);
            if (evaluator.run(start, call) && evaluator.stack.size() == 1 && evaluator.stack.peek() instanceof Object[] array) {
                return array;
            }
        }
        return null;
    }

    private void resolve(ClassNode node, MethodNode method, AbstractInsnNode insn, Map<Integer, Object> keys) {
        try {
            if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof ConstantDynamic condy
                    && isObfuscator(condy.getBootstrapMethod(), CONDY)) {
                constant(node, method, ldc, condy);
            } else if (insn instanceof InvokeDynamicInsnNode indy && isObfuscator(indy.bsm, INDY)) {
                call(node, method, indy, keys);
            }
        } catch (Throwable t) {
            failures++;
            logger.debug("Could not resolve in {}.{}{}", node.name, method.name, method.desc, t);
        }
    }

    private boolean isObfuscator(Handle bsm, String prefix) {
        return classes.containsKey(bsm.getOwner()) && bsm.getDesc().startsWith(prefix);
    }

    private void constant(ClassNode node, MethodNode method, LdcInsnNode ldc, ConstantDynamic condy) throws Throwable {
        Object[] args = new Object[condy.getBootstrapMethodArgumentCount()];
        for (int i = 0; i < args.length; i++) {
            args[i] = condy.getBootstrapMethodArgument(i);
            if (!(args[i] instanceof Integer || args[i] instanceof Long || args[i] instanceof String)) {
                throw new UnsupportedOperationException("Bootstrap argument " + args[i]);
            }
        }
        Type declared = Type.getType(condy.getDescriptor());
        Object value = sandbox.bootstrap(node, condy.getBootstrapMethod(), condy.getName(),
                declared.getSort() < Type.ARRAY ? primitive(declared) : sandbox.type(declared), args);
        boolean boxed = declared.getSort() >= Type.ARRAY;
        if (value == null) {
            method.instructions.set(ldc, new InsnNode(ACONST_NULL));
        } else if (value instanceof String) {
            ldc.cst = value;
        } else {
            Class<?> wrapper = value.getClass();
            if (value instanceof Boolean b) {
                ldc.cst = b ? 1 : 0;
            } else if (value instanceof Character c) {
                ldc.cst = (int) c;
            } else if (value instanceof Byte || value instanceof Short) {
                ldc.cst = ((Number) value).intValue();
            } else if (value instanceof Integer || value instanceof Long || value instanceof Float || value instanceof Double) {
                ldc.cst = value;
            } else {
                throw new UnsupportedOperationException("Constant of type " + wrapper.getName());
            }
            if (boxed && !unboxedImmediately(method, ldc, Type.getInternalName(wrapper))) {
                method.instructions.insert(ldc, box(Type.getType(MethodType.methodType(wrapper).unwrap().returnType())));
            }
        }
        constants++;
    }

    private static boolean unboxedImmediately(MethodNode method, AbstractInsnNode ldc, String wrapper) {
        if (ldc.getNext() instanceof TypeInsnNode cast && cast.getOpcode() == CHECKCAST && cast.desc.equals(wrapper)
                && cast.getNext() instanceof MethodInsnNode unbox && unbox.owner.equals(wrapper) && unbox.name.endsWith("Value")) {
            method.instructions.remove(unbox);
            method.instructions.remove(cast);
            return true;
        }
        return false;
    }

    private void call(ClassNode node, MethodNode method, InvokeDynamicInsnNode indy, Map<Integer, Object> keys) throws Throwable {
        Type site = Type.getMethodType(indy.desc);
        MethodType siteType = MethodType.fromMethodDescriptorString(indy.desc, sandbox);
        LookupRecorder.Resolved target = null;
        try {
            CallSite callSite = (CallSite) sandbox.bootstrap(node, indy.bsm, indy.name, siteType, indy.bsmArgs);
            if (callSite instanceof ConstantCallSite && siteType.equals(MethodType.methodType(String.class))) {
                method.instructions.set(indy, new LdcInsnNode((String) callSite.dynamicInvoker().invokeExact()));
                constants++;
                return;
            }
            if (!(callSite instanceof MutableCallSite)) {
                throw new UnsupportedOperationException("Unsupported call site " + indy.desc);
            }
            List<Object> defaults = new ArrayList<>();
            for (Class<?> parameter : siteType.parameterArray()) {
                defaults.add(parameter.isPrimitive() ? java.lang.reflect.Array.get(java.lang.reflect.Array.newInstance(parameter, 1), 0) : null);
            }
            if (!defaults.isEmpty() && site.getArgumentTypes()[defaults.size() - 1] == Type.INT_TYPE
                    && indy.getPrevious() instanceof VarInsnNode load && load.getOpcode() == ILOAD && keys.get(load.var) instanceof Integer key) {
                defaults.set(defaults.size() - 1, key);
            }
            LookupRecorder.armed = true;
            callSite.dynamicInvoker().invokeWithArguments(defaults);
        } catch (Throwable t) {
            for (Throwable cause = t; cause != null && target == null; cause = cause.getCause()) {
                if (cause instanceof LookupRecorder.Resolved resolved) {
                    target = resolved;
                }
            }
            if (target == null) {
                throw t;
            }
        } finally {
            LookupRecorder.armed = false;
        }
        if (target == null) {
            throw new IllegalStateException("Call site never looked up a member");
        }
        emit(method, indy, site, target);
        calls++;
    }

    private void emit(MethodNode method, InvokeDynamicInsnNode indy, Type site, LookupRecorder.Resolved target) {
        String owner = Type.getInternalName(target.owner);
        boolean field = target.opcode >= GETSTATIC && target.opcode <= PUTFIELD;
        Type type = Type.getMethodType(target.type.toMethodDescriptorString());
        List<Type> expected = new ArrayList<>(Arrays.asList(type.getArgumentTypes()));
        if (target.opcode != INVOKESTATIC && target.opcode != GETSTATIC && target.opcode != PUTSTATIC) {
            expected.add(0, Type.getObjectType(owner));
        }
        Type[] actual = site.getArgumentTypes();
        InsnList list = new InsnList();
        if (actual.length == expected.size() + 1 && actual[expected.size()] == Type.INT_TYPE) {
            AbstractInsnNode pushed = indy.getPrevious();
            if (pushed instanceof LdcInsnNode || pushed instanceof VarInsnNode load && load.getOpcode() == ILOAD) {
                method.instructions.remove(pushed);
            } else {
                list.add(new InsnNode(POP));
            }
            actual = Arrays.copyOf(actual, expected.size());
        }
        if (actual.length != expected.size()) {
            throw new UnsupportedOperationException("Argument count differs for " + owner + "." + target.name);
        }
        if (!Arrays.asList(actual).equals(expected)) {
            int[] slots = new int[actual.length];
            for (int i = 0; i < actual.length; i++) {
                slots[i] = method.maxLocals;
                method.maxLocals += actual[i].getSize();
            }
            for (int i = actual.length - 1; i >= 0; i--) {
                list.add(new VarInsnNode(actual[i].getOpcode(ISTORE), slots[i]));
            }
            for (int i = 0; i < actual.length; i++) {
                list.add(new VarInsnNode(actual[i].getOpcode(ILOAD), slots[i]));
                convert(list, actual[i], expected.get(i));
            }
        }
        if (field) {
            String desc = (target.opcode == GETFIELD || target.opcode == GETSTATIC
                    ? type.getReturnType() : type.getArgumentTypes()[0]).getDescriptor();
            list.add(new FieldInsnNode(target.opcode, owner, target.name, desc));
        } else {
            list.add(new MethodInsnNode(target.opcode, owner, target.name, type.getDescriptor(), target.owner.isInterface()));
        }
        convert(list, type.getReturnType(), site.getReturnType());
        widen(owner, target.name, field);
        method.instructions.insert(indy, list);
        method.instructions.remove(indy);
    }

    private void convert(InsnList list, Type from, Type to) {
        if (from.equals(to)) {
            return;
        }
        boolean fromReference = from.getSort() >= Type.ARRAY;
        boolean toReference = to.getSort() >= Type.ARRAY;
        if (to.getSort() == Type.VOID) {
            if (from.getSort() != Type.VOID) {
                list.add(new InsnNode(from.getSize() == 2 ? POP2 : POP));
            }
        } else if (from.getSort() == Type.VOID) {
            list.add(new InsnNode(toReference ? ACONST_NULL : to.getSize() == 2 ? LCONST_0 : ICONST_0));
        } else if (fromReference && toReference) {
            if (!to.getInternalName().equals("java/lang/Object")) {
                list.add(new TypeInsnNode(CHECKCAST, to.getInternalName()));
            }
        } else if (toReference) {
            list.add(box(from));
        } else if (fromReference) {
            String wrapper = box(to).owner;
            list.add(new TypeInsnNode(CHECKCAST, wrapper));
            list.add(new MethodInsnNode(INVOKEVIRTUAL, wrapper, to.getClassName() + "Value", "()" + to.getDescriptor(), false));
        } else {
            int opcode = from.getOpcode(IRETURN) == IRETURN
                    ? to.getSort() == Type.LONG ? I2L : to.getSort() == Type.FLOAT ? I2F : to.getSort() == Type.DOUBLE ? I2D : NOP
                    : from.getSort() == Type.LONG ? to.getSort() == Type.FLOAT ? L2F : to.getSort() == Type.DOUBLE ? L2D : L2I
                    : from.getSort() == Type.FLOAT && to.getSort() == Type.DOUBLE ? F2D : NOP;
            if (opcode != NOP) {
                list.add(new InsnNode(opcode));
            }
        }
    }

    private static MethodInsnNode box(Type primitive) {
        String wrapper = Type.getInternalName(MethodType.methodType(primitive(primitive)).wrap().returnType());
        return new MethodInsnNode(INVOKESTATIC, wrapper, "valueOf", "(" + primitive.getDescriptor() + ")L" + wrapper + ";", false);
    }

    private static Class<?> primitive(Type type) {
        String desc = type.getDescriptor();
        if (desc.startsWith("Ljava/lang/")) {
            try {
                return MethodType.methodType(Class.forName(type.getClassName())).unwrap().returnType();
            } catch (ClassNotFoundException e) {
                throw new IllegalArgumentException(desc, e);
            }
        }
        return MethodType.fromMethodDescriptorString("()" + desc, null).returnType();
    }

    private void widen(String owner, String name, boolean field) {
        ClassNode node = classes.get(owner);
        if (node == null) {
            return;
        }
        if (field) {
            node.fields.stream().filter(f -> f.name.equals(name)).forEach(f -> f.access = f.access & ~(ACC_PRIVATE | ACC_PROTECTED | ACC_FINAL) | ACC_PUBLIC);
        } else {
            node.methods.stream().filter(m -> m.name.equals(name) && !name.startsWith("<") && Modifier.isPrivate(m.access))
                    .forEach(m -> m.access = m.access & ~ACC_PRIVATE | ACC_PUBLIC);
        }
    }

    private void removeUnused() {
        int removed = 0;
        boolean again = true;
        while (again) {
            again = false;
            Set<String> used = new HashSet<>();
            classNodes().forEach(node -> node.methods.forEach(method -> method.instructions.forEach(insn -> {
                if (insn instanceof MethodInsnNode call && !(call.owner.equals(node.name) && call.name.equals(method.name) && call.desc.equals(method.desc))) {
                    used.add(call.owner + "." + call.name + call.desc);
                } else if (insn instanceof InvokeDynamicInsnNode indy) {
                    use(used, indy.bsm);
                    for (Object arg : indy.bsmArgs) {
                        use(used, arg);
                    }
                } else if (insn instanceof LdcInsnNode ldc) {
                    use(used, ldc.cst);
                }
            })));
            for (ClassNode node : classNodes()) {
                int before = node.methods.size();
                node.methods.removeIf(m -> isMachinery(m.desc) && !used.contains(node.name + "." + m.name + m.desc));
                removed += before - node.methods.size();
                again |= before != node.methods.size();
            }
        }
        logger.info("Removed {} unused bootstrap and decryptor methods", removed);
    }

    private static void use(Set<String> used, Object constant) {
        if (constant instanceof Handle handle) {
            used.add(handle.getOwner() + "." + handle.getName() + handle.getDesc());
        } else if (constant instanceof ConstantDynamic condy) {
            use(used, condy.getBootstrapMethod());
        }
    }

    private static boolean isMachinery(String desc) {
        return desc.startsWith(CONDY) || desc.startsWith(INDY)
                || desc.startsWith("(Ljava/lang/invoke/MutableCallSite;Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/invoke/MethodType;")
                || desc.equals("(Ljava/lang/String;Ljava/lang/ClassLoader;)Ljava/lang/Class;")
                || desc.equals("(Ljava/lang/String;II)Ljava/lang/String;");
    }
}
