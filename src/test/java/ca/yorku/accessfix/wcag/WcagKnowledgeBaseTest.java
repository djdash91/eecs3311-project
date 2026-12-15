package ca.yorku.accessfix.wcag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class WcagKnowledgeBaseTest {

    private final WcagKnowledgeBase kb = new WcagKnowledgeBase();

    @Test
    void loadsAll55CriteriaAndSupportsExactLookupAndRankedSearch() {
        assertThat(kb.all()).hasSize(55);
        assertThat(kb.get("1.1.1")).isPresent()
                .get().extracting(WcagCriterion::title).isEqualTo("Non-text Content");
        assertThat(kb.get("9.9.9")).isEmpty();

        List<WcagCriterion> titleMatches = kb.search("what is the page title");
        assertThat(titleMatches).isNotEmpty().hasSizeLessThanOrEqualTo(5);
        assertThat(titleMatches.get(0).number()).isEqualTo("2.4.2");

        List<WcagCriterion> pluralMatches = kb.search("form labels");
        assertThat(pluralMatches).isNotEmpty();

        assertThat(kb.search("xyzzyqwerty")).isEmpty();
        assertThat(kb.search("   ")).isEmpty();
        assertThat(kb.search(null)).isEmpty();
    }
}
