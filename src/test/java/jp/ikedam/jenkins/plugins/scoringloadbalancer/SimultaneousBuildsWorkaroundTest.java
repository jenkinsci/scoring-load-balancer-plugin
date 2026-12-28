/*
 * The MIT License
 *
 * Copyright (c) 2013 IKEDA Yasuyuki
 * Copyright (c) 2024 voruti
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

import static org.junit.jupiter.api.Assertions.*;

import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Queue.Task;
import hudson.model.Slave;
import hudson.model.labels.LabelExpression;
import hudson.model.queue.MappingWorksheet.Mapping;
import hudson.model.queue.MappingWorksheet.WorkChunk;
import hudson.model.queue.QueueTaskFuture;
import hudson.slaves.DumbSlave;
import hudson.slaves.RetentionStrategy;
import java.io.File;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer.DescriptorImpl;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer.NodesScore;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.testutils.DummySubTask;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.testutils.TestingScoringRule;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.testutils.TriggerOtherProjectProperty;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.SleepBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Test the optional workaround feature, which fixes scheduling for builds that are started at the same time.
 */
@WithJenkins
class SimultaneousBuildsWorkaroundTest {

    private static final int BUILD_TIMEOUT = 20;

    private JenkinsRule j;

    TestingScoringRule scoringRule;
    DescriptorImpl descriptor;
    Slave node0;

