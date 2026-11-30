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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import hudson.model.*;
import hudson.model.labels.LabelExpression;
import hudson.model.queue.MappingWorksheet.Mapping;
import hudson.model.queue.MappingWorksheet.WorkChunk;
import hudson.model.queue.SubTask;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer.DescriptorImpl;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringRule;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.testutils.DummySubTask;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.testutils.TestingScoringRule;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.testutils.TriggerOtherProjectProperty;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.FailureBuilder;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.SleepBuilder;
import org.jvnet.hudson.test.UnstableBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Tests {@link BuildResultScoringRule} using a Jenkins test instance.
 *
 * <p>Verifies that node scores are calculated correctly based on build results,
 * including successful, unstable, failed, and aborted builds, as well as
 * build-count limits and subtask execution.</p>
 */
@WithJenkins
class BuildResultScoringRuleJenkinsTest {
    private static final int BUILD_TIMEOUT = 10;
    private static final int SLEEP_BEFORE_BUILD = 3;

    private JenkinsRule j;

    TestingScoringRule testScoringRule;
    Slave node1;
    Slave node2;
    Slave node3;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        testScoringRule = new TestingScoringRule();
        node1 = j.createOnlineSlave();
        node2 = j.createOnlineSlave();
        node3 = j.createOnlineSlave();
    }

    private void setScoringRule(ScoringRule scoringRule) {
        DescriptorImpl descriptor = (DescriptorImpl) j.jenkins.getDescriptorOrDie(ScoringLoadBalancer.class);
        descriptor.configure(true, true, false, 0, scoringRule, testScoringRule);
    }

    @Test
    void testScoreSuccess() throws Exception {
        setScoringRule(new BuildResultScoringRule(10, 10, -1, 2, -1, -2));

        FreeStyleProject p = j.createFreeStyleProject();
        String builtIn = j.jenkins.getSelfLabel().getName();

        // #1 master success
        // #2 node1 success
        p.setAssignedLabel(LabelExpression.parseExpression(builtIn));
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));
        p.setAssignedLabel(LabelExpression.parseExpression(node1.getNodeName()));
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        // #3 test
        testScoringRule.clear();
        p.setAssignedLabel(null);
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        assertEquals(1, testScoringRule.nodesScoreList.size());
        assertEquals(18, testScoringRule.nodesScoreList.get(0).getScore(j.jenkins));
        assertEquals(20, testScoringRule.nodesScoreList.get(0).getScore(node1));
        assertEquals(0, testScoringRule.nodesScoreList.get(0).getScore(node2));
        assertEquals(0, testScoringRule.nodesScoreList.get(0).getScore(node3));

        // test only depends on last result.
        // #4 master failure
        // #5 node1 success
        // #6 master success
        p.getBuildersList().add(new FailureBuilder());
        p.setAssignedLabel(LabelExpression.parseExpression(builtIn));
        j.assertBuildStatus(Result.FAILURE, p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        p.getBuildersList().clear();
        p.setAssignedLabel(LabelExpression.parseExpression(node1.getNodeName()));
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        p.setAssignedLabel(LabelExpression.parseExpression(builtIn));
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        // #7 test
        testScoringRule.clear();
        p.setAssignedLabel(null);
        p.getBuildersList().clear();
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        assertEquals(1, testScoringRule.nodesScoreList.size());
        assertEquals(20, testScoringRule.nodesScoreList.get(0).getScore(j.jenkins));
        assertEquals(18, testScoringRule.nodesScoreList.get(0).getScore(node1));
        assertEquals(0, testScoringRule.nodesScoreList.get(0).getScore(node2));
        assertEquals(0, testScoringRule.nodesScoreList.get(0).getScore(node3));
    }

    @Test
    void testScoreUnstable() throws Exception {
        setScoringRule(new BuildResultScoringRule(10, 10, -1, 2, -1, -2));

        FreeStyleProject p = j.createFreeStyleProject();
        String builtIn = j.jenkins.getSelfLabel().getName();

        // #1 master unstable
        // #2 node1 unstable
        p.getBuildersList().add(new UnstableBuilder());
        p.setAssignedLabel(LabelExpression.parseExpression(builtIn));
        j.assertBuildStatus(Result.UNSTABLE, p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));
        p.setAssignedLabel(LabelExpression.parseExpression(node1.getNodeName()));
        j.assertBuildStatus(Result.UNSTABLE, p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        // #3 test (node2)
        disconnect(node3);
        testScoringRule.clear();
        p.getBuildersList().clear();
        p.setAssignedLabel(null);
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        assertEquals(1, testScoringRule.nodesScoreList.size());
        assertEquals(-9, testScoringRule.nodesScoreList.get(0).getScore(j.jenkins));
        assertEquals(-10, testScoringRule.nodesScoreList.get(0).getScore(node1));
        assertEquals(0, testScoringRule.nodesScoreList.get(0).getScore(node2));
        reconnect(node3);

        // test only depends on last result.
        // #4 master success
        // #5 node1 unstable
        // #6 master unstable
        p.setAssignedLabel(LabelExpression.parseExpression(builtIn));
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        p.getBuildersList().add(new UnstableBuilder());
        p.setAssignedLabel(LabelExpression.parseExpression(node1.getNodeName()));
        j.assertBuildStatus(Result.UNSTABLE, p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        p.setAssignedLabel(LabelExpression.parseExpression(builtIn));
        j.assertBuildStatus(Result.UNSTABLE, p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        // #7 test
        testScoringRule.clear();
        p.setAssignedLabel(null);
        p.getBuildersList().clear();
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        assertEquals(1, testScoringRule.nodesScoreList.size());
        assertEquals(-10, testScoringRule.nodesScoreList.get(0).getScore(j.jenkins));
        assertEquals(-9, testScoringRule.nodesScoreList.get(0).getScore(node1));
        assertEquals(14, testScoringRule.nodesScoreList.get(0).getScore(node2));
        assertEquals(0, testScoringRule.nodesScoreList.get(0).getScore(node3));
    }

    @Test
    void testScoreFailure() throws Exception {
        setScoringRule(new BuildResultScoringRule(10, 10, -1, 2, -1, -2));

        FreeStyleProject p = j.createFreeStyleProject();
        String builtIn = j.jenkins.getSelfLabel().getName();

        // #1 master unstable
        // #2 node1 unstable
        p.getBuildersList().add(new FailureBuilder());
        p.setAssignedLabel(LabelExpression.parseExpression(builtIn));
        j.assertBuildStatus(Result.FAILURE, p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));
        p.setAssignedLabel(LabelExpression.parseExpression(node1.getNodeName()));
        j.assertBuildStatus(Result.FAILURE, p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        // #3 test (node2)
        disconnect(node3);
        testScoringRule.clear();
        p.getBuildersList().clear();
        p.setAssignedLabel(null);
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));
        reconnect(node3);

        assertEquals(1, testScoringRule.nodesScoreList.size());
        assertEquals(-18, testScoringRule.nodesScoreList.get(0).getScore(j.jenkins));
        assertEquals(-20, testScoringRule.nodesScoreList.get(0).getScore(node1));
        assertEquals(0, testScoringRule.nodesScoreList.get(0).getScore(node2));

        // test only depends on last result.
        // #4 master success
        // #5 node1 unstable
        // #6 master unstable
        p.setAssignedLabel(LabelExpression.parseExpression(builtIn));
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        p.getBuildersList().add(new FailureBuilder());
        p.setAssignedLabel(LabelExpression.parseExpression(node1.getNodeName()));
        j.assertBuildStatus(Result.FAILURE, p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        p.setAssignedLabel(LabelExpression.parseExpression(builtIn));
        j.assertBuildStatus(Result.FAILURE, p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        // #7 test
        testScoringRule.clear();
        p.setAssignedLabel(null);
        p.getBuildersList().clear();
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        assertEquals(1, testScoringRule.nodesScoreList.size());
        assertEquals(-20, testScoringRule.nodesScoreList.get(0).getScore(j.jenkins));
        assertEquals(-18, testScoringRule.nodesScoreList.get(0).getScore(node1));
        assertEquals(14, testScoringRule.nodesScoreList.get(0).getScore(node2));
        assertEquals(0, testScoringRule.nodesScoreList.get(0).getScore(node3));
    }

    @Test
    void testScoreAbort() throws Exception {
        setScoringRule(new BuildResultScoringRule(10, 10, -1, 2, -1, -2));

        FreeStyleProject p = j.createFreeStyleProject();
        String builtIn = j.jenkins.getSelfLabel().getName();

        // #1 master success
        // #2 node1 unstable
        // #3 node2 failure
        p.setAssignedLabel(LabelExpression.parseExpression(builtIn));
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        p.setAssignedLabel(LabelExpression.parseExpression(node1.getNodeName()));
        p.getBuildersList().add(new UnstableBuilder());
        j.assertBuildStatus(Result.UNSTABLE, p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        p.setAssignedLabel(LabelExpression.parseExpression(node2.getNodeName()));
        p.getBuildersList().add(new FailureBuilder());
        j.assertBuildStatus(Result.FAILURE, p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        // #4 test (master)
        testScoringRule.clear();
        p.setAssignedLabel(null);
        p.getBuildersList().clear();
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        assertEquals(1, testScoringRule.nodesScoreList.size());
        assertEquals(16, testScoringRule.nodesScoreList.get(0).getScore(j.jenkins));
        assertEquals(-9, testScoringRule.nodesScoreList.get(0).getScore(node1));
        assertEquals(-20, testScoringRule.nodesScoreList.get(0).getScore(node2));
        assertEquals(0, testScoringRule.nodesScoreList.get(0).getScore(node3));

        // #4 master aborted
        // #5 node1 aborted
        // #6 node2 aborted
        // #7 node3 aborted
        // p.scheduleBuild2(0).cancel() seems not work...
        p.getBuildersList().add(new SleepBuilder(60 * 1000));

        p.setAssignedLabel(LabelExpression.parseExpression(builtIn));
        p.scheduleBuild2(0);
        Thread.sleep(SLEEP_BEFORE_BUILD * 1000);
        for (Executor executor : Objects.requireNonNull(j.jenkins.toComputer()).getExecutors()) {
            if (executor.isBusy()) {
                executor.interrupt(Result.ABORTED);
            }
        }
        j.waitUntilNoActivityUpTo(BUILD_TIMEOUT * 1000);
        j.assertBuildStatus(Result.ABORTED, p.getLastBuild());

        assertEquals(1, node1.getNumExecutors());
        p.setAssignedLabel(LabelExpression.parseExpression(node1.getNodeName()));
        p.scheduleBuild2(0);
        Thread.sleep(SLEEP_BEFORE_BUILD * 1000);
        assertTrue(
                Objects.requireNonNull(node1.toComputer()).getExecutors().get(0).isBusy());
        Objects.requireNonNull(node1.toComputer()).getExecutors().get(0).interrupt(Result.ABORTED);
        j.waitUntilNoActivityUpTo(BUILD_TIMEOUT * 1000);
        j.assertBuildStatus(Result.ABORTED, p.getLastBuild());

        assertEquals(1, node2.getNumExecutors());
        p.setAssignedLabel(LabelExpression.parseExpression(node2.getNodeName()));
        p.scheduleBuild2(0);
        Thread.sleep(SLEEP_BEFORE_BUILD * 1000);
        assertTrue(
                Objects.requireNonNull(node2.toComputer()).getExecutors().get(0).isBusy());
        Objects.requireNonNull(node2.toComputer()).getExecutors().get(0).interrupt(Result.ABORTED);
        j.waitUntilNoActivityUpTo(BUILD_TIMEOUT * 1000);
        j.assertBuildStatus(Result.ABORTED, p.getLastBuild());

        assertEquals(1, node3.getNumExecutors());
        p.setAssignedLabel(LabelExpression.parseExpression(node3.getNodeName()));
        p.scheduleBuild2(0);
        Thread.sleep(SLEEP_BEFORE_BUILD * 1000);
        assertTrue(
                Objects.requireNonNull(node3.toComputer()).getExecutors().get(0).isBusy());
        Objects.requireNonNull(node3.toComputer()).getExecutors().get(0).interrupt(Result.ABORTED);
        j.waitUntilNoActivityUpTo(BUILD_TIMEOUT * 1000);
        j.assertBuildStatus(Result.ABORTED, p.getLastBuild());

        // #8 test
        testScoringRule.clear();
        p.setAssignedLabel(null);
        p.getBuildersList().clear();
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        assertEquals(1, testScoringRule.nodesScoreList.size());
        assertEquals(12, testScoringRule.nodesScoreList.get(0).getScore(j.jenkins));
        assertEquals(-4, testScoringRule.nodesScoreList.get(0).getScore(node1));
        assertEquals(-10, testScoringRule.nodesScoreList.get(0).getScore(node2));
        assertEquals(0, testScoringRule.nodesScoreList.get(0).getScore(node3));
    }

    @Test
    void testNumOfBuilds() throws Exception {
        setScoringRule(new BuildResultScoringRule(3, 10, -1, 1, -1, -1));

        FreeStyleProject p = j.createFreeStyleProject();
        String builtIn = j.jenkins.getSelfLabel().getName();

        // #1 master success
        // #2 node1 success
        p.setAssignedLabel(LabelExpression.parseExpression(builtIn));
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        p.setAssignedLabel(LabelExpression.parseExpression(node1.getNodeName()));
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        // #3 node1 success
        testScoringRule.clear();
        p.setAssignedLabel(null);
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        assertEquals(1, testScoringRule.nodesScoreList.size());
        assertEquals(9, testScoringRule.nodesScoreList.get(0).getScore(j.jenkins));

        // #4 node1 success
        testScoringRule.clear();
        p.setAssignedLabel(null);
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        assertEquals(1, testScoringRule.nodesScoreList.size());
        assertEquals(8, testScoringRule.nodesScoreList.get(0).getScore(j.jenkins));

        // #5 node1 success
        // Run out of NumOfBuilds.
        testScoringRule.clear();
        p.setAssignedLabel(null);
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        assertEquals(1, testScoringRule.nodesScoreList.size());
        assertEquals(0, testScoringRule.nodesScoreList.get(0).getScore(j.jenkins));
    }

    @Test
    void testSubTask() throws Exception {
        setScoringRule(new BuildResultScoringRule(10, 10, -1, 1, -1, -1));

        FreeStyleProject p = j.createFreeStyleProject();
        DummySubTask subtask = new DummySubTask("Subtask", p, 1000);

        p.addProperty(new TriggerOtherProjectProperty(subtask));

        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));
        int i = 0;
        for (i = 0; i < testScoringRule.calledWorkChunkList.size(); ++i) {
            if (subtask.equals(testScoringRule.calledWorkChunkList.get(i).get(0))) {
                break;
            }
        }
        assertTrue(i < testScoringRule.calledWorkChunkList.size());
        for (Node node : testScoringRule.nodesScoreList.get(i).getNodes()) {
            assertEquals(0, testScoringRule.nodesScoreList.get(i).getScore(node));
        }
    }

    @Test
    void testSubTaskWithoutProjectDoesNotSkipFollowingSubTasks() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedLabel(LabelExpression.parseExpression(node1.getNodeName()));
        j.assertBuildStatusSuccess(p.scheduleBuild2(0).get(BUILD_TIMEOUT, TimeUnit.SECONDS));

        SubTask other = mock(SubTask.class);
        WorkChunk wc = mock(WorkChunk.class);
        when(wc.iterator()).thenReturn(List.<SubTask>of(other, p).iterator());
        ScoringLoadBalancer.NodesScore nodesScore = mock(ScoringLoadBalancer.NodesScore.class);
        when(nodesScore.getNodes()).thenReturn(List.of(node1, node2));

        new BuildResultScoringRule(10, 10, -1, 2, -1, -2).updateScores(p, wc, mock(Mapping.class), nodesScore);

        verify(nodesScore).addScore(node1, 20);
    }

    @Test
    void testDescriptor() {
        assertNotNull(j.jenkins.getDescriptorOrDie(BuildResultScoringRule.class));
    }

    private void disconnect(Slave node) throws Exception {
        Computer c = Objects.requireNonNull(node.toComputer());
        c.disconnect(null).get(BUILD_TIMEOUT, TimeUnit.SECONDS);
        c.waitUntilOffline();
    }

    private void reconnect(Slave node) throws Exception {
        Computer c = Objects.requireNonNull(node.toComputer());
        c.connect(true).get(BUILD_TIMEOUT, TimeUnit.SECONDS);
        j.waitOnline(node);
    }
}
