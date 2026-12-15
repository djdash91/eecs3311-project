package ca.yorku.accessfix.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class RemediationPlanTest {

    private final ScanResult scan = new ScanResult(List.of(
            Issue.of(RuleIds.IMAGE_ALT, "1.1.1", "e4", "<img>", "Missing alt"),
            Issue.of(RuleIds.PAGE_TITLE, "2.4.2", "e1", "<head>", "Missing title")),
            List.of());

    @Test
    void acceptsValidPlanWithSharedPrioritiesAndManualItems() {
        RemediationPlan plan = new RemediationPlan(List.of(
                new PlanItem("image-alt:e4", 1, "Screen reader users need context.", null),
                new PlanItem("page-title:e1", 1, "Users need a descriptive title.", FixType.SET_TITLE)));

        assertThat(plan.validate(scan)).isEmpty();
        assertThat(plan.isApproved()).isFalse();
        plan.approve();
        assertThat(plan.isApproved()).isTrue();
    }

    @Test
    void rejectsMissingDuplicateUnknownInvalidPriorityBlankReasonAndDisallowedFixType() {
        RemediationPlan invalid = new RemediationPlan(List.of(
                new PlanItem("image-alt:e4", 0, " ", FixType.SET_TITLE),
                new PlanItem("image-alt:e4", 1, "Duplicate", FixType.SET_ALT_TEXT),
                new PlanItem("unknown:e9", 1, "Not in scan", FixType.SET_LANGUAGE)));

        List<String> errors = invalid.validate(scan);
        assertThat(errors).anyMatch(e -> e.contains("priority must be 1 or more"))
                .anyMatch(e -> e.contains("has no reason"))
                .anyMatch(e -> e.contains("can't fix image-alt"))
                .anyMatch(e -> e.contains("appears 2 times"))
                .anyMatch(e -> e.contains("isn't in the latest scan"))
                .anyMatch(e -> e.contains("missing from the plan: page-title:e1"));
    }
}
