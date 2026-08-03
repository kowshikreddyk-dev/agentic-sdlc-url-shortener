package com.kowshik.agentic.orchestrator;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Explicit DAG of SDLC stages. Validates references and acyclicity at construction time,
 * exposes readiness queries for wavefront (parallel) execution, and computes the
 * downstream closure of a node for dynamic re-planning.
 */
public class DependencyGraph {

    private final Map<String, StageNode> nodes = new LinkedHashMap<>();

    public DependencyGraph add(StageNode node) {
        if (nodes.containsKey(node.id())) throw new IllegalArgumentException("duplicate stage id: " + node.id());
        nodes.put(node.id(), node);
        return this;
    }

    public StageNode node(String id) { return nodes.get(id); }
    public Map<String, StageNode> nodes() { return nodes; }

    public void validate() {
        for (StageNode n : nodes.values())
            for (String dep : n.dependsOn())
                if (!nodes.containsKey(dep))
                    throw new IllegalStateException(n.id() + " depends on unknown stage " + dep);
        // cycle detection via Kahn's algorithm
        Map<String, Integer> indeg = new HashMap<>();
        nodes.keySet().forEach(k -> indeg.put(k, 0));
        for (StageNode n : nodes.values()) for (String d : n.dependsOn()) indeg.merge(n.id(), 1, Integer::sum);
        Deque<String> q = new ArrayDeque<>();
        indeg.forEach((k, v) -> { if (v == 0) q.add(k); });
        int seen = 0;
        Map<String, Integer> work = new HashMap<>(indeg);
        while (!q.isEmpty()) {
            String cur = q.poll(); seen++;
            for (StageNode n : nodes.values())
                if (n.dependsOn().contains(cur) && work.merge(n.id(), -1, Integer::sum) == 0) q.add(n.id());
        }
        if (seen != nodes.size()) throw new IllegalStateException("dependency graph contains a cycle");
    }

    /** Stages whose dependencies are all in {@code completed} and which are not yet completed. */
    public List<StageNode> ready(Set<String> completed) {
        List<StageNode> out = new ArrayList<>();
        for (StageNode n : nodes.values())
            if (!completed.contains(n.id()) && completed.containsAll(n.dependsOn())) out.add(n);
        return out;
    }

    /** The given stage plus every stage transitively depending on it (re-plan invalidation set). */
    public Set<String> downstreamClosure(String id) {
        Set<String> closure = new HashSet<>();
        closure.add(id);
        boolean changed = true;
        while (changed) {
            changed = false;
            for (StageNode n : nodes.values())
                if (!closure.contains(n.id()))
                    for (String d : n.dependsOn())
                        if (closure.contains(d)) { closure.add(n.id()); changed = true; break; }
        }
        return closure;
    }
}
