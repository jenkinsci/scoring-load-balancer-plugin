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
import hudson.model.AbstractProject;
import hudson.model.Descriptor;
import hudson.model.Node;
import hudson.model.Queue.Task;
import hudson.model.Result;
import hudson.model.queue.MappingWorksheet.Mapping;
import hudson.model.queue.MappingWorksheet.WorkChunk;
import hudson.model.queue.SubTask;
import hudson.util.FormValidation;
import java.util.HashSet;
import java.util.Set;
import jenkins.model.Jenkins;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer.NodesScore;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringRule;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.util.ValidationUtil;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

/**
 * Scores nodes depending on the results of past builds on each node.
 * <p>
 * For each node, the most recent build of the project that ran on it (among the
 * last {@link #getNumberOfBuilds()} builds) is evaluated. Its result decides the
 * base score, which is then multiplied by a scale that grows for older builds.
 */
public class BuildResultScoringRule extends ScoringRule {
    // default values are defined in config.jelly
    private final int numberOfBuilds;
    private final int scale;
    private final int scaleAdjustForOlder;
    private final int scoreForSuccess;
    private final int scoreForUnstable;
    private final int scoreForFailure;

    /**
     * Returns the number of past builds to examine.
     *
     * @return the number of builds
     */
    public int getNumberOfBuilds() {
        return numberOfBuilds;
    }

    /**
     * Returns the base scale applied to the score of the latest build.
     *
     * @return the scale
     */
    public int getScale() {
        return scale;
    }

    /**
     * Returns the value added to the scale for each build further in the past.
     *
     * @return the scale adjustment for older builds
     */
    public int getScaleAdjustForOlder() {
        return scaleAdjustForOlder;
    }

    /**
     * Returns the score given to a node whose evaluated build succeeded.
     *
     * @return the score for a successful build
     */
    public int getScoreForSuccess() {
        return scoreForSuccess;
    }

    /**
     * Returns the score given to a node whose evaluated build was unstable.
     *
     * @return the score for an unstable build
     */
    public int getScoreForUnstable() {
        return scoreForUnstable;
    }

    /**
     * Returns the score given to a node whose evaluated build failed.
     *
     * @return the score for a failed build
     */
    public int getScoreForFailure() {
        return scoreForFailure;
    }

    /**
     * Constructor.
     * <p>
     * Initialized with values a user configured.
     *
     * @param numberOfBuilds      the number of past builds to examine
     * @param scale               the base scale applied to the score of the latest build
     * @param scaleAdjustForOlder the value added to the scale for each build further in the past
     * @param scoreForSuccess     the score given for a successful build
     * @param scoreForUnstable    the score given for an unstable build
     * @param scoreForFailure     the score given for a failed build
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
     * <p>
     * Each node is scored at most once per project, using the newest build that
     * ran on it and finished as success, unstable or failure.
     *
     * @param task       the root task to build
     * @param wc         the current work chunk (a set of subtasks that must run on the same node)
     * @param m          the current mapping status, which may already contain assigned nodes
     * @param nodesScore a map from nodes to their scores, updated by this method
     * @return {@code true} to continue scoring with subsequent {@link ScoringRule}s
     */
    @Override
    public boolean updateScores(Task task, WorkChunk wc, Mapping m, NodesScore nodesScore) {
        for (SubTask subtask : wc) {
            if (!(subtask instanceof AbstractProject)) {
                return true;
            }

            AbstractProject<?, ?> project = (AbstractProject<?, ?>) subtask;

            Set<Node> nodeSet = new HashSet<Node>(nodesScore.getNodes());
            AbstractBuild<?, ?> build = project.getLastBuild();
            for (int pastNum = 0;
                    pastNum < getNumberOfBuilds() && build != null;
                    ++pastNum, build = build.getPreviousBuild()) {
                Node node = build.getBuiltOn();
                if (!nodeSet.contains(node)) {
                    continue;
                }

                int scale = getScale() + getScaleAdjustForOlder() * pastNum;

                if (Result.SUCCESS == build.getResult()) {
                    nodesScore.addScore(node, getScoreForSuccess() * scale);
                    nodeSet.remove(node);
                } else if (Result.FAILURE == build.getResult()) {
                    nodesScore.addScore(node, getScoreForFailure() * scale);
                    nodeSet.remove(node);
                } else if (Result.UNSTABLE == build.getResult()) {
                    nodesScore.addScore(node, getScoreForUnstable() * scale);
                    nodeSet.remove(node);
                }
            }
        }

        return true;
    }

    /**
     * Manages views for {@link BuildResultScoringRule}.
     */
    @Extension
    @Symbol("buildResultScoringRule")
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
            return Messages.BuildResultScoringRule_DisplayName();
        }

        /**
         * Verifies the input number of builds.
         * <p>
         * The value must be a positive integer.
         *
         * @param value the value entered by the user
         * @return {@link FormValidation#ok()} if the value is valid, otherwise an error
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
         * Verifies the input scaleAdjustForOlder.
         *
         * @param value the value entered by the user
         * @return {@link FormValidation#ok()} if the value is an integer, otherwise an error
         */
        @POST
        public FormValidation doCheckScaleAdjustForOlder(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }

        /**
         * Verifies the input scoreForSuccess.
         *
         * @param value the value entered by the user
         * @return {@link FormValidation#ok()} if the value is an integer, otherwise an error
         */
        @POST
        public FormValidation doCheckScoreForSuccess(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }

        /**
         * Verifies the input scoreForUnstable.
         *
         * @param value the value entered by the user
         * @return {@link FormValidation#ok()} if the value is an integer, otherwise an error
         */
        @POST
        public FormValidation doCheckScoreForUnstable(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }

        /**
         * Verifies the input scoreForFailure.
         *
         * @param value the value entered by the user
         * @return {@link FormValidation#ok()} if the value is an integer, otherwise an error
         */
        @POST
        public FormValidation doCheckScoreForFailure(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }
    }
}
