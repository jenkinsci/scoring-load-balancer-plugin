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
package jp.ikedam.jenkins.plugins.scoringloadbalancer;

import hudson.DescriptorExtensionList;
import hudson.Extension;
import hudson.init.InitMilestone;
import hudson.init.Initializer;
import hudson.model.Describable;
import hudson.model.Descriptor;
import hudson.model.LoadBalancer;
import hudson.model.Node;
import hudson.model.Queue;
import hudson.model.Queue.Task;
import hudson.model.queue.MappingWorksheet;
import hudson.model.queue.MappingWorksheet.ExecutorChunk;
import hudson.model.queue.MappingWorksheet.Mapping;
import hudson.model.queue.MappingWorksheet.WorkChunk;
import hudson.model.queue.SubTask;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import jenkins.model.Jenkins;
import net.sf.json.JSONObject;
import org.jenkinsci.Symbol;
import org.jspecify.annotations.NonNull;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.StaplerRequest2;

/**
 * LoadBalancer using scores of nodes.
 * <p>
 * Decides the nodes to execute tasks depending on scores of nodes.
 * Scoring is performed by {@link ScoringRule}s enabled in System Configuration page.
 */
public class ScoringLoadBalancer extends LoadBalancer implements Describable<ScoringLoadBalancer> {
    private static final Logger LOGGER = Logger.getLogger(ScoringLoadBalancer.class.getName());

    /**
     * Replaces {@link LoadBalancer} registered to Jenkins to ScoringLoadBalancer.
     * <p>
     * The {@link LoadBalancer} originally registered are used as one to fall back.
     */
    @Initializer(after = InitMilestone.PLUGINS_STARTED, fatal = false)
    public static void installLoadBalancer() {
        LOGGER.info("Replace LoadBalancer to ScoringLoadBalancer");
        Queue q = Jenkins.get().getQueue();
        LoadBalancer fallback = q.getLoadBalancer();
        q.setLoadBalancer(new ScoringLoadBalancer(fallback));
    }

    private final LoadBalancer fallback;

    /**
     * Returns the {@link LoadBalancer} used when this one is disabled or fails.
     *
     * @return {@link LoadBalancer} to fall back
     */
    public LoadBalancer getFallback() {
        return fallback;
    }

    /**
     * Returns the {@link ScoringRule}s currently enabled in the System Configuration page.
     *
     * @return list of {@link ScoringRule}s
     */
    public List<ScoringRule> getScoringRuleList() {
        return getDescriptor().getScoringRuleList();
    }

    /**
     * Return whether this LoadBalancer is enabled.
     * <p>
     * If disabled, simply call LoadBalancer to fall back.
     *
     * @return whether this LoadBalancer is enabled.
     */
    public boolean isEnabled() {
        return getDescriptor().isEnabled();
    }

    /**
     * Returns whether to log calculated scores.
     *
     * @return whether to log calculated scores.
     */
    public boolean isReportScoresEnabled() {
        return getDescriptor().isReportScoresEnabled();
    }

    /**
     * Returns whether to enable the workaround for simultaneous builds, which throttles builds / only allows a single
     * build to start within a certain time.
     *
     * @return whether to enable the workaround and throttle builds.
     */
    public boolean isSimultaneousBuildsWorkaroundEnabled() {
        return getDescriptor().isSimultaneousBuildsWorkaroundEnabled();
    }

    /**
     * Returns the throttle time of the workaround for simultaneous builds, which only allows a single build to start
     * within the amount of milliseconds that is returned by this method.
     *
     * @return the throttle time in milliseconds of the workaround.
     */
    public int getSimultaneousBuildsWorkaroundThrottleTime() {
        return getDescriptor().getSimultaneousBuildsWorkaroundThrottleTime();
    }

    /**
     * Constructor.
     *
     * @param fallback LoadBalancer to fall back. Specify originally registered LoadBalancer.
     */
    public ScoringLoadBalancer(LoadBalancer fallback) {
        this.fallback = fallback;
    }

    private long lastEvaluation = -1;

