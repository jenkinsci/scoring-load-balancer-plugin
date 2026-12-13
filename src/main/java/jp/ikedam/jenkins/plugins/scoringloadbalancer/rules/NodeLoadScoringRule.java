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
import hudson.model.Descriptor;
import hudson.model.Queue.Task;
import hudson.model.queue.MappingWorksheet.ExecutorChunk;
import hudson.model.queue.MappingWorksheet.Mapping;
import hudson.model.queue.MappingWorksheet.WorkChunk;
import hudson.util.FormValidation;
import jenkins.model.Jenkins;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer.NodesScore;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringRule;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.util.ValidationUtil;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

/**
 * Scores nodes depending on their loads.
 * <p>
 * Each node's score is computed from the number of its busy and idle executors,
 * weighted by {@link #getScoreForBusyExecutor()} and {@link #getScoreForIdleExecutor()},
 * and then multiplied by {@link #getScale()}.
 */
public class NodeLoadScoringRule extends ScoringRule {
    // default values are defined in config.jelly.
    private final int scale;
    private final int scoreForIdleExecutor;
    private final int scoreForBusyExecutor;

    /**
     * Returns the scale applied to the computed score.
     *
     * @return the scale
     */
    public int getScale() {
        return scale;
    }

    /**
     * Returns the score given for each idle executor of a node.
     *
     * @return the score for an idle executor
     */
    public int getScoreForIdleExecutor() {
        return scoreForIdleExecutor;
    }

    /**
     * Returns the score given for each busy executor of a node.
     *
     * @return the score for a busy executor
     */
    public int getScoreForBusyExecutor() {
        return scoreForBusyExecutor;
    }

    /**
     * Constructor.
     * <p>
     * Initialized with values a user configured.
     *
     * @param scale                the scale applied to the computed score of each node
     * @param scoreForIdleExecutor the score given for each idle executor
     * @param scoreForBusyExecutor the score given for each busy executor
     */
    @DataBoundConstructor
    public NodeLoadScoringRule(int scale, int scoreForIdleExecutor, int scoreForBusyExecutor) {
        this.scale = scale;
        this.scoreForIdleExecutor = scoreForIdleExecutor;
        this.scoreForBusyExecutor = scoreForBusyExecutor;
    }

    /**
     * Scores nodes depending on their loads.
     * <p>
     * Executors that are about to be assigned in the current mapping are counted
     * as busy, since the computer's own counters may not be updated yet when
     * builds are triggered consecutively.
     *
     * @param task       the root task to build
     * @param wc         the current work chunk (a set of subtasks that must run on the same node)
     * @param m          the current mapping status, which may already contain assigned nodes
     * @param nodesScore a map from nodes to their scores, updated by this method
     * @return {@code true} to continue scoring with subsequent {@link ScoringRule}s
     * @see ScoringRule#updateScores(Task, WorkChunk, Mapping, NodesScore)
     */
    @Override
    public boolean updateScores(Task task, WorkChunk wc, Mapping m, NodesScore nodesScore) {
        for (ExecutorChunk ec : nodesScore.getExecutorChunks()) {
            // There are cases that ec.computer.countBusy(), ec.computer.countIdle()
            // is not yet updated when builds are triggered consequently.
            int idle = ec.capacity();
            for (int i = 0; i < m.size(); ++i) {
                // count executors about to be assigned
                if (ec.equals(m.assigned(i))) {
                    idle -= m.get(i).size();
                }
            }
            int busy = ec.computer.countExecutors() - idle;

            int busyScore = busy * getScoreForBusyExecutor();
            int idleScore = idle * getScoreForIdleExecutor();
            nodesScore.addScore(ec, (busyScore + idleScore) * getScale());
        }

        return true;
    }

    /**
     * Manages views for {@link NodeLoadScoringRule}.
     */
    @Extension
    @Symbol("nodeLoadScoringRule")
    public static class DescriptorImpl extends Descriptor<ScoringRule> {
        /**
         * Returns the name to display.
         * <p>
         * Displayed in the System Configuration page, as the name of a scoring rule.
         *
         * @return the name to display
         * @see hudson.model.Descriptor#getDisplayName()
         */
        @Override
        public String getDisplayName() {
            return Messages.NodeLoadScoringRule_DisplayName();
        }

        /**
         * Verifies the input scale.
         *
         * @param value the value entered by the user
         * @return {@link FormValidation#ok()} if the value is an integer, otherwise an error
         */
        @POST
        public FormValidation doCheckScale(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }

        /**
         * Verifies the input scoreForIdleExecutor.
         *
         * @param value the value entered by the user
         * @return {@link FormValidation#ok()} if the value is an integer, otherwise an error
         */
        @POST
        public FormValidation doCheckScoreForIdleExecutor(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }

        /**
         * Verifies the input scoreForBusyExecutor.
         *
         * @param value the value entered by the user
         * @return {@link FormValidation#ok()} if the value is an integer, otherwise an error
         */
        @POST
        public FormValidation doCheckScoreForBusyExecutor(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }
    }
}
