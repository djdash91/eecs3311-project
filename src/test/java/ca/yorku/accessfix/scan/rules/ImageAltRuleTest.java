package ca.yorku.accessfix.scan.rules;

import static org.assertj.core.api.Assertions.assertThat;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.domain.Issue;
import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.domain.RuleIds;
import java.util.List;
import org.junit.jupiter.api.Test;

class ImageAltRuleTest {

    private final ImageAltRule rule = new ImageAltRule();

    @Test
    void flagsMissingAltAndIgnoresDecorativeHiddenAndAriaNamed() {
        PageSnapshot snapshot = TestSnapshots.ofHtml("""
                <html lang="en"><head><title>T</title></head><body>
                  <img src="photo.jpg">
                  <img src="decor.png" alt="">
                  <img src="logo.png" alt="Acme logo">
                  <img src="aria.png" aria-label="Chart">
                  <img src="hidden.png" style="display:none">
                  <img src="pres.png" role="presentation">
                  <img src="sr-hidden.png" aria-hidden="true">
                </body></html>
                """);

        List<Issue> issues = rule.check(snapshot);
        assertThat(issues).hasSize(1);
        assertThat(issues.get(0).ruleId()).isEqualTo(RuleIds.IMAGE_ALT);
        assertThat(issues.get(0).criterion()).isEqualTo("1.1.1");
        assertThat(issues.get(0).snippet()).contains("photo.jpg");
    }
}
