/*
 * The MIT License
 *
 * Copyright (c) 2013 IKEDA Yasuyuki
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package jp.ikedam.jenkins.plugins.scoringloadbalancer.rules;

import hudson.model.Node;
import hudson.model.Run;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.workflow.actions.WorkspaceAction;
import org.jenkinsci.plugins.workflow.flow.FlowExecution;
import org.jenkinsci.plugins.workflow.flow.FlowExecutionOwner;
import org.jenkinsci.plugins.workflow.graph.FlowNode;
import org.jenkinsci.plugins.workflow.graphanalysis.DepthFirstScanner;

/**
 * Finds the nodes a Pipeline run used.
 * <p>
 * Only this class refers to classes of the optional workflow-api plugin,
 * so it must be touched only when the classes of that plugin can be loaded.
 */
final class PipelineNodes {
    private static final int CACHE_SIZE = 1000;

    /**
     * Names of the nodes used by finished runs, by run (LRU).
     * The graph of a finished run does not change, so walking it once is enough.
     */
    private static final Map<String, Set<String>> NODE_NAMES_CACHE =
            Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Set<String>> eldest) {
                    return size() > CACHE_SIZE;
                }
            });

    private PipelineNodes() {}

    /**
     * @param executable an executable of a subtask
     * @return whether it is a Pipeline run
     */
    static boolean isPipelineRun(Object executable) {
        return executable instanceof FlowExecutionOwner.Executable;
    }

    /**
     * Collects the distinct nodes on which a {@code node} step of the run allocated a workspace.
     * Nodes that no longer exist are omitted.
     *
     * @param run the run to inspect
     * @return the nodes used by the run, empty if the run is not a Pipeline run
     */
    static Set<Node> getNodes(Run<?, ?> run) {
        Set<Node> nodes = new LinkedHashSet<>();
        if (!isPipelineRun(run)) {
            return nodes;
        }
        boolean finished = !run.isBuilding();
        // The time makes the key unique if a job is deleted and created again with the same name.
        String key = run.getExternalizableId() + "@" + run.getTimeInMillis();
        Set<String> names = finished ? NODE_NAMES_CACHE.get(key) : null;
        if (names == null) {
            names = readNodeNames((FlowExecutionOwner.Executable) run);
            if (finished && names != null) {
                NODE_NAMES_CACHE.put(key, names);
            }
        }
        if (names == null) {
            return nodes;
        }
        Jenkins jenkins = Jenkins.get();
        for (String name : names) {
            // The built-in node is reported with an empty name.
            Node node = name.isEmpty() ? jenkins : jenkins.getNode(name);
            if (node != null) {
                nodes.add(node);
            }
        }
        return nodes;
    }

    /**
     * @return the node names found in the flow graph, null if the graph is not available
     */
    private static Set<String> readNodeNames(FlowExecutionOwner.Executable run) {
        FlowExecutionOwner owner = run.asFlowExecutionOwner();
        FlowExecution execution = owner == null ? null : owner.getOrNull();
        if (execution == null) {
            return null;
        }
        Set<String> names = new LinkedHashSet<>();
        for (FlowNode flowNode : new DepthFirstScanner().allNodes(execution)) {
            WorkspaceAction action = flowNode.getAction(WorkspaceAction.class);
            if (action != null) {
                names.add(action.getNode());
            }
        }
        return names;
    }
}
