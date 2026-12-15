package ca.yorku.accessfix.scan;

import static org.assertj.core.api.Assertions.assertThat;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.domain.Issue;
import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.domain.RuleIds;
import ca.yorku.accessfix.domain.ScanResult;
import ca.yorku.accessfix.scan.rules.ButtonNameRule;
import ca.yorku.accessfix.scan.rules.FormLabelRule;
import ca.yorku.accessfix.scan.rules.ImageAltRule;
import ca.yorku.accessfix.scan.rules.LinkNameRule;
import ca.yorku.accessfix.scan.rules.PageLanguageRule;
import ca.yorku.accessfix.scan.rules.PageTitleRule;
import java.util.List;
import org.junit.jupiter.api.Test;

class RuleEngineTest {

    private final RuleEngine engine = new RuleEngine(List.of(
            new ImageAltRule(),
            new FormLabelRule(),
            new LinkNameRule(),
            new ButtonNameRule(),
            new PageLanguageRule(),
            new PageTitleRule()));

    @Test
    void scansBrokenAndCleanSamplePages() {
        ScanResult broken = engine.scan(TestSnapshots.ofHtml(TestSnapshots.readSample("broken-page.html")));
        assertThat(broken.allRulesRan()).isTrue();
        assertThat(broken.issueCount()).isEqualTo(7);
        assertThat(broken.issues().stream().map(Issue::ruleId).toList())
                .containsExactlyInAnyOrder(
                        RuleIds.IMAGE_ALT, RuleIds.IMAGE_ALT,
                        RuleIds.FORM_LABEL, RuleIds.BUTTON_NAME,
                        RuleIds.LINK_NAME, RuleIds.PAGE_LANG, RuleIds.PAGE_TITLE);

        ScanResult clean = engine.scan(TestSnapshots.ofHtml(TestSnapshots.readSample("clean-page.html")));
        assertThat(clean.allRulesRan()).isTrue();
        assertThat(clean.issueCount()).isZero();
    }

    @Test
    void recordsFailingRuleInRulesNotRunAndContinues() {
        Rule failing = new Rule() {
            @Override
            public String id() {
                return "broken-rule";
            }

            @Override
            public String criterion() {
                return "1.1.1";
            }

            @Override
            public List<Issue> check(PageSnapshot snapshot) {
                throw new IllegalStateException("boom");
            }
        };
        RuleEngine partial = new RuleEngine(List.of(failing, new PageLanguageRule()));
        ScanResult result = partial.scan(TestSnapshots.ofHtml("<html><head></head><body></body></html>"));

        assertThat(result.allRulesRan()).isFalse();
        assertThat(result.rulesNotRun()).containsExactly("broken-rule");
        assertThat(result.issues()).hasSize(1);
        assertThat(result.issues().get(0).ruleId()).isEqualTo(RuleIds.PAGE_LANG);
    }
}