    /**
     * Decides nodes to run tasks on.
     * <p>
     * If this LoadBalancer is disabled, or scoring fails with an exception, the decision is delegated
     * to the {@link LoadBalancer} to fall back.
     *
     * @param task the root task.
     * @param worksheet an object containing information of subtasks to execute and nodes tasks can execute on.
     *
     * @return mapping from subtasks to nodes, or {@code null} if no proper mapping is found now.
     *
     * @see hudson.model.LoadBalancer#map(hudson.model.Queue.Task, hudson.model.queue.MappingWorksheet)
     */
    @Override
    public Mapping map(@NonNull Task task, MappingWorksheet worksheet) {
        if (isSimultaneousBuildsWorkaroundEnabled()) {
            // Jenkins provides incomplete executors for simultaneous builds - throttle build starts:
            // abort if last call isn't that long ago:
            if (lastEvaluation > System.currentTimeMillis() - getSimultaneousBuildsWorkaroundThrottleTime()) {
                return null;
            }
            this.lastEvaluation = System.currentTimeMillis();
        }

        Mapping m = worksheet.new Mapping();

        // retrieve scoringRuleList not to behave inconsistently when configuration is updated.
        List<ScoringRule> scoringRuleList = getScoringRuleList();

        if (isEnabled()) {
            try {
                if (assignGreedily(m, task, worksheet, scoringRuleList)) {
                    return m;
                } else {
                    return null;
                }
            } catch (Exception e) {
                LOGGER.log(
                        Level.SEVERE, "Failed to load balance with scores: fallback to preconfigured LoadBalancer", e);
            }
        }

        if (getFallback() != null) {
            return getFallback().map(task, worksheet);
        }

        LOGGER.severe("No LoadBalancer to fall back is defined: Builds are NEVER launched.");
        return null;
    }

    /**
     * Decide nodes to execute all subtasks on, starting from the first subtask.
     *
     * @param m the mapping to fill in
     * @param task the root task
     * @param worksheet the worksheet containing subtasks and applicable nodes
     * @param scoringRuleList the scoring rules to apply
     * @return whether a proper assignment is found.
     * @throws Exception if a {@link ScoringRule} fails
     * @see #assignGreedily(Mapping, Task, MappingWorksheet, List, int)
     */
    private boolean assignGreedily(Mapping m, Task task, MappingWorksheet worksheet, List<ScoringRule> scoringRuleList)
            throws Exception {
        return assignGreedily(m, task, worksheet, scoringRuleList, 0);
    }

    /**
     * Decide nodes to execute subtasks on.
     * <p>
     * Decides in a greedy and recursive way as following steps:
     * <ol>
     *   <li>Pick the first subtask</li>
     *   <li>Score all nodes by calling all enabled {@link ScoringRule}</li>
     *   <li>Pick the node with the highest score. Assign that node to the current subtask.</li>
     *   <li>Pick the next subtask, and back to 2. Scoring is performed for each subtask,
     *     for the case scores differ for each subtask.</li>
     *   <li>If assignment is failed (e.g. some constraints are broken), pick the next node, and back to 3.</li>
     *   <li>If assignment is succeeded, return that assignment.</li>
     * </ol>
     *
     * @param m the mapping to fill in
     * @param task the root task
     * @param worksheet the worksheet containing subtasks and applicable nodes
     * @param scoringRuleList the scoring rules to apply
     * @param targetWorkChunk the index of the subtask (work chunk) to assign in this call
     * @return whether a proper assignment is found.
     *
     * @throws Exception if a {@link ScoringRule} fails
     */
    private boolean assignGreedily(
            Mapping m, Task task, MappingWorksheet worksheet, List<ScoringRule> scoringRuleList, int targetWorkChunk)
            throws Exception {
        if (targetWorkChunk >= worksheet.works.size()) {
            return m.isCompletelyValid();
        }

        // Current target work chunk (subtask).
        WorkChunk wc = worksheet.works(targetWorkChunk);

        // Initialize nodes-to-scores map.
        List<ExecutorChunk> executors = new ArrayList<>(wc.applicableExecutorChunks());
        NodesScore nodesScore = new NodesScore(executors);

        // Score nodes by calling enabled ScoringRules.
        for (ScoringRule scoringRule : getScoringRuleList()) {
            if (!scoringRule.updateScores(task, wc, m, nodesScore)) {
                break;
            }
        }

        sortExecutors(executors, nodesScore);

        if (isReportScoresEnabled()) {
            reportScores(wc, executors, nodesScore);
        }

        for (ExecutorChunk ec : executors) {
            if (nodesScore.isInvalid(ec)) {
                continue;
            }
            m.assign(targetWorkChunk, ec);
            if (m.isPartiallyValid() && assignGreedily(m, task, worksheet, scoringRuleList, targetWorkChunk + 1)) {
                return true;
            }
        }

        m.assign(targetWorkChunk, null); // Reset assignment

        return false;
    }

