package dev.joyel.zbyte.executor.insn.handlers;

import static org.objectweb.asm.Opcodes.*;

import dev.joyel.zbyte.executor.Context;
import dev.joyel.zbyte.executor.MethodExecutor;
import dev.joyel.zbyte.executor.defined.types.JavaClass;
import dev.joyel.zbyte.executor.exceptions.ExecutionException;
import dev.joyel.zbyte.executor.exceptions.NoSuchMethodHandlerException;
import dev.joyel.zbyte.executor.insn.ExecutionFrame;
import dev.joyel.zbyte.executor.insn.InsnDispatcher;
import dev.joyel.zbyte.executor.values.*;
import dev.joyel.zbyte.utils.TypeStore;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.BiFunction;

public final class InvokeHandlers {
    private InvokeHandlers() {
    }

    public static void register(InsnDispatcher dispatcher) {
        dispatcher.set(InvokeHandlers::invokeVirtual, INVOKEVIRTUAL);
        dispatcher.set(InvokeHandlers::invokeSpecial, INVOKESPECIAL);
        dispatcher.set(InvokeHandlers::invokeStatic, INVOKESTATIC);
        dispatcher.set(InvokeHandlers::invokeInterface, INVOKEINTERFACE);
        dispatcher.set(InvokeHandlers::invokeDynamic, INVOKEDYNAMIC);
    }

    private static void invokeVirtual(ExecutionFrame f, AbstractInsnNode insn) {
        MethodInsnNode cast = (MethodInsnNode) insn;
        List<JavaValue> args = popArguments(f, cast, false);
        args.add(f.stack.remove(0));
        if (applyCustom(f, insn, args, Type.getReturnType(cast.desc))) {
            return;
        }
        String receiverType = args.get(args.size() - 1).type();
        invokeUpHierarchy(f, cast, args, receiverType, receiverType + " ");
    }

    private static void invokeSpecial(ExecutionFrame f, AbstractInsnNode insn) {
        MethodInsnNode cast = (MethodInsnNode) insn;
        List<JavaValue> args = popArguments(f, cast, false);
        args.add(f.stack.remove(0));
        if (applyCustom(f, insn, args, Type.getReturnType(cast.desc))) {
            return;
        }
        invokeUpHierarchy(f, cast, args, cast.owner, "");
    }

    private static void invokeStatic(ExecutionFrame f, AbstractInsnNode insn) {
        MethodInsnNode cast = (MethodInsnNode) insn;
        Type type = Type.getReturnType(cast.desc);
        List<JavaValue> args = popArguments(f, cast, true);
        if (applyCustom(f, insn, args, type)) {
            return;
        }
        Context context = f.context;
        if (context.provider.canInvokeMethod(cast.owner, cast.name, cast.desc, null, args, context)) {
            Object provided = context.provider.invokeMethod(cast.owner, cast.name, cast.desc, null, args, context);
            pushReturned(f.stack, type, provided);
        } else {
            throw new NoSuchMethodHandlerException("Could not find invoker for " + cast.owner + " " + cast.name + cast.desc).setThrownFromInvoke(true);
        }
    }

    private static void invokeInterface(ExecutionFrame f, AbstractInsnNode insn) {
        MethodInsnNode cast = (MethodInsnNode) insn;
        Type type = Type.getReturnType(cast.desc);
        List<JavaValue> args = popArguments(f, cast, false);
        args.add(f.stack.remove(0));
        if (applyCustom(f, insn, args, type)) {
            return;
        }
        Context context = f.context;
        JavaValue receiver = args.get(args.size() - 1);
        List<JavaValue> params = args.subList(0, args.size() - 1);
        if (context.provider.canInvokeMethod(receiver.type(), cast.name, cast.desc, receiver, params, context)) {
            Object provided = context.provider.invokeMethod(receiver.type(), cast.name, cast.desc, receiver, params, context);
            pushReturned(f.stack, type, provided);
        } else if (context.provider.canInvokeMethod(cast.owner, cast.name, cast.desc, receiver, params, context)) {
            Object provided = context.provider.invokeMethod(cast.owner, cast.name, cast.desc, receiver, params, context);
            pushReturned(f.stack, type, provided);
        } else {
            throw new NoSuchMethodHandlerException("Could not find invoker for " + receiver.type() + " " + cast.owner + " " + cast.name + cast.desc).setThrownFromInvoke(true);
        }
    }

