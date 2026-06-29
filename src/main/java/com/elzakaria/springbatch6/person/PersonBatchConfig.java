package com.elzakaria.springbatch6.person;

import java.util.Set;

import javax.sql.DataSource;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;

import org.springframework.batch.core.configuration.JobRegistry;
import org.springframework.batch.core.configuration.annotation.BatchObservabilityBeanPostProcessor;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.batch.core.configuration.support.MapJobRegistry;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.RunIdIncrementer;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.launch.support.CommandLineJobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.ChunkOrientedStepBuilder;
import org.springframework.batch.core.step.skip.LimitCheckingExceptionHierarchySkipPolicy;
import org.springframework.batch.core.step.skip.SkipPolicy;
import org.springframework.batch.infrastructure.item.database.JdbcBatchItemWriter;
import org.springframework.batch.infrastructure.item.database.builder.JdbcBatchItemWriterBuilder;
import org.springframework.batch.infrastructure.item.file.FlatFileItemReader;
import org.springframework.batch.infrastructure.item.file.FlatFileParseException;
import org.springframework.batch.infrastructure.item.file.builder.FlatFileItemReaderBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Concept 1 — the classic chunk-oriented job: CSV -> processor -> Postgres.
 *
 * <p>Notice what is NOT here: no {@code @EnableBatchProcessing}, no
 * {@code JobRepository}/{@code JobLauncher}/{@code DataSource} definitions.
 * In a Spring Boot app, adding {@code @EnableBatchProcessing} would switch OFF
 * Boot's batch auto-configuration. Instead Boot builds the JDBC
 * {@code JobRepository} from the auto-configured Postgres {@code DataSource}
 * and runs every {@link Job} bean on startup. We only describe the work.
 */
@Configuration
public class PersonBatchConfig {

    /**
     * Reads the CSV named by the {@code inputFile} job parameter (default
     * {@code people.csv}). {@code @StepScope} defers creation until the step runs,
     * so the late-bound {@code #{jobParameters[...]}} value is available — this is
     * how the {@code CommandLineJobOperator} parameters reach the reader.
     *
     * <p>Safe with the multi-threaded step (Step 4): SB6's single producer is the
     * only thread that calls {@code read()}.
     */
    @Bean
    @StepScope
    public FlatFileItemReader<Person> personReader(
            @Value("#{jobParameters['inputFile'] ?: 'people.csv'}") String inputFile) {
        return new FlatFileItemReaderBuilder<Person>()
                .name("personReader")
                .resource(new ClassPathResource(inputFile))
                .linesToSkip(1) // skip the header row
                .delimited()
                .names("firstName", "lastName")
                .targetType(Person.class)
                // A multi-threaded reader's saved position is not meaningful, so disable
                // state saving: on restart (Step 6) we cleanly reprocess from the top.
                .saveState(false)
                .build();
    }

    @Bean
    public PersonItemProcessor personProcessor() {
        return new PersonItemProcessor();
    }