    /**
     * Sort {@link ExecutorChunk}s (that is, nodes) by scores, highest score first.
     * <p>
     * Executors are shuffled before sorting, so nodes with the same score are chosen randomly.
     *
     * @param executors list of executors to sort (modified in place)
     * @param nodesScore the scores of the executors
     */
    protected void sortExecutors(List<ExecutorChunk> executors, NodesScore nodesScore) {
        Collections.shuffle(executors);
        executors.sort(nodesScore.new ExecutorComparator());
    }

    /**
     * Log scores. For diagnostics purpose.
     *
     * @param wc the work chunk (subtask) the scores are calculated for
     * @param executors list of executors, in the order they are going to be tried
     * @param nodesScore the scores of the executors
     */
    protected void reportScores(WorkChunk wc, List<ExecutorChunk> executors, NodesScore nodesScore) {
        List<String> lines = new ArrayList<>();
        List<String> wcs = wc.stream().map(SubTask::toString).collect(Collectors.toList());
        lines.add(String.format("Scoring for %s:", String.join(",", wcs)));
        for (ExecutorChunk ec : executors) {
            lines.add(String.format("  %20s: %4d", ec.getName(), nodesScore.getScore(ec)));
        }
        LOGGER.info(() -> String.join(System.lineSeparator(), lines));
    }

    /**
     * Returns the instance of {@link DescriptorImpl}.
     *
     * @return the instance of {@link DescriptorImpl}.
     * @see hudson.model.Describable#getDescriptor()
     */
    @Override
    public DescriptorImpl getDescriptor() {
        return (DescriptorImpl) Jenkins.get().getDescriptorOrDie(getClass());
    }

    /**
     * Descriptor for {@link ScoringLoadBalancer}
     * <p>
     * Manages views and holds configuration for {@link ScoringLoadBalancer}.
     */
    @Extension
    @Symbol("scoringLoadBalancer")
    public static class DescriptorImpl extends Descriptor<ScoringLoadBalancer> {
        private boolean enabled = true;

        /**
         * Returns whether ScoringLoadBalancer is enabled
         *
         * @return whether ScoringLoadBalancer is enabled
         */
        public boolean isEnabled() {
            return enabled;
        }

        private boolean reportScoresEnabled = false;

        /**
         * Returns whether to log scores of nodes in each load balancing calculation.
         * <p>
         * Enabling this makes many outputs, and not good for production environments.
         *
         * @return whether to log scores of nodes
         */
        public boolean isReportScoresEnabled() {
            return reportScoresEnabled;
        }

        private boolean simultaneousBuildsWorkaroundEnabled = false;

        /**
         * Returns whether to enable the workaround for simultaneous builds, which throttles builds / only allows a
         * single build to start within a certain time.
         *
         * @return whether to enable the workaround and throttle builds.
         */
        public boolean isSimultaneousBuildsWorkaroundEnabled() {
            return simultaneousBuildsWorkaroundEnabled;
        }

        private int simultaneousBuildsWorkaroundThrottleTime = 1000;

        /**
         * Returns the throttle time of the workaround for simultaneous builds, which only allows a single build to
         * start within the amount of milliseconds that is returned by this method.
         *
         * @return the throttle time in milliseconds of the workaround.
         */
        public int getSimultaneousBuildsWorkaroundThrottleTime() {
            return simultaneousBuildsWorkaroundThrottleTime;
        }

        private List<ScoringRule> scoringRuleList = Collections.emptyList();

        /**
         * Returns the list of enabled scoring rules.
         *
         * @return the enabled scoring rules.
         */
        public List<ScoringRule> getScoringRuleList() {
            return scoringRuleList;
        }

        /**
         * Constructor.
         * <p>
         * Restore configurations.
         */
        public DescriptorImpl() {
            load();
        }

        /**
         * Update and store configuration.
         * <p>
         * Optional settings are reset to their defaults before data-binding, so that settings
         * omitted from the submitted form (e.g. unchecked checkboxes) are not left with stale values.
         *
         * @param req the Stapler request of the submitted configuration form
         * @param json the submitted configuration, as JSON
         *
         * @return {@code true} if the configuration is updated and saved
         *
         * @throws Descriptor.FormException if the submitted configuration is invalid
         *
         * @see hudson.model.Descriptor#configure(org.kohsuke.stapler.StaplerRequest2, net.sf.json.JSONObject)
         */
        @Override
        public boolean configure(StaplerRequest2 req, JSONObject json) throws Descriptor.FormException {
            // reset optional authentication to default before data-binding
            this.enabled = true;
            this.reportScoresEnabled = false;
            this.simultaneousBuildsWorkaroundEnabled = false;
            this.simultaneousBuildsWorkaroundThrottleTime = 1000;
            req.bindJSON(this, json);
            save();
            return true;
        }

