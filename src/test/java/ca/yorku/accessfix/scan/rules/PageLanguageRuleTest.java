package ca.yorku.accessfix.scan.rules;

import static org.assertj.core.api.Assertions.assertThat;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.domain.Issue;
import ca.yorku.accessfix.domain.RuleIds;
import java.util.List;
import org.junit.jupiter.api.Test;

class PageLanguageRuleTest {

    private final PageLanguageRule rule = new PageLanguageRule();

    @Test
    void flagsMissingOrBlankLangAndPassesValidLang() {
        List<Issue> missing = rule.check(TestSnapshots.ofHtml("<html><head><title>T</title></head><body></body></html>"));
        assertThat(missing).hasSize(1);
        assertThat(missing.get(0).ruleId()).isEqualTo(RuleIds.PAGE_LANG);
        assertThat(missing.get(0).criterion()).isEqualTo("3.1.1");

        List<Issue> blank = rule.check(TestSnapshots.ofHtml("<html lang=\"   \"><head><title>T</title></head><body></body></html>"));
        assertThat(blank).hasSize(1);

        List<Issue> valid = rule.check(TestSnapshots.ofHtml("<html lang=\"en\"><head><title>T</title></head><body></body></html>"));
        assertThat(valid).isEmpty();
    }
}
