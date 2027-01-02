package dev.joyel.zbyte.transformers.qprotect;

import dev.joyel.zbyte.executor.PartialEvaluator;
import dev.joyel.zbyte.analyzer.ArrayTracker;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.joyel.zbyte.config.TransformerConfig;
import dev.joyel.zbyte.transformers.Transformer;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.Frame;

public class CleanupTransformer extends Transformer<TransformerConfig> {

    private static final String DISPATCHER = "(ILjava/lang/Object;[Ljava/lang/Object;I)Ljava/lang/Object;";
    private static final String PACKED = "([Ljava/lang/Object;)";

    private int folded;
    private int inlined;
    private int unpacked;
    private int arrays;

    @Override
    public boolean transform() {
        folded = inlined = unpacked = arrays = 0;
        forEachMethod(this::simplify);
        forEachMethod(this::inlineDispatchers);
        removeUnusedDispatchers();
        forEachMethod(this::simplify);
        unpackParameters();
        forEachMethod((node, method) -> {
            while (replaceArrays(node, method)) {
                simplify(node, method);
            }
        });
        logger.info("Folded {} constants, inlined {} dispatched calls, unpacked {} methods and {} local arrays",
                folded, inlined, unpacked, arrays);
        return folded + inlined + unpacked + arrays > 0;
    }

    private void forEachMethod(java.util.function.BiConsumer<ClassNode, MethodNode> action) {
        for (ClassNode node : classNodes()) {
            for (MethodNode method : node.methods) {
                if (method.instructions.size() > 0) {
                    action.accept(node, method);
                }
            }
        }
    }

    private Frame<ArrayTracker.Tracked>[] analyze(ClassNode node, MethodNode method, ArrayTracker tracker) {
        try {
            return new Analyzer<>(tracker).analyze(node.name, method);
        } catch (AnalyzerException e) {
            logger.debug("Cannot analyze {}.{}{}", node.name, method.name, method.desc, e);
            return null;
        }
    }

