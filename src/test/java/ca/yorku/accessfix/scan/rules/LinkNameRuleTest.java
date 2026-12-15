package ca.yorku.accessfix.scan.rules;

import static org.assertj.core.api.Assertions.assertThat;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.domain.Issue;
import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.domain.RuleIds;
import java.util.List;
import org.junit.jupiter.api.Test;

class LinkNameRuleTest {

    private final LinkNameRule rule = new LinkNameRule();

    @Test
    void flagsEmptyLinksAndHandlesRoleHandoffs() {
        PageSnapshot snapshot = TestSnapshots.ofHtml("""
                <html lang="en"><head><title>T</title></head><body>
                  <a href="/cart"><span class="icon"></span></a>
                  <a href="/icon" aria-hidden="true"></a>
                  <a href="/img-bad"><img src="x.png" alt=""></a>
                  <a href="/img-ok"><img src="x.png" alt="Cart"></a>
                  <a href="/btn" role="button"></a>
                  <button role="link"></button>
                  <a name="anchor"></a>
                  <a href="/ok">Help</a>
                  <a href="/aria" aria-label="Profile"></a>
                </body></html>
                """);

        List<Issue> issues = rule.check(snapshot);
        assertThat(issues).hasSize(3);
        assertThat(issues).allMatch(i -> i.ruleId().equals(RuleIds.LINK_NAME) && i.criterion().equals("2.4.4"));
        assertThat(issues.stream().map(Issue::snippet).toList())
                .anyMatch(s -> s.contains("/cart"))
                .anyMatch(s -> s.contains("/img-bad"))
                .anyMatch(s -> s.contains("role=\"link\""));
    }
}
