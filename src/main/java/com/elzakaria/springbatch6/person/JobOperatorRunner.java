package com.elzakaria.springbatch6.person;

import java.util.List;
import java.util.Properties;

import org.springframework.batch.core.launch.support.CommandLineJobOperator;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Step 5 (SB6 §6) — drives the job from the command line via {@link CommandLineJobOperator}.
 *
 * <p>Because we set {@code spring.batch.job.enabled=false}, Boot no longer launches the
 * job on startup; this runner reads the CLI arguments and dispatches to the operator.
 *
 * <p>Examples (via Maven):
 * <pre>
 *   mvnw spring-boot:run -Dspring-boot.run.arguments="start personJob --inputFile=people.csv"
 *   mvnw spring-boot:run -Dspring-boot.run.arguments="startNext personJob"
 *   mvnw spring-boot:run -Dspring-boot.run.arguments="restart 42"
 *   mvnw spring-boot:run -Dspring-boot.run.arguments="stop 42"
 * </pre>
 *
 * Runs before {@link BatchHistoryRunner} (which has the lowest precedence) so history
 * reflects what we just launched.
 */
@Component
@Order(1)
public class JobOperatorRunner implements ApplicationRunner {

    private final CommandLineJobOperator operator;

    public JobOperatorRunner(CommandLineJobOperator operator) {
        this.operator = operator;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        List<String> positional = args.getNonOptionArgs();
        if (positional.isEmpty()) {
            System.out.println(">>> [SB6 §6] No command given. Job did NOT auto-run (spring.batch.job.enabled=false).");
            System.out.println(">>> [SB6 §6] Usage: <start|startNext|restart|stop|recover> <jobName|executionId> [--key=value ...]");
            return;
        }

        String command = positional.get(0);
        switch (command) {
            case "start" -> {
                String jobName = positional.get(1);
                Properties params = new Properties();
                for (String name : args.getOptionNames()) {
                    params.setProperty(name, args.getOptionValues(name).get(0));
                }
                int exit = operator.start(jobName, params);
                System.out.printf(">>> [SB6 §6] start %s params=%s -> exitCode=%d%n", jobName, params, exit);
            }
            case "startNext" -> {
                String jobName = positional.get(1);
                int exit = operator.startNextInstance(jobName);
                System.out.printf(">>> [SB6 §6] startNextInstance %s -> exitCode=%d%n", jobName, exit);
            }
            case "restart" -> {
                long executionId = Long.parseLong(positional.get(1));
                int exit = operator.restart(executionId);
                System.out.printf(">>> [SB6 §6] restart execId=%d -> exitCode=%d%n", executionId, exit);
            }
            case "stop" -> {
                long executionId = Long.parseLong(positional.get(1));
                int exit = operator.stop(executionId);
                System.out.printf(">>> [SB6 §6] stop execId=%d -> exitCode=%d%n", executionId, exit);
            }
            case "recover" -> {
                long executionId = Long.parseLong(positional.get(1));
                int exit = operator.recover(executionId);
                System.out.printf(">>> [SB6 §6] recover execId=%d -> exitCode=%d%n", executionId, exit);
            }
            default -> System.out.println(">>> [SB6 §6] Unknown command: " + command);
        }
    }
}
