# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this project is

A **showcase / playground for Spring Batch 6 on Spring Boot 4**, deliberately built on the bleeding edge:

- **Spring Boot 4.1.0** (parent POM)
- **Spring Batch 6** (via `spring-boot-starter-batch`)
- **Java 25**
- **PostgreSQL** as the batch metadata + business datastore, started automatically via Docker Compose
- Lombok for boilerplate reduction

As of now the codebase is a **fresh scaffold**: `Springbatch6Application` (the `@SpringBootApplication` entrypoint) and an empty `contextLoads()` test are the only Java. There are no jobs, steps, readers, or writers yet — the point of the project is to add them to demonstrate Spring Batch 6 features. Treat new code as the deliverable, not as something to fit into an existing architecture.

## Commands

Use the Maven wrapper. On this Windows machine the shell is PowerShell, so call `.\mvnw.cmd` (the Bash tool can use `./mvnw`):

```powershell
.\mvnw.cmd clean verify            # full build + tests
.\mvnw.cmd compile                 # compile only
.\mvnw.cmd test                    # run all tests
.\mvnw.cmd test -Dtest=Springbatch6ApplicationTests              # single test class
.\mvnw.cmd test -Dtest=Springbatch6ApplicationTests#contextLoads # single test method
.\mvnw.cmd spring-boot:run         # run the app (auto-starts the postgres container)
.\mvnw.cmd spring-boot:build-image # build an OCI image
```

There is no separate lint step; rely on the compiler and Spring Boot's annotation processors.

## Local infrastructure

- `compose.yaml` defines a `postgres:latest` service (db `mydatabase`, user `myuser`, password `secret`). Because `spring-boot-docker-compose` is on the runtime classpath, **`spring-boot:run` and tests auto-start/stop this container** — you normally do not run `docker compose` by hand. Docker must be running.
- `application.properties` is nearly empty (just `spring.application.name`). Spring Boot's Docker Compose support injects the datasource connection automatically, so no JDBC URL is hardcoded.
- The compose file maps an **ephemeral** host port (`'5432'` with no host side), so don't assume the DB is reachable on `localhost:5432` from outside the app.

## Spring Batch 6 specifics (important — differs heavily from Batch 5)

This project exists to demonstrate these. Full reference: https://docs.spring.io/spring-batch/reference/whatsnew.html
SB6 rides on **Spring Framework 7 / Spring Integration 7 / Spring Data 4 / Micrometer 1.16**. Follow the v6 model, not older tutorials.

### Infrastructure & configuration
- **Infrastructure annotations split out.** `@EnableBatchProcessing` now configures only *common* attributes (e.g. `taskExecutorRef`) and is no longer tied to JDBC. Add a store-specific annotation next to it: `@EnableJdbcJobRepository(dataSourceRef = "...", transactionManagerRef = "...")` or `@EnableMongoJobRepository`. Programmatic equivalents: `JdbcDefaultBatchConfiguration` / `MongoDefaultBatchConfiguration` (not bare `DefaultBatchConfiguration`).
- **Resourceless by default.** `DefaultBatchConfiguration` now uses `ResourcelessJobRepository` (+ `ResourcelessTransactionManager`) — no in-memory DB needed. To persist metadata in Postgres you must explicitly opt into the JDBC repository above.
- **Fewer beans needed.** API consolidation:
  - `JobRepository` now extends `JobExplorer` — no separate `JobExplorer` bean.
  - `JobOperator` now extends `JobLauncher` — no separate `JobLauncher` bean.
  - `JobRegistry` is optional with automatic job registration — no `JobRegistrySmartInitializingSingleton`.
  - Transaction manager is optional.

### New chunk-oriented processing model
- **`ChunkOrientedStep` / `ChunkOrientedStepBuilder` replace `TaskletStep` + `ChunkOrientedTasklet`** (experimental in 5.1, stable in 6.0):
  ```java
  new ChunkOrientedStepBuilder<Person, Person>("step", jobRepository, /* chunkSize */ 100)
      .reader(itemReader).processor(itemProcessor).writer(itemWriter)
      .build();
  ```
