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

import hudson.model.InvisibleAction;
import hudson.model.Node;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import jenkins.model.Jenkins;

/**
 * Remembers the nodes a Pipeline build used, so that they are available
 * without loading the flow graph of the build.
 * <p>
 * Must not refer to classes of the optional workflow-api plugin.
 */
public class BuildResultScoringNodesAction extends InvisibleAction {
    // The built-in node is recorded with an empty name.
    private final List<String> nodeNames;

    public BuildResultScoringNodesAction(Set<String> nodeNames) {
        this.nodeNames = new ArrayList<>(nodeNames);
    }

    /**
     * @return the names of the nodes used by the build
     */
    public List<String> getNodeNames() {
        return Collections.unmodifiableList(nodeNames);
    }

    /**
     * @return the nodes used by the build, nodes that no longer exist are omitted
     */
    Set<Node> getNodes() {
        Jenkins jenkins = Jenkins.get();
        Set<Node> nodes = new LinkedHashSet<>();
        for (String name : nodeNames) {
            Node node = name.isEmpty() ? jenkins : jenkins.getNode(name);
            if (node != null) {
                nodes.add(node);
            }
        }
        return nodes;
    }
}