    /**
     * Step 4 (SB6 §5): the consumer threads. In SB6's producer/consumer model, a
     * single producer reads items into a bounded queue and these worker threads
     * consume (process + write) chunks concurrently.
     *
     * <p>A fixed pool of 4 reused worker threads (so logs clearly show 4 workers
     * sharing the load). The crucial setting is {@code setDaemon(true)}: a pool keeps
     * its threads warm after the job ends, and non-daemon threads would hang a run-once
     * CLI batch JVM forever. Daemon threads let the JVM exit once the main thread returns.
     */
    @Bean
    public AsyncTaskExecutor batchTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(4);
        executor.setThreadNamePrefix("worker-");
        executor.setDaemon(true);
        executor.initialize();
        return executor;
    }

    /**
     * Writes each {@link Person} to Postgres. {@code beanMapped()} resolves the
     * {@code :firstName}/{@code :lastName} named parameters from the bean's
     * getters. The whole chunk is written in one batched statement.
     */
    @Bean
    public JdbcBatchItemWriter<Person> personWriter(DataSource dataSource) {
        return new JdbcBatchItemWriterBuilder<Person>()
                .dataSource(dataSource)
                .sql("INSERT INTO people (first_name, last_name) VALUES (:firstName, :lastName)")
                .beanMapped()
                .build();
    }

    /**
     * Step 3 (SB6 §4) — the new chunk-oriented model via {@link ChunkOrientedStepBuilder}
     * (the v6-native replacement for the legacy {@code TaskletStep}). Chunk size and
     * job repository go to the constructor; the transaction manager is its own call.
     *
     * <p>Fault tolerance, the SB6 way:
     * <ul>
     *   <li><b>Retry</b> uses Spring Framework 7's {@link RetryPolicy} (NOT the old
     *       spring-retry library): retry {@link TransientProcessingException} up to 3 times.</li>
     *   <li><b>Skip</b> uses a {@link SkipPolicy}: tolerate up to 5 malformed CSV lines
     *       ({@link FlatFileParseException}) instead of failing the whole job.</li>
     * </ul>
     * {@code faultTolerant()} must be called before the retry/skip policies.
     */
    @Bean
    public Step personStep(JobRepository jobRepository,
                           PlatformTransactionManager transactionManager,
                           FlatFileItemReader<Person> personReader,
                           PersonItemProcessor personProcessor,
                           JdbcBatchItemWriter<Person> personWriter,
                           @Qualifier("batchTaskExecutor") AsyncTaskExecutor batchTaskExecutor) {

        RetryPolicy retryPolicy = RetryPolicy.builder()
                .maxRetries(3)
                .includes(TransientProcessingException.class)
                .build();

        SkipPolicy skipPolicy = new LimitCheckingExceptionHierarchySkipPolicy(
                Set.of(FlatFileParseException.class), 5);

        return new ChunkOrientedStepBuilder<Person, Person>("personStep", jobRepository, 3)
                .reader(personReader)
                .processor(personProcessor)
                .writer(personWriter)
                .transactionManager(transactionManager)
                // Step 4 (SB6 §5): hand the step a pool -> multi-threaded chunk processing
                // via the new producer/consumer model.
                .taskExecutor(batchTaskExecutor)
                .faultTolerant()
                .retryPolicy(retryPolicy)
                .skipPolicy(skipPolicy)
                .build();
    }

    /**
     * The job. {@link RunIdIncrementer} adds a unique {@code run.id} parameter
     * each launch so you can re-run the app and get a fresh job instance instead
     * of a "job already complete" error.
     */
    @Bean
    public Job personJob(JobRepository jobRepository, Step personStep) {
        return new JobBuilder("personJob", jobRepository)
                .incrementer(new RunIdIncrementer())
                .start(personStep)
                .build();
    }

    /**
     * Step 5 (SB6 §6): the new {@link CommandLineJobOperator} — the modern, Boot-friendly
     * replacement for {@code CommandLineJobRunner}. It wraps the auto-configured
     * {@code JobOperator} (which now also IS a {@code JobLauncher}), the {@code JobRepository},
     * and the {@code JobRegistry} (jobs auto-register in SB6), and exposes start /
     * startNextInstance / stop / restart / recover as exit-code-returning operations.
     * We invoke it from {@code JobOperatorRunner} based on command-line arguments.
     */
    /**
     * Step 5 (SB6 §6): Boot does not auto-configure a JobRegistry (it is optional in
     * SB6), but {@link CommandLineJobOperator} needs one to look up jobs by name.
     * {@link MapJobRegistry} is self-populating: it implements SmartInitializingSingleton
     * + ApplicationContextAware, so it auto-registers every {@code Job} bean (here,
     * {@code personJob}) after the context starts — SB6's "automatic job registration".
     */
    @Bean
    public JobRegistry jobRegistry() {
        return new MapJobRegistry();
    }

    @Bean
    public CommandLineJobOperator commandLineJobOperator(JobOperator jobOperator,
                                                         JobRepository jobRepository,
                                                         JobRegistry jobRegistry) {
        return new CommandLineJobOperator(jobOperator, jobRepository, jobRegistry);
    }

    /**
     * Step 8 (SB6 §10): the bridge that makes batch observability actually fire.
     *
     * <p>This is the one bean {@code @EnableBatchProcessing} would normally register
     * for us. Because this app uses Boot's auto-config instead, we add it by hand: it
     * grabs the application's {@code ObservationRegistry} and injects it into every
     * {@code Job}/{@code Step} artifact. Without it, batch falls back to
     * {@code ObservationRegistry.NOOP} and the {@code spring.batch.*} timers and the
     * job/step/item spans are silently never recorded.
     *
     * <p>Declared {@code static} so the {@code BeanPostProcessor} is instantiated early,
     * before the batch beans it must post-process — the standard requirement for any
     * {@code @Bean}-defined {@code BeanPostProcessor}.
     */
    @Bean
    static BatchObservabilityBeanPostProcessor batchObservabilityBeanPostProcessor() {
        return new BatchObservabilityBeanPostProcessor();
    }

    /**
     * Step 8 (SB6 §10): finishes the LOGS -> Loki path. Boot auto-configures the
     * OpenTelemetry log <em>export</em> pipeline and we attach the Logback
     * {@link OpenTelemetryAppender} to the root logger in {@code logback-spring.xml},
     * but the appender is created during early Logback init with no SDK. This wires the
     * auto-configured {@link OpenTelemetry} instance into it once the context is ready,
     * so log records flow out over OTLP (carrying the active trace/span id).
     */
    @Bean
    InitializingBean openTelemetryAppenderInitializer(OpenTelemetry openTelemetry) {
        return () -> OpenTelemetryAppender.install(openTelemetry);
    }
}
