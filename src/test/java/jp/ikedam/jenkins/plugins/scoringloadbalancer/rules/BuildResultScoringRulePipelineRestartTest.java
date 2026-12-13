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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer.DescriptorImpl;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.testutils.TestingScoringRule;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.JenkinsSessionExtension;

/**
 * Tests that {@link BuildResultScoringRule} still finds the nodes of Pipeline builds after a restart,
 * when the flow graphs of past builds are not loaded.
 */
class BuildResultScoringRulePipelineRestartTest {
    @RegisterExtension
    private final JenkinsSessionExtension sessions = new JenkinsSessionExtension();

    private static void configure(JenkinsRule j, TestingScoringRule testScoringRule) {
        DescriptorImpl descriptor = (DescriptorImpl) j.jenkins.getDescriptorOrDie(ScoringLoadBalancer.class);
        descriptor.configure(true, true, false, 0, new BuildResultScoringRule(10, 10, -1, 2, -1, -2), testScoringRule);
    }

    @Test
    void testScoreAfterRestart() throws Throwable {
        sessions.then(j -> {
            configure(j, new TestingScoringRule());
            WorkflowJob job = j.createProject(WorkflowJob.class, "p");
            job.setDefinition(
                    new CpsFlowDefinition("node('" + j.jenkins.getSelfLabel().getName() + "') { }", true));
            j.buildAndAssertSuccess(job);
        });

        sessions.then(j -> {
            TestingScoringRule testScoringRule = new TestingScoringRule();
            configure(j, testScoringRule);

            WorkflowJob job = j.jenkins.getItemByFullName("p", WorkflowJob.class);
            assertNotNull(job);
            job.setDefinition(new CpsFlowDefinition("node { }", true));
            j.buildAndAssertSuccess(job);

            // Scoring does not load the execution of the old build.
            assertNull(job.getBuildByNumber(1).asFlowExecutionOwner().getOrNull());
            assertEquals(1, testScoringRule.nodesScoreList.size());
            assertEquals(20, testScoringRule.nodesScoreList.get(0).getScore(j.jenkins));
        });
    }
}
