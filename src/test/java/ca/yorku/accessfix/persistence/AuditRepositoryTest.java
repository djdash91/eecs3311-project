package ca.yorku.accessfix.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.domain.Audit;
import ca.yorku.accessfix.domain.Decision;
import ca.yorku.accessfix.domain.FixProposal;
import ca.yorku.accessfix.domain.FixType;
import ca.yorku.accessfix.domain.Issue;
import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.domain.PlanItem;
import ca.yorku.accessfix.domain.RemediationPlan;
import ca.yorku.accessfix.domain.RuleIds;
import ca.yorku.accessfix.domain.ScanResult;
import ca.yorku.accessfix.fix.AddLabelFix;
import ca.yorku.accessfix.fix.SetLanguageFix;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class AuditRepositoryTest {

    @Test
    void jdbcRepositoryRoundTripsFullAuditIncludingPolymorphicFixUndoState() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:accessfix_test;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(ds);
        JdbcAuditRepository repo = new JdbcAuditRepository(JdbcClient.create(ds));

        PageSnapshot snapshot = TestSnapshots.ofHtml("<html><head><title>T</title></head><body><input type=\"email\"></body></html>");
        Audit audit = Audit.create("broken.html", snapshot);
        Issue lang = Issue.of(RuleIds.PAGE_LANG, "3.1.1", "e0", "<html>", "No lang");
        Issue form = Issue.of(RuleIds.FORM_LABEL, "4.1.2", "e4", "<input>", "No label");
        audit.addScan(new ScanResult(List.of(form, lang), List.of()));

        RemediationPlan plan = new RemediationPlan(List.of(
                new PlanItem(lang.id(), 1, "Language first", FixType.SET_LANGUAGE),
                new PlanItem(form.id(), 2, "Label second", FixType.ADD_LABEL)));
        plan.approve();
        audit.setPlan(plan);

        SetLanguageFix langFix = new SetLanguageFix(lang.id(), "e0", "en");
        langFix.execute(snapshot);
        audit.pushAppliedFix(langFix);

        AddLabelFix labelFix = new AddLabelFix(form.id(), "e4", "Email");
        labelFix.execute(snapshot);
        audit.pushAppliedFix(labelFix);

        audit.addDecision(Decision.reject(new FixProposal(form.id(), FixType.SET_ARIA_LABEL, "Mail"), "Use visible label"));
        audit.markEscalated("image-alt:e9", "Needs owner");
        audit.incrementFailures("button-name:e5");

        repo.save(audit);
        Audit loaded = repo.findById(audit.getId()).orElseThrow();

        assertThat(loaded.getSource()).isEqualTo("broken.html");
        assertThat(loaded.getPlan()).isPresent();
        assertThat(loaded.getPlan().get().isApproved()).isTrue();
        assertThat(loaded.getAppliedFixes()).hasSize(2);
        assertThat(loaded.getDecisions()).hasSize(1);
        assertThat(loaded.escalationReason("image-alt:e9")).contains("Needs owner");
        assertThat(loaded.failuresFor("button-name:e5")).isEqualTo(1);

        // Verify undo state survived JSON serialization!
        loaded.popAppliedFix().orElseThrow().undo(loaded.getSnapshot());
        assertThat(loaded.getSnapshot().parse().select("label")).isEmpty();
    }
}
