package ca.yorku.accessfix.eval;

import static org.assertj.core.api.Assertions.assertThat;

import ca.yorku.accessfix.agent.AgentController;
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
import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.domain.ScanResult;
import ca.yorku.accessfix.facade.AccessFixFacade;
import ca.yorku.accessfix.fix.FixService;
import ca.yorku.accessfix.llm.ContentBlock;
import ca.yorku.accessfix.llm.FakeLLMClient;
import ca.yorku.accessfix.llm.LLMResponse;
import ca.yorku.accessfix.persistence.InMemoryAuditRepository;
import ca.yorku.accessfix.report.ReportService;
import ca.yorku.accessfix.scan.RuleEngine;
import ca.yorku.accessfix.scan.rules.ButtonNameRule;
import ca.yorku.accessfix.scan.rules.FormLabelRule;
import ca.yorku.accessfix.scan.rules.ImageAltRule;
import ca.yorku.accessfix.scan.rules.LinkNameRule;
import ca.yorku.accessfix.scan.rules.PageLanguageRule;
import ca.yorku.accessfix.scan.rules.PageTitleRule;
import ca.yorku.accessfix.snapshot.SnapshotService;
import ca.yorku.accessfix.wcag.WcagKnowledgeBase;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

class EvalSessionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void staticBuilderMatchesBrokenPageAndAttachScreenshotOnlyToRenderedDataUriImage() {
        PageSnapshot snapshot = StaticPageSnapshotBuilder.loadDefaultBrokenPage();
        RuleEngine engine = new RuleEngine(List.of(
                new ImageAltRule(), new FormLabelRule(), new LinkNameRule(),
                new ButtonNameRule(), new PageLanguageRule(), new PageTitleRule()));

        ScanResult scan = engine.scan(snapshot);
        assertThat(scan.issueCount()).isEqualTo(7);
        assertThat(snapshot.getImageScreenshots()).hasSize(1);
    }

    @Test
    void evalMainPreservesSessionAndEmitsModelAndToolSpans() throws Exception {
        FakeLLMClient llm = new FakeLLMClient();
        llm.enqueueResponse(new LLMResponse(List.of(new ContentBlock.ToolUse("t1", ListIssuesTool.NAME, Map.of())), "tool_use"))
                .enqueueResponse(new LLMResponse(List.of(new ContentBlock.Text("There are 7 issues.")), "end_turn"))
                .enqueueResponse(new LLMResponse(List.of(new ContentBlock.Text("Follow-up answer.")), "end_turn"));

        InMemoryAuditRepository repo = new InMemoryAuditRepository();
        RuleEngine engine = new RuleEngine(List.of(
                new ImageAltRule(), new FormLabelRule(), new LinkNameRule(),
                new ButtonNameRule(), new PageLanguageRule(), new PageTitleRule()));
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
                repo, wcag, assistant, memory, controller, gate, new AskMode(), new PlanMode(), new FixMode());

        EvalAgentSession evalSession = new EvalAgentSession(facade, repo, engine, memory, events);

        String lines = "{\"id\":\"1\",\"input\":\"How many issues?\"}\n"
                + "{\"id\":\"2\",\"input\":\"Tell me more.\"}\n";
        ByteArrayInputStream in = new ByteArrayInputStream(lines.getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();

        EvalMain.run(in, new PrintStream(outBytes, true, StandardCharsets.UTF_8), evalSession, "gemini", "gemini-3.5-flash-lite");

        String[] outputLines = outBytes.toString(StandardCharsets.UTF_8).trim().split("\\R");
        assertThat(outputLines).hasSize(2);
        Map<String, Object> r1 = JSON.readValue(outputLines[0], new TypeReference<>() { });
        Map<String, Object> r2 = JSON.readValue(outputLines[1], new TypeReference<>() { });
        assertThat(r1.get("id")).isEqualTo("1");
        assertThat(r1.get("output")).isEqualTo("There are 7 issues.");
        assertThat(r2.get("id")).isEqualTo("2");
        assertThat(r2.get("output")).isEqualTo("Follow-up answer.");

        // Also verify OTel model & tool spans are emitted when EvalTrace is bound.
        List<SpanData> exportedSpans = new ArrayList<>();
        SpanExporter recorder = new SpanExporter() {
            @Override
            public CompletableResultCode export(Collection<SpanData> spans) {
                exportedSpans.addAll(spans);
                return CompletableResultCode.ofSuccess();
            }

            @Override
            public CompletableResultCode flush() {
                return CompletableResultCode.ofSuccess();
            }

            @Override
            public CompletableResultCode shutdown() {
                return CompletableResultCode.ofSuccess();
            }
        };

        llm.enqueueResponse(new LLMResponse(List.of(new ContentBlock.ToolUse("t2", SearchWcagTool.NAME, Map.of("query", "1.1.1"))), "tool_use"))
                .enqueueResponse(new LLMResponse(List.of(new ContentBlock.Text("WCAG 1.1.1 applies.")), "end_turn"));

        try (EvalTrace trace = EvalTrace.forTest(recorder, "gemini", "gemini-3.5-flash-lite");
             AutoCloseable ignored = EvalTraceContext.bind(trace)) {
            String answer = evalSession.handleInput("What is 1.1.1?");
            assertThat(answer).isEqualTo("WCAG 1.1.1 applies.");
            trace.requireDelivered();
        }

        assertThat(exportedSpans).anyMatch(s -> s.getName().startsWith("chat "))
                .anyMatch(s -> s.getName().equals("execute_tool search_wcag"));
    }
}
