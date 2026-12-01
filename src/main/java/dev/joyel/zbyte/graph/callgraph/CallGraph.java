package dev.joyel.zbyte.graph.callgraph;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class CallGraph {
    private final Map<Key, CallGraphNode> map;
    private final Set<CallGraphNode> entryPoints;

    CallGraph(Map<Key, CallGraphNode> callGraph, Set<CallGraphNode> entryPoints) {
        this.map = ImmutableMap.copyOf(callGraph);
        this.entryPoints = ImmutableSet.copyOf(entryPoints);
    }

    public final CallGraphNode get(ClassNode owner, MethodNode method) {
        return map.get(getKey(owner, method));
    }

    public final CallGraphNode get(String owner, String name, String desc) {
        return map.get(getKey(owner, name, desc));
    }

    public final Collection<CallGraphNode> values() {
        return map.values();
    }

    /**
     * An entry point being any node with no incoming edges, not necessarily a Java entry point
     */
    public final Set<CallGraphNode> getEntryPoints() {
        return entryPoints;
    }

    static Key getKey(ClassNode classNode, MethodNode methodNode) {
        return new Key(classNode.name, methodNode.name, methodNode.desc);
    }

    static Key getKey(String owner, String name, String desc) {
        return new Key(owner, name, desc);
    }


    static class Key {
        final String owner;
        final String name;
        final String desc;

        public Key(String owner, String name, String desc) {
            this.owner = owner;
            this.name = name;
            this.desc = desc;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            Key key = (Key) o;
            return Objects.equals(owner, key.owner) &&
                    Objects.equals(name, key.name) &&
                    Objects.equals(desc, key.desc);
        }

        @Override
        public int hashCode() {
            return Objects.hash(owner, name, desc);
        }
    }
}
