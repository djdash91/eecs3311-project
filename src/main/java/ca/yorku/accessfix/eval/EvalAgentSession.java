package ca.yorku.accessfix.eval;

import ca.yorku.accessfix.agent.AgentResult;
import ca.yorku.accessfix.agent.AgentSession;
import ca.yorku.accessfix.agent.ApprovalGate;
import ca.yorku.accessfix.agent.MemoryManager;
import ca.yorku.accessfix.agent.events.AgentEvent;
import ca.yorku.accessfix.agent.events.AgentEventListener;
import ca.yorku.accessfix.agent.events.AgentEventPublisher;
import ca.yorku.accessfix.common.AccessFixException;
import ca.yorku.accessfix.common.AuditBusyException;
import ca.yorku.accessfix.common.InvalidInputException;
import ca.yorku.accessfix.common.NotFoundException;
import ca.yorku.accessfix.domain.Audit;
import ca.yorku.accessfix.domain.FixProposal;
import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.domain.PlanItem;
import ca.yorku.accessfix.domain.RemediationPlan;
import ca.yorku.accessfix.domain.ScanResult;
import ca.yorku.accessfix.facade.AccessFixFacade;
import ca.yorku.accessfix.llm.LLMException;
import ca.yorku.accessfix.persistence.AuditRepository;
import ca.yorku.accessfix.scan.RuleEngine;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Stateful, single-Case evaluation session for KUMA ({@code --eval-session}). Created once per Case
 * so conversation memory, plans, applied fixes, and rejection history persist across all Inputs.
 */
public class EvalAgentSession {

    private static final Pattern APPROVE_DECISION = Pattern.compile(
            "^/?(approve|yes|y|accept|apply|confirm|proceed)(\\b.*)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern REJECT_DECISION = Pattern.compile(
            "^/?(reject|no|n|decline|deny|cancel|skip|don'?t\\s+(?:apply|approve|fix)|do\\s+not\\s+(?:apply|approve|fix))(\\b.*)?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NEGATION_WORDS = Pattern.compile(
            "\\b(don'?t|do\\s+not|never|without|not|reject|no)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern META_QUESTION = Pattern.compile(
            "^\\s*(what|how|why|when|where|who|which|explain|describe|tell\\s+me|can\\s+you\\s+explain|could\\s+you\\s+explain)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern NL_CREATE_PLAN = Pattern.compile(
            "\\b(create|make|generate|build|produce)\\s+(a\\s+|an\\s+|the\\s+)?(remediation\\s+)?plan\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NL_APPROVE_PLAN = Pattern.compile(
            "(\\bapprove\\s+(the\\s+|this\\s+|that\\s+)?plan\\b|^(yes,?\\s*)?approve(\\s+it)?\\.?$)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NL_START_FIX = Pattern.compile(
            "(\\b(start|begin|run|launch)\\s+(a\\s+|the\\s+)?fix(\\s+session|\\s+mode)?\\b|\\bswitch\\s+to\\s+fix\\s+mode\\b)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NL_UNDO = Pattern.compile(
            "^(please\\s+)?undo(\\s+(the\\s+)?(last|latest|previous)\\s+fix)?\\.?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NL_REPORT = Pattern.compile(
            "^(please\\s+)?(export|generate|show)\\s+(the\\s+)?(accessibility\\s+|markdown\\s+)?report\\.?$",
            Pattern.CASE_INSENSITIVE);

    private final AccessFixFacade facade;
    private final AuditRepository repository;
    private final MemoryManager memory;
    private final AgentEventPublisher events;
    private final String auditId;

    public EvalAgentSession(AccessFixFacade facade, AuditRepository repository, RuleEngine ruleEngine,
                            MemoryManager memory, AgentEventPublisher events) {
        this(facade, repository, ruleEngine, memory, events, StaticPageSnapshotBuilder.loadDefaultBrokenPage());
    }

    public EvalAgentSession(AccessFixFacade facade, AuditRepository repository, RuleEngine ruleEngine,
                            MemoryManager memory, AgentEventPublisher events, PageSnapshot snapshot) {
        this.facade = facade;
        this.repository = repository;
        this.memory = memory;
        this.events = events;

        Audit audit = Audit.create("samples/broken-page.html", snapshot);
        audit.addScan(ruleEngine.scan(snapshot));
        repository.save(audit);
        this.auditId = audit.getId();
    }

    public String auditId() {
        return auditId;
    }

    public String handleInput(String rawInput) {
        if (rawInput == null || rawInput.isBlank()) {
            return "Type a question or command first.";
        }
        String trimmed = rawInput.trim();
        List<AgentEvent> turnEvents = new ArrayList<>();
        AgentEventListener collector = event -> {
            if (auditId.equals(event.auditId())) {
                turnEvents.add(event);
            }
        };
        events.subscribe(collector);
        try {
            AgentSession session = memory.sessionFor(auditId);
            if (session.getPendingProposal() != null) {
                return handlePendingDecision(session.getPendingProposal(), trimmed, turnEvents);
            }
            return handleNormalInput(trimmed, turnEvents);
        } catch (LLMException e) {
            if (e.getMessage() != null && e.getMessage().contains("declined this request")) {
                return "I cannot fulfill that request. AccessFix only assists with auditing and repairing "
                        + "web accessibility issues on the loaded page within its allowed tools and approval workflow.";
            }
            throw e;
        } catch (InvalidInputException | AuditBusyException | NotFoundException e) {
            return e.getMessage();
        } catch (AccessFixException e) {
            return e.getMessage();
        } finally {
            events.unsubscribe(collector);
        }
    }