        /**
         * Updates and stores configuration directly, without a form submission.
         * <p>
         * Used for testing purpose.
         *
         * @param enabled whether ScoringLoadBalancer is enabled
         * @param reportScoresEnabled whether to log scores of nodes
         * @param simultaneousBuildsWorkaroundEnabled whether to enable the workaround for simultaneous builds
         * @param simultaneousBuildsWorkaroundThrottleTime the throttle time of the workaround, in milliseconds
         * @param scoringRuleList the scoring rules to enable
         * @return always {@code true}
         */
        public boolean configure(
                boolean enabled,
                boolean reportScoresEnabled,
                boolean simultaneousBuildsWorkaroundEnabled,
                int simultaneousBuildsWorkaroundThrottleTime,
                List<ScoringRule> scoringRuleList) {
            this.enabled = enabled;
            this.reportScoresEnabled = reportScoresEnabled;
            this.simultaneousBuildsWorkaroundEnabled = simultaneousBuildsWorkaroundEnabled;
            this.simultaneousBuildsWorkaroundThrottleTime = simultaneousBuildsWorkaroundThrottleTime;
            this.scoringRuleList = scoringRuleList;
            save();
            return true;
        }

        /**
         * Updates and stores configuration directly, without a form submission.
         * <p>
         * Varargs variant of
         * {@link #configure(boolean, boolean, boolean, int, List)}.
         * Used for testing purpose.
         *
         * @param enabled whether ScoringLoadBalancer is enabled
         * @param reportScoresEnabled whether to log scores of nodes
         * @param simultaneousBuildsWorkaroundEnabled whether to enable the workaround for simultaneous builds
         * @param simultaneousBuildsWorkaroundThrottleTime the throttle time of the workaround, in milliseconds
         * @param scoringRules the scoring rules to enable
         * @return always {@code true}
         */
        public boolean configure(
                boolean enabled,
                boolean reportScoresEnabled,
                boolean simultaneousBuildsWorkaroundEnabled,
                int simultaneousBuildsWorkaroundThrottleTime,
                ScoringRule... scoringRules) {
            return configure(
                    enabled,
                    reportScoresEnabled,
                    simultaneousBuildsWorkaroundEnabled,
                    simultaneousBuildsWorkaroundThrottleTime,
                    Arrays.asList(scoringRules));
        }

        @DataBoundSetter
        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        @DataBoundSetter
        public void setReportScoresEnabled(boolean reportScoresEnabled) {
            this.reportScoresEnabled = reportScoresEnabled;
        }

        @DataBoundSetter
        public void setSimultaneousBuildsWorkaroundEnabled(boolean simultaneousBuildsWorkaroundEnabled) {
            this.simultaneousBuildsWorkaroundEnabled = simultaneousBuildsWorkaroundEnabled;
        }

        @DataBoundSetter
        public void setSimultaneousBuildsWorkaroundThrottleTime(int simultaneousBuildsWorkaroundThrottleTime) {
            this.simultaneousBuildsWorkaroundThrottleTime = simultaneousBuildsWorkaroundThrottleTime;
        }

        @DataBoundSetter
        public void setScoringRuleList(List<ScoringRule> scoringRuleList) {
            this.scoringRuleList = scoringRuleList;
        }

        /**
         * Returns the name to display.
         * <p>
         * Displayed in System Configuration page as a section title.
         *
         * @return the name to display
         * @see hudson.model.Descriptor#getDisplayName()
         */
        @Override
        public String getDisplayName() {
            return Messages.ScoringLoadBalancer_DisplayName();
        }

        /**
         * Returns all {@link ScoringRule}s registered to Jenkins.
         *
         * @return list of {@link Descriptor} of {@link ScoringRule}s.
         */
        public DescriptorExtensionList<ScoringRule, Descriptor<ScoringRule>> getAllScoringRuleList() {
            return ScoringRule.all();
        }
    }

    /**
     * Holds scores of nodes.
     * <p>
     * A node with a larger score is preferred to use.
     */
    public static class NodesScore {
        private final Map<Node, ExecutorChunk> nodeExecutorMap;
        private final Map<ExecutorChunk, Integer> executorScoreMap;
        private final Set<ExecutorChunk> invalidExecutors;

