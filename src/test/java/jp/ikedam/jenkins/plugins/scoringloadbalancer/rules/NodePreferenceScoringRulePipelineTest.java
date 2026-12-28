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

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.queue.QueueTaskFuture;
import hudson.slaves.DumbSlave;
import hudson.util.OneShotEvent;
import java.util.List;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.preferences.BuildPreference;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.preferences.BuildPreferenceJobProperty;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.preferences.BuildPreferenceNodeProperty;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class NodePreferenceScoringRulePipelineTest {

    private JenkinsRule j;
    private DumbSlave agent1;
    private DumbSlave agent2;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        agent1 = j.createOnlineSlave(j.jenkins.getLabel("build-agents"));
        agent2 = j.createOnlineSlave(j.jenkins.getLabel("build-agents"));

        ScoringLoadBalancer.DescriptorImpl descriptor =
                (ScoringLoadBalancer.DescriptorImpl) j.jenkins.getDescriptorOrDie(ScoringLoadBalancer.class);
        descriptor.configure(
                true, true, false, 0, new NodePreferenceScoringRule(10, 10), new NodeLoadScoringRule(1, 1, -1));
    }

    @Test
    void testPreferredNodeWins() throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, "pipeline-preferred");
        job.addProperty(new BuildPreferenceJobProperty(List.of(new BuildPreference(agent2.getNodeName(), 10))));
        job.setDefinition(new CpsFlowDefinition("node('build-agents') { echo \"RAN_ON=${env.NODE_NAME}\" }", true));

        WorkflowRun run = j.buildAndAssertSuccess(job);
        j.assertLogContains("RAN_ON=" + agent2.getNodeName(), run);
    }

    @Test
    void testAvoidsNegativelyScoredNode() throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, "pipeline-avoid");
        job.addProperty(new BuildPreferenceJobProperty(List.of(new BuildPreference(agent2.getNodeName(), -10))));
        job.setDefinition(new CpsFlowDefinition("node('build-agents') { echo \"RAN_ON=${env.NODE_NAME}\" }", true));

        WorkflowRun run = j.buildAndAssertSuccess(job);
        j.assertLogContains("RAN_ON=" + agent1.getNodeName(), run);
    }

    @Test
    void testFallsBackWhenPreferredNodeIsBusy() throws Exception {
        OneShotEvent started = new OneShotEvent();
        OneShotEvent release = new OneShotEvent();

        FreeStyleProject blocker = j.createFreeStyleProject("blocker");
        blocker.setAssignedNode(agent2);
        blocker.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws InterruptedException {
                started.signal();
                release.block();
                return true;
            }
        });

        WorkflowJob job = j.createProject(WorkflowJob.class, "pipeline-fallback");
        job.addProperty(new BuildPreferenceJobProperty(List.of(new BuildPreference(agent2.getNodeName(), 10))));
        job.setDefinition(new CpsFlowDefinition("node('build-agents') { echo \"RAN_ON=${env.NODE_NAME}\" }", true));

        QueueTaskFuture<FreeStyleBuild> blockerFuture = blocker.scheduleBuild2(0);
        try {
            started.block();

            WorkflowRun run = j.buildAndAssertSuccess(job);
            j.assertLogContains("RAN_ON=" + agent1.getNodeName(), run);
        } finally {
            release.signal();
            j.assertBuildStatusSuccess(blockerFuture.get());
        }
    }

    @Test
    void testPerProjectPreferenceIsolation() throws Exception {
        // Give agent1 a small node-level preference (+10) as baseline for jobs without project preferences.
        agent1.getNodeProperties().add(new BuildPreferenceNodeProperty(1));

        // Job A strongly prefers agent2 (+50 > +10).
        WorkflowJob jobWithPref = j.createProject(WorkflowJob.class, "pipeline-with-pref");
        jobWithPref.addProperty(new BuildPreferenceJobProperty(List.of(new BuildPreference(agent2.getNodeName(), 5))));
        jobWithPref.setDefinition(
                new CpsFlowDefinition("node('build-agents') { echo \"RAN_ON=${env.NODE_NAME}\" }", true));

        // Job B has no project preference and should follow the baseline (+10 on agent1).
        WorkflowJob jobWithoutPref = j.createProject(WorkflowJob.class, "pipeline-without-pref");
        jobWithoutPref.setDefinition(
                new CpsFlowDefinition("node('build-agents') { echo \"RAN_ON=${env.NODE_NAME}\" }", true));

        WorkflowRun runA = j.buildAndAssertSuccess(jobWithPref);
        j.assertLogContains("RAN_ON=" + agent2.getNodeName(), runA);

        WorkflowRun runB = j.buildAndAssertSuccess(jobWithoutPref);
        j.assertLogContains("RAN_ON=" + agent1.getNodeName(), runB);
    }

    @Test
    void testPropertiesStepInJenkinsfile() throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, "pipeline-properties-step");
        String script = String.format("""
                properties([
                    buildPreferenceJobProperty(buildPreferenceList: [
                        buildPreference(labelExpression: '%s', preference: 10)
                    ])
                ])
                node('build-agents') {
                    echo "RAN_ON=${env.NODE_NAME}"
                }
                """, agent2.getNodeName());
        job.setDefinition(new CpsFlowDefinition(script, true));

        WorkflowRun run = j.buildAndAssertSuccess(job);

        BuildPreferenceJobProperty prop = job.getProperty(BuildPreferenceJobProperty.class);
        assertNotNull(prop);
        assertNotNull(prop.getBuildPreferenceList());
        assertEquals(1, prop.getBuildPreferenceList().size());
        assertEquals(agent2.getNodeName(), prop.getBuildPreferenceList().get(0).getLabelExpression());
        assertEquals(10, prop.getBuildPreferenceList().getFirst().getPreference());
        j.assertLogContains("RAN_ON=" + agent2.getNodeName(), run);
    }
}
