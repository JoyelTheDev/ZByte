package dev.joyel.zbyte.executor.providers;

import java.util.List;

import dev.joyel.zbyte.executor.Context;
import dev.joyel.zbyte.executor.values.JavaValue;
import org.objectweb.asm.Type;

public interface Provider {

    Object invokeMethod(String className, String methodName, String methodDesc, JavaValue targetObject, List<JavaValue> args, Context context);

    boolean instanceOf(JavaValue target, Type type, Context context);

    boolean checkcast(JavaValue target, Type type, Context context);

    boolean checkEquality(JavaValue first, JavaValue second, Context context);

    void setField(String className, String fieldName, String fieldDesc, JavaValue targetObject, Object value, Context context);

    Object getField(String className, String fieldName, String fieldDesc, JavaValue targetObject, Context context);

    boolean canInvokeMethod(String className, String methodName, String methodDesc, JavaValue targetObject, List<JavaValue> args, Context context);

    boolean canCheckInstanceOf(JavaValue target, Type type, Context context);

    boolean canCheckcast(JavaValue target, Type type, Context context);
    
    boolean canCheckEquality(JavaValue first, JavaValue second, Context context);

    boolean canGetField(String className, String fieldName, String fieldDesc, JavaValue targetObject, Context context);

    boolean canSetField(String className, String fieldName, String fieldDesc, JavaValue targetObject, Object value, Context context);
}