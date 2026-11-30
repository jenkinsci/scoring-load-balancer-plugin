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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import hudson.model.Result;
import hudson.model.Slave;
import java.util.List;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer.DescriptorImpl;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer.NodesScore;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.testutils.TestingScoringRule;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Tests {@link BuildResultScoringRule} with Pipeline jobs.
 */
@WithJenkins
class BuildResultScoringRulePipelineTest {
    private JenkinsRule j;

    private TestingScoringRule testScoringRule;
    private Slave node1;
    private Slave node2;
    private Slave node3;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        testScoringRule = new TestingScoringRule();
        node1 = j.createOnlineSlave();
        node2 = j.createOnlineSlave();
        node3 = j.createOnlineSlave();

        DescriptorImpl descriptor = (DescriptorImpl) j.jenkins.getDescriptorOrDie(ScoringLoadBalancer.class);
        descriptor.configure(true, true, false, 0, new BuildResultScoringRule(10, 10, -1, 2, -1, -2), testScoringRule);
    }

    private WorkflowJob createJob(String script) throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class);
        job.setDefinition(new CpsFlowDefinition(script, true));
        return job;
    }

    private void run(WorkflowJob job, Result expected) throws Exception {
        j.buildAndAssertStatus(expected, job);
    }

    private void setScript(WorkflowJob job, String script) throws Exception {
        job.setDefinition(new CpsFlowDefinition(script, true));
    }

    private static String nodeScript(String label, String body) {
        return "node('" + label + "') { " + body + " }";
    }

    private NodesScore scoreOfNextBuild(WorkflowJob job) throws Exception {
        testScoringRule.clear();
        setScript(job, "node { }");
        run(job, Result.SUCCESS);
        assertEquals(1, testScoringRule.nodesScoreList.size());
        return testScoringRule.nodesScoreList.get(0);
    }

    @Test
    void testScoreSuccess() throws Exception {
        WorkflowJob job = createJob(nodeScript(node1.getNodeName(), ""));
        run(job, Result.SUCCESS);

        NodesScore score = scoreOfNextBuild(job);
        assertEquals(20, score.getScore(node1));
        assertEquals(0, score.getScore(node2));
        assertEquals(0, score.getScore(node3));
        assertEquals(0, score.getScore(j.jenkins));
    }

    @Test
    void testScoreFailure() throws Exception {
        WorkflowJob job = createJob(nodeScript(node1.getNodeName(), "error 'failed'"));
        run(job, Result.FAILURE);

        NodesScore score = scoreOfNextBuild(job);
        assertEquals(-20, score.getScore(node1));
        assertEquals(0, score.getScore(node2));
    }

    @Test
    void testScoreUnstable() throws Exception {
        WorkflowJob job = createJob(nodeScript(node1.getNodeName(), "unstable 'unstable'"));
        run(job, Result.UNSTABLE);

        NodesScore score = scoreOfNextBuild(job);
        assertEquals(-10, score.getScore(node1));
        assertEquals(0, score.getScore(node2));
    }

    @Test
    void testNodesAreNotRecordedWithoutRule() throws Exception {
        DescriptorImpl descriptor = (DescriptorImpl) j.jenkins.getDescriptorOrDie(ScoringLoadBalancer.class);
        descriptor.configure(true, true, false, 0, testScoringRule);

        WorkflowJob job = createJob(nodeScript(node1.getNodeName(), ""));
        WorkflowRun build = j.buildAndAssertSuccess(job);
        assertNull(build.getAction(BuildResultScoringNodesAction.class));
    }

    @Test
    void testNodesAreNotRecordedWhenDisabled() throws Exception {
        DescriptorImpl descriptor = (DescriptorImpl) j.jenkins.getDescriptorOrDie(ScoringLoadBalancer.class);
        descriptor.configure(false, true, false, 0, new BuildResultScoringRule(10, 10, -1, 2, -1, -2));

        WorkflowJob job = createJob(nodeScript(node1.getNodeName(), ""));
        WorkflowRun build = j.buildAndAssertSuccess(job);
        assertNull(build.getAction(BuildResultScoringNodesAction.class));
    }

    @Test
    void testNodesAreRecordedWithRule() throws Exception {
        WorkflowJob job = createJob(nodeScript(node1.getNodeName(), ""));
        WorkflowRun build = j.buildAndAssertSuccess(job);
        assertEquals(
                List.of(node1.getNodeName()),
                build.getAction(BuildResultScoringNodesAction.class).getNodeNames());
    }

    @Test
    void testScoreBuiltInNode() throws Exception {
        WorkflowJob job = createJob(nodeScript(j.jenkins.getSelfLabel().getName(), ""));
        run(job, Result.SUCCESS);

        NodesScore score = scoreOfNextBuild(job);
        assertEquals(20, score.getScore(j.jenkins));
        assertEquals(0, score.getScore(node1));
    }

    @Test
    void testScoreSeveralNodesInOneRun() throws Exception {
        WorkflowJob job = createJob(nodeScript(node1.getNodeName(), "") + "\n" + nodeScript(node2.getNodeName(), ""));
        run(job, Result.SUCCESS);

        NodesScore score = scoreOfNextBuild(job);
        assertEquals(20, score.getScore(node1));
        assertEquals(20, score.getScore(node2));
        assertEquals(0, score.getScore(node3));
    }

    @Test
    void testScoreDeclarativeStageAgents() throws Exception {
        WorkflowJob job = createJob("pipeline {\n"
                + "  agent none\n"
                + "  stages {\n"
                + "    stage('a') {\n"
                + "      agent { label '" + node1.getNodeName() + "' }\n"
                + "      steps { echo 'a' }\n"
                + "    }\n"
                + "    stage('b') {\n"
                + "      agent { label '" + node2.getNodeName() + "' }\n"
                + "      steps { echo 'b' }\n"
                + "    }\n"
                + "  }\n"
                + "}");
        run(job, Result.SUCCESS);

        NodesScore score = scoreOfNextBuild(job);
        assertEquals(20, score.getScore(node1));
        assertEquals(20, score.getScore(node2));
        assertEquals(0, score.getScore(node3));
    }

    @Test
    void testOnlyLastResultPerNodeCounts() throws Exception {
        WorkflowJob job = createJob(nodeScript(node1.getNodeName(), "error 'failed'"));
        run(job, Result.FAILURE);
        setScript(job, nodeScript(node1.getNodeName(), ""));
        run(job, Result.SUCCESS);
        setScript(job, nodeScript(node2.getNodeName(), ""));
        run(job, Result.SUCCESS);

        // #4 is the current run and is skipped.
        // node2: #3 -> 2 * 10, node1: #2 (one build older) -> 2 * 9
        NodesScore score = scoreOfNextBuild(job);
        assertEquals(20, score.getScore(node2));
        assertEquals(18, score.getScore(node1));
    }

    @Test
    void testRunInProgressIsNotScored() throws Exception {
        WorkflowJob job = createJob(nodeScript(node1.getNodeName(), ""));
        run(job, Result.SUCCESS);

        // A concurrent run in progress with a provisional result.
        // (on the built-in node, which has a free executor left)
        setScript(job, nodeScript(j.jenkins.getSelfLabel().getName(), "unstable 'provisional'\n sleep 300"));
        WorkflowRun running = job.scheduleBuild2(0).waitForStart();
        j.waitForMessage("Sleeping for", running);

        // #2 is in progress and skipped (it still takes a slot), #1 is one build older.
        NodesScore score = scoreOfNextBuild(job);
        assertEquals(18, score.getScore(node1));
        assertEquals(0, score.getScore(j.jenkins));

        running.getExecutor().interrupt();
        j.waitForCompletion(running);
    }

    @Test
    void testRemovedNodeIsIgnored() throws Exception {
        WorkflowJob job = createJob(nodeScript(node3.getNodeName(), ""));
        run(job, Result.SUCCESS);
        setScript(job, nodeScript(node1.getNodeName(), ""));
        run(job, Result.SUCCESS);

        j.jenkins.removeNode(node3);

        NodesScore score = scoreOfNextBuild(job);
        assertEquals(20, score.getScore(node1));
        assertEquals(0, score.getScore(node2));
        assertEquals(0, score.getScore(j.jenkins));
    }

    @Test
    void testPipelineWithoutNodeStep() throws Exception {
        WorkflowJob job = createJob("echo 'no node'");
        run(job, Result.SUCCESS);

        NodesScore score = scoreOfNextBuild(job);
        assertEquals(0, score.getScore(node1));
        assertEquals(0, score.getScore(j.jenkins));
    }
}
