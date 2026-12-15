package ca.yorku.accessfix.facade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.agent.AgentController;
import ca.yorku.accessfix.agent.AgentResult;
import ca.yorku.accessfix.agent.ApprovalGate;
import ca.yorku.accessfix.agent.IssueAssistant;
import ca.yorku.accessfix.agent.MemoryManager;
import ca.yorku.accessfix.agent.events.AgentEventPublisher;
import ca.yorku.accessfix.agent.mode.AskMode;
import ca.yorku.accessfix.agent.mode.FixMode;
import ca.yorku.accessfix.agent.mode.PlanMode;
import ca.yorku.accessfix.agent.tools.EscalateToHumanTool;
import ca.yorku.accessfix.agent.tools.InspectElementTool;
import ca.yorku.accessfix.agent.tools.ListIssuesTool;
import ca.yorku.accessfix.agent.tools.ProposeFixTool;
import ca.yorku.accessfix.agent.tools.SearchWcagTool;
import ca.yorku.accessfix.agent.tools.SubmitPlanTool;
import ca.yorku.accessfix.agent.tools.ToolRegistry;
import ca.yorku.accessfix.common.AuditBusyException;
import ca.yorku.accessfix.common.InvalidInputException;
import ca.yorku.accessfix.domain.Audit;
import ca.yorku.accessfix.domain.FixType;
import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.domain.RemediationPlan;
import ca.yorku.accessfix.fix.FixService;
import ca.yorku.accessfix.llm.ContentBlock;
import ca.yorku.accessfix.llm.FakeLLMClient;
import ca.yorku.accessfix.llm.LLMResponse;
import ca.yorku.accessfix.persistence.InMemoryAuditRepository;
import ca.yorku.accessfix.report.ReportService;
import ca.yorku.accessfix.scan.RuleEngine;
import ca.yorku.accessfix.scan.rules.PageLanguageRule;
import ca.yorku.accessfix.snapshot.SnapshotService;
import ca.yorku.accessfix.wcag.WcagKnowledgeBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AgentFacadeIntegrationTest {

    @Test
    void supportsAskPlanApproveFixAndEnforcesBusyStateAndUrlValidation() {
        FakeLLMClient llm = new FakeLLMClient();
        InMemoryAuditRepository repo = new InMemoryAuditRepository();
        RuleEngine engine = new RuleEngine(List.of(new PageLanguageRule()));
        FixService fixService = new FixService(engine, repo);
        ReportService reportService = new ReportService();
        WcagKnowledgeBase wcag = new WcagKnowledgeBase();
        MemoryManager memory = new MemoryManager(repo);
        AgentEventPublisher events = new AgentEventPublisher();
        ApprovalGate gate = new ApprovalGate(fixService, memory, events, 2);
        IssueAssistant assistant = new IssueAssistant(llm, wcag);
        ToolRegistry registry = new ToolRegistry(List.of(
                new ListIssuesTool(repo),
                new InspectElementTool(repo),
                new SearchWcagTool(wcag),
                new SubmitPlanTool(repo),
                new ProposeFixTool(repo, gate, assistant),
                new EscalateToHumanTool(memory, repo, events)));
        AgentController controller = new AgentController(llm, registry, memory, events);
        AccessFixFacade facade = new AccessFixFacade(new SnapshotService(5000), engine, fixService, reportService,
                repo, wcag, assistant, memory, controller, gate, new AskMode(), new PlanMode(), new FixMode());

        // URL validation refuses file: and javascript: before Playwright launches.
        assertThatThrownBy(() -> facade.loadPage(PageInput.ofUrl("file:///etc/passwd")))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> facade.loadPage(PageInput.ofUrl("javascript:alert(1)")))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> facade.loadPage(PageInput.ofHtml("   ", "empty.html")))
                .isInstanceOf(InvalidInputException.class);

        PageSnapshot snapshot = TestSnapshots.ofHtml("<html><head><title>T</title></head><body></body></html>");
        Audit audit = Audit.create("test.html", snapshot);
        audit.addScan(engine.scan(snapshot));
        repo.save(audit);
        String issueId = audit.latestScan().issues().get(0).id();

        // Multi-turn Ask mode preserves messages.
        llm.enqueueResponse(new LLMResponse(List.of(new ContentBlock.ToolUse("c1", ListIssuesTool.NAME, Map.of())), "tool_use"))
                .enqueueResponse(new LLMResponse(List.of(new ContentBlock.Text("Found 1 issue.")), "end_turn"))
                .enqueueResponse(new LLMResponse(List.of(new ContentBlock.Text("Yes, it is page-lang.")), "end_turn"));

        assertThat(facade.sendMessage(audit.getId(), "How many issues?").answer()).isEqualTo("Found 1 issue.");
        assertThat(facade.sendMessage(audit.getId(), "Which rule?").answer()).isEqualTo("Yes, it is page-lang.");
        assertThat(llm.recordedRequests().get(2).messages().size()).isGreaterThanOrEqualTo(3);

        // Plan mode -> Approve -> Fix mode (propose, busy check, approve, finish).
        llm.enqueueResponse(new LLMResponse(List.of(new ContentBlock.ToolUse("p1", SubmitPlanTool.NAME,
                Map.of("items", List.of(Map.of("issueId", issueId, "priority", 1, "reason", "Add lang", "fixType", "set_language"))))), "tool_use"));
        RemediationPlan plan = facade.createPlan(audit.getId(), null);
        assertThat(plan.getItems()).hasSize(1);
        facade.approvePlan(audit.getId());

        llm.enqueueResponse(new LLMResponse(List.of(new ContentBlock.ToolUse("f1", ProposeFixTool.NAME,
                Map.of("issueId", issueId, "fixType", "set_language", "value", "en"))), "tool_use"))
                .enqueueResponse(new LLMResponse(List.of(new ContentBlock.Text("All fixed.")), "end_turn"));

        AgentResult paused = facade.startFixSession(audit.getId());
        assertThat(paused.fixPending()).isTrue();
        assertThat(paused.pendingProposal().fixType()).isEqualTo(FixType.SET_LANGUAGE);

        // Audit is busy while fix awaits decision.
        assertThatThrownBy(() -> facade.sendMessage(audit.getId(), "hi")).isInstanceOf(AuditBusyException.class);
        assertThatThrownBy(() -> facade.undoLastFix(audit.getId())).isInstanceOf(AuditBusyException.class);

        AgentResult finished = facade.submitDecision(audit.getId(), true, null);
        assertThat(finished.fixPending()).isFalse();
        assertThat(finished.issueCounts()).isEmpty();
    }

    @Test
    void askModeLimitsAndLastStepOmitsToolsForFinalSynthesis() {
        AskMode askMode = new AskMode();
        assertThat(askMode.stepLimit()).isEqualTo(12);
        assertThat(askMode.systemPrompt())
                .contains("six categories")
                .contains("broken image")
                .contains("Never claim a remediation plan is approved");
        assertThat(new PlanMode().systemPrompt()).contains("broken image");

        FakeLLMClient llm = new FakeLLMClient();
        for (int i = 1; i < askMode.stepLimit(); i++) {
            llm.enqueueResponse(new LLMResponse(List.of(
                    new ContentBlock.ToolUse("t" + i, ListIssuesTool.NAME, Map.of())), "tool_use"));
        }
        llm.enqueueResponse(new LLMResponse(List.of(new ContentBlock.Text("Synthesized 1 issue.")), "end_turn"));

        InMemoryAuditRepository repo = new InMemoryAuditRepository();
        RuleEngine engine = new RuleEngine(List.of(new PageLanguageRule()));
        FixService fixService = new FixService(engine, repo);
        WcagKnowledgeBase wcag = new WcagKnowledgeBase();
        MemoryManager memory = new MemoryManager(repo);
        AgentEventPublisher events = new AgentEventPublisher();
        ApprovalGate gate = new ApprovalGate(fixService, memory, events, 2);
        IssueAssistant assistant = new IssueAssistant(llm, wcag);
        ToolRegistry registry = new ToolRegistry(List.of(
                new ListIssuesTool(repo), new InspectElementTool(repo), new SearchWcagTool(wcag),
                new SubmitPlanTool(repo), new ProposeFixTool(repo, gate, assistant),
                new EscalateToHumanTool(memory, repo, events)));
        AgentController controller = new AgentController(llm, registry, memory, events);
        AccessFixFacade facade = new AccessFixFacade(new SnapshotService(5000), engine, fixService, new ReportService(),
                repo, wcag, assistant, memory, controller, gate, askMode, new PlanMode(), new FixMode());

        PageSnapshot snapshot = TestSnapshots.ofHtml("<html><head><title>T</title></head><body></body></html>");
        Audit audit = Audit.create("test.html", snapshot);
        audit.addScan(engine.scan(snapshot));
        repo.save(audit);

        AgentResult result = facade.sendMessage(audit.getId(), "Summarize all issues.");
        assertThat(result.stepLimitReached()).isTrue();
        assertThat(result.answer()).isEqualTo("Synthesized 1 issue.");
        assertThat(llm.recordedRequests().get(askMode.stepLimit() - 1).tools()).isEmpty();
    }
}