    private static void invokeDynamic(ExecutionFrame f, AbstractInsnNode insn) {
        Context context = f.context;
        InvokeDynamicInsnNode cast = (InvokeDynamicInsnNode) insn;
        Type[] dynamicArgTypes = Type.getArgumentTypes(cast.desc);
        if (context.customMethodFunc.containsKey(insn)) {
            List<JavaValue> args = new ArrayList<>();
            args.add(new JavaObject(null, "java/lang/invoke/MethodHandles$Lookup"));
            args.add(JavaValue.valueOf(cast.name));
            args.add(new JavaObject(cast.desc, "java/lang/invoke/MethodType"));
            Type[] argumentTypes = Type.getArgumentTypes(cast.bsm.getDesc());
            for (int i = 0; i < cast.bsmArgs.length; i++) {
                Type declared = i + 3 < argumentTypes.length
                        ? argumentTypes[i + 3]
                        : (argumentTypes.length > 0 ? argumentTypes[argumentTypes.length - 1] : Type.getType(Object.class));
                args.add(bootstrapArgument(context, cast.bsmArgs[i], declared));
            }
            args.addAll(popArguments(f.stack, dynamicArgTypes, null));
            applyCustom(f, insn, args, Type.getReturnType(cast.desc));
            return;
        }
        if (cast.bsm != null && "java/lang/invoke/StringConcatFactory".equals(cast.bsm.getOwner())) {
            String result = evaluateStringConcat(f, cast, dynamicArgTypes);
            f.stack.add(0, new JavaObject(result, "java/lang/String"));
            return;
        }
        throw new ExecutionException(new UnsupportedOperationException());
    }

