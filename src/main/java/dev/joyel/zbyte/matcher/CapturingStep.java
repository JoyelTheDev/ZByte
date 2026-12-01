package dev.joyel.zbyte.matcher;

import dev.joyel.zbyte.utils.Utils;
import org.objectweb.asm.tree.AbstractInsnNode;

import java.util.ArrayList;
import java.util.List;

public class CapturingStep implements Step {
    private final Step capture;
    private final String id;

    public CapturingStep(Step step, String id) {
        this.capture = step;
        this.id = id;
    }

    @Override
    public AbstractInsnNode tryMatch(InstructionMatcher matcher, AbstractInsnNode now) {
        AbstractInsnNode start = now;
        final AbstractInsnNode end = capture.tryMatch(matcher, now);
        if (end == null) {
            return null;
        }
        List<AbstractInsnNode> captured = new ArrayList<>();
        for (; start != end; start = start.getNext()) {
            if (Utils.isInstruction(start))
                captured.add(start);
        }
        matcher.capture(id, captured);
        return end;
    }
}
