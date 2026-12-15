package ca.yorku.accessfix.report;

import static org.assertj.core.api.Assertions.assertThat;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.domain.Audit;
import ca.yorku.accessfix.domain.Issue;
import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.domain.RuleIds;
import ca.yorku.accessfix.domain.ScanResult;
import ca.yorku.accessfix.fix.SetLanguageFix;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReportServiceTest {

    private final ReportService reports = new ReportService();

    @Test
    void generatesStructuredMarkdownAndExportsPatchedHtmlWithoutStableIds() {
        PageSnapshot snapshot = TestSnapshots.ofHtml("<html><head><title>T</title></head><body><img src=\"a.png\"></body></html>");
        Audit audit = Audit.create("page|one.html", snapshot);
        Issue lang = Issue.of(RuleIds.PAGE_LANG, "3.1.1", "e0", "<html>", "No lang");
        Issue img = Issue.of(RuleIds.IMAGE_ALT, "1.1.1", "e4", "<img src=\"a.png\">", "No alt");

        audit.addScan(new ScanResult(List.of(img, lang), List.of("button-name")));
        SetLanguageFix fix = new SetLanguageFix(lang.id(), "e0", "en");
        fix.execute(snapshot);
        audit.pushAppliedFix(fix);
        audit.addScan(new ScanResult(List.of(img), List.of()));
        audit.markEscalated(img.id(), "Needs domain context");

        String md = reports.generate(audit);
        assertThat(md).contains("# Accessibility report")
                .contains("page\\|one.html")
                .contains("| First scan | 2 |")
                .contains("| Latest scan | 1 |")
                .contains("1 fix was applied and verified, and 1 issue was escalated")
                .contains("button-name")
                .contains("Set lang=\"en\" on element e0")
                .contains("Needs domain context")
                .contains("Automated checks find only some accessibility barriers");

        String exported = reports.exportPatchedPage(audit);
        assertThat(exported).contains("lang=\"en\"").doesNotContain(PageSnapshot.ID_ATTR);
    }
}