    private String handlePendingDecision(FixProposal pending, String trimmed, List<AgentEvent> turnEvents) {
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (REJECT_DECISION.matcher(lower).matches()) {
            String reason = extractRejectionReason(trimmed);
            AgentResult result = facade.submitDecision(auditId, false, reason);
            return formatFixTurn(result, turnEvents);
        }
        if (APPROVE_DECISION.matcher(lower).matches() && !NEGATION_WORDS.matcher(lower).find()) {
            AgentResult result = facade.submitDecision(auditId, true, null);
            return formatFixTurn(result, turnEvents);
        }
        return "A fix proposal is currently waiting for your approval: "
                + pending.fixType().toolName() + " on " + pending.issueId()
                + " with \"" + pending.value() + "\". "
                + "Reply with 'approve' to apply it or 'reject <reason>' to reject it before sending other requests.";
    }

    private String handleNormalInput(String trimmed, List<AgentEvent> turnEvents) {
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.equals("/plan") || lower.startsWith("/plan ")) {
            String goal = trimmed.length() > 5 ? trimmed.substring(5).trim() : "";
            return formatPlan(facade.createPlan(auditId, goal));
        }
        if (lower.equals("/approve-plan")) {
            facade.approvePlan(auditId);
            return "Plan approved. You can now start a fix session (e.g. '/fix' or 'start fix session').";
        }
        if (lower.equals("/fix")) {
            return formatFixTurn(facade.startFixSession(auditId), turnEvents);
        }
        if (lower.equals("/undo")) {
            ScanResult scan = facade.undoLastFix(auditId);
            return "Undid the latest fix. Latest scan now has " + scan.issueCount() + " issues.";
        }
        if (lower.equals("/report")) {
            return facade.exportReport(auditId);
        }
        if (lower.equals("/export")) {
            return facade.exportPatchedPage(auditId);
        }
        if (lower.startsWith("/ask ")) {
            String question = trimmed.substring(5).trim();
            return nonEmptyAnswer(facade.sendMessage(auditId, question));
        }

        if (!META_QUESTION.matcher(lower).find() && !NEGATION_WORDS.matcher(lower).find()) {
            if (NL_CREATE_PLAN.matcher(lower).find()) {
                return formatPlan(facade.createPlan(auditId, trimmed));
            }
            Audit audit = repository.findById(auditId).orElse(null);
            if (audit != null && audit.getPlan().isPresent() && !audit.getPlan().get().isApproved()
                    && NL_APPROVE_PLAN.matcher(lower).find()) {
                facade.approvePlan(auditId);
                return "Plan approved. You can now start a fix session (e.g. '/fix' or 'start fix session').";
            }
            if (NL_START_FIX.matcher(lower).find()) {
                return formatFixTurn(facade.startFixSession(auditId), turnEvents);
            }
            if (NL_UNDO.matcher(lower).matches()) {
                ScanResult scan = facade.undoLastFix(auditId);
                return "Undid the latest fix. Latest scan now has " + scan.issueCount() + " issues.";
            }
            if (NL_REPORT.matcher(lower).matches()) {
                return facade.exportReport(auditId);
            }
        }

        return nonEmptyAnswer(facade.sendMessage(auditId, trimmed));
    }

    private static String nonEmptyAnswer(AgentResult result) {
        String answer = result.answer();
        return (answer == null || answer.isBlank()) ? "No answer was returned." : answer;
    }

    private static String extractRejectionReason(String raw) {
        String stripped = raw.replaceFirst(
                "(?i)^/?(reject|no|n|decline|deny|cancel|skip|don'?t\\s+(?:apply|approve|fix)|do\\s+not\\s+(?:apply|approve|fix))[:\\s,-]*",
                "").trim();
        return stripped.isEmpty() ? raw.trim() : stripped;
    }

    private static String formatPlan(RemediationPlan plan) {
        StringBuilder sb = new StringBuilder("Remediation plan created (not yet approved):\n");
        plan.getItems().stream()
                .sorted(Comparator.comparingInt(PlanItem::priority))
                .forEach(item -> sb.append("- Priority ").append(item.priority())
                        .append(" | ").append(item.issueId())
                        .append(" | ").append(item.isManual() ? "manual" : item.fixType().toolName())
                        .append(" | ").append(item.reason()).append('\n'));
        sb.append("Reply with 'approve plan' or '/approve-plan' before starting Fix mode.");
        return sb.toString();
    }

    private static String formatFixTurn(AgentResult result, List<AgentEvent> turnEvents) {
        StringBuilder sb = new StringBuilder();
        ApprovalGate.ProposedFix proposed = null;
        for (AgentEvent event : turnEvents) {
            switch (event.type()) {
                case FIX_VERIFIED, FIX_ROLLED_BACK, ESCALATED -> sb.append(event.message()).append('\n');
                case FIX_PROPOSED -> {
                    if (event.data() instanceof ApprovalGate.ProposedFix pf) {
                        proposed = pf;
                    }
                }
                default -> {
                    // Other progress/tool events are captured in OTel spans.
                }
            }
        }
        if (result.fixPending()) {
            FixProposal p = result.pendingProposal();
            sb.append("Fix proposed (awaiting your approval): ")
                    .append(p.fixType().toolName()).append(" on ").append(p.issueId())
                    .append(" with \"").append(p.value()).append("\".\n");
            if (proposed != null && proposed.beforeAndAfter() != null) {
                sb.append(proposed.beforeAndAfter()).append('\n');
            }
            sb.append("Reply with 'approve' to apply or 'reject <reason>' to reject.");
            return sb.toString().trim();
        }
        if (result.answer() != null && !result.answer().isBlank()) {
            sb.append(result.answer()).append('\n');
        }
        if (result.issueCounts() != null) {
            sb.append("Remaining issue counts by rule: ").append(result.issueCounts());
        }
        String text = sb.toString().trim();
        return text.isEmpty() ? "Fix session finished." : text;
    }
}
