package ca.yorku.accessfix.scan.rules;

import static org.assertj.core.api.Assertions.assertThat;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.domain.Issue;
import ca.yorku.accessfix.domain.RuleIds;
import java.util.List;
import org.junit.jupiter.api.Test;

class PageTitleRuleTest {

    private final PageTitleRule rule = new PageTitleRule();

    @Test
    void flagsMissingOrBlankHeadTitleEvenWhenHeadIsHidden() {
        List<Issue> missing = rule.check(TestSnapshots.ofHtml("<html lang=\"en\"><head></head><body><svg><title>Icon</title></svg></body></html>"));
        assertThat(missing).hasSize(1);
        assertThat(missing.get(0).ruleId()).isEqualTo(RuleIds.PAGE_TITLE);
        assertThat(missing.get(0).criterion()).isEqualTo("2.4.2");

        List<Issue> blank = rule.check(TestSnapshots.ofHtml("<html lang=\"en\"><head><title>   </title></head><body></body></html>"));
        assertThat(blank).hasSize(1);

        List<Issue> valid = rule.check(TestSnapshots.ofHtml("<html lang=\"en\"><head><title>Bike Share</title></head><body></body></html>"));
        assertThat(valid).isEmpty();
    }
}
