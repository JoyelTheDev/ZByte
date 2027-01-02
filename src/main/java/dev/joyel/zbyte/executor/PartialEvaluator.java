package dev.joyel.zbyte.executor;

import dev.joyel.zbyte.executor.host.HostClassLoader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

public final class PartialEvaluator implements Opcodes {

    public final Map<Integer, Object> locals = new HashMap<>();
    public final Deque<Object> stack = new ArrayDeque<>();
    private final HostClassLoader sandbox;

    public PartialEvaluator(HostClassLoader sandbox) {
        this.sandbox = sandbox;
    }

    public boolean run(AbstractInsnNode insn, AbstractInsnNode end) {
        try {
            for (int steps = 0; insn != end && steps < 500; steps++) {
                if (insn.getOpcode() == GOTO) {
                    insn = ((JumpInsnNode) insn).label;
                    continue;
                }
                if (insn.getOpcode() >= 0 && !step(insn)) {
                    return false;
                }
                insn = insn.getNext();
            }
            return insn == end;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    private boolean step(AbstractInsnNode insn) throws ReflectiveOperationException {
        int opcode = insn.getOpcode();
        if (opcode >= ICONST_M1 && opcode <= ICONST_5) {
            stack.push(opcode - ICONST_0);
        } else if (insn instanceof IntInsnNode push && (opcode == BIPUSH || opcode == SIPUSH)) {
            stack.push(push.operand);
        } else if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Integer) {
            stack.push(ldc.cst);
        } else if (insn instanceof VarInsnNode var && (opcode == ILOAD || opcode == ALOAD)) {
            stack.push(require(locals.get(var.var)));
        } else if (insn instanceof VarInsnNode var && (opcode == ISTORE || opcode == ASTORE)) {
            locals.put(var.var, stack.pop());
        } else if (opcode == IADD || opcode == ISUB || opcode == IMUL || opcode == IXOR || opcode == IOR || opcode == IAND
                || opcode == ISHL || opcode == ISHR || opcode == IUSHR) {
            int b = (Integer) stack.pop();
            int a = (Integer) stack.pop();
            stack.push(switch (opcode) {
                case IADD -> a + b;
                case ISUB -> a - b;
                case IMUL -> a * b;
                case IXOR -> a ^ b;
                case IOR -> a | b;
                case IAND -> a & b;
                case ISHL -> a << b;
                case ISHR -> a >> b;
                default -> a >>> b;
            });
        } else if (opcode == DUP) {
            stack.push(stack.peek());
        } else if (opcode == DUP_X1) {
            Object top = stack.pop();
            Object below = stack.pop();
            stack.push(top);
            stack.push(below);
            stack.push(top);
        } else if (opcode == SWAP) {
            Object top = stack.pop();
            Object below = stack.pop();
            stack.push(top);
            stack.push(below);
        } else if (opcode == POP) {
            stack.pop();
        } else if (insn instanceof TypeInsnNode type && opcode == ANEWARRAY && type.desc.equals("java/lang/Object")) {
            stack.push(new Object[(Integer) stack.pop()]);
        } else if (opcode == AASTORE) {
            Object value = stack.pop();
            int index = (Integer) stack.pop();
            ((Object[]) stack.pop())[index] = value;
        } else if (opcode == AALOAD) {
            int index = (Integer) stack.pop();
            stack.push(require(((Object[]) stack.pop())[index]));
        } else if (opcode == CHECKCAST) {
            return true;
        } else if (insn instanceof FieldInsnNode field && opcode == GETSTATIC && field.desc.equals("I")) {
            Field target = sandbox.type(Type.getObjectType(field.owner)).getDeclaredField(field.name);
            target.setAccessible(true);
            stack.push(target.getInt(null));
        } else if (insn instanceof MethodInsnNode call && opcode == INVOKESTATIC && call.owner.equals("java/lang/Integer") && call.name.equals("valueOf")
                || insn instanceof MethodInsnNode unbox && unbox.owner.equals("java/lang/Integer") && unbox.name.equals("intValue")) {
            return true;
        } else if (insn instanceof MethodInsnNode call && opcode == INVOKESTATIC && call.desc.equals("()I")) {
            Method target = sandbox.type(Type.getObjectType(call.owner)).getDeclaredMethod(call.name);
            target.setAccessible(true);
            stack.push(target.invoke(null));
        } else {
            return false;
        }
        return true;
    }

    private static Object require(Object value) {
        if (value == null) {
            throw new IllegalStateException("Unknown value");
        }
        return value;
    }
}
