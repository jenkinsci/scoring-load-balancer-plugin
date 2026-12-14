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

import hudson.model.Run;
import java.util.LinkedHashSet;
import java.util.Set;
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
    private PipelineNodes() {}

    /**
     * @param executable an executable of a subtask
     * @return whether it is a Pipeline run
     */
    static boolean isPipelineRun(Object executable) {
        return executable instanceof FlowExecutionOwner.Executable;
    }

    /**
     * Collects the names of the nodes on which a {@code node} step of the run allocated a workspace.
     * Reads the flow graph, so call this only for a run whose execution is loaded (e.g. one that just completed).
     *
     * @param run the run to inspect
     * @return the names of the nodes ({@code ""} is the built-in node), null if the run has no loaded execution
     */
    static Set<String> readNodeNames(Run<?, ?> run) {
        if (!isPipelineRun(run)) {
            return null;
        }
        FlowExecutionOwner owner = ((FlowExecutionOwner.Executable) run).asFlowExecutionOwner();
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
