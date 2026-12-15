package ca.yorku.accessfix.scan.rules;

import static org.assertj.core.api.Assertions.assertThat;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.domain.Issue;
import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.domain.RuleIds;
import java.util.List;
import org.junit.jupiter.api.Test;

class FormLabelRuleTest {

    private final FormLabelRule rule = new FormLabelRule();

    @Test
    void flagsUnlabelledAndPlaceholderOnlyFields() {
        PageSnapshot snapshot = TestSnapshots.ofHtml("""
                <html lang="en"><head><title>T</title></head><body>
                  <input type="email" placeholder="Email">
                  <select><option>A</option></select>
                  <textarea></textarea>
                  <label for="name">Name</label><input id="name" type="text">
                  <label>Phone <input type="tel"></label>
                  <input type="text" aria-label="Search">
                  <input type="text" title="Filter">
                  <input type="submit">
                  <input type="button" value="Go">
                  <input type="image" src="go.png" alt="Go">
                  <input type="hidden" name="token">
                  <label for="hid" style="display:none">Hidden label</label><input id="hid" type="text">
                </body></html>
                """);

        List<Issue> issues = rule.check(snapshot);
        assertThat(issues).hasSize(4);
        assertThat(issues).allMatch(i -> i.ruleId().equals(RuleIds.FORM_LABEL) && i.criterion().equals("4.1.2"));
    }
}