- **Fault tolerance reworked.** Retry now uses **Spring Framework 7's `RetryPolicy`** (Spring Retry library is gone); skip uses `SkipPolicy` (e.g. `LimitCheckingExceptionHierarchySkipPolicy`). Configure via `.faultTolerant().retryPolicy(...).skipPolicy(...)`.
- **New concurrency model** — producer/consumer with a bounded queue (replaces "parallel iteration"); better throughput, backpressure, and clearer transaction semantics.
- Note: the classic `new StepBuilder(...).chunk(size).transactionManager(tx)` form still exists but the `ChunkOrientedStepBuilder` above is the v6-native path.

### Operations & lifecycle
- **`CommandLineJobOperator`** replaces `CommandLineJobRunner` for start/stop/restart from the CLI.
- **`JobOperator#recover()`** consistently recovers failed executions across any repository (no manual DB surgery).
- **`StoppableStep`** (extends `Step`) — any step can now handle stop signals, not just tasklet steps.
- **Graceful shutdown** — interruption signals reach running steps, repository left in a restartable state.

### Observability
- **Java Flight Recorder (JFR)** events for job/step executions, item reads/writes, and transaction boundaries — low overhead, alongside existing Micrometer metrics.
- APIs annotated with **JSpecify** null-safety annotations.

