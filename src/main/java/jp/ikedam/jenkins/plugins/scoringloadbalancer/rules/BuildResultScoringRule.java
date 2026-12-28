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
import hudson.model.AbstractBuild;
import hudson.model.Action;
import hudson.model.Descriptor;
import hudson.model.Job;
import hudson.model.Node;
import hudson.model.Queue.Task;
import hudson.model.Result;
import hudson.model.Run;
import hudson.model.queue.MappingWorksheet.Mapping;
import hudson.model.queue.MappingWorksheet.WorkChunk;
import hudson.model.queue.SubTask;
import hudson.util.FormValidation;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer.NodesScore;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringRule;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.util.ValidationUtil;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

/**
 * A scorekeeper depends on build results on each nodes.
 * <p>
 * Supports Freestyle-like projects (the node a build ran on) and, when the
 * workflow-api plugin is installed, Pipeline jobs (the nodes of {@code node} steps).
 * If a Pipeline run used several nodes, each distinct node of the run is scored with that run's result.
 */
public class BuildResultScoringRule extends ScoringRule {
    private static final Logger LOGGER = Logger.getLogger(BuildResultScoringRule.class.getName());

    // null until checked
    private static volatile Boolean pipelineAvailable;

    // default values are defined in config.jelly
    private final int numberOfBuilds;
    private final int scale;
    private final int scaleAdjustForOlder;
    private final int scoreForSuccess;
    private final int scoreForUnstable;
    private final int scoreForFailure;

    /**
     * @return the numberOfBuilds
     */
    public int getNumberOfBuilds() {
        return numberOfBuilds;
    }

    /**
     * @return the scale
     */
    public int getScale() {
        return scale;
    }

    /**
     * @return the scaleAdjustForOlder
     */
    public int getScaleAdjustForOlder() {
        return scaleAdjustForOlder;
    }

    /**
     * @return the scoreForSuccess
     */
    public int getScoreForSuccess() {
        return scoreForSuccess;
    }

    /**
     * @return the scoreForUnstable
     */
    public int getScoreForUnstable() {
        return scoreForUnstable;
    }

    /**
     * @return the scoreForFailure
     */
    public int getScoreForFailure() {
        return scoreForFailure;
    }

    /**
     * Constructor.
     * <p>
     * Initialized with values a user configured.
     *
     * @param numberOfBuilds
     * @param scale
     * @param scaleAdjustForOlder
     * @param scoreForSuccess
     * @param scoreForUnstable
     * @param scoreForFailure
     */
    @DataBoundConstructor
    public BuildResultScoringRule(
            int numberOfBuilds,
            int scale,
            int scaleAdjustForOlder,
            int scoreForSuccess,
            int scoreForUnstable,
            int scoreForFailure) {
        this.numberOfBuilds = numberOfBuilds;
        this.scale = scale;
        this.scaleAdjustForOlder = scaleAdjustForOlder;
        this.scoreForSuccess = scoreForSuccess;
        this.scoreForUnstable = scoreForUnstable;
        this.scoreForFailure = scoreForFailure;
    }

    /**
     * Scores the nodes depending on build results on those nodes.
     *
     * @param task
     * @param wc
     * @param m
     * @param nodesScore
     */
    @Override
    public boolean updateScores(Task task, WorkChunk wc, Mapping m, NodesScore nodesScore) {
        if (nodesScore.getNodes().isEmpty()) {
            return true;
        }

        for (SubTask subtask : wc) {
            // A project is scored by its own builds, a Pipeline node step by the builds of its run's job.
            Object current = subtask.getOwnerExecutable();
            Job<?, ?> job;
            if (subtask instanceof Job) {
                job = (Job<?, ?>) subtask;
            } else if (current instanceof Run && isPipelineRun(current)) {
                job = ((Run<?, ?>) current).getParent();
            } else {
                continue;
            }

            Set<Node> nodeSet = new HashSet<Node>(nodesScore.getNodes());
            Run<?, ?> build = job.getLastBuild();
            for (int pastNum = 0;
                    pastNum < getNumberOfBuilds() && build != null && !nodeSet.isEmpty();
                    ++pastNum, build = build.getPreviousBuild()) {
                if (build == current) {
                    // The build the subtask belongs to is not a past build.
                    --pastNum;
                    continue;
                }
                if (build.isBuilding()) {
                    // Results of builds in progress may be provisional.
                    continue;
                }
                Integer score = getScoreForResult(build.getResult());
                if (score == null) {
                    continue;
                }

                int scale = getScale() + getScaleAdjustForOlder() * pastNum;
                for (Node node : getNodesOf(build)) {
                    if (nodeSet.remove(node)) {
                        nodesScore.addScore(node, score * scale);
                    }
                }
            }
        }

        return true;
    }

