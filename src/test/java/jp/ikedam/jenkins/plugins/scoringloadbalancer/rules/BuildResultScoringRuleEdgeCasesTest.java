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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Node;
import hudson.model.Queue.Executable;
import hudson.model.Queue.Task;
import hudson.model.Run;
import hudson.model.Slave;
import hudson.model.TaskListener;
import hudson.model.labels.LabelExpression;
import hudson.model.queue.MappingWorksheet.Mapping;
import hudson.model.queue.MappingWorksheet.WorkChunk;
import hudson.model.queue.SubTask;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.List;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer.DescriptorImpl;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringLoadBalancer.NodesScore;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.ScoringRule;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.flow.FlowExecutionOwner;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.mockito.MockedStatic;

/**
 * Tests edge cases and error paths of {@link BuildResultScoringRule} and its Pipeline support
 * by calling the rule and the listener directly.
 */
@WithJenkins
class BuildResultScoringRuleEdgeCasesTest {
    private JenkinsRule j;
    private Slave node1;
    private Slave node2;
    private final BuildResultScoringRule rule = new BuildResultScoringRule(10, 10, -1, 2, -1, -2);

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        node1 = j.createOnlineSlave();
        node2 = j.createOnlineSlave();
    }

    @AfterEach
    void tearDown() {
        BuildResultScoringRule.resetPipelineAvailable();
    }

    private void configure(boolean enabled, ScoringRule... rules) {
        DescriptorImpl descriptor = (DescriptorImpl) j.jenkins.getDescriptorOrDie(ScoringLoadBalancer.class);
        descriptor.configure(enabled, true, false, 0, rules);
    }

    private NodesScore nodesScore(Slave... nodes) {
        NodesScore nodesScore = mock(NodesScore.class);
        when(nodesScore.getNodes()).thenReturn(List.of(nodes));
        return nodesScore;
    }

    private void updateScores(NodesScore nodesScore, SubTask... subtasks) {
        WorkChunk wc = mock(WorkChunk.class);
        when(wc.iterator()).thenReturn(List.of(subtasks).iterator());
        rule.updateScores(mock(Task.class), wc, mock(Mapping.class), nodesScore);
    }

    private SubTask subtaskOf(Executable executable) {
        SubTask subtask = mock(SubTask.class);
        when(subtask.getOwnerExecutable()).thenReturn(executable);
        return subtask;
    }

    @Test
    void testNoNodesIsNotScored() {
        NodesScore nodesScore = mock(NodesScore.class);
        when(nodesScore.getNodes()).thenReturn(List.of());
        SubTask subtask = mock(SubTask.class);

        updateScores(nodesScore, subtask);

        verify(nodesScore, never()).addScore(any(Node.class), anyInt());
        verify(subtask, never()).getOwnerExecutable();
    }

    @Test
    void testNonPipelineRunOfSubTaskIsSkipped() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedLabel(LabelExpression.parseExpression(node1.getNodeName()));
        FreeStyleBuild build = j.buildAndAssertSuccess(p);

        NodesScore nodesScore = nodesScore(node1, node2);
        updateScores(nodesScore, subtaskOf(build), p);

        // Only the project is scored.
        verify(nodesScore).addScore(node1, 20);
        verify(nodesScore, never()).addScore(node2, 20);
    }

    @Test
    void testBuildOnRemovedNodeIsNotScored() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedLabel(LabelExpression.parseExpression(node1.getNodeName()));
        j.buildAndAssertSuccess(p);
        j.jenkins.removeNode(node1);

        NodesScore nodesScore = nodesScore(node2);
        assertDoesNotThrow(() -> updateScores(nodesScore, p));

        verify(nodesScore, never()).addScore(any(Node.class), anyInt());
    }

    @Test
    void testPipelineBuildWithoutRecordedNodesIsNotScored() throws Exception {
        // The rule is not configured, so the nodes are not recorded.
        configure(true);
        WorkflowJob job = j.createProject(WorkflowJob.class);
        job.setDefinition(new CpsFlowDefinition("node('" + node1.getNodeName() + "') { }", true));
        j.buildAndAssertSuccess(job);
        WorkflowRun current = j.buildAndAssertSuccess(job);
        configure(true, rule);

        NodesScore nodesScore = nodesScore(node1, node2);
        updateScores(nodesScore, subtaskOf(current));

        verify(nodesScore, never()).addScore(any(Node.class), anyInt());
    }

    @Test
    void testLinkageErrorWhileScoringDisablesPipeline() {
        WorkflowRun run = mock(WorkflowRun.class);
        NodesScore nodesScore = nodesScore(node1);

        try (MockedStatic<PipelineNodes> pipelineNodes = mockStatic(PipelineNodes.class)) {
            pipelineNodes.when(() -> PipelineNodes.isPipelineRun(any())).thenThrow(new NoClassDefFoundError("test"));

            assertDoesNotThrow(() -> updateScores(nodesScore, subtaskOf(run)));
        }

        assertFalse(BuildResultScoringRule.isPipelineAvailable());
        verify(nodesScore, never()).addScore(any(Node.class), anyInt());
    }

    @Test
    void testRecorderIgnoresLinkageError() {
        configure(true, rule);
        WorkflowRun run = mock(WorkflowRun.class);

        try (MockedStatic<PipelineNodes> pipelineNodes = mockStatic(PipelineNodes.class)) {
            pipelineNodes.when(() -> PipelineNodes.readNodeNames(any())).thenThrow(new NoClassDefFoundError("test"));

            assertDoesNotThrow(() -> new PipelineNodesRecorder().onCompleted(run, TaskListener.NULL));
        }

        verify(run, never()).addAction(any());
        assertFalse(BuildResultScoringRule.isPipelineAvailable());
    }

    @Test
    void testRecorderIgnoresRuntimeException() {
        configure(true, rule);
        WorkflowRun run = mock(WorkflowRun.class);

        try (MockedStatic<PipelineNodes> pipelineNodes = mockStatic(PipelineNodes.class)) {
            pipelineNodes.when(() -> PipelineNodes.readNodeNames(any())).thenThrow(new IllegalStateException("test"));

            assertDoesNotThrow(() -> new PipelineNodesRecorder().onCompleted(run, TaskListener.NULL));
        }

        verify(run, never()).addAction(any());
        assertTrue(BuildResultScoringRule.isPipelineAvailable());
    }

    @Test
    void testRecorderDoesNothingWithoutPipeline() {
        configure(true, rule);
        BuildResultScoringRule.disablePipeline(new NoClassDefFoundError("test"));
        WorkflowRun run = mock(WorkflowRun.class);

        try (MockedStatic<PipelineNodes> pipelineNodes = mockStatic(PipelineNodes.class)) {
            new PipelineNodesRecorder().onCompleted(run, TaskListener.NULL);

            pipelineNodes.verify(() -> PipelineNodes.readNodeNames(any()), never());
        }

        verify(run, never()).addAction(any());
    }

    @Test
    void testIsPipelineAvailableWithClassLoader() throws Exception {
        assertTrue(BuildResultScoringRule.isPipelineAvailable(BuildResultScoringRule.class.getClassLoader()));
        try (URLClassLoader empty = new URLClassLoader(new URL[0], null)) {
            assertFalse(BuildResultScoringRule.isPipelineAvailable(empty));
        }
    }

    @Test
    void testReadNodeNamesWithoutExecution() {
        // Not a Pipeline run.
        assertNull(PipelineNodes.readNodeNames(mock(Run.class)));

        // No flow execution owner.
        Run<?, ?> noOwner = mock(Run.class, withSettings().extraInterfaces(FlowExecutionOwner.Executable.class));
        when(((FlowExecutionOwner.Executable) noOwner).asFlowExecutionOwner()).thenReturn(null);
        assertNull(PipelineNodes.readNodeNames(noOwner));

        // The execution is not loaded.
        Run<?, ?> notLoaded = mock(Run.class, withSettings().extraInterfaces(FlowExecutionOwner.Executable.class));
        FlowExecutionOwner owner = mock(FlowExecutionOwner.class);
        when(owner.getOrNull()).thenReturn(null);
        when(((FlowExecutionOwner.Executable) notLoaded).asFlowExecutionOwner()).thenReturn(owner);
        assertNull(PipelineNodes.readNodeNames(notLoaded));
    }
}
