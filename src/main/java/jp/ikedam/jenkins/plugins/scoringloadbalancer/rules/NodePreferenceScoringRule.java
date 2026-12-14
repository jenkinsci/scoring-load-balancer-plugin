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

import static java.util.logging.Logger.*;

import hudson.Extension;
import hudson.Util;
import hudson.matrix.MatrixConfiguration;
import hudson.model.Descriptor;
import hudson.model.Job;
import hudson.model.Label;
import hudson.model.Node;
import hudson.model.Queue.Task;
import hudson.model.labels.LabelExpression;
import hudson.model.queue.MappingWorksheet.Mapping;
import hudson.model.queue.MappingWorksheet.WorkChunk;
import hudson.model.queue.SubTask;
import hudson.util.FormValidation;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer.NodesScore;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringRule;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.preferences.BuildPreference;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.preferences.BuildPreferenceJobProperty;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.preferences.BuildPreferenceNodeProperty;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.util.ValidationUtil;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

/**
 * Scores nodes depending on preferences configured in nodes and projects.
 * <p>
 * Two kinds of preferences are considered: the preference set on each node
 * ({@link BuildPreferenceNodeProperty}) and the label-based preferences set on
 * each project ({@link BuildPreferenceJobProperty}). Each is multiplied by its
 * own scale before being added to the node's score.
 */
public class NodePreferenceScoringRule extends ScoringRule {
    private static final Logger LOGGER = getLogger(NodePreferenceScoringRule.class.getName());

    private final int nodesPreferenceScale;
    private final int projectPreferenceScale;

    /**
     * Returns the scale applied to preferences configured in nodes.
     *
     * @return the scale for node preferences
     */
    public int getNodesPreferenceScale() {
        return nodesPreferenceScale;
    }

    /**
     * Returns the scale applied to preferences configured in projects.
     *
     * @return the scale for project preferences
     */
    public int getProjectPreferenceScale() {
        return projectPreferenceScale;
    }

    /**
     * Constructor.
     * <p>
     * Initialized with values a user configured.
     *
     * @param nodesPreferenceScale   the scale applied to preferences configured in nodes
     * @param projectPreferenceScale the scale applied to preferences configured in projects
     */
    @DataBoundConstructor
    public NodePreferenceScoringRule(int nodesPreferenceScale, int projectPreferenceScale) {
        this.nodesPreferenceScale = nodesPreferenceScale;
        this.projectPreferenceScale = projectPreferenceScale;
    }

    /**
     * Scores nodes depending on preferences of nodes and projects.
     * <p>
     * Invalid label expressions configured in a project are logged and skipped.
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
        // scores by preference configured in nodes.
        for (Node node : nodesScore.getNodes()) {
            List<BuildPreferenceNodeProperty> prefList =
                    Util.filter(node.getNodeProperties(), BuildPreferenceNodeProperty.class);
            if (prefList.isEmpty()) {
                continue;
            }
            BuildPreferenceNodeProperty pref = prefList.get(0);
            nodesScore.addScore(node, pref.getPreference() * getNodesPreferenceScale());
        }

        // scores by preference configured in projects.
        for (SubTask subtask : wc) {
            BuildPreferenceJobProperty prefs = getBuildPreferenceJobProperty(subtask);
            if (prefs == null || prefs.getBuildPreferenceList() == null) {
                continue;
            }

            for (BuildPreference pref : prefs.getBuildPreferenceList()) {
                try {
                    Label l = LabelExpression.parseExpression(pref.getLabelExpression());
                    for (Node node : nodesScore.getNodes()) {
                        if (!l.contains(node)) {
                            continue;
                        }
                        nodesScore.addScore(node, pref.getPreference() * getProjectPreferenceScale());
                    }
                } catch (IllegalArgumentException e) {
                    LOGGER.log(
                            Level.WARNING,
                            String.format(
                                    "Skipped an invalid label: %s (configured in %s)",
                                    pref.getLabelExpression(), subtask.toString()),
                            e);
                }
            }
        }

        return true;
    }

    /**
     * Finds the build preference property that applies to a subtask.
     * <p>
     * For a {@link MatrixConfiguration}, the property of its parent project is used.
     *
     * @param subtask the subtask to look up
     * @return the build preference property, or {@code null} if the subtask is not a
     *         {@link Job} or has no such property
     */
    private BuildPreferenceJobProperty getBuildPreferenceJobProperty(SubTask subtask) {
        if (!(subtask instanceof Job<?, ?> job)) {
            return null;
        }

        if (subtask instanceof MatrixConfiguration conf) {
            return conf.getParent().getProperty(BuildPreferenceJobProperty.class);
        }

        return job.getProperty(BuildPreferenceJobProperty.class);
    }

    /**
     * Manages views for {@link NodePreferenceScoringRule}.
     */
    @Extension
    @Symbol("nodePreferenceScoringRule")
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
            return Messages.NodePreferenceScoringRule_DisplayName();
        }

        /**
         * Verifies the input nodesPreferenceScale.
         *
         * @param value the value entered by the user
         * @return {@link FormValidation#ok()} if the value is an integer, otherwise an error
         */
        @POST
        public FormValidation doCheckNodesPreferenceScale(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }

        /**
         * Verifies the input projectPreferenceScale.
         *
         * @param value the value entered by the user
         * @return {@link FormValidation#ok()} if the value is an integer, otherwise an error
         */
        @POST
        public FormValidation doCheckProjectPreferenceScale(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }
    }
}
