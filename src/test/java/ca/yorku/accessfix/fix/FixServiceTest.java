package ca.yorku.accessfix.fix;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.common.InvalidInputException;
import ca.yorku.accessfix.domain.Audit;
import ca.yorku.accessfix.domain.FixProposal;
import ca.yorku.accessfix.domain.FixType;
import ca.yorku.accessfix.domain.Issue;
import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.domain.RuleIds;
import ca.yorku.accessfix.domain.VerificationResult;
import ca.yorku.accessfix.persistence.InMemoryAuditRepository;
import ca.yorku.accessfix.scan.Rule;
import ca.yorku.accessfix.scan.RuleEngine;
import ca.yorku.accessfix.scan.rules.FormLabelRule;
import ca.yorku.accessfix.scan.rules.ImageAltRule;
import ca.yorku.accessfix.scan.rules.PageLanguageRule;
import ca.yorku.accessfix.scan.rules.PageTitleRule;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class FixServiceTest {

    private final RuleEngine engine = new RuleEngine(List.of(
            new ImageAltRule(), new FormLabelRule(), new PageLanguageRule(), new PageTitleRule()));

    @Test
    void previewApplyVerifyAndUndoWorkEndToEnd() {
        InMemoryAuditRepository repo = new InMemoryAuditRepository();
        FixService service = new FixService(engine, repo);
        PageSnapshot snapshot = TestSnapshots.ofHtml("<html><head><title>T</title></head><body><input type=\"email\"></body></html>");
        Audit audit = Audit.create("test.html", snapshot);
        audit.addScan(engine.scan(snapshot));
        repo.save(audit);

        Issue langIssue = audit.latestScan().issues().stream()
                .filter(i -> i.ruleId().equals(RuleIds.PAGE_LANG)).findFirst().orElseThrow();
        FixProposal proposal = new FixProposal(langIssue.id(), FixType.SET_LANGUAGE, "en");

        String diff = service.preview(audit.getId(), proposal);
        assertThat(diff).contains("Before:").contains("After:").contains("lang=\"en\"");
        assertThat(audit.getSnapshot().parse().selectFirst("html").hasAttr("lang")).isFalse();

        VerificationResult verified = service.applyVerified(audit.getId(), proposal);
        assertThat(verified.kept()).isTrue();
        assertThat(audit.getAppliedFixes()).hasSize(1);
        assertThat(audit.latestScan().contains(langIssue.id())).isFalse();

        assertThat(service.undoLast(audit.getId()).contains(langIssue.id())).isTrue();
        assertThat(audit.getAppliedFixes()).isEmpty();
        assertThatThrownBy(() -> service.undoLast(audit.getId())).isInstanceOf(InvalidInputException.class);
    }

    @Test
    void rollsBackWhenIssuePersistsOrRuleFailsAndRefusesDisallowedFixes() {
        AtomicBoolean failNextScan = new AtomicBoolean(false);
        Rule flaky = new Rule() {
            @Override
            public String id() {
                return "flaky";
            }

            @Override
            public String criterion() {
                return "1.1.1";
            }

            @Override
            public List<Issue> check(PageSnapshot snapshot) {
                if (failNextScan.get()) {
                    throw new IllegalStateException("rule crashed");
                }
                return List.of();
            }
        };
        RuleEngine flakyEngine = new RuleEngine(List.of(new PageLanguageRule(), flaky));
        InMemoryAuditRepository repo = new InMemoryAuditRepository();
        FixService service = new FixService(flakyEngine, repo);
        PageSnapshot snapshot = TestSnapshots.ofHtml("<html><head><title>T</title></head><body></body></html>");
        Audit audit = Audit.create("test.html", snapshot);
        audit.addScan(flakyEngine.scan(snapshot));
        repo.save(audit);

        String langIssueId = audit.latestScan().issues().get(0).id();
        // Blank lang fails verification because PageLanguageRule still flags it -> rolled back.
        VerificationResult stillThere = service.applyVerified(audit.getId(),
                new FixProposal(langIssueId, FixType.SET_LANGUAGE, "   "));
        assertThat(stillThere.kept()).isFalse();
        assertThat(stillThere.reason()).contains("issue is still there");
        assertThat(audit.getSnapshot().parse().selectFirst("html").hasAttr("lang")).isFalse();

        // Rule fails on re-scan -> rolled back.
        failNextScan.set(true);
        VerificationResult ruleFailed = service.applyVerified(audit.getId(),
                new FixProposal(langIssueId, FixType.SET_LANGUAGE, "en"));
        assertThat(ruleFailed.kept()).isFalse();
        assertThat(ruleFailed.reason()).contains("flaky");
        assertThat(audit.getSnapshot().parse().selectFirst("html").hasAttr("lang")).isFalse();

        // Disallowed fix type throws InvalidInputException on both preview and applyVerified.
        FixProposal wrongType = new FixProposal(langIssueId, FixType.SET_TITLE, "Home");
        assertThatThrownBy(() -> service.preview(audit.getId(), wrongType)).isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> service.applyVerified(audit.getId(), wrongType)).isInstanceOf(InvalidInputException.class);
    }
}
