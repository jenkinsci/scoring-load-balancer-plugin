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

import static hudson.model.Label.parseExpression;

import hudson.Extension;
import hudson.model.AutoCompletionCandidates;
import hudson.model.Describable;
import hudson.model.Descriptor;
import hudson.model.Item;
import hudson.model.Label;
import hudson.util.FormValidation;
import java.util.*;
import jenkins.model.Jenkins;
import jp.ikedam.jenkins.plugins.scoringloadbalancer.util.ValidationUtil;
import org.kohsuke.stapler.AncestorInPath;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

/**
 * Holds the configuration of which nodes are preferred to use.
 * <p>
 * Used by {@link BuildPreferenceJobProperty}.
 */
public class BuildPreference implements Describable<BuildPreference> {
    private final String labelExpression;

    /**
     * Returns the label expression to determine target nodes.
     *
     * @return the label expression
     */
    public String getLabelExpression() {
        return labelExpression;
    }

    private final int preference;

    /**
     * Returns the preference score for target nodes.
     *
     * @return the preference score
     */
    public int getPreference() {
        return preference;
    }

    /**
     * Constructor.
     * <p>
     * Initialized with values a user configured.
     *
     * @param labelExpression the label expression that selects the target nodes
     * @param preference      the preference score for the target nodes; a larger value is more preferred
     */
    @DataBoundConstructor
    public BuildPreference(String labelExpression, int preference) {
        this.labelExpression = labelExpression == null ? null : labelExpression.trim();
        this.preference = preference;
    }

    /**
     * Returns the descriptor of this instance.
     * <p>
     * Replaces the implementation formerly inherited from the deprecated
     * {@code AbstractDescribableImpl}.
     *
     * @return the descriptor, which is {@link DescriptorImpl}
     */
    @Override
    @SuppressWarnings("unchecked")
    public Descriptor<BuildPreference> getDescriptor() {
        return Jenkins.get().getDescriptorOrDie(getClass());
    }

    /**
     * Manages views for {@link BuildPreference}.
     */
    @Extension
    public static class DescriptorImpl extends Descriptor<BuildPreference> {
        /**
         * Returns the name to display.
         * <p>
         * Never used.
         *
         * @return the name to display
         * @see hudson.model.Descriptor#getDisplayName()
         */
        @Override
        public String getDisplayName() {
            return "Preference for Nodes used in Building";
        }

        /**
         * Provides autocomplete candidates for the label expression.
         * <p>
         * Suggests the names of existing labels that start with the token
         * currently being typed (the last whitespace-separated token of the value).
         *
         * @param value the label expression entered so far
         * @param item  the item being configured, or {@code null} if there is no context
         * @return the candidate label names, sorted alphabetically
         */
        @POST
        public AutoCompletionCandidates doAutoCompleteLabelExpression(
                @QueryParameter String value, @AncestorInPath Item item) {
            // no context
            Objects.requireNonNullElseGet(item, Jenkins::get).checkPermission(Item.CONFIGURE);

            AutoCompletionCandidates c = new AutoCompletionCandidates();

            if (value == null || value.isEmpty()) {
                return c;
            }

            // candidate labels
            Set<Label> labels = Jenkins.get().getLabels();

            // current inputting value
            StringTokenizer t = new StringTokenizer(value);
            String currentValue = null;
            while (t.hasMoreTokens()) {
                currentValue = t.nextToken();
            }

            if (currentValue == null || currentValue.isEmpty()) {
                return c;
            }

            List<String> cands = new ArrayList<String>();

            for (Label l : labels) {
                if (l.getName().startsWith(currentValue)) {
                    cands.add(l.getName());
                }
            }

            Collections.sort(cands);
            for (String s : cands) {
                c.add(s);
            }

            return c;
        }

        /**
         * Verifies the input label expression.
         * <p>
         * An error is returned if the value is blank or not a valid label expression,
         * and a warning if no node matches the expression.
         *
         * @param value the label expression entered by the user
         * @param item  the item being configured, or {@code null} if there is no context
         * @return {@link FormValidation#ok()} if the value is valid, otherwise a warning or an error
         */
        @POST
        public FormValidation doCheckLabelExpression(@QueryParameter String value, @AncestorInPath Item item) {
            // no context
            Objects.requireNonNullElseGet(item, Jenkins::get).checkPermission(Item.CONFIGURE);

            if (value == null || value.isBlank()) {
                return FormValidation.error(Messages.BuildPreference_labelExpression_requied());
            }

            try {
                Label l = parseExpression(value);
                if (l.getNodes().isEmpty()) {
                    return FormValidation.warning(Messages.BuildPreference_labelExpression_empty());
                }
            } catch (IllegalArgumentException e) {
                return FormValidation.error(e, Messages.BuildPreference_labelExpression_invalid());
            }
            return FormValidation.ok();
        }

        /**
         * Verifies the input preference value.
         *
         * @param value the value entered by the user
         * @return {@link FormValidation#ok()} if the value is an integer, otherwise an error
         */
        @POST
        public FormValidation doCheckPreference(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.READ);
            return ValidationUtil.doCheckInteger(value);
        }
    }
}
