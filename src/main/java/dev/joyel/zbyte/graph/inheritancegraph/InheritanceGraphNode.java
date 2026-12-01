package dev.joyel.zbyte.graph.inheritancegraph;

import com.google.common.collect.ImmutableSet;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

public final class InheritanceGraphNode {
    private final String owner;

    private Set<InheritanceGraphNode> directChildren = new HashSet<>();
    private Set<InheritanceGraphNode> directParents = new HashSet<>();
    private Set<InheritanceGraphNode> children = new HashSet<>();
    private Set<InheritanceGraphNode> parents = new HashSet<>();

    private Object userData;

    InheritanceGraphNode(InheritanceGraph.Key key) {
        this.owner = key.owner;
    }

    void addChild(InheritanceGraphNode other) {
        directChildren.add(other);
    }

    void addParent(InheritanceGraphNode other) {
        directParents.add(other);
    }

    void computeIndirectRelationships() {
        ArrayDeque<InheritanceGraphNode> toVisit = new ArrayDeque<>();

        toVisit.addAll(directChildren);
        while (!toVisit.isEmpty()) {
            InheritanceGraphNode child = toVisit.pop();
            children.add(child);
            toVisit.addAll(child.directChildren);
        }

        toVisit.addAll(directParents);
        while (!toVisit.isEmpty()) {
            InheritanceGraphNode parent = toVisit.pop();
            parents.add(parent);
            toVisit.addAll(parent.directParents);
        }
    }

    void freeze() {
        directChildren = ImmutableSet.copyOf(directChildren);
        directParents = ImmutableSet.copyOf(directParents);
    }

    public String getOwner() {
        return owner;
    }

    public Object getUserData() {
        return userData;
    }

    public void setUserData(Object userData) {
        this.userData = userData;
    }

    public Set<InheritanceGraphNode> getDirectChildren() {
        return directChildren;
    }

    public Set<InheritanceGraphNode> getDirectParents() {
        return directParents;
    }

    public Set<InheritanceGraphNode> getChildren() {
        return children;
    }

    public Set<InheritanceGraphNode> getParents() {
        return parents;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        InheritanceGraphNode that = (InheritanceGraphNode) o;
        return Objects.equals(owner, that.owner);
    }

    @Override
    public int hashCode() {
        return Objects.hash(owner);
    }
}