    private static String evaluateStringConcat(ExecutionFrame f, InvokeDynamicInsnNode cast, Type[] dynamicArgTypes) {
        String bsmName = cast.bsm.getName();
        if (!"makeConcat".equals(bsmName) && !"makeConcatWithConstants".equals(bsmName)) {
            throw new ExecutionException(new UnsupportedOperationException());
        }
        List<JavaValue> pulled = popArguments(f.stack, dynamicArgTypes, null);
        if ("makeConcat".equals(bsmName)) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < pulled.size(); i++) {
                sb.append(formatConcatArg(pulled.get(i), dynamicArgTypes[i]));
            }
            return sb.toString();
        }
        if (cast.bsmArgs == null || cast.bsmArgs.length == 0 || !(cast.bsmArgs[0] instanceof String)) {
            throw new ExecutionException("Expected String recipe for StringConcatFactory.makeConcatWithConstants");
        }
        String recipe = (String) cast.bsmArgs[0];
        StringBuilder sb = new StringBuilder();
        int argIdx = 0;
        int constIdx = 1;
        for (int i = 0; i < recipe.length(); i++) {
            char ch = recipe.charAt(i);
            if (ch == '\1') {
                if (argIdx >= pulled.size()) {
                    throw new ExecutionException("StringConcatFactory recipe argument index out of bounds: " + argIdx);
                }
                sb.append(formatConcatArg(pulled.get(argIdx), dynamicArgTypes[argIdx]));
                argIdx++;
            } else if (ch == '\2') {
                if (constIdx >= cast.bsmArgs.length) {
                    throw new ExecutionException("StringConcatFactory recipe constant index out of bounds: " + constIdx);
                }
                Object constant = cast.bsmArgs[constIdx++];
                if (constant instanceof ConstantDynamic) {
                    constant = MethodExecutor.value(ConstantHandlers.resolveConstantDynamicValue(f.context, (ConstantDynamic) constant));
                }
                sb.append(constant);
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static String formatConcatArg(JavaValue value, Type type) {
        switch (type.getSort()) {
            case Type.BOOLEAN:
                return Boolean.toString(value instanceof JavaBoolean ? value.booleanValue() : value.intValue() != 0);
            case Type.CHAR:
                return Character.toString(value instanceof JavaCharacter
                        ? ((JavaCharacter) value).charValue()
                        : (char) value.intValue());
            case Type.BYTE:
                return Byte.toString(value instanceof JavaByte
                        ? ((JavaByte) value).byteValue()
                        : (byte) value.intValue());
            case Type.SHORT:
                return Short.toString(value instanceof JavaShort
                        ? ((JavaShort) value).shortValue()
                        : (short) value.intValue());
            case Type.INT:
                return Integer.toString(value.intValue());
            case Type.LONG:
                return Long.toString(value.longValue());
            case Type.FLOAT:
                return Float.toString(value.floatValue());
            case Type.DOUBLE:
                return Double.toString(value.doubleValue());
            default:
                return String.valueOf(value.value());
        }
    }

    static JavaValue bootstrapArgument(Context context, Object arg, Type declared) {
        if (arg instanceof ConstantDynamic) {
            JavaValue resolved = ConstantHandlers.resolveConstantDynamicValue(context, (ConstantDynamic) arg);
            if ((declared.getSort() == Type.OBJECT || declared.getSort() == Type.ARRAY)
                    && (resolved instanceof JavaObject || resolved instanceof JavaArray)) {
                return resolved;
            }
            arg = MethodExecutor.value(resolved);
        }
        if (arg == null) {
            return JavaValue.valueOf(null);
        }
        if (arg instanceof Type) {
            return ConstantHandlers.constantTypeValue(context, (Type) arg);
        }
        if (arg instanceof Handle) {
            return JavaValue.valueOf(ConstantHandlers.toJavaHandle((Handle) arg));
        }
        switch (declared.getSort()) {
            case Type.BOOLEAN:
                return new JavaBoolean(arg instanceof Boolean ? (Boolean) arg : ((Number) arg).intValue() != 0);
            case Type.CHAR:
                return new JavaCharacter(arg instanceof Character ? (Character) arg : (char) ((Number) arg).intValue());
            case Type.BYTE:
                return new JavaByte(((Number) arg).byteValue());
            case Type.SHORT:
                return new JavaShort(((Number) arg).shortValue());
            case Type.INT:
                return new JavaInteger(((Number) arg).intValue());
            case Type.FLOAT:
                return new JavaFloat(((Number) arg).floatValue());
            case Type.LONG:
                return new JavaLong(((Number) arg).longValue());
            case Type.DOUBLE:
                return new JavaDouble(((Number) arg).doubleValue());
            default:
                return JavaValue.valueOf(arg);
        }
    }

    private static List<JavaValue> popArguments(ExecutionFrame f, MethodInsnNode cast, boolean detailed) {
        String detail = detailed
                ? " while invoking " + cast.owner + " " + cast.name + " " + cast.desc
                : null;
        return popArguments(f.stack, Type.getArgumentTypes(cast.desc), detail);
    }

    private static List<JavaValue> popArguments(List<JavaValue> stack, Type[] argumentTypes, String errorDetail) {
        List<JavaValue> args = new ArrayList<>();
        List<Type> reversed = new ArrayList<>(Arrays.asList(argumentTypes));
        Collections.reverse(reversed);
        for (Type t : reversed) {
            if (t.getSort() == Type.LONG || t.getSort() == Type.DOUBLE) {
                if (!(stack.get(0) instanceof JavaTop)) {
                    if (errorDetail != null) {
                        throw new ExecutionException("Expected JavaTop" + errorDetail + ", but got " + stack.get(0).getClass().getSimpleName());
                    }
                    throw new ExecutionException("Expected JavaTop");
                }
                stack.remove(0);
            }
            args.add(0, stack.remove(0).copy());
        }
        MethodExecutor.convertArgs(args, argumentTypes);
        return args;
    }

    private static boolean applyCustom(ExecutionFrame f, AbstractInsnNode insn, List<JavaValue> args, Type returnType) {
        Context context = f.context;
        if (!context.customMethodFunc.containsKey(insn)) {
            return false;
        }
        BiFunction<List<JavaValue>, Context, JavaValue> custom = context.customMethodFunc.get(insn);
        JavaValue result = custom.apply(args, context);
        if (returnType.getSort() == Type.VOID) {
            return true;
        }
        f.stack.add(0, result);
        if (result instanceof JavaLong || result instanceof JavaDouble) {
            f.stack.add(0, new JavaTop());
        }
        return true;
    }

    private static void invokeUpHierarchy(ExecutionFrame f, MethodInsnNode cast, List<JavaValue> args, String startOwner, String receiverPrefix) {
        Context context = f.context;
        Type type = Type.getReturnType(cast.desc);
        JavaValue receiver = args.get(args.size() - 1);
        List<JavaValue> params = args.subList(0, args.size() - 1);
        String owner = startOwner;
        while (true) {
            try {
                if (context.provider.canInvokeMethod(owner, cast.name, cast.desc, receiver, params, context)) {
                    Object provided = context.provider.invokeMethod(owner, cast.name, cast.desc, receiver, params, context);
                    pushReturned(f.stack, type, provided);
                } else {
                    throw new NoSuchMethodHandlerException("Could not find invoker for " + receiverPrefix + cast.owner + " " + cast.name + cast.desc).setThrownFromInvoke(true);
                }
                return;
            } catch (NoSuchMethodHandlerException | IllegalArgumentException t) {
                if (t instanceof NoSuchMethodHandlerException
                        && !((NoSuchMethodHandlerException) t).isThrownFromInvoke()) {
                    throw t;
                }
                ClassNode ownerClass = context.dictionary.get(owner);
                if (ownerClass != null && ownerClass.superName != null) {
                    owner = ownerClass.superName;
                    continue;
                }
                throw t;
            }
        }
    }

    static void pushReturned(List<JavaValue> stack, Type type, Object provided) {
        StackOps.push(stack, type.getSort(), provided, InvokeHandlers::pushReturnedReference);
    }

    private static void pushReturnedReference(List<JavaValue> stack, Object provided) {
        long thread = Thread.currentThread().getId();
        JavaObject returned = TypeStore.returnObjects.get(thread);
        boolean matches = provided != null && returned != null && returned.value() == provided;
        if (provided != null && provided.getClass().isArray()) {
            if (matches) {
                JavaArray array = (JavaArray) returned;
                stack.add(0, new JavaArray(array.value(), array.getTypeArray()));
                TypeStore.returnObjects.remove(thread);
            } else {
                stack.add(0, new JavaArray(provided));
            }
        } else if (matches) {
            stack.add(0, new JavaObject(provided, returned.type()));
            TypeStore.returnObjects.remove(thread);
        } else {
            stack.add(0, JavaValue.valueOf(provided));
        }
    }
}
