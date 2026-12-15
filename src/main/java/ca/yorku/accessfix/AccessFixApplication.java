package ca.yorku.accessfix;

import ca.yorku.accessfix.agent.MemoryManager;
import ca.yorku.accessfix.agent.events.AgentEventPublisher;
import ca.yorku.accessfix.eval.EvalAgentSession;
import ca.yorku.accessfix.eval.EvalMain;
import ca.yorku.accessfix.facade.AccessFixFacade;
import ca.yorku.accessfix.persistence.AuditRepository;
import ca.yorku.accessfix.scan.RuleEngine;
import java.io.PrintStream;
import java.util.Arrays;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

/**
 * Entry point. One application, two user interfaces (Stage 1, section 1.1, "Overall architecture").
 *
 * <ul>
 *   <li>GUI mode (default): starts the REST API on port 8080 for the React app.</li>
 *   <li>CLI mode: first argument is {@code cli}, for example {@code cli load samples/broken-page.html}.
 *       No web server starts; picocli handles the remaining arguments and the process exits.</li>
 *   <li>Evaluation mode: {@code --eval-session} runs the persistent JSON-line KUMA evaluation loop.</li>
 * </ul>
 */
@SpringBootApplication
public class AccessFixApplication {

    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("--eval-session")) {
            runEvalSession();
        } else if (args.length > 0 && args[0].equals("cli")) {
            String[] cliArgs = Arrays.copyOfRange(args, 1, args.length);
            ConfigurableApplicationContext context = new SpringApplicationBuilder(AccessFixApplication.class)
                    .web(WebApplicationType.NONE)
                    .profiles("cli")
                    .logStartupInfo(false)
                    .run(cliArgs);
            System.exit(SpringApplication.exit(context));
        } else {
            SpringApplication.run(AccessFixApplication.class, args);
        }
    }

    private static void runEvalSession() {
        PrintStream protocolOut = System.out;
        System.setOut(System.err);
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(AccessFixApplication.class)
                .web(WebApplicationType.NONE)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .properties(
                        "accessfix.storage=memory",
                        "spring.datasource.url=jdbc:h2:mem:accessfix-eval;DB_CLOSE_DELAY=-1",
                        "logging.level.root=WARN")
                .run()) {
            Environment env = context.getEnvironment();
            String provider = env.getProperty("accessfix.llm", "gemini");
            String modelName = "claude".equalsIgnoreCase(provider)
                    ? env.getProperty("accessfix.anthropic.model", "claude-opus-5-5")
                    : env.getProperty("accessfix.gemini.model", "gemini-3.5-flash-lite");

            EvalAgentSession session = new EvalAgentSession(
                    context.getBean(AccessFixFacade.class),
                    context.getBean(AuditRepository.class),
                    context.getBean(RuleEngine.class),
                    context.getBean(MemoryManager.class),
                    context.getBean(AgentEventPublisher.class));

            EvalMain.run(System.in, protocolOut, session, provider, modelName);
        } catch (Exception error) {
            System.err.println("Evaluation failed: " + error.getMessage());
            System.exit(1);
        }
    }
}
