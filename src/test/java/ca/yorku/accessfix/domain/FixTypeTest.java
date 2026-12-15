package ca.yorku.accessfix.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FixTypeTest {

    @Test
    void enforcesRuleMappingsAndParsesToolNames() {
        assertThat(FixType.SET_ALT_TEXT.canFix(RuleIds.IMAGE_ALT)).isTrue();
        assertThat(FixType.SET_ALT_TEXT.canFix(RuleIds.FORM_LABEL)).isFalse();
        assertThat(FixType.SET_ARIA_LABEL.canFix(RuleIds.FORM_LABEL)).isTrue();
        assertThat(FixType.SET_ARIA_LABEL.canFix(RuleIds.LINK_NAME)).isTrue();
        assertThat(FixType.SET_ARIA_LABEL.canFix(RuleIds.BUTTON_NAME)).isTrue();
        assertThat(FixType.SET_ARIA_LABEL.canFix(RuleIds.PAGE_TITLE)).isFalse();
        assertThat(FixType.allowedFor(RuleIds.FORM_LABEL)).containsExactlyInAnyOrder(FixType.ADD_LABEL, FixType.SET_ARIA_LABEL);

        assertThat(FixType.fromToolName("set_alt_text")).contains(FixType.SET_ALT_TEXT);
        assertThat(FixType.fromToolName(" unknown ")).isEmpty();
        assertThat(FixType.fromToolName(null)).isEmpty();
    }
}
