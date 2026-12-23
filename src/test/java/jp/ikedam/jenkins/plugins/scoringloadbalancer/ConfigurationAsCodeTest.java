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

import static org.hamcrest.CoreMatchers.instanceOf;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.*;

import io.jenkins.plugins.casc.misc.ConfiguredWithCode;
import io.jenkins.plugins.casc.misc.JenkinsConfiguredWithCodeRule;
import io.jenkins.plugins.casc.misc.junit.jupiter.WithJenkinsConfiguredWithCode;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.rules.BuildResultScoringRule;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.rules.NodeLoadScoringRule;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.rules.NodePreferenceScoringRule;
import org.junit.jupiter.api.Test;

@WithJenkinsConfiguredWithCode
class ConfigurationAsCodeTest {

    @Test
    @ConfiguredWithCode("configuration-as-code-test.yml")
    void shouldSupportConfigurationAsCode(JenkinsConfiguredWithCodeRule rule) {
        var loadBalancerDescriptors = rule.jenkins.getExtensionList(ScoringLoadBalancer.DescriptorImpl.class);
        assertEquals(1, loadBalancerDescriptors.size());
        assertFalse(loadBalancerDescriptors.get(0).isEnabled());
        assertTrue(loadBalancerDescriptors.get(0).isReportScoresEnabled());
        assertTrue(loadBalancerDescriptors.get(0).isSimultaneousBuildsWorkaroundEnabled());
        assertEquals(2000, loadBalancerDescriptors.get(0).getSimultaneousBuildsWorkaroundThrottleTime());

        var scoringRules = loadBalancerDescriptors.get(0).getScoringRuleList();

        assertThat(scoringRules.get(0), instanceOf(NodeLoadScoringRule.class));
        var nodeLoadScoringRule = (NodeLoadScoringRule) scoringRules.get(0);
        assertEquals(20, nodeLoadScoringRule.getScale());
        assertEquals(2, nodeLoadScoringRule.getScoreForIdleExecutor());
        assertEquals(-2, nodeLoadScoringRule.getScoreForBusyExecutor());

        assertThat(scoringRules.get(1), instanceOf(NodePreferenceScoringRule.class));
        var nodePreferenceScoringRule = (NodePreferenceScoringRule) scoringRules.get(1);
        assertEquals(30, nodePreferenceScoringRule.getNodesPreferenceScale());
        assertEquals(35, nodePreferenceScoringRule.getProjectPreferenceScale());

        assertThat(scoringRules.get(2), instanceOf(BuildResultScoringRule.class));
        var buildResultScoringRule = (BuildResultScoringRule) scoringRules.get(2);
        assertEquals(15, buildResultScoringRule.getNumberOfBuilds());
        assertEquals(40, buildResultScoringRule.getScale());
        assertEquals(-3, buildResultScoringRule.getScaleAdjustForOlder());
        assertEquals(3, buildResultScoringRule.getScoreForSuccess());
        assertEquals(-4, buildResultScoringRule.getScoreForUnstable());
        assertEquals(-5, buildResultScoringRule.getScoreForFailure());
    }
}
