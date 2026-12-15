package ca.yorku.accessfix.scan.rules;

import static org.assertj.core.api.Assertions.assertThat;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.domain.Issue;
import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.domain.RuleIds;
import java.util.List;
import org.junit.jupiter.api.Test;

class ButtonNameRuleTest {

    private final ButtonNameRule rule = new ButtonNameRule();

    @Test
    void flagsUnnamedButtonsAndInputButtonsWhileRespectingRoles() {
        PageSnapshot snapshot = TestSnapshots.ofHtml("""
                <html lang="en"><head><title>T</title></head><body>
                  <button><span aria-hidden="true">?</span></button>
                  <input type="button">
                  <input type="image" src="go.png">
                  <div role="button"></div>
                  <a href="/x" role="button"></a>
                  <input type="text" role="button">
                  <button role="link"></button>
                  <button>Save</button>
                  <button aria-label="Close"></button>
                  <input type="submit">
                  <input type="image" src="go.png" alt="Submit">
                </body></html>
                """);

        List<Issue> issues = rule.check(snapshot);
        assertThat(issues).hasSize(5);
        assertThat(issues).allMatch(i -> i.ruleId().equals(RuleIds.BUTTON_NAME) && i.criterion().equals("4.1.2"));
    }
}
