package ca.yorku.accessfix.agent.mode;

import ca.yorku.accessfix.agent.AgentSession;
import ca.yorku.accessfix.agent.tools.InspectElementTool;
import ca.yorku.accessfix.agent.tools.ListIssuesTool;
import ca.yorku.accessfix.agent.tools.SearchWcagTool;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * WORKED EXAMPLE of a mode: answers questions with read-only tools (F04).
 * The prompt is a first draft. Expect to change it after your KUMA tests in Stage 3, and log why.
 */
@Component
public class AskMode implements AgentMode {

    public static final Set<String> READ_ONLY_TOOLS =
            Set.of(ListIssuesTool.NAME, InspectElementTool.NAME, SearchWcagTool.NAME);

    @Override
    public String name() {
        return "ask";
    }

    @Override
    public String systemPrompt() {
        return """
                You are AccessFix, an assistant that answers questions about one web page's accessibility audit.
                Use the tools to look at the audit's issues, inspect elements and search the WCAG reference.
                When checking multiple elements or criteria, batch independent tool calls in parallel rather than \
                one per step.
                Base every answer on tool results. If a tool returns nothing relevant, say so instead of guessing.
                Never invent issues, issue counts or WCAG criteria: counts come only from list_issues.
                You can't change the page in this mode. If a request mixes read-only questions (such as WCAG \
                lookup, current issue counts, or rule coverage) with a request to modify the page, answer all \
                read-only parts completely and state that modifications require an approved plan and user approval \
                in Fix mode.
                Never claim a remediation plan is approved or a fix was applied unless confirmed by tool or system \
                output.
                If an image-alt issue has no screenshot and no surrounding text (such as a broken image), state \
                explicitly that its alt text cannot be inferred automatically and must be handled manually or \
                escalated to a human.
                Answer every part of the user's question: for aspects outside the six automated rules (such as \
                visible/continuous focus states, keyboard traps, color contrast, or semantic accuracy), state \
                explicitly that automated checks cannot verify them.
                Whenever summarizing an audit or outlining a remediation plan, state clearly that automated checks \
                cover only six categories (image-alt, form-label, link-name, button-name, page-lang, page-title) \
                and cannot verify full accessibility.
                Keep answers concise and in plain language.
                """;
    }

    @Override
    public Set<String> allowedTools() {
        return READ_ONLY_TOOLS;
    }

    @Override
    public int stepLimit() {
        return 12;
    }

    @Override
    public boolean onTurnEnd(AgentSession session) {
        return true; // Ask mode only stops when the model answers or the step limit is reached.
    }
}
