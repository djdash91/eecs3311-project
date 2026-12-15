package ca.yorku.accessfix.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.agent.events.AgentEvent;
import ca.yorku.accessfix.agent.events.AgentEventPublisher;
import ca.yorku.accessfix.agent.tools.ToolResult;
import ca.yorku.accessfix.domain.Audit;
import ca.yorku.accessfix.domain.Decision;
import ca.yorku.accessfix.domain.FixProposal;
import ca.yorku.accessfix.domain.FixType;
import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.domain.RuleIds;
import ca.yorku.accessfix.fix.FixService;
import ca.yorku.accessfix.persistence.InMemoryAuditRepository;
import ca.yorku.accessfix.scan.RuleEngine;
import ca.yorku.accessfix.scan.rules.PageLanguageRule;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ApprovalGateAndMemoryTest {

    @Test
    void rejectionIsRememberedAndTwoFailedVerificationsEscalateIssue() {
        InMemoryAuditRepository repo = new InMemoryAuditRepository();
        RuleEngine engine = new RuleEngine(List.of(new PageLanguageRule()));
        FixService fixService = new FixService(engine, repo);
        MemoryManager memory = new MemoryManager(repo);
        AgentEventPublisher publisher = new AgentEventPublisher();
        List<AgentEvent> events = new ArrayList<>();
        publisher.subscribe(events::add);
        ApprovalGate gate = new ApprovalGate(fixService, memory, publisher, 2);

        PageSnapshot snapshot = TestSnapshots.ofHtml("<html><head><title>T</title></head><body></body></html>");
        Audit audit = Audit.create("test.html", snapshot);
        audit.addScan(engine.scan(snapshot));
        repo.save(audit);
        String issueId = audit.latestScan().issues().stream()
                .filter(i -> i.ruleId().equals(RuleIds.PAGE_LANG)).findFirst().orElseThrow().id();

        AgentSession session = memory.sessionFor(audit.getId());

        // 1) Reject proposal -> recorded in MemoryManager.
        FixProposal rejected = new FixProposal(issueId, FixType.SET_LANGUAGE, "fr");
        gate.requestApproval(session, rejected);
        ToolResult rejectResult = gate.decide(session, Decision.reject(rejected, "Site is English"));
        assertThat(rejectResult.isError()).isTrue();
        assertThat(session.getPendingProposal()).isNull();
        assertThat(memory.loadDecisions(audit.getId())).hasSize(1);

        // 2) Two blank-language fixes fail verification -> auto-escalates on the 2nd failure.
        FixProposal bad = new FixProposal(issueId, FixType.SET_LANGUAGE, "  ");
        gate.requestApproval(session, bad);
        ToolResult fail1 = gate.decide(session, Decision.approve(bad));
        assertThat(fail1.isError()).isTrue();
        assertThat(fail1.content()).contains("1 of 2");
        assertThat(repo.findById(audit.getId()).orElseThrow().isEscalated(issueId)).isFalse();

        gate.requestApproval(session, bad);
        ToolResult fail2 = gate.decide(session, Decision.approve(bad));
        assertThat(fail2.isError()).isTrue();
        assertThat(fail2.content()).contains("escalated");
        assertThat(repo.findById(audit.getId()).orElseThrow().isEscalated(issueId)).isTrue();
        assertThat(events).anyMatch(e -> e.type() == AgentEvent.Type.ESCALATED);
    }
}
