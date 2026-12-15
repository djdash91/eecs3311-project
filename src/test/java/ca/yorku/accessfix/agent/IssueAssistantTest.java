package ca.yorku.accessfix.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.domain.Explanation;
import ca.yorku.accessfix.domain.Issue;
import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.domain.RuleIds;
import ca.yorku.accessfix.llm.FakeLLMClient;
import ca.yorku.accessfix.llm.LLMException;
import ca.yorku.accessfix.wcag.WcagKnowledgeBase;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class IssueAssistantTest {

    private final WcagKnowledgeBase wcag = new WcagKnowledgeBase();

    @Test
    void checkAltTextEnforcesLengthFilenamesAndImageOfPhrases() {
        IssueAssistant assistant = new IssueAssistant(new FakeLLMClient(), wcag);
        assertThat(assistant.checkAltText("")).isEmpty();
        assertThat(assistant.checkAltText("Blue commuter bicycle")).isEmpty();
        assertThat(assistant.checkAltText("   ")).hasSize(1);
        assertThat(assistant.checkAltText("a".repeat(151))).hasSize(1);
        assertThat(assistant.checkAltText("bike.png")).hasSize(1);
        assertThat(assistant.checkAltText("Image of a red bike")).hasSize(1);
    }

    @Test
    void explainFallsBackToRuleMessageOnMismatchOrErrorAndUsesStructuredWhenValid() {
        FakeLLMClient llm = new FakeLLMClient();
        IssueAssistant assistant = new IssueAssistant(llm, wcag);
        Issue issue = Issue.of(RuleIds.IMAGE_ALT, "1.1.1", "e4", "<img>", "Missing alt");

        llm.enqueueStructured(new Explanation("Wrong", "Everyone", "9.9.9", "Fix it"));
        assertThat(assistant.explain(issue)).isEqualTo(Explanation.fromRuleMessage(issue));

        llm.enqueueStructuredFailure(new LLMException("API down"));
        assertThat(assistant.explain(issue)).isEqualTo(Explanation.fromRuleMessage(issue));

        Explanation valid = new Explanation("No alt attribute.", "Screen reader users.", "1.1.1", "Add alt.");
        llm.enqueueStructured(valid);
        assertThat(assistant.explain(issue)).isEqualTo(valid);
    }

    @Test
    void suggestAltTextReturnsEmptyWithoutScreenshotOrWhenChecksFail() {
        FakeLLMClient llm = new FakeLLMClient();
        IssueAssistant assistant = new IssueAssistant(llm, wcag);
        Issue issue = Issue.of(RuleIds.IMAGE_ALT, "1.1.1", "e4", "<img>", "Missing alt");

        PageSnapshot noShot = TestSnapshots.ofHtml("<html><head><title>Home</title></head><body><img src=\"a.png\"></body></html>",
                Set.of("e1", "e2"), Map.of());
        assertThat(assistant.suggestAltText(issue, noShot)).isEmpty();

        PageSnapshot withShot = TestSnapshots.ofHtml("<html><head><title>Home</title></head><body><img src=\"a.png\"></body></html>",
                Set.of("e1", "e2"), Map.of("e4", new byte[] {1, 2}));
        llm.enqueueStructured(new IssueAssistant.AltTextSuggestion("Photo of a bike"));
        assertThat(assistant.suggestAltText(issue, withShot)).isEmpty();

        llm.enqueueStructured(new IssueAssistant.AltTextSuggestion("Blue commuter bicycle"));
        assertThat(assistant.suggestAltText(issue, withShot)).contains("Blue commuter bicycle");
    }
}
