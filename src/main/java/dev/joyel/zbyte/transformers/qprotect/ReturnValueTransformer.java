package dev.joyel.zbyte.transformers.qprotect;

import dev.joyel.zbyte.analyzer.ArrayTracker;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import dev.joyel.zbyte.config.TransformerConfig;
import dev.joyel.zbyte.transformers.Transformer;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

public class ReturnValueTransformer extends Transformer<TransformerConfig> {

    private record Slot(String register, int index) {
    }

    private record Access(MethodNode method, Slot slot, Type type, List<AbstractInsnNode> instructions, AbstractInsnNode anchor) {
    }

    private record Member(ClassNode owner, MethodNode method) {
    }

    private Set<String> registers;

    @Override
    public boolean transform() {
        registers = new HashSet<>();
        for (ClassNode node : classNodes()) {
            for (MethodNode method : node.methods) {
                if (method.desc.equals("()[Ljava/lang/Object;") && (method.access & ACC_STATIC) != 0 && usesThreadLocal(method)) {
                    registers.add(node.name + "." + method.name);
                }
            }
        }
        Set<Member> done = new HashSet<>();
        int restored = 0;
        for (ClassNode node : classNodes()) {
            for (MethodNode method : node.methods) {
                if (!method.desc.endsWith(")V") || method.name.startsWith("<") || done.contains(new Member(node, method))) {
                    continue;
                }
                List<Member> family = family(node, method);
                done.addAll(family);
                if (restore(family)) {
                    restored += family.size();
                }
            }
        }
        removeUnusedRegisters();
        logger.info("Restored return values of {} methods", restored);
        return restored > 0;
    }

