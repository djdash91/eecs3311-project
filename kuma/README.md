# KUMA (Stage 3)

Stage 3 evaluation is integrated and configured in [../course-demo/](../course-demo/).

## Architecture

- **Java evaluation entry point:** `java -jar my-agent.jar --eval-session` ([AccessFixApplication.java](../src/main/java/ca/yorku/accessfix/AccessFixApplication.java), [EvalMain.java](../src/main/java/ca/yorku/accessfix/eval/EvalMain.java), [EvalAgentSession.java](../src/main/java/ca/yorku/accessfix/eval/EvalAgentSession.java))
- **OpenTelemetry trace capture:** [EvalTrace.java](../src/main/java/ca/yorku/accessfix/eval/EvalTrace.java) and [EvalTraceContext.java](../src/main/java/ca/yorku/accessfix/eval/EvalTraceContext.java) emit per-step `chat` and `execute_tool` spans to KUMA's `OtlpTraceReceiver`.
- **Preloaded context:** [StaticPageSnapshotBuilder.java](../src/main/java/ca/yorku/accessfix/eval/StaticPageSnapshotBuilder.java) loads `samples/broken-page.html` (7 issues) and `bike-screenshot.png` deterministically without needing Chromium inside Docker.
- **Agent profile & Strategy Group:** [../course-demo/requirement.md](../course-demo/requirement.md) (`CAND-079` v1, Accessibility Audit Repair).
- **Results & shareable evidence:** [../course-demo/results/](../course-demo/results/) (`run_*-case.json`, `run_*.json`, and `evidence/case-01-evidence.json`–`case-10-evidence.json`).

See the root [README.md](../README.md#stage-3-deterministic-tests--kuma-evaluation) and `stage3-report.pdf` for full build, preflight, and evaluation instructions.
