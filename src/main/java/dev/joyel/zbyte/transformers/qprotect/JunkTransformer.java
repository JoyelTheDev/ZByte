package dev.joyel.zbyte.transformers.qprotect;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dev.joyel.zbyte.config.TransformerConfig;
import dev.joyel.zbyte.transformers.Transformer;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

public class JunkTransformer extends Transformer<TransformerConfig> {

    private static final String TYPE = "Ljava/lang/ThreadLocal;";

    private int fields;
    private int copies;
    private int stores;

    @Override
    public boolean transform() {
        fields = copies = stores = 0;
        inlineAccessors();
        removeWriteOnlyFields();
        for (ClassNode node : classNodes()) {
            for (MethodNode method : node.methods) {
                propagateCopies(method);
                removeDeadStores(method);
                removeRepeatedCasts(method);
            }
            node.methods.removeIf(m -> m.name.equals("<clinit>") && onlyReturns(m));
        }
        logger.info("Removed {} junk fields, {} copy variables and {} dead stores", fields, copies, stores);
        return fields + copies + stores > 0;
    }

    private static List<AbstractInsnNode> code(MethodNode method) {
        List<AbstractInsnNode> code = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (insn.getOpcode() >= 0) {
                code.add(insn);
            }
        }
        return code;
    }

    private static boolean onlyReturns(MethodNode method) {
        List<AbstractInsnNode> code = code(method);
        return code.size() == 1 && code.get(0).getOpcode() == RETURN;
    }

    private static FieldInsnNode accessor(ClassNode owner, MethodNode method) {
        List<AbstractInsnNode> code = code(method);
        if ((method.access & ACC_STATIC) == 0) {
            return null;
        }
        if (method.desc.equals("()" + TYPE) && code.size() == 2 && code.get(0) instanceof FieldInsnNode get
                && get.getOpcode() == GETSTATIC && get.owner.equals(owner.name) && code.get(1).getOpcode() == ARETURN) {
            return get;
        }
        if (method.desc.equals("(" + TYPE + ")V") && code.size() == 3 && code.get(0).getOpcode() == ALOAD
                && code.get(1) instanceof FieldInsnNode put && put.getOpcode() == PUTSTATIC && put.owner.equals(owner.name)
                && code.get(2).getOpcode() == RETURN) {
            return put;
        }
        return null;
    }

    private void inlineAccessors() {
        Map<String, FieldInsnNode> accessors = new HashMap<>();
        classNodes().forEach(node -> node.methods.forEach(method -> {
            FieldInsnNode field = accessor(node, method);
            if (field != null) {
                accessors.put(node.name + "." + method.name + method.desc, field);
            }
        }));
        accessors.values().forEach(use -> classes.get(use.owner).fields.stream().filter(f -> f.name.equals(use.name) && f.desc.equals(use.desc))
                .forEach(f -> f.access = f.access & ~(ACC_PRIVATE | ACC_PROTECTED | ACC_FINAL) | ACC_PUBLIC));
        classNodes().forEach(node -> node.methods.forEach(method -> {
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof MethodInsnNode call && call.getOpcode() == INVOKESTATIC) {
                    FieldInsnNode field = accessors.get(call.owner + "." + call.name + call.desc);
                    if (field != null) {
                        method.instructions.set(call, new FieldInsnNode(field.getOpcode(), field.owner, field.name, field.desc));
                    }
                }
            }
        }));
        classNodes().forEach(node -> node.methods.removeIf(m -> accessors.containsKey(node.name + "." + m.name + m.desc)));
    }

    private void removeWriteOnlyFields() {
        for (ClassNode node : classNodes()) {
            for (FieldNode field : new ArrayList<>(node.fields)) {
                if (!field.desc.equals(TYPE) || (field.access & ACC_STATIC) == 0) {
                    continue;
                }
                boolean read = classNodes().stream().flatMap(c -> c.methods.stream()).anyMatch(m -> {
                    for (AbstractInsnNode insn : m.instructions) {
                        if (insn instanceof FieldInsnNode use && use.getOpcode() == GETSTATIC && use.owner.equals(node.name)
                                && use.name.equals(field.name) && use.desc.equals(TYPE)) {
                            return true;
                        }
                    }
                    return false;
                });
                if (read) {
                    continue;
                }
                classNodes().forEach(c -> c.methods.forEach(m -> {
                    for (AbstractInsnNode insn : m.instructions.toArray()) {
                        if (insn instanceof FieldInsnNode use && use.getOpcode() == PUTSTATIC && use.owner.equals(node.name)
                                && use.name.equals(field.name) && use.desc.equals(TYPE)) {
                            if (!removeAllocation(m, use)) {
                                m.instructions.set(use, new InsnNode(POP));
                            }
                        }
                    }
                }));
                node.fields.remove(field);
                fields++;
            }
        }
    }

    private static boolean removeAllocation(MethodNode method, AbstractInsnNode use) {
        AbstractInsnNode init = use.getPrevious();
        AbstractInsnNode dup = init == null ? null : init.getPrevious();
        AbstractInsnNode allocation = dup == null ? null : dup.getPrevious();
        if (init instanceof MethodInsnNode call && call.owner.equals("java/lang/ThreadLocal") && call.name.equals("<init>")
                && dup.getOpcode() == DUP && allocation != null && allocation.getOpcode() == NEW) {
            List.of(allocation, dup, init, use).forEach(method.instructions::remove);
            return true;
        }
        return false;
    }

    private void propagateCopies(MethodNode method) {
        boolean loops = false;
        int parameters = (Type.getArgumentsAndReturnSizes(method.desc) >> 2) - ((method.access & ACC_STATIC) == 0 ? 0 : 1);
        Map<Integer, List<VarInsnNode>> writes = new HashMap<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof VarInsnNode var && var.getOpcode() >= ISTORE) {
                writes.computeIfAbsent(var.var, k -> new ArrayList<>()).add(var);
            } else if (insn instanceof IincInsnNode iinc) {
                writes.computeIfAbsent(iinc.var, k -> new ArrayList<>()).addAll(Arrays.asList(null, null));
            } else if (insn instanceof JumpInsnNode jump
                    && method.instructions.indexOf(jump.label) < method.instructions.indexOf(jump)) {
                loops = true;
            }
        }
        for (var entry : writes.entrySet()) {
            if (entry.getValue().size() != 1) {
                continue;
            }
            VarInsnNode store = entry.getValue().get(0);
            if (!method.instructions.contains(store) || !(store.getPrevious() instanceof VarInsnNode load)
                    || load.getOpcode() != store.getOpcode() - (ISTORE - ILOAD) || load.var == store.var) {
                continue;
            }
            int sources = writes.getOrDefault(load.var, List.of()).size();
            if (sources > 1 || sources == 1 && (loops || load.var < parameters)) {
                continue;
            }
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof VarInsnNode use && use.getOpcode() == load.getOpcode() && use.var == store.var) {
                    use.var = load.var;
                }
            }
            method.instructions.remove(load);
            method.instructions.remove(store);
            copies++;
        }
    }

    private void removeDeadStores(MethodNode method) {
        AbstractInsnNode[] code = method.instructions.toArray();
        BitSet[] live = new BitSet[code.length + 1];
        for (int i = 0; i <= code.length; i++) {
            live[i] = new BitSet();
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = code.length - 1; i >= 0; i--) {
                BitSet in = (BitSet) after(method, code, live, i).clone();
                if (code[i] instanceof VarInsnNode var) {
                    if (var.getOpcode() >= ISTORE) {
                        in.clear(var.var);
                    } else {
                        in.set(var.var);
                    }
                } else if (code[i] instanceof IincInsnNode iinc) {
                    in.set(iinc.var);
                }
                for (TryCatchBlockNode block : method.tryCatchBlocks) {
                    if (i >= method.instructions.indexOf(block.start) && i < method.instructions.indexOf(block.end)) {
                        in.or(live[method.instructions.indexOf(block.handler)]);
                    }
                }
                if (!in.equals(live[i])) {
                    live[i] = in;
                    changed = true;
                }
            }
        }
        for (int i = code.length - 1; i >= 0; i--) {
            if (code[i] instanceof VarInsnNode var && var.getOpcode() >= ISTORE && !after(method, code, live, i).get(var.var)
                    && method.tryCatchBlocks.isEmpty()) {
                int opcode = var.getOpcode() == LSTORE || var.getOpcode() == DSTORE ? POP2 : POP;
                method.instructions.set(var, new InsnNode(opcode));
                stores++;
            }
        }
    }

    private static BitSet after(MethodNode method, AbstractInsnNode[] code, BitSet[] live, int i) {
        BitSet out = new BitSet();
        AbstractInsnNode insn = code[i];
        int opcode = insn.getOpcode();
        List<LabelNode> targets = new ArrayList<>();
        if (insn instanceof JumpInsnNode jump) {
            targets.add(jump.label);
        } else if (insn instanceof TableSwitchInsnNode table) {
            targets.add(table.dflt);
            targets.addAll(table.labels);
        } else if (insn instanceof LookupSwitchInsnNode lookup) {
            targets.add(lookup.dflt);
            targets.addAll(lookup.labels);
        }
        targets.forEach(label -> out.or(live[method.instructions.indexOf(label)]));
        if (opcode != GOTO && opcode != TABLESWITCH && opcode != LOOKUPSWITCH && opcode != ATHROW
                && !(opcode >= IRETURN && opcode <= RETURN)) {
            out.or(live[i + 1]);
        }
        return out;
    }

    private static void removeRepeatedCasts(MethodNode method) {
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn instanceof TypeInsnNode cast && cast.getOpcode() == CHECKCAST && cast.getNext() instanceof TypeInsnNode next
                    && next.getOpcode() == CHECKCAST && next.desc.equals(cast.desc)) {
                method.instructions.remove(cast);
            }
        }
    }
}