    FreeStyleProject p1;
    DummySubTask d1;
    FreeStyleProject p2;
    DummySubTask d2;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        scoringRule = new TestingScoringRule();
        descriptor = (DescriptorImpl) j.jenkins.getDescriptorOrDie(ScoringLoadBalancer.class);
        node0 = createOnlineSlave();
    }

    /**
     * Without the workaround, Jenkins sometimes offers incomplete executors for simultaneous builds and the second
     * build lands on the built-in node. That race isn't reproducible reliably, so only the fixed behavior is tested.
     */
    @Test
    void testTwoSimultaneousBuilds_okWithWorkaround() throws Exception {
        // prepare:
        descriptor.configure(true, true, true, 500, scoringRule);

        FreeStyleBuild b2 = commonTwoSimultaneousBuildsTest();

        // assert:
        assertEquals(node0, b2.getBuiltOn()); // with the workaround, the preferred node is chosen

        assertEquals(node0, p2.getLastBuiltOn());
        assertEquals(node0, d2.getLastBuiltOn());
    }

    private FreeStyleBuild commonTwoSimultaneousBuildsTest() throws Exception {
        // prepare:
        p1 = j.createFreeStyleProject();
        d1 = new DummySubTask("Bound task 1", p1, 10000);
        p1.addProperty(new TriggerOtherProjectProperty(d1));

        p2 = j.createFreeStyleProject();
        d2 = new DummySubTask("Bound task 2", p2, 10000);
        p2.addProperty(new TriggerOtherProjectProperty(d2));

        scoringRule.scoreMap.clear();
        scoringRule.scoreMap.put(j.jenkins, 5);
        scoringRule.scoreMap.put(node0, 10); // this node should always have the highest priority

        // act:
        p1.scheduleBuild2(0);
        p2.scheduleBuild2(0);

        j.waitUntilNoActivityUpTo(BUILD_TIMEOUT * 1000);

        // assert:
        FreeStyleBuild b1 = p1.getLastBuild();
        assertNotNull(b1);
        j.assertBuildStatusSuccess(b1);
        assertEquals(node0, b1.getBuiltOn());

        assertEquals(node0, p1.getLastBuiltOn());
        assertEquals(node0, d1.getLastBuiltOn());

        FreeStyleBuild b2 = p2.getLastBuild();
        assertNotNull(b2);
        j.assertBuildStatusSuccess(b2);
        return b2;
    }

    /**
     * Three builds are queued at the same instant with the simultaneous-builds workaround enabled: A and B
     * are restricted to node1, while C can run on either node1 or node2. A occupies node1 for a while, so B
     * has nowhere to run until A finishes - but C has node2 available from the very start.
     * <p>
     * Verifies that each build lands on a node satisfying its own restriction, and that C's prompt
     * availability of node2 isn't held up by B's repeated inability to find a node: an idle, eligible node
     * must get used promptly, even while a differently-restricted build queued in the same batch keeps
     * failing to find one of its own.
     */
    @Test
    void testThreeSimultaneousBuilds_withNodeRestrictions() throws Exception {
        // prepare: a 1s throttle, two single-executor nodes with different restrictions.
        // Record every build that actually gets a real (non-throttled) scoring turn, in order, so C's
        // evaluation turn can be checked directly rather than inferred from timing alone.
        List<String> evaluationOrder = new CopyOnWriteArrayList<>();
        descriptor.configure(true, true, true, 1000, new EvaluationOrderTracingScoringRule(evaluationOrder));
        j.jenkins.setNumExecutors(0); // force all builds onto the two labelled slaves below

        Slave slaveNode1 = createOnlineSlave("node1", 1);
        Slave slaveNode2 = createOnlineSlave("node2", 1);

        FreeStyleProject jobA = j.createFreeStyleProject("job-a");
        jobA.setAssignedLabel(LabelExpression.parseExpression("node1"));
        jobA.getBuildersList().add(new SleepBuilder(12_000));

        FreeStyleProject jobB = j.createFreeStyleProject("job-b");
        jobB.setAssignedLabel(LabelExpression.parseExpression("node1"));

        FreeStyleProject jobC = j.createFreeStyleProject("job-c");
        jobC.setAssignedLabel(LabelExpression.parseExpression("node1 || node2"));

        assertTimeout(Duration.ofSeconds(BUILD_TIMEOUT * 2), () -> {
            // act: queue all three jobs at (as close to) the same instant.
            long t0 = System.currentTimeMillis();
            QueueTaskFuture<FreeStyleBuild> futureA = jobA.scheduleBuild2(0);
            QueueTaskFuture<FreeStyleBuild> futureB = jobB.scheduleBuild2(0);
            QueueTaskFuture<FreeStyleBuild> futureC = jobC.scheduleBuild2(0);

            // assert: job C can run immediately on the fully idle node2, so it should start promptly -
            // long before job A (occupying node1 for 12s) finishes.
            futureC.waitForStart();
            long elapsed = System.currentTimeMillis() - t0;

            long jobBTurnsBeforeC = evaluationOrder.subList(0, evaluationOrder.indexOf("job-c")).stream()
                    .filter("job-b"::equals)
                    .count();

            assertTrue(
                    jobBTurnsBeforeC <= 1,
                    "Expected job-c to be evaluated within job-b's first failed attempt, but the evaluation"
                            + " order was: " + evaluationOrder);
            assertTrue(
                    elapsed < 8000,
                    "Job C sat in the queue for " + elapsed + "ms despite node2 being completely idle."
                            + " Evaluation order was: " + evaluationOrder);

            // wait for completion (not just waitForStart()) before inspecting getBuiltOn(): the builtOn field
            // is only populated once Run#execute() gets underway, and checking it immediately after
            // waitForStart() can race ahead of that, transiently reading as "" (which getBuiltOn() treats as
            // the built-in node) even though the load balancer already picked the right executor.
            FreeStyleBuild buildC = futureC.get(BUILD_TIMEOUT, TimeUnit.SECONDS);
            j.assertBuildStatusSuccess(buildC);
            assertNotEquals(
                    "",
                    buildC.getBuiltOn().getNodeName(),
                    "Job C must not run on the built-in node; it should land on node1 or node2");

            // sanity check: once job A frees node1, job B should land there as expected.
            FreeStyleBuild buildA = futureA.get(BUILD_TIMEOUT, TimeUnit.SECONDS);
            j.assertBuildStatusSuccess(buildA);
            assertEquals(slaveNode1.getNodeName(), buildA.getBuiltOn().getNodeName());

            FreeStyleBuild buildB = futureB.get(BUILD_TIMEOUT, TimeUnit.SECONDS);
            j.assertBuildStatusSuccess(buildB);
            assertEquals(slaveNode1.getNodeName(), buildB.getBuiltOn().getNodeName());
        });
    }

    private DumbSlave createOnlineSlave() throws Exception {
        return createOnlineSlave("node0", 4);
    }

    private DumbSlave createOnlineSlave(String label, int numExecutors) throws Exception {
        DumbSlave slave;
        synchronized (j.jenkins) {
            String nodeName = String.format("slave%d", j.jenkins.getNodes().size());
            slave = new DumbSlave(
                    nodeName,
                    new File(j.jenkins.getRootDir(), "agent-work-dirs/" + nodeName).getAbsolutePath(),
                    j.createComputerLauncher(null));
            slave.setLabelString(label);
            slave.setNumExecutors(numExecutors);
            slave.setRetentionStrategy(RetentionStrategy.NOOP);
            j.jenkins.addNode(slave);
        }

        j.waitOnline(slave);
        return slave;
    }

    /**
     * Records the display name of every task that receives a real (non-throttled) scoring turn, in order.
     * A plain static class, not an anonymous/inner one, so it carries no reference to the test instance and
     * can be safely persisted by {@link DescriptorImpl#configure}.
     */
    private static class EvaluationOrderTracingScoringRule extends ScoringRule {
        private final List<String> evaluationOrder;

        EvaluationOrderTracingScoringRule(List<String> evaluationOrder) {
            this.evaluationOrder = evaluationOrder;
        }

        @Override
        public boolean updateScores(Task task, WorkChunk wc, Mapping m, NodesScore nodesScore) {
            evaluationOrder.add(task.getDisplayName());
            return true;
        }
    }
}
