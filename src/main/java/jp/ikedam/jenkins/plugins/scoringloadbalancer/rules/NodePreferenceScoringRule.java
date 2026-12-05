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
import hudson.slaves.EnvironmentVariablesNodeProperty;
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
 * Scores nodes depending on preferences of nodes and projects.
 */
public class NodePreferenceScoringRule extends ScoringRule {
    private static final Logger LOGGER = getLogger(NodePreferenceScoringRule.class.getName());

    /**
     * Node environment variable used as the node preference when a node has no
     * {@link BuildPreferenceNodeProperty}, e.g. on Swarm agents ({@code -env SCORING_LOAD_BALANCER_PREFERENCE=50}).
     */
    static final String PREFERENCE_ENV_VAR = "SCORING_LOAD_BALANCER_PREFERENCE";

    private final int nodesPreferenceScale;
    private final int projectPreferenceScale;

    /**
     * @return the nodesPreferenceScale
     */
    public int getNodesPreferenceScale() {
        return nodesPreferenceScale;
    }

    /**
     * @return the projectPreferenceScale
     */
    public int getProjectPreferenceScale() {
        return projectPreferenceScale;
    }

    /**
     * Constructor.
     * <p>
     * Initialized with values a user configured.
     *
     * @param nodesPreferenceScale
     * @param projectPreferenceScale
     */
    @DataBoundConstructor
    public NodePreferenceScoringRule(int nodesPreferenceScale, int projectPreferenceScale) {
        this.nodesPreferenceScale = nodesPreferenceScale;
        this.projectPreferenceScale = projectPreferenceScale;
    }

    /**
     * Scores nodes depending on preferences of nodes and projects.
     *
     * @param task
     * @param wc
     * @param m
     * @param nodesScore
     * @return
     * @see jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringRule#updateScores(hudson.model.Queue.Task, hudson.model.queue.MappingWorksheet.WorkChunk, hudson.model.queue.MappingWorksheet.Mapping, jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer.NodesScore)
     */
    @Override
    public boolean updateScores(Task task, WorkChunk wc, Mapping m, NodesScore nodesScore) {
        // scores by preference configured in nodes.
        for (Node node : nodesScore.getNodes()) {
            List<BuildPreferenceNodeProperty> prefList =
                    Util.filter(node.getNodeProperties(), BuildPreferenceNodeProperty.class);
            if (!prefList.isEmpty()) {
                BuildPreferenceNodeProperty pref = prefList.get(0);
                nodesScore.addScore(node, pref.getPreference() * getNodesPreferenceScale());
                continue;
            }
            Integer envPreference = getPreferenceFromEnvironment(node);
            if (envPreference != null) {
                nodesScore.addScore(node, envPreference * getNodesPreferenceScale());
            }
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
     * Reads the preference from the node's own environment variables. The global environment
     * variables are not used, so they don't give every node the same preference.
     *
     * @return the preference, or {@code null} if it is not set or not an integer
     */
    private static Integer getPreferenceFromEnvironment(Node node) {
        EnvironmentVariablesNodeProperty envProperty =
                node.getNodeProperties().get(EnvironmentVariablesNodeProperty.class);
        if (envProperty == null) {
            return null;
        }
        String value = Util.fixEmptyAndTrim(envProperty.getEnvVars().get(PREFERENCE_ENV_VAR));
        if (value == null) {
            return null;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            LOGGER.log(
                    Level.WARNING,
                    String.format(
                            "Skipped an invalid %s value: %s (configured in %s)",
                            PREFERENCE_ENV_VAR, value, node.getDisplayName()));
            return null;
        }
    }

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
     * Manages views for {@link NodePreferenceScoringRule}
     */
    @Extension
    @Symbol("nodePreferenceScoringRule")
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
            return Messages.NodePreferenceScoringRule_DisplayName();
        }

        /**
         * Verify the input nodesPreferenceScale.
         *
         * @param value
         * @return
         */
        @POST
        public FormValidation doCheckNodesPreferenceScale(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }

        /**
         * Verify the input projectPreferenceScale.
         *
         * @param value
         * @return
         */
        @POST
        public FormValidation doCheckProjectPreferenceScale(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }
    }
}