### Scaling options to showcase
- **Local chunking** — parallel chunk processing across threads in one JVM.
- **Remote step** + **SEDA via Spring Integration channels** — distribute/decouple stages across machines or async pipelines (builds on 5.2's `BlockingQueueItemReader/Writer`).

### Authoring conveniences
- **Lambda-style builder config**, e.g. `.delimited(cfg -> cfg.delimiter(",").quoteCharacter('"'))`.
- **Jackson 3** is now the default for `JsonItemReader`, `JsonFileItemWriter`, `JacksonExecutionContextStringSerializer` (Jackson 2 deprecated).
- **Package relocation** — many infra types moved under `org.springframework.batch.infrastructure.*` (e.g. `org.springframework.batch.infrastructure.item.support.CompositeItemProcessor`). If a Batch 5 import is missing, check for the `.infrastructure.` segment.

### Spring Boot 4 wiring gotchas (learned the hard way in this repo)
- **Do NOT add `@EnableBatchProcessing` in a Boot app** — it switches off Boot's batch auto-config (no auto JDBC repository, no startup job runner). Just use `@Configuration` + your reader/processor/writer/step/job beans.
- **`spring-boot-starter-batch` does not bring a `DataSource`.** Add `spring-boot-starter-jdbc` (HikariCP + `DataSourceAutoConfiguration`) so the Docker Compose Postgres connection becomes a real `DataSource` bean — otherwise context fails with "no qualifying bean of type javax.sql.DataSource".
- **Batch metadata is resourceless (in-memory) by default.** Boot 4 modularized batch: core `spring-boot-batch` defaults to `ResourcelessJobRepository`; JDBC persistence (the `BATCH_*` tables, `spring.batch.jdbc.*` properties, schema init) lives in a *separate* `spring-boot-starter-batch-jdbc` module. Until you add it, `spring.batch.jdbc.initialize-schema` is a no-op and job history is not persisted (so `RunIdIncrementer` resets to `run.id=1` every launch).
- **Container lifecycle:** `spring.docker.compose.lifecycle-management=start_only` keeps Postgres up after the app exits so you can inspect tables (`docker exec springbatch6-postgres-1 psql -U myuser -d mydatabase -c "\dt"`). Default stops the container on shutdown.

### What is built so far (incremental learning path)
We follow the official "What's New in Spring Batch 6" page section-by-section: https://docs.spring.io/spring-batch/reference/whatsnew.html

- **Step 1 — CSV → processor → Postgres (done):** `com.elzakaria.springbatch6.person` package. `FlatFileItemReader` reads `people.csv`, `PersonItemProcessor` uppercases names, `JdbcBatchItemWriter` (`beanMapped()`) inserts into the `people` table (created by `schema.sql`). Classic `StepBuilder.chunk(3).transactionManager(tx)` step, run on startup by Boot. Verified: rows land in Postgres.
- **Step 2 — §3 Batch infrastructure configuration improvements (done):** added `spring-boot-starter-batch-jdbc` + re-enabled `spring.batch.jdbc.initialize-schema=always`, flipping the repository from resourceless to JDBC-persisted. The six `BATCH_*` tables are now created, execution history persists, and `RunIdIncrementer` advances (`run.id` 1→2→…). `BatchHistoryRunner` demonstrates §3.3: a single injected `JobRepository` both writes and reads history because it now extends `JobExplorer`.

- **Step 3 — §4 New chunk-oriented processing model (done):** migrated `personStep` from the legacy `StepBuilder.chunk()` to the v6-native `ChunkOrientedStepBuilder("personStep", jobRepository, 3)`. Added fault tolerance the SB6 way: retry via **Spring Framework 7's** `org.springframework.core.retry.RetryPolicy` (`.builder().maxRetries(3).includes(TransientProcessingException.class)`) and skip via `new LimitCheckingExceptionHierarchySkipPolicy(Set.of(FlatFileParseException.class), 5)`, wired with `.faultTolerant().retryPolicy(...).skipPolicy(...)`. The CSV has a `flaky` row (processor throws a transient error once → retried, succeeds on attempt 2) and a malformed line (skipped). Verified in `BATCH_STEP_EXECUTION`: `read_skip_count=1`, `process_skip_count=0`, status COMPLETED; `flaky` written exactly once.
  - Key API facts (jar-verified): `ChunkOrientedStepBuilder` is in `org.springframework.batch.core.step.builder`; `SkipPolicy`/`LimitCheckingExceptionHierarchySkipPolicy` in `org.springframework.batch.core.step.skip`; retry `RetryPolicy` is a **spring-core** type (`org.springframework.core.retry`), not spring-retry. Builder also offers sugar: `.retry(Ex.class).retryLimit(n)` / `.skip(Ex.class).skipLimit(n)`.

- **Step 4 — §5 New concurrency model (done):** made `personStep` multi-threaded by handing the `ChunkOrientedStepBuilder` a `.taskExecutor(batchTaskExecutor)`. The CSV grew to 40 rows; the processor logs its thread and sleeps 40ms so concurrency is visible. Verified: 4 worker threads share the 39 valid rows (~10 each), items complete out of order (real parallelism), retry + skip still work, status COMPLETED, `read_count=39 write_count=39 read_skip_count=1`.
  - **Gotcha (cost us a 2-min hang):** a pooled `ThreadPoolTaskExecutor` keeps non-daemon threads warm after the job, so a run-once CLI batch JVM never exits. Fix: `executor.setDaemon(true)` (JVM exits when only daemon threads remain). Alternative: `SimpleAsyncTaskExecutor` (threads die with their task) — but it spawns a new thread per task, so the pool gives the cleaner "N workers" story. The executor bean is injected with `@Qualifier("batchTaskExecutor")` to avoid clashing with Boot's `applicationTaskExecutor`.
  - **Multi-threaded reader note:** we did NOT need to synchronize the `FlatFileItemReader`. SB6's producer/consumer model uses a single producer to read into a bounded queue and multiple consumers to process/write — so the reader is touched by one thread only (unlike the old "parallel iteration" model that required a thread-safe reader).

- **Step 5 — §6 New command line operator (done):** set `spring.batch.job.enabled=false` so Boot stops auto-launching, then drive the job via `CommandLineJobOperator` from CLI args through `JobOperatorRunner` (an `ApplicationRunner` dispatching `start`/`startNext`/`restart`/`stop`/`recover`). The reader became `@StepScope` reading an `inputFile` job parameter. Verified: no-arg run prints usage and runs nothing; `start personJob` and `startNext personJob` both launch the job (exitCode=0), run.id chain 6→7→8→9 visible in `BATCH_JOB_EXECUTION_PARAMS`.
  - **Discovery — automatic job registration:** Boot does NOT auto-configure a `JobRegistry` (it's optional in SB6), so `CommandLineJobOperator`'s constructor needs one. Provide `new MapJobRegistry()` — it implements `SmartInitializingSingleton` + `ApplicationContextAware` and **self-registers every `Job` bean**, so `operator.start("personJob", ...)` resolves by name with no manual wiring.
  - **Gotcha — incrementer vs. start() params:** when a job has a `JobParametersIncrementer` (our `RunIdIncrementer`), `CommandLineJobOperator.start(name, props)` logs "Additional parameters will be ignored" and launches via the incrementer (run.id only). So the `--inputFile=...` param was ignored. To pass identifying params via `start()`, use a job without an incrementer; for incrementer-based reruns use `startNext`. The `@StepScope` reader still demonstrates job-parameter binding (defaults to `people.csv`).
  - **CLI args via Maven:** `./mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=startNext personJob"` (space-separated; `--k=v` become option args).

- **Step 6 — §7 Recover failed job executions (done):** the processor gained a `-Dapp.crash=true` hook that calls `Runtime.getRuntime().halt(2)` at `user05` (a hard kill with no shutdown hooks), and the reader got `.saveState(false)` so the multi-threaded step restarts cleanly from the top. Demonstrated the full lifecycle:
  1. crash run → execution stuck `STARTED`, `exit_code=UNKNOWN`, `end_time=NULL` (3 rows committed pre-crash);
  2. `restart <id>` on the zombie → **refused, exitCode=1** (it still looks running);
  3. `recover <id>` → operator transitions it `STARTED → FAILED` and sets `end_time` (log: "Recovering job execution: id=…") — no manual SQL;
  4. `restart <id>` → "Resuming job execution: … status=FAILED" creates a fresh execution that **COMPLETED**. Instance now shows exec N=FAILED, exec N+1=COMPLETED.
  - **At-least-once:** the crash committed 3 rows; the restart reprocessed all 39 → 42 total. Batch guarantees the work completes, not that it runs exactly once — make writers idempotent (upsert) if you need exactly-once.
  - **Crash flag via Maven:** `"-Dspring-boot.run.jvmArguments=-Dapp.crash=true"` (sets a system prop on the forked app JVM, distinct from `-Dspring-boot.run.arguments=...` which are program args).

- **Step 7 — §8 StoppableStep + §9 graceful shutdown (done):** added `-Dapp.slowMs` (processor sleep is now `Long.getLong("app.slowMs", 40)`) to slow the job. Started a long run (`slowMs=2500`) in the background, then from a SEPARATE JVM ran `stop <execId>`. Result: the running step finished its in-flight chunk and stopped exactly on a boundary — `read_count=18 write_count=18 commit_count=6` (6×3), status `STOPPED`, `end_time` set. Then `restart <execId>` resumed (log: "Resuming … status=STOPPED, JobInterruptedException") and a new execution **COMPLETED**.
  - **Key finding — stop is cross-JVM in SB6.** `operator.stop(id)` in one process persists `STOPPING` to the shared JDBC repository; the running step (different JVM) observes it at the next chunk boundary and stops gracefully. No same-process requirement. This is §8/§9's "interruption signals correctly sent to running steps" working through the shared metadata store.
  - Stop is checked at **chunk boundaries**, so granularity = chunk size. A long-sleeping single item delays the stop until that chunk commits.

- **Step 8 — §10 Observability via OpenTelemetry → OTel Collector → LGTM (done):** wired Spring Batch's Micrometer-based observability out over **OTLP** into the **Grafana LGTM stack** for all three signals. Added a `grafana/otel-lgtm` service to `compose.yaml` (the whole stack in one image: OTel Collector on 4317/4318 → Mimir/Tempo/Loki → Grafana on 3000, admin/admin). Boot's Docker Compose support recognizes that image and auto-wires the OTLP metrics/traces/logs endpoints — no URLs hardcoded. Verified end-to-end: `spring_batch_*` timers in Mimir, a `spring.batch.job → step → chunk.write/item.read` span tree in Tempo, and `service_name=springbatch6` log records in Loki with trace/span correlation.
  - **Boot 4 gotcha — libraries don't self-wire.** Boot 4 shattered the monolithic `spring-boot-actuator-autoconfigure` into per-technology modules, so having `micrometer-tracing-bridge-otel` / `opentelemetry-exporter-otlp` on the classpath is **not** enough (Boot 3 behavior). You need the matching Boot auto-config modules; the one-stop fix is the **`spring-boot-starter-opentelemetry`** starter, which pulls `spring-boot-micrometer-tracing-opentelemetry` (traces), `spring-boot-opentelemetry` (SDK + log export) and `spring-boot-starter-micrometer-metrics` (metrics) plus the OTLP exporters. Symptom of the miss: app runs fine, exports literally nothing (only `otelcol_*` internals show up in Prometheus).
  - **Batch metrics need a bridge bean.** Because this app uses Boot auto-config (no `@EnableBatchProcessing`), register `BatchObservabilityBeanPostProcessor` (in `org.springframework.batch.core.configuration.annotation`, declared `static @Bean`) — it injects the `ObservationRegistry` into Job/Step artifacts. Without it, batch silently uses `ObservationRegistry.NOOP` and emits no `spring.batch.*` metrics/spans.
  - **Logs need manual attach.** Boot's `OpenTelemetryLoggingAutoConfiguration` builds the log *export* pipeline but does not attach the Logback `OpenTelemetryAppender`. Added `logback-spring.xml` (Boot console defaults + the `OpenTelemetryAppender` on root) and an `openTelemetryAppenderInitializer` `InitializingBean` calling `OpenTelemetryAppender.install(openTelemetry)`. Needs the `io.opentelemetry.instrumentation:opentelemetry-logback-appender-1.0` lib (instrumentation artifact on its own `2.x-alpha` track, **not** managed by the Boot BOM — pin `2.28.0-alpha`, whose `opentelemetry-api` 1.62.0 matches Boot 4.1's).
  - **Short-lived JVM gotcha — metrics vs. traces/logs.** Traces and logs flush on SDK shutdown (`BatchSpanProcessor`/`BatchLogRecordProcessor`), so they export even for a ~2s job. Micrometer's OTLP **meter registry is push-based** — a run-once JVM can die before its interval fires and the shutdown publish loses the race. Fix: `management.otlp.metrics.export.step=1s` (shorter than the job) so a real push lands mid-run. Also set `management.tracing.sampling.probability=1.0` (batch jobs are infrequent — sample all).
  - **Run + inspect:** `./mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=startNext personJob"` (add `"-Dspring-boot.run.jvmArguments=-Dapp.slowMs=900"` for a clearer, longer metrics/trace demo). Grafana at http://localhost:3000 → Explore the Mimir/Tempo/Loki datasources. The `start_only` compose lifecycle keeps the stack up after the batch JVM exits.

Next up — **Step 9 (§10 cont.):** the other half of observability — **Java Flight Recorder (JFR)**. SB6 emits JFR events under `org.springframework.batch.core.observability.jfr.*` (job/step/item/chunk); record a run (`-XX:StartFlightRecording`) and inspect the batch events alongside the OTel signals.

### Deprecated / removed in 6.0
- All previously-deprecated APIs pruned. Newly deprecated: modular config `@EnableBatchProcessing(modular = true)`, JUnit 4 support in `spring-batch-test`, Jackson 2, and the `batch:` XML namespace.

When unsure about a Batch 6 API, consult the official docs (link above) or the Context7 MCP server rather than relying on Batch 5 memory — this stack is new enough that training data may be stale.

## Conventions

- Base package: `com.elzakaria.springbatch6`. Put new job configs, readers/writers/processors, and domain types under it.
- Lombok is available and excluded from the final artifact; the compiler is configured with the Lombok + `spring-boot-configuration-processor` annotation processors.
