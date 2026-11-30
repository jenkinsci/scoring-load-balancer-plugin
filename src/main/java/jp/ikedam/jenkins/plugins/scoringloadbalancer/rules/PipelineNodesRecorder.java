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

import hudson.Extension;
import hudson.model.Run;
import hudson.model.TaskListener;
import hudson.model.listeners.RunListener;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer;

/**
 * Records the nodes a Pipeline build used when it completes,
 * as the flow graph of past builds is not loaded after a restart.
 * Does so only while the load balancer is enabled and has a {@link BuildResultScoringRule}.
 * <p>
 * Always registered, but does nothing unless the classes of the workflow-api plugin are available.
 */
@Extension
public class PipelineNodesRecorder extends RunListener<Run<?, ?>> {
    private static final Logger LOGGER = Logger.getLogger(PipelineNodesRecorder.class.getName());

    /**
     * @return whether the load balancer is enabled and has a {@link BuildResultScoringRule}
     */
    private static boolean isRuleInUse() {
        ScoringLoadBalancer.DescriptorImpl descriptor =
                Jenkins.get().getDescriptorByType(ScoringLoadBalancer.DescriptorImpl.class);
        if (descriptor == null || !descriptor.isEnabled()) {
            return false;
        }
        return descriptor.getScoringRuleList().stream().anyMatch(BuildResultScoringRule.class::isInstance);
    }

    @Override
    public void onCompleted(Run<?, ?> run, TaskListener listener) {
        if (!isRuleInUse() || !BuildResultScoringRule.isPipelineAvailable()) {
            return;
        }
        try {
            Set<String> names = PipelineNodes.readNodeNames(run);
            if (names != null) {
                run.addAction(new BuildResultScoringNodesAction(names));
            }
        } catch (LinkageError e) {
            BuildResultScoringRule.disablePipeline(e);
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, "Failed to record the nodes of " + run, e);
        }
    }
}
