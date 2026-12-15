package ca.yorku.accessfix.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.agent.events.AgentEventPublisher;
import ca.yorku.accessfix.agent.mode.FixMode;
import ca.yorku.accessfix.agent.tools.EscalateToHumanTool;
import ca.yorku.accessfix.agent.tools.InspectElementTool;
import ca.yorku.accessfix.agent.tools.ListIssuesTool;
import ca.yorku.accessfix.agent.tools.ProposeFixTool;
import ca.yorku.accessfix.agent.tools.SearchWcagTool;
import ca.yorku.accessfix.agent.tools.SubmitPlanTool;
import ca.yorku.accessfix.agent.tools.ToolResult;
import ca.yorku.accessfix.domain.Audit;
import ca.yorku.accessfix.domain.Decision;
import ca.yorku.accessfix.domain.FixProposal;
import ca.yorku.accessfix.domain.FixType;
import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.fix.FixService;
import ca.yorku.accessfix.llm.ContentBlock;
import ca.yorku.accessfix.llm.FakeLLMClient;
import ca.yorku.accessfix.persistence.InMemoryAuditRepository;
import ca.yorku.accessfix.scan.RuleEngine;
import ca.yorku.accessfix.scan.rules.ImageAltRule;
import ca.yorku.accessfix.scan.rules.PageLanguageRule;
import ca.yorku.accessfix.wcag.WcagKnowledgeBase;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AgentToolsTest {

    @Test
    void toolsExecuteValidAndInvalidInputsCorrectly() {
        InMemoryAuditRepository repo = new InMemoryAuditRepository();
        RuleEngine engine = new RuleEngine(List.of(new ImageAltRule(), new PageLanguageRule()));
        WcagKnowledgeBase wcag = new WcagKnowledgeBase();
        AgentEventPublisher events = new AgentEventPublisher();
        MemoryManager memory = new MemoryManager(repo);
        FixService fixService = new FixService(engine, repo);
        ApprovalGate gate = new ApprovalGate(fixService, memory, events, 2);
        IssueAssistant assistant = new IssueAssistant(new FakeLLMClient(), wcag);

        byte[] png = new byte[] {1, 2, 3};
        PageSnapshot snapshot = TestSnapshots.ofHtml("<html><head><title>T</title></head><body><p>Bike <img src=\"b.png\"></p></body></html>",
                Set.of("e1", "e2"), Map.of("e5", png));
        Audit audit = Audit.create("test.html", snapshot);
        audit.addScan(engine.scan(snapshot));
        repo.save(audit);

        AgentSession session = memory.sessionFor(audit.getId());
        session.setMode(new FixMode());

        // list_issues
        ListIssuesTool listTool = new ListIssuesTool(repo);
        ToolResult listed = listTool.execute(Map.of(), session);
        assertThat(listed.isError()).isFalse();
        assertThat(listed.content()).contains("2 issues").contains("image-alt:e5").contains("page-lang:e0");

        // inspect_element with screenshot payload
        InspectElementTool inspectTool = new InspectElementTool(repo);
        ToolResult inspected = inspectTool.execute(Map.of("elementId", "e5"), session);
        assertThat(inspected.payload()).isInstanceOf(ContentBlock.Image.class);
        assertThat(inspected.content()).contains("Text around it: Bike");
        assertThat(inspectTool.execute(Map.of("elementId", "e999"), session).isError()).isTrue();

        // search_wcag
        SearchWcagTool searchTool = new SearchWcagTool(wcag);
        assertThat(searchTool.execute(Map.of("query", "1.1.1"), session).content()).contains("Non-text Content");
        assertThat(searchTool.execute(Map.of("query", "   "), session).isError()).isTrue();
        assertThat(searchTool.execute(Map.of("query", "nonexistentxyz"), session).content()).contains("Don't cite a criterion");

        // submit_plan (invalid then valid)
        SubmitPlanTool planTool = new SubmitPlanTool(repo);
        ToolResult badPlan = planTool.execute(Map.of("items", List.of(
                Map.of("issueId", "image-alt:e5", "priority", 1, "reason", "Needs alt", "fixType", "set_title"))), session);
        assertThat(badPlan.isError()).isTrue();

        ToolResult goodPlan = planTool.execute(Map.of("items", List.of(
                Map.of("issueId", "image-alt:e5", "priority", 1, "reason", "Needs alt", "fixType", "set_alt_text"),
                Map.of("issueId", "page-lang:e0", "priority", 2, "reason", "Needs lang", "fixType", "manual"))), session);
        assertThat(goodPlan.status()).isEqualTo(ToolResult.Status.ACCEPTED);

        // propose_fix (rejects file name, rejects previously rejected proposal, accepts valid)
        ProposeFixTool proposeTool = new ProposeFixTool(repo, gate, assistant);
        ToolResult badAlt = proposeTool.execute(Map.of("issueId", "image-alt:e5", "fixType", "set_alt_text", "value", "photo.jpg"), session);
        assertThat(badAlt.isError()).isTrue();

        audit.addDecision(Decision.reject(new FixProposal("image-alt:e5", FixType.SET_ALT_TEXT, "A bike"), "Too vague"));
        repo.save(audit);
        ToolResult repeated = proposeTool.execute(Map.of("issueId", "image-alt:e5", "fixType", "set_alt_text", "value", "A bike"), session);
        assertThat(repeated.isError()).isTrue();
        assertThat(repeated.content()).contains("already rejected");

        ToolResult pending = proposeTool.execute(Map.of("issueId", "image-alt:e5", "fixType", "set_alt_text", "value", "Blue bicycle"), session);
        assertThat(pending.status()).isEqualTo(ToolResult.Status.PENDING);
        assertThat(session.getPendingProposal()).isNotNull();

        // escalate_to_human
        EscalateToHumanTool escalateTool = new EscalateToHumanTool(memory, repo, events);
        ToolResult escalated = escalateTool.execute(Map.of("issueId", "page-lang:e0", "reason", "Needs owner"), session);
        assertThat(escalated.isError()).isFalse();
        assertThat(repo.findById(audit.getId()).orElseThrow().isEscalated("page-lang:e0")).isTrue();
    }
}
