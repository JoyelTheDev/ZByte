package dev.joyel.zbyte.graph;

import org.objectweb.asm.tree.ClassNode;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

public class GraphHelper {
    public static Map<String, ClassNode> validateUniqueClasses(Collection<ClassNode> nodes) {
        Map<String, ClassNode> map = new HashMap<>();
        for (ClassNode classNode : nodes) {
            if (map.put(classNode.name, classNode) != null) {
                throw new IllegalArgumentException("Duplicate class " + classNode.name);
            }
        }
        return map;
    }
}
