package dev.joyel.zbyte.executor.values;

public class JavaByte extends JavaInteger {
    private final byte value;

    public JavaByte(byte value) {
        super(value);
        this.value = value;
    }

    public byte byteValue() {
        return this.value;
    }

    public JavaByte copy() {
        return new JavaByte(value);
    }
    public String toString() {
        return "JavaByte(value=" + value + ")";
    }
}