    private static boolean usesThreadLocal(MethodNode method) {
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode call && call.owner.equals("java/lang/ThreadLocal") && call.name.equals("get")) {
                return true;
            }
        }
        return false;
    }

    private Set<String> ancestors(String name) {
        Set<String> seen = new HashSet<>();
        List<String> queue = new ArrayList<>(List.of(name));
        while (!queue.isEmpty()) {
            String next = queue.remove(queue.size() - 1);
            ClassNode node = classes.get(next);
            if (seen.add(next) && node != null) {
                if (node.superName != null) {
                    queue.add(node.superName);
                }
                queue.addAll(node.interfaces);
            }
        }
        return seen;
    }

    private static MethodNode declared(ClassNode node, String name, String desc) {
        return node.methods.stream().filter(m -> m.name.equals(name) && m.desc.equals(desc)).findFirst().orElse(null);
    }

    private List<Member> family(ClassNode owner, MethodNode method) {
        List<Member> family = new ArrayList<>(List.of(new Member(owner, method)));
        if ((method.access & (ACC_STATIC | ACC_PRIVATE)) != 0) {
            return family;
        }
        boolean grew = true;
        while (grew) {
            grew = false;
            for (ClassNode node : classNodes()) {
                MethodNode other = declared(node, method.name, method.desc);
                if (other == null || (other.access & (ACC_STATIC | ACC_PRIVATE)) != 0 || family.contains(new Member(node, other))) {
                    continue;
                }
                boolean related = classNodes().stream().map(c -> ancestors(c.name))
                        .anyMatch(set -> set.contains(node.name) && family.stream().anyMatch(m -> set.contains(m.owner.name)));
                if (related) {
                    family.add(new Member(node, other));
                    grew = true;
                }
            }
        }
        return family;
    }

    private boolean declaredOutside(List<Member> family) {
        String parameters = family.get(0).method.desc.substring(0, family.get(0).method.desc.indexOf(')') + 1);
        for (Member member : family) {
            for (ClassNode node : classNodes()) {
                if (!ancestors(node.name).contains(member.owner.name)) {
                    continue;
                }
                for (String ancestor : ancestors(node.name)) {
                    if (classes.containsKey(ancestor) || ancestor.equals("java/lang/Object")) {
                        continue;
                    }
                    try {
                        Class<?> external = Class.forName(ancestor.replace('/', '.'), false, ClassLoader.getPlatformClassLoader());
                        for (var candidate : external.getMethods()) {
                            if (candidate.getName().equals(member.method.name) && Type.getMethodDescriptor(candidate).startsWith(parameters)) {
                                return true;
                            }
                        }
                    } catch (ClassNotFoundException e) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean proxied(List<Member> family) {
        boolean proxies = false;
        Set<String> literals = new HashSet<>();
        for (ClassNode node : classNodes()) {
            for (MethodNode method : node.methods) {
                for (AbstractInsnNode insn : method.instructions) {
                    proxies |= insn instanceof MethodInsnNode call && call.owner.equals("java/lang/reflect/Proxy");
                    if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Type type && type.getSort() == Type.OBJECT) {
                        literals.add(type.getInternalName());
                    }
                }
            }
        }
        return proxies && family.stream().anyMatch(m -> (m.owner.access & ACC_INTERFACE) != 0 && (m.method.access & ACC_STATIC) == 0
                && literals.contains(m.owner.name));
    }

    private boolean targets(AbstractInsnNode insn, List<Member> family) {
        String owner;
        String name;
        String desc;
        if (insn instanceof MethodInsnNode call) {
            owner = call.owner;
            name = call.name;
            desc = call.desc;
        } else if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Handle handle) {
            owner = handle.getOwner();
            name = handle.getName();
            desc = handle.getDesc();
        } else if (insn instanceof InvokeDynamicInsnNode indy) {
            for (Object argument : indy.bsmArgs) {
                if (argument instanceof Handle handle && targets(new LdcInsnNode(handle), family)) {
                    return true;
                }
            }
            return false;
        } else {
            return false;
        }
        MethodNode first = family.get(0).method;
        if (!name.equals(first.name) || !desc.equals(first.desc)) {
            return false;
        }
        if ((first.access & (ACC_STATIC | ACC_PRIVATE)) != 0) {
            return owner.equals(family.get(0).owner.name);
        }
        return family.stream().anyMatch(m -> ancestors(owner).contains(m.owner.name) || ancestors(m.owner.name).contains(owner));
    }

    private static AbstractInsnNode step(AbstractInsnNode insn, boolean forward) {
        do {
            insn = forward ? insn.getNext() : insn.getPrevious();
        } while (insn != null && (insn instanceof LineNumberNode || insn instanceof FrameNode));
        return insn;
    }

    private static AbstractInsnNode skipLabels(AbstractInsnNode insn, Set<LabelNode> targets, boolean forward) {
        insn = step(insn, forward);
        while (insn instanceof LabelNode label && !targets.contains(label)) {
            insn = step(insn, forward);
        }
        return insn;
    }

    private String register(AbstractInsnNode insn) {
        return insn instanceof MethodInsnNode call && call.desc.equals("()[Ljava/lang/Object;")
                && registers.contains(call.owner + "." + call.name) ? call.owner + "." + call.name : null;
    }

    private static boolean is(AbstractInsnNode insn, int opcode) {
        return insn != null && insn.getOpcode() == opcode;
    }

    private Access write(MethodNode method, AbstractInsnNode exit, Set<LabelNode> targets) {
        List<AbstractInsnNode> found = new ArrayList<>();
        AbstractInsnNode insn = skipLabels(exit, targets, false);
        for (int opcode : new int[]{AASTORE, POP2, DUP2_X1}) {
            if (!is(insn, opcode)) {
                return null;
            }
            found.add(insn);
            insn = skipLabels(insn, targets, false);
        }
        Integer index = insn == null ? null : ArrayTracker.constant(insn);
        if (index == null) {
            return null;
        }
        found.add(insn);
        insn = skipLabels(insn, targets, false);
        while (is(insn, CHECKCAST)) {
            found.add(insn);
            insn = skipLabels(insn, targets, false);
        }
        String register = insn == null ? null : register(insn);
        if (register == null) {
            return null;
        }
        found.add(insn);
        insn = skipLabels(insn, targets, false);
        Type type = null;
        if (insn instanceof MethodInsnNode box && box.name.equals("valueOf") && box.owner.startsWith("java/lang/")
                && Type.getArgumentTypes(box.desc).length == 1 && Type.getArgumentTypes(box.desc)[0].getSort() < Type.ARRAY) {
            type = Type.getArgumentTypes(box.desc)[0];
            found.add(insn);
        }
        return new Access(method, new Slot(register, index), type, found, exit);
    }

    private Access read(MethodNode method, MethodInsnNode call, Set<LabelNode> targets) {
        List<AbstractInsnNode> found = new ArrayList<>();
        AbstractInsnNode insn = skipLabels(call, targets, true);
        String register = insn == null ? null : register(insn);
        if (register == null) {
            return null;
        }
        found.add(insn);
        insn = skipLabels(insn, targets, true);
        while (is(insn, CHECKCAST)) {
            found.add(insn);
            insn = skipLabels(insn, targets, true);
        }
        Integer index = insn == null ? null : ArrayTracker.constant(insn);
        if (index == null) {
            return null;
        }
        found.add(insn);
        for (int opcode : new int[]{DUP2, AALOAD, DUP_X2, POP, ACONST_NULL, AASTORE}) {
            insn = skipLabels(insn, targets, true);
            if (!is(insn, opcode)) {
                return null;
            }
            found.add(insn);
        }
        insn = skipLabels(insn, targets, true);
        if (!(insn instanceof TypeInsnNode cast) || !is(cast, CHECKCAST)) {
            return new Access(method, new Slot(register, index), Type.getType(Object.class), found, call);
        }
        Type type = Type.getObjectType(cast.desc);
        AbstractInsnNode next = skipLabels(cast, targets, true);
        if (next instanceof MethodInsnNode unbox && unbox.owner.equals(cast.desc) && unbox.name.endsWith("Value")
                && unbox.desc.startsWith("()")) {
            type = Type.getReturnType(unbox.desc);
            found.add(cast);
            found.add(unbox);
        }
        return new Access(method, new Slot(register, index), type, found, call);
    }

    private static Set<LabelNode> jumpTargets(MethodNode method) {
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
        method.tryCatchBlocks.forEach(block -> targets.add(block.handler));
        return targets;
    }

    private boolean skip(List<Member> family, String reason) {
        logger.debug("Keeping {}.{}{}: {}", family.get(0).owner.name, family.get(0).method.name, family.get(0).method.desc, reason);
        return false;
    }

    private boolean restore(List<Member> family) {
        if (declaredOutside(family) || proxied(family)) {
            return skip(family, "overrides a library method or is proxied");
        }
        List<Access> writes = new ArrayList<>();
        List<Access> reads = new ArrayList<>();
        for (Member member : family) {
            Set<LabelNode> targets = jumpTargets(member.method);
            for (AbstractInsnNode insn : member.method.instructions) {
                if (insn.getOpcode() == RETURN) {
                    Access write = write(member.method, insn, targets);
                    if (write == null) {
                        return skip(family, "a return does not store a result");
                    }
                    writes.add(write);
                }
            }
        }
        for (ClassNode node : classNodes()) {
            for (MethodNode method : node.methods) {
                Set<LabelNode> targets = jumpTargets(method);
                for (AbstractInsnNode insn : method.instructions) {
                    if (!targets(insn, family)) {
                        continue;
                    }
                    Access read = insn instanceof MethodInsnNode call ? read(method, call, targets) : null;
                    if (read == null) {
                        return skip(family, "a caller does not read the result, in " + node.name + "." + method.name);
                    }
                    reads.add(read);
                }
            }
        }
        if (writes.isEmpty() || reads.isEmpty()) {
            return skip(family, "no result stored or read");
        }
        Slot slot = writes.get(0).slot;
        Type type = reads.get(0).type;
        if (writes.stream().anyMatch(w -> !w.slot.equals(slot)) || reads.stream().anyMatch(r -> !r.slot.equals(slot) || !r.type.equals(type))) {
            return skip(family, "slots or types differ");
        }
        boolean primitive = type.getSort() < Type.ARRAY;
        if (writes.stream().anyMatch(w -> primitive && w.type != null && !type.equals(w.type))) {
            return skip(family, "stored type differs from read type");
        }
        String old = family.get(0).method.desc;
        String desc = old.substring(0, old.length() - 1) + type.getDescriptor();
        if (family.stream().anyMatch(m -> declared(m.owner, m.method.name, desc) != null)) {
            return skip(family, "new signature already exists");
        }
        for (ClassNode node : classNodes()) {
            for (MethodNode method : node.methods) {
                for (AbstractInsnNode insn : method.instructions) {
                    if (insn instanceof MethodInsnNode call && targets(call, family)) {
                        call.desc = desc;
                    }
                }
            }
        }
        for (Access write : writes) {
            write.instructions.stream()
                    .filter(i -> primitive || write.type == null || i != write.instructions.get(write.instructions.size() - 1))
                    .forEach(write.method.instructions::remove);
            if (primitive && write.type == null) {
                String wrapper = Type.getInternalName(java.lang.invoke.MethodType
                        .fromMethodDescriptorString("()" + type.getDescriptor(), null).wrap().returnType());
                write.method.instructions.insertBefore(write.anchor, new TypeInsnNode(CHECKCAST, wrapper));
                write.method.instructions.insertBefore(write.anchor,
                        new MethodInsnNode(INVOKEVIRTUAL, wrapper, type.getClassName() + "Value", "()" + type.getDescriptor()));
            } else if (!primitive && !type.getInternalName().equals("java/lang/Object")) {
                write.method.instructions.insertBefore(write.anchor, new TypeInsnNode(CHECKCAST, type.getInternalName()));
            }
            write.method.instructions.set(write.anchor, new InsnNode(type.getOpcode(IRETURN)));
        }
        reads.forEach(read -> read.instructions.forEach(read.method.instructions::remove));
        family.forEach(m -> {
            m.method.desc = desc;
            m.method.signature = null;
        });
        return true;
    }

    private void removeUnusedRegisters() {
        Set<String> used = new HashSet<>();
        classNodes().forEach(node -> node.methods.forEach(method -> method.instructions.forEach(insn -> {
            if (register(insn) != null) {
                used.add(register(insn));
            }
        })));
        classNodes().forEach(node -> node.methods.removeIf(m -> m.desc.equals("()[Ljava/lang/Object;")
                && registers.contains(node.name + "." + m.name) && !used.contains(node.name + "." + m.name)));
    }
}
