package dev.joyel.zbyte.executor.values;

public class JavaShort extends JavaInteger {
    private final short value;

    public JavaShort(short value) {
        super(value);
        this.value = value;
    }

    public short shortValue() {
        return this.value;
    }

    public JavaShort copy() {
        return new JavaShort(value);
    }
    public String toString() {
        return "JavaShort(value=" + value + ")";
    }
}