    private Integer getScoreForResult(Result result) {
        if (Result.SUCCESS == result) {
            return getScoreForSuccess();
        }
        if (Result.FAILURE == result) {
            return getScoreForFailure();
        }
        if (Result.UNSTABLE == result) {
            return getScoreForUnstable();
        }
        return null;
    }

    private static Set<Node> getNodesOf(Run<?, ?> build) {
        if (build instanceof AbstractBuild) {
            Node node = ((AbstractBuild<?, ?>) build).getBuiltOn();
            return node == null ? Set.of() : Set.of(node);
        }
        // Recorded when a Pipeline build completes, does not need the workflow-api plugin to be read.
        // Look at the persisted actions only: getAction() also asks TransientActionFactories,
        // which may load executions while the queue is locked.
        @SuppressWarnings("deprecation")
        List<? extends Action> actions = build.getActions();
        for (Action action : actions) {
            if (action instanceof BuildResultScoringNodesAction) {
                return ((BuildResultScoringNodesAction) action).getNodes();
            }
        }
        return Set.of();
    }

    private static boolean isPipelineRun(Object executable) {
        if (executable != null && isPipelineAvailable()) {
            try {
                return PipelineNodes.isPipelineRun(executable);
            } catch (LinkageError e) {
                disablePipeline(e);
            }
        }
        return false;
    }

    /**
     * @return whether the classes of the optional workflow-api plugin can be loaded
     */
    static boolean isPipelineAvailable() {
        Boolean available = pipelineAvailable;
        if (available == null) {
            available = isPipelineAvailable(BuildResultScoringRule.class.getClassLoader());
            pipelineAvailable = available;
        }
        return available;
    }

    static boolean isPipelineAvailable(ClassLoader loader) {
        try {
            Class.forName("org.jenkinsci.plugins.workflow.actions.WorkspaceAction", false, loader);
            Class.forName("org.jenkinsci.plugins.workflow.flow.FlowExecutionOwner", false, loader);
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    /**
     * Forgets the cached result of {@link #isPipelineAvailable()}, for tests.
     */
    static void resetPipelineAvailable() {
        pipelineAvailable = null;
    }

    static void disablePipeline(LinkageError e) {
        LOGGER.log(Level.WARNING, "Pipeline support is unavailable, ignoring Pipeline builds", e);
        pipelineAvailable = false;
    }

    /**
     * Manages views for {@link BuildResultScoringRule}
     */
    @Extension
    @Symbol("buildResultScoringRule")
    public static class DescriptorImpl extends Descriptor<ScoringRule> {
        /**
         * Returns the name to display.
         * <p>
         * Displayed in System Configuration page, as a name of a scoring rule.
         *
         * @return the name to display
         * @see hudson.model.Descriptor#getDisplayName()
         */
        @Override
        public String getDisplayName() {
            return Messages.BuildResultScoringRule_DisplayName();
        }

        /**
         * Verify the input number of builds.
         *
         * @param value
         * @return
         */
        @POST
        public FormValidation doCheckNumberOfBuilds(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            if (value == null || value.isBlank()) {
                return FormValidation.error(Messages.BuildResultScoringRule_numberOfBuilds_required());
            }

            try {
                int num = Integer.parseInt(value.trim());
                if (num <= 0) {
                    return FormValidation.error(Messages.BuildResultScoringRule_numberOfBuilds_invalid());
                }
            } catch (NumberFormatException e) {
                return FormValidation.error(e, Messages.BuildResultScoringRule_numberOfBuilds_invalid());
            }
            return FormValidation.ok();
        }

        /**
         * Verify the input scale.
         *
         * @param value
         * @return
         */
        @POST
        public FormValidation doCheckScale(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }

        /**
         * Verify the input scaleAdjustForOlder.
         *
         * @param value
         * @return
         */
        @POST
        public FormValidation doCheckScaleAdjustForOlder(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }

        /**
         * Verify the input scoreForSuccess.
         *
         * @param value
         * @return
         */
        @POST
        public FormValidation doCheckScoreForSuccess(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }

        /**
         * Verify the input scoreForUnstable.
         *
         * @param value
         * @return
         */
        @POST
        public FormValidation doCheckScoreForUnstable(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }

        /**
         * Verify the input scoreForFailure.
         *
         * @param value
         * @return
         */
        @POST
        public FormValidation doCheckScoreForFailure(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }
    }
}