    private void simplify(ClassNode node, MethodNode method) {
        boolean changed = true;
        while (changed) {
            changed = false;
            Set<LabelNode> targets = targets(method);
            Set<Integer> loaded = new HashSet<>();
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof VarInsnNode var && var.getOpcode() <= ALOAD) {
                    loaded.add(var.var);
                } else if (insn instanceof IincInsnNode iinc) {
                    loaded.add(iinc.var);
                }
            }
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (method.instructions.contains(insn)) {
                    changed |= step(method, insn, targets, loaded);
                }
            }
        }
    }

    private boolean step(MethodNode method, AbstractInsnNode insn, Set<LabelNode> targets, Set<Integer> loaded) {
        InsnList code = method.instructions;
        int opcode = insn.getOpcode();
        if (insn instanceof VarInsnNode var && opcode >= ISTORE && !loaded.contains(var.var)) {
            code.set(insn, new InsnNode(opcode == LSTORE || opcode == DSTORE ? POP2 : POP));
            return true;
        }
        AbstractInsnNode next = next(insn, targets);
        if (next == null) {
            return false;
        }
        if (insn instanceof JumpInsnNode jump && opcode >= IFEQ && opcode <= IFLE) {
            for (AbstractInsnNode after = insn.getNext(); after != null && after.getOpcode() < 0; after = after.getNext()) {
                if (after == jump.label) {
                    code.set(insn, new InsnNode(POP));
                    return true;
                }
            }
        }
        AbstractInsnNode third = next(next, targets);
        Integer first = ArrayTracker.constant(insn);
        Integer second = ArrayTracker.constant(next);
        if (first != null && second != null && third != null) {
            Integer result = switch (third.getOpcode()) {
                case IADD -> first + second;
                case ISUB -> first - second;
                case IMUL -> first * second;
                case IXOR -> first ^ second;
                case IOR -> first | second;
                case IAND -> first & second;
                case ISHL -> first << second;
                case ISHR -> first >> second;
                case IUSHR -> first >>> second;
                default -> null;
            };
            if (result != null) {
                code.remove(next);
                code.remove(third);
                code.set(insn, new LdcInsnNode(result));
                folded++;
                return true;
            }
        }
        if (pure(insn, 1) && pure(next, 1) && third != null && third.getOpcode() == SWAP) {
            code.remove(next);
            code.insertBefore(insn, next);
            code.remove(third);
            return true;
        }
        if (third != null && pure(insn, 1) && opcode != DUP) {
            if (next.getOpcode() == SWAP && third instanceof VarInsnNode store && third.getOpcode() >= ISTORE
                    && !(insn instanceof VarInsnNode load && load.var == store.var)) {
                code.remove(next);
                code.remove(insn);
                code.insert(third, insn);
                return true;
            }
            AbstractInsnNode fourth = next(third, targets);
            if (pure(next, 1) && next.getOpcode() != DUP && third.getOpcode() >= ISTORE && third.getOpcode() <= ASTORE
                    && third.getOpcode() != LSTORE && third.getOpcode() != DSTORE && fourth != null && fourth.getOpcode() == POP) {
                code.remove(insn);
                code.remove(fourth);
                return true;
            }
        }
        if (next.getOpcode() == POP) {
            if (pure(insn, 1)) {
                code.remove(insn);
                code.remove(next);
                return true;
            }
            if (opcode == IADD || opcode == ISUB || opcode == IMUL || opcode == IXOR || opcode == IOR || opcode == IAND
                    || opcode == ISHL || opcode == ISHR || opcode == IUSHR) {
                code.set(insn, new InsnNode(POP));
                return true;
            }
            if (opcode == L2I) {
                code.remove(insn);
                code.set(next, new InsnNode(POP2));
                return true;
            }
            if (insn instanceof TypeInsnNode type && (opcode == CHECKCAST || opcode == ANEWARRAY && constantLength(insn))) {
                code.remove(type);
                return true;
            }
        }
        if (next.getOpcode() == POP && insn instanceof MethodInsnNode call && call.owner.equals("java/lang/System")
                && call.name.equals("identityHashCode")) {
            code.remove(insn);
            return true;
        }
        if (next.getOpcode() == POP && opcode == NEWARRAY && constantLength(insn)) {
            code.remove(insn);
            return true;
        }
        if (next.getOpcode() == POP2 && (pure(insn, 2) || insn instanceof MethodInsnNode call && call.owner.equals("java/lang/System")
                && call.name.equals("nanoTime"))) {
            code.remove(insn);
            code.remove(next);
            return true;
        }
        return false;
    }

    private static boolean constantLength(AbstractInsnNode allocation) {
        AbstractInsnNode size = allocation.getPrevious();
        return size != null && ArrayTracker.constant(size) != null && ArrayTracker.constant(size) >= 0;
    }

    private static boolean pure(AbstractInsnNode insn, int size) {
        int opcode = insn.getOpcode();
        if (size == 2) {
            return opcode == LLOAD || opcode == DLOAD || opcode == LCONST_0 || opcode == LCONST_1
                    || insn instanceof LdcInsnNode ldc && (ldc.cst instanceof Long || ldc.cst instanceof Double);
        }
        return opcode == ILOAD || opcode == FLOAD || opcode == ALOAD || opcode == ACONST_NULL || opcode == DUP
                || ArrayTracker.constant(insn) != null || insn instanceof LdcInsnNode ldc && ldc.cst instanceof String;
    }

    private static AbstractInsnNode next(AbstractInsnNode insn, Set<LabelNode> targets) {
        for (AbstractInsnNode next = insn.getNext(); next != null; next = next.getNext()) {
            if (next instanceof LabelNode label && targets.contains(label)) {
                return null;
            }
            if (next.getOpcode() >= 0) {
                return next;
            }
        }
        return null;
    }

    private static Set<LabelNode> targets(MethodNode method) {
        Set<LabelNode> targets = new HashSet<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof JumpInsnNode jump) {
                targets.add(jump.label);
            } else if (insn instanceof TableSwitchInsnNode table) {
                targets.add(table.dflt);
                targets.addAll(table.labels);
            } else if (insn instanceof LookupSwitchInsnNode lookup) {
                targets.add(lookup.dflt);
                targets.addAll(lookup.labels);
            }
        }
        method.tryCatchBlocks.forEach(block -> {
            targets.add(block.start);
            targets.add(block.end);
            targets.add(block.handler);
        });
        return targets;
    }

    private MethodNode dispatcher(MethodInsnNode call) {
        ClassNode owner = classes.get(call.owner);
        if (owner == null || call.getOpcode() != INVOKESTATIC || !call.desc.equals(DISPATCHER)) {
            return null;
        }
        return owner.methods.stream().filter(m -> m.name.equals(call.name) && m.desc.equals(call.desc)).findFirst().orElse(null);
    }

    private void inlineDispatchers(ClassNode node, MethodNode method) {
        Frame<ArrayTracker.Tracked>[] frames = analyze(node, method, new ArrayTracker());
        if (frames == null) {
            return;
        }
        AbstractInsnNode[] instructions = method.instructions.toArray();
        for (int i = 0; i < instructions.length; i++) {
            if (frames[i] == null || !(instructions[i] instanceof MethodInsnNode call)) {
                continue;
            }
            MethodNode target = dispatcher(call);
            if (target == null || target == method) {
                continue;
            }
            int top = frames[i].getStackSize();
            Integer selector = frames[i].getStack(top - 4).constant();
            Integer salt = frames[i].getStack(top - 1).constant();
            if (selector == null || salt == null) {
                continue;
            }
            int base = method.maxLocals;
            InsnList body = body(target, selector, salt, base);
            if (body == null) {
                continue;
            }
            InsnList list = new InsnList();
            list.add(new VarInsnNode(ISTORE, base + 3));
            list.add(new VarInsnNode(ASTORE, base + 2));
            list.add(new VarInsnNode(ASTORE, base + 1));
            list.add(new VarInsnNode(ISTORE, base));
            list.add(body);
            method.maxLocals = base + target.maxLocals;
            method.maxStack += target.maxStack;
            method.instructions.insert(call, list);
            method.instructions.remove(call);
            inlined++;
        }
    }

    private InsnList body(MethodNode dispatcher, int selector, int salt, int base) {
        AbstractInsnNode choice = null;
        for (AbstractInsnNode insn : dispatcher.instructions) {
            if (insn instanceof TableSwitchInsnNode || insn instanceof LookupSwitchInsnNode) {
                choice = insn;
                break;
            }
        }
        if (choice == null) {
            return null;
        }
        PartialEvaluator evaluator = new PartialEvaluator(null);
        evaluator.locals.put(0, selector);
        evaluator.locals.put(3, salt);
        if (!evaluator.run(dispatcher.instructions.getFirst(), choice) || evaluator.stack.size() != 1) {
            return null;
        }
        int key = (Integer) evaluator.stack.pop();
        LabelNode entry;
        if (choice instanceof TableSwitchInsnNode table) {
            if (key < table.min || key > table.max) {
                return null;
            }
            entry = table.labels.get(key - table.min);
        } else {
            LookupSwitchInsnNode lookup = (LookupSwitchInsnNode) choice;
            int index = lookup.keys.indexOf(key);
            if (index < 0) {
                return null;
            }
            entry = lookup.labels.get(index);
        }
        InsnList body = new InsnList();
        AbstractInsnNode insn = entry;
        for (int steps = 0; insn != null && steps < 200; steps++) {
            if (insn.getOpcode() == ARETURN) {
                return body;
            }
            if (insn.getOpcode() == GOTO) {
                insn = ((JumpInsnNode) insn).label;
                continue;
            }
            if (insn instanceof JumpInsnNode || insn instanceof TableSwitchInsnNode || insn instanceof LookupSwitchInsnNode
                    || insn.getOpcode() == ATHROW || insn.getOpcode() >= IRETURN && insn.getOpcode() <= RETURN) {
                return null;
            }
            if (insn.getOpcode() >= 0) {
                AbstractInsnNode copy = insn.clone(Map.of());
                if (copy instanceof VarInsnNode var) {
                    var.var += base;
                } else if (copy instanceof IincInsnNode iinc) {
                    iinc.var += base;
                }
                body.add(copy);
            }
            insn = insn.getNext();
        }
        return null;
    }

    private Set<String> references() {
        Set<String> used = new HashSet<>();
        forEachMethod((node, method) -> method.instructions.forEach(insn -> {
            if (insn instanceof MethodInsnNode call && !(call.owner.equals(node.name) && call.name.equals(method.name) && call.desc.equals(method.desc))) {
                used.add(call.owner + "." + call.name + call.desc);
            } else if (insn instanceof InvokeDynamicInsnNode indy) {
                for (Object argument : indy.bsmArgs) {
                    if (argument instanceof Handle handle) {
                        used.add(handle.getOwner() + "." + handle.getName() + handle.getDesc());
                    }
                }
            } else if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Handle handle) {
                used.add(handle.getOwner() + "." + handle.getName() + handle.getDesc());
            }
        }));
        return used;
    }

    private void removeUnusedDispatchers() {
        Set<String> used = references();
        classNodes().forEach(node -> node.methods.removeIf(m -> m.desc.equals(DISPATCHER) && !used.contains(node.name + "." + m.name + m.desc)));
    }

    private record Site(MethodNode method, MethodInsnNode call, Integer length) {
    }

    private void unpackParameters() {
        Map<String, List<Site>> sites = new HashMap<>();
        forEachMethod((node, method) -> {
            Frame<ArrayTracker.Tracked>[] frames = analyze(node, method, new ArrayTracker());
            AbstractInsnNode[] instructions = method.instructions.toArray();
            for (int i = 0; i < instructions.length; i++) {
                if (instructions[i] instanceof MethodInsnNode call && call.desc.startsWith(PACKED)) {
                    Integer length = null;
                    if (frames != null && frames[i] != null) {
                        ArrayTracker.Tracked argument = frames[i].getStack(frames[i].getStackSize() - 1);
                        length = argument.exact() ? argument.constant() : null;
                    }
                    sites.computeIfAbsent(call.owner + "." + call.name + call.desc, k -> new ArrayList<>()).add(new Site(method, call, length));
                }
            }
        });
        for (ClassNode node : classNodes()) {
            for (MethodNode method : node.methods) {
                List<Site> calls = sites.get(node.name + "." + method.name + method.desc);
                if (calls == null || (method.access & ACC_STATIC) == 0 || !method.desc.startsWith(PACKED)
                        || calls.stream().anyMatch(s -> s.length == null || !s.length.equals(calls.get(0).length)
                        || s.call.getOpcode() != INVOKESTATIC)) {
                    continue;
                }
                int length = calls.get(0).length;
                String desc = "(" + "Ljava/lang/Object;".repeat(length) + ")" + Type.getReturnType(method.desc).getDescriptor();
                if (length > 200 || node.methods.stream().anyMatch(m -> m.name.equals(method.name) && m.desc.equals(desc))) {
                    continue;
                }
                rewrite(method, length, desc);
                calls.forEach(site -> rewrite(site, length, desc));
                unpacked++;
            }
        }
    }

    private void rewrite(MethodNode method, int length, String desc) {
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof VarInsnNode var) {
                var.var += length;
            } else if (insn instanceof IincInsnNode iinc) {
                iinc.var += length;
            }
        }
        InsnList prologue = new InsnList();
        prologue.add(new LdcInsnNode(length));
        prologue.add(new TypeInsnNode(ANEWARRAY, "java/lang/Object"));
        for (int i = 0; i < length; i++) {
            prologue.add(new InsnNode(DUP));
            prologue.add(new LdcInsnNode(i));
            prologue.add(new VarInsnNode(ALOAD, i));
            prologue.add(new InsnNode(AASTORE));
        }
        prologue.add(new VarInsnNode(ASTORE, length));
        method.instructions.insert(prologue);
        method.maxLocals = Math.max(method.maxLocals + length, length + 1);
        method.maxStack = Math.max(method.maxStack, 4);
        method.desc = desc;
        method.signature = null;
        method.parameters = null;
        method.localVariables = null;
        method.visibleParameterAnnotations = null;
        method.invisibleParameterAnnotations = null;
    }

    private void rewrite(Site site, int length, String desc) {
        int temporary = site.method.maxLocals++;
        InsnList list = new InsnList();
        list.add(new VarInsnNode(ASTORE, temporary));
        for (int i = 0; i < length; i++) {
            list.add(new VarInsnNode(ALOAD, temporary));
            list.add(new LdcInsnNode(i));
            list.add(new InsnNode(AALOAD));
        }
        site.method.instructions.insertBefore(site.call, list);
        site.method.maxStack += length + 2;
        site.call.desc = desc;
    }

    private boolean replaceArrays(ClassNode node, MethodNode method) {
        ArrayTracker tracker = new ArrayTracker();
        Frame<ArrayTracker.Tracked>[] frames = analyze(node, method, tracker);
        if (frames == null) {
            return false;
        }
        AbstractInsnNode[] instructions = method.instructions.toArray();
        Map<AbstractInsnNode, Integer> slots = new HashMap<>();
        for (int i = 0; i < instructions.length; i++) {
            AbstractInsnNode insn = instructions[i];
            int opcode = insn.getOpcode();
            if (frames[i] == null || opcode != AALOAD && opcode != AASTORE) {
                continue;
            }
            int depth = opcode == AALOAD ? 2 : 3;
            ArrayTracker.Tracked array = frames[i].getStack(frames[i].getStackSize() - depth);
            ArrayTracker.Tracked index = frames[i].getStack(frames[i].getStackSize() - depth + 1);
            if (!array.exact() || array.arrays().size() != 1) {
                continue;
            }
            AbstractInsnNode allocation = array.arrays().iterator().next();
            if (tracker.escaped.contains(allocation)) {
                continue;
            }
            int base = slots.computeIfAbsent(allocation, k -> {
                int first = method.maxLocals;
                method.maxLocals += array.constant();
                return first;
            });
            InsnList list = new InsnList();
            if (opcode == AALOAD) {
                list.add(new InsnNode(POP));
                list.add(new InsnNode(POP));
                list.add(new VarInsnNode(ALOAD, base + index.constant()));
            } else {
                list.add(new VarInsnNode(ASTORE, base + index.constant()));
                list.add(new InsnNode(POP));
                list.add(new InsnNode(POP));
            }
            method.instructions.insert(insn, list);
            method.instructions.remove(insn);
        }
        slots.forEach((allocation, base) -> {
            InsnList initial = new InsnList();
            int length = ArrayTracker.constant(allocation.getPrevious()) == null ? 0 : ArrayTracker.constant(allocation.getPrevious());
            for (int i = 0; i < length; i++) {
                initial.add(new InsnNode(ACONST_NULL));
                initial.add(new VarInsnNode(ASTORE, base + i));
            }
            method.instructions.insertBefore(allocation.getPrevious(), initial);
        });
        arrays += slots.size();
        method.maxStack += 2;
        return !slots.isEmpty();
    }
}