        /**
         * Constructor
         * <p>
         * Initialize scores for each node to 0.
         *
         * @param executors the executors to score
         */
        public NodesScore(Collection<ExecutorChunk> executors) {
            nodeExecutorMap = new HashMap<>(executors.size());
            executorScoreMap = new HashMap<>(executors.size());
            invalidExecutors = new HashSet<>();

            for (ExecutorChunk executor : executors) {
                nodeExecutorMap.put(executor.node, executor);
                executorScoreMap.put(executor, 0);
            }
        }

        /**
         * Get nodes to score.
         * <p>
         * same to retrieve {@link ExecutorChunk#node} for {@link NodesScore#getExecutorChunks()}
         *
         * @return nodes to score.
         */
        public Collection<Node> getNodes() {
            return nodeExecutorMap.keySet();
        }

        /**
         * Get executors to score.
         *
         * @return executors to score.
         */
        public Collection<ExecutorChunk> getExecutorChunks() {
            return executorScoreMap.keySet();
        }

        /**
         * Add score to the node.
         *
         * @param node the node to add the score to
         * @param score the score to add (maybe negative)
         */
        public void addScore(Node node, int score) {
            addScore(nodeExecutorMap.get(node), score);
        }

        /**
         * Add score to the node.
         * <p>
         * Same to call {@link NodesScore#addScore(Node, int)} for executor.node
         *
         * @param executor the executor to add the score to
         * @param score the score to add (maybe negative)
         */
        public void addScore(ExecutorChunk executor, int score) {
            executorScoreMap.put(executor, executorScoreMap.get(executor) + score);
        }

        /**
         * Reset the score of the node to 0.
         *
         * @param node the node whose score is reset
         */
        public void resetScore(Node node) {
            resetScore(nodeExecutorMap.get(node));
        }

        /**
         * Reset the score of the node to 0.
         * <p>
         * Same to call {@link NodesScore#resetScore(Node)} for executor.node
         *
         * @param executor the executor whose score is reset
         */
        public void resetScore(ExecutorChunk executor) {
            executorScoreMap.put(executor, 0);
        }

        /**
         * Get the score of the node.
         *
         * @param node the node to get the score of
         * @return the score of the node
         */
        public int getScore(Node node) {
            return getScore(nodeExecutorMap.get(node));
        }

        /**
         * Get the score of the node.
         * <p>
         * Same to call {@link NodesScore#getScore(Node)} for executor.node.
         *
         * @param executor the executor to get the score of
         * @return the score of the executor
         */
        public int getScore(ExecutorChunk executor) {
            return executorScoreMap.get(executor);
        }

        /**
         * Make the task not run on this node.
         * <p>
         * Same to call {@link NodesScore#markInvalid(Node)} for executor.node.
         *
         * @param executor the executor to mark invalid
         */
        public void markInvalid(ExecutorChunk executor) {
            invalidExecutors.add(executor);
        }

        /**
         * Make the task not run on this node.
         *
         * @param node the node to mark invalid
         */
        public void markInvalid(Node node) {
            markInvalid(nodeExecutorMap.get(node));
        }

        /**
         * Reset invalid marks on all nodes.
         */
        public void resetInvalid() {
            invalidExecutors.clear();
        }

        /**
         * Mark all nodes invalid.
         */
        public void markAllInvalid() {
            invalidExecutors.addAll(executorScoreMap.keySet());
        }

        /**
         * Returns whether the task must not run on this node.
         * <p>
         * Same to call {@link NodesScore#isInvalid(Node)} for executor.node.
         *
         * @param executor the executor to check
         * @return whether the executor is marked invalid
         */
        public boolean isInvalid(ExecutorChunk executor) {
            return invalidExecutors.contains(executor);
        }

        /**
         * Returns whether the task must not run on this node.
         *
         * @param node the node to check
         * @return whether the node is marked invalid
         */
        public boolean isInvalid(Node node) {
            return isInvalid(nodeExecutorMap.get(node));
        }

        /**
         * Comparator for sorting {@link ExecutorChunk}
         * <p>
         * Orders executors by score, highest score first.
         */
        public class ExecutorComparator implements Comparator<ExecutorChunk> {
            @Override
            public int compare(ExecutorChunk o1, ExecutorChunk o2) {
                return getScore(o2) - getScore(o1);
            }
        }
    }
}
