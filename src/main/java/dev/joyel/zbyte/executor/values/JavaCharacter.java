package dev.joyel.zbyte.executor.values;

public class JavaCharacter extends JavaInteger {
    private final char value;

    public JavaCharacter(char value) {
        super(value);
        this.value = value;
    }

    public char charValue() {
        return this.value;
    }

    public JavaCharacter copy() {
        return new JavaCharacter(value);
    }
    public String toString() {
        return "JavaCharacter(value=" + value + ")";
    }
}
