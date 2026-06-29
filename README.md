# springbatch6

A hands-on **showcase / playground for Spring Batch 6 on Spring Boot 4**, built on the bleeding edge and walking the official
[*What's New in Spring Batch 6*](https://docs.spring.io/spring-batch/reference/whatsnew.html) page **section by section** — one runnable demo per step.

## Stack

| | |
|---|---|
| **Spring Boot** | 4.1.0 |
| **Spring Batch** | 6.0.x (rides Spring Framework 7 / Spring Integration 7 / Micrometer 1.17) |
| **Java** | 25 |
| **Datastore** | PostgreSQL (batch metadata + business data), auto-started via Docker Compose |
| **Observability** | OpenTelemetry → OTel Collector → Grafana **LGTM** stack |

The domain is deliberately trivial — a `people.csv` → uppercasing processor → Postgres `people` table chunk job — so the focus stays on the **Spring Batch 6 features** themselves.

## Prerequisites

- JDK 25
- Docker (running) — Compose services are started automatically by the app
- The Maven wrapper (`./mvnw` / `.\mvnw.cmd`) — no local Maven needed

## Quick start

```bash
# Build + test
./mvnw clean verify

# The job is operator-driven (it does NOT auto-run on startup). Launch it:
./mvnw spring-boot:run "-Dspring-boot.run.arguments=startNext personJob"
```

On Windows PowerShell use `.\mvnw.cmd` instead of `./mvnw`.

Starting the app auto-starts the Docker Compose services (`postgres` + the LGTM stack) and runs the requested operator command (`start` / `startNext` / `restart` / `stop` / `recover`). The containers are left running after the JVM exits (`spring.docker.compose.lifecycle-management=start_only`) so you can inspect Postgres and Grafana.

## What's built (learning path)

Each step maps to a section of the *What's New* page and is fully runnable. Detailed notes and gotchas live in [`CLAUDE.md`](CLAUDE.md).

| Step | Section | Demonstrates |
|------|---------|--------------|
| 1 | — | CSV → processor → Postgres chunk job |
| 2 | §3 | JDBC-persisted `JobRepository`; `JobRepository` now extends `JobExplorer` |
| 3 | §4 | `ChunkOrientedStepBuilder` + fault tolerance (SF7 `RetryPolicy`, `SkipPolicy`) |
| 4 | §5 | New producer/consumer concurrency model (`.taskExecutor`) |
| 5 | §6 | `CommandLineJobOperator` (start/startNext/restart/stop/recover) |
| 6 | §7 | `JobOperator#recover()` for crashed executions |
| 7 | §8/§9 | `StoppableStep` + graceful, cross-JVM shutdown |
| **8** | **§10** | **Observability: OpenTelemetry → OTel Collector → LGTM** |
| 9 | §10 | *(next)* Java Flight Recorder (JFR) batch events |

## Observability (Step 8)

Spring Batch's Micrometer-based observability is exported over **OTLP** into the **LGTM** stack — all three signals:

```
                                   ┌────────────────── grafana/otel-lgtm ──────────────────┐
  springbatch6 (Spring Boot)       │                                                        │
  ┌──────────────────────┐  OTLP   │  ┌───────────────┐   metrics   ┌────────┐             │
  │ spring.batch.* meters │────────▶│  │ OTel Collector │────────────▶│ Mimir  │            │
  │ job/step/item spans   │  4317/  │  │  (4317/4318)   │   traces    ├────────┤   ┌────────┐│
  │ logback OTel appender │  4318   │  │                │────────────▶│ Tempo  │──▶│Grafana ││
  └──────────────────────┘         │  └───────────────┘   logs      ├────────┤   │ :3000  ││
                                    │                      ──────────▶│  Loki  │   └────────┘│
                                    └────────────────────────────────└────────┘─────────────┘
```

The whole backend is the single **`grafana/otel-lgtm`** image (Collector + Mimir + Tempo + Loki + Grafana). Spring Boot 4's Docker Compose support recognizes the image and **auto-wires the OTLP endpoints** — no URLs are hardcoded.

### View it

1. Run the job (slow it down for a clearer demo):
   ```bash
   ./mvnw spring-boot:run \
     "-Dspring-boot.run.jvmArguments=-Dapp.slowMs=900" \
     "-Dspring-boot.run.arguments=startNext personJob"
   ```
2. Open **Grafana → http://localhost:3000** (login `admin` / `admin`) and **Explore**:
   - **Metrics** (Mimir/Prometheus): `spring_batch_job_milliseconds_count`, `spring_batch_step_*`, `spring_batch_item_read_*`, `spring_batch_chunk_write_*`
   - **Traces** (Tempo): search service `springbatch6` → a `spring.batch.job → step → chunk.write / item.read` span tree
   - **Logs** (Loki): `{service_name="springbatch6"}`, correlated to traces via `trace_id`

### How it's wired

| Concern | What was added |
|---|---|
| Autoconfig for all 3 signals | `spring-boot-starter-actuator` + **`spring-boot-starter-opentelemetry`** (pulls Boot 4's `micrometer-tracing-opentelemetry`, `opentelemetry`, and `micrometer-metrics` modules — the raw OTel libraries do **not** self-wire in Boot 4) |
| Batch → ObservationRegistry | `BatchObservabilityBeanPostProcessor` (`static @Bean`) — required because the app uses Boot auto-config, not `@EnableBatchProcessing` |
| Logs → Loki | `opentelemetry-logback-appender-1.0` + [`logback-spring.xml`](src/main/resources/logback-spring.xml) attaching the appender + an `OpenTelemetryAppender.install(...)` initializer |
| Short-lived JVM | `management.otlp.metrics.export.step=1s` (push metrics mid-run — a run-once batch JVM can exit before a longer interval fires); `management.tracing.sampling.probability=1.0` |

## Local infrastructure

- [`compose.yaml`](compose.yaml) defines `postgres` (db `mydatabase` / user `myuser` / pass `secret`) and the `lgtm` observability stack.
- `spring-boot-docker-compose` (runtime) makes `spring-boot:run` and tests **auto-start/stop** these containers — you normally don't run `docker compose` by hand. Docker must be running.
- Inspect Postgres: `docker exec springbatch6-postgres-1 psql -U myuser -d mydatabase -c "\dt"`

## Notes

- This is a deliberately bleeding-edge learning repo — when in doubt about a Batch 6 API, prefer the [official docs](https://docs.spring.io/spring-batch/reference/whatsnew.html) over older Batch 5 tutorials.
- The job is **not** idempotent by design (each run re-inserts the rows) — it's a showcase, not production.
