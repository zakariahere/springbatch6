package com.elzakaria.springbatch6.person;

import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Step 2 (SB6 §3.3) — "Batch infrastructure configuration simplification".
 *
 * <p>In Batch 4/5 you injected a separate {@code JobExplorer} to read history and a
 * {@code JobRepository} to write it. In Batch 6, {@link JobRepository} <b>extends</b>
 * {@code JobExplorer}, so a single bean both persists and queries metadata — no extra
 * explorer/launcher beans to declare.
 *
 * <p>{@code @Order(LOWEST_PRECEDENCE)} makes this run AFTER Boot's
 * {@code JobLauncherApplicationRunner} has executed the job, so there is history to read.
 */
@Component
@Order
public class BatchHistoryRunner implements ApplicationRunner {

    private final JobRepository jobRepository;

    public BatchHistoryRunner(JobRepository jobRepository) {
        this.jobRepository = jobRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        JobInstance lastInstance = jobRepository.getLastJobInstance("personJob");
        if (lastInstance == null) {
            System.out.println(">>> [SB6 §3.3] No persisted history found (resourceless repository?).");
            return;
        }
        JobExecution lastExecution = jobRepository.getLastJobExecution(lastInstance);
        System.out.printf(
                ">>> [SB6 §3.3] JobRepository is also a JobExplorer.%n"
                        + ">>>   instance id=%d, name=%s%n"
                        + ">>>   last execution id=%d, status=%s, params=%s%n",
                lastInstance.getInstanceId(),
                lastInstance.getJobName(),
                lastExecution.getId(),
                lastExecution.getStatus(),
                lastExecution.getJobParameters());
    }
}
