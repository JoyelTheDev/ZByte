package dev.joyel.zbyte.executor.values;

public class JavaLong extends JavaValue {
    private final long value;

    public JavaLong(long value) {
        this.value = value;
    }

    @Override
    public long longValue() {
        return this.value;
    }

    public JavaLong copy() {
        return new JavaLong(value);
    }
    public String toString() {
        return "JavaLong(value=" + value + ")";
    }
}
