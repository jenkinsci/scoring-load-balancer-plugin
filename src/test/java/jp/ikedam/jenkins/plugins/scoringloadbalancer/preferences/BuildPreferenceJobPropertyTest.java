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

package jp.ikedam.jenkins.plugins.scoringloadbalancer.preferences;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.FreeStyleProject;
import java.util.List;
import java.util.Objects;
import org.htmlunit.html.HtmlCheckBoxInput;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.JenkinsRule.WebClient;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Tests the configuration of {@link BuildPreferenceJobProperty}
 * on a {@link FreeStyleProject}.
 *
 * <p>Verifies that the job property is initially absent, is added when
 * its configuration checkbox is enabled, and is removed when the
 * checkbox is disabled.</p>
 */
@WithJenkins
class BuildPreferenceJobPropertyTest {

    @Test
    void testConfiguration(JenkinsRule j) throws Exception {
        WebClient wc = j.createWebClient();
        FreeStyleProject p = j.createFreeStyleProject();

        assertNull(p.getProperty(BuildPreferenceJobProperty.class));

        // enable BuildPreferenceJobProperty
        {
            HtmlPage configPage = wc.getPage(p, "configure");
            HtmlForm configForm = configPage.getFormByName("config");
            HtmlCheckBoxInput checkbox = configForm.getInputByName(BuildPreferenceJobProperty.PROPERTYNAME);
            assertFalse(checkbox.isChecked());
            checkbox.click();
            assertTrue(checkbox.isChecked());

            j.submit(configForm);
        }

        p = (FreeStyleProject) j.jenkins.getItem(p.getName());
        assertNotNull(Objects.requireNonNull(p).getProperty(BuildPreferenceJobProperty.class));

        // disable BuildPreferenceJobProperty
        {
            HtmlPage configPage = wc.getPage(p, "configure");
            HtmlForm configForm = configPage.getFormByName("config");
            HtmlCheckBoxInput checkbox = configForm.getInputByName(BuildPreferenceJobProperty.PROPERTYNAME);
            assertTrue(checkbox.isChecked());
            checkbox.click();
            assertFalse(checkbox.isChecked());

            j.submit(configForm);
        }

        p = (FreeStyleProject) j.jenkins.getItem(p.getName());
        assertNull(Objects.requireNonNull(p).getProperty(BuildPreferenceJobProperty.class));
    }

    @Test
    void testIsApplicableToWorkflowJob(JenkinsRule j) {
        BuildPreferenceJobProperty.DescriptorImpl descriptor = (BuildPreferenceJobProperty.DescriptorImpl)
                j.jenkins.getDescriptorOrDie(BuildPreferenceJobProperty.class);
        assertTrue(descriptor.isApplicable(WorkflowJob.class));
    }

    @Test
    void testPipelineConfigRoundtrip(JenkinsRule j) throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, "pipeline-config-roundtrip");
        job.addProperty(new BuildPreferenceJobProperty(
                List.of(new BuildPreference("agent1", 10), new BuildPreference("agent2", -5))));

        j.configRoundtrip(job);

        BuildPreferenceJobProperty reloaded = job.getProperty(BuildPreferenceJobProperty.class);
        assertNotNull(reloaded);
        assertNotNull(reloaded.getBuildPreferenceList());
        assertEquals(2, reloaded.getBuildPreferenceList().size());
        assertEquals("agent1", reloaded.getBuildPreferenceList().get(0).getLabelExpression());
        assertEquals(10, reloaded.getBuildPreferenceList().get(0).getPreference());
        assertEquals("agent2", reloaded.getBuildPreferenceList().get(1).getLabelExpression());
        assertEquals(-5, reloaded.getBuildPreferenceList().get(1).getPreference());
    }
}
