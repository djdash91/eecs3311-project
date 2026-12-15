package ca.yorku.accessfix.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ca.yorku.accessfix.agent.mode.AskMode;
import ca.yorku.accessfix.agent.mode.FixMode;
import ca.yorku.accessfix.agent.mode.PlanMode;
import ca.yorku.accessfix.agent.tools.EscalateToHumanTool;
import ca.yorku.accessfix.agent.tools.InspectElementTool;
import ca.yorku.accessfix.agent.tools.ListIssuesTool;
import ca.yorku.accessfix.agent.tools.ProposeFixTool;
import ca.yorku.accessfix.agent.tools.SearchWcagTool;
import ca.yorku.accessfix.agent.tools.SubmitPlanTool;
import ca.yorku.accessfix.agent.tools.Tool;
import ca.yorku.accessfix.agent.tools.ToolRegistry;
import ca.yorku.accessfix.agent.tools.ToolResult;
import ca.yorku.accessfix.llm.ContentBlock;
import ca.yorku.accessfix.llm.FakeLLMClient;
import ca.yorku.accessfix.persistence.InMemoryAuditRepository;
import ca.yorku.accessfix.wcag.WcagKnowledgeBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ToolRegistryTest {

    private ToolRegistry registry() {
        InMemoryAuditRepository repo = new InMemoryAuditRepository();
        WcagKnowledgeBase wcag = new WcagKnowledgeBase();
        IssueAssistant assistant = new IssueAssistant(new FakeLLMClient(), wcag);
        ca.yorku.accessfix.agent.events.AgentEventPublisher events = new ca.yorku.accessfix.agent.events.AgentEventPublisher();
        MemoryManager memory = new MemoryManager(repo);
        ApprovalGate gate = new ApprovalGate(null, memory, events, 2);
        return new ToolRegistry(List.of(
                new ListIssuesTool(repo),
                new InspectElementTool(repo),
                new SearchWcagTool(wcag),
                new SubmitPlanTool(repo),
                new ProposeFixTool(repo, gate, assistant),
                new EscalateToHumanTool(memory, repo, events)));
    }

    @Test
    void enforcesModeAllowlistsAndValidatesSchemas() {
        ToolRegistry reg = registry();
        assertThat(reg.toolsFor(new AskMode()).stream().map(Tool::name).toList())
                .containsExactly("inspect_element", "list_issues", "search_wcag");
        assertThat(reg.toolsFor(new PlanMode()).stream().map(Tool::name).toList())
                .containsExactly("inspect_element", "list_issues", "search_wcag", "submit_plan");
        assertThat(reg.toolsFor(new FixMode()).stream().map(Tool::name).toList())
                .containsExactly("escalate_to_human", "inspect_element", "list_issues", "propose_fix", "search_wcag");

        AgentSession askSession = new AgentSession("audit-1");
        askSession.setMode(new AskMode());

        ToolResult unknown = reg.execute(new ContentBlock.ToolUse("1", "hack_page", Map.of()), askSession);
        assertThat(unknown.isError()).isTrue();
        assertThat(unknown.content()).contains("no tool named");

        ToolResult disallowed = reg.execute(new ContentBlock.ToolUse("2", ProposeFixTool.NAME, Map.of()), askSession);
        assertThat(disallowed.isError()).isTrue();
        assertThat(disallowed.content()).contains("isn't available in ask mode");

        ToolResult missingRequired = reg.execute(new ContentBlock.ToolUse("3", InspectElementTool.NAME, Map.of()), askSession);
        assertThat(missingRequired.isError()).isTrue();
        assertThat(missingRequired.content()).contains("elementId is required");

        ToolResult badEnum = reg.execute(new ContentBlock.ToolUse("4", ListIssuesTool.NAME, Map.of("ruleId", "bogus")), askSession);
        assertThat(badEnum.isError()).isTrue();
        assertThat(badEnum.content()).contains("must be one of");
    }
}
