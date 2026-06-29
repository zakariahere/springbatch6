package com.elzakaria.springbatch6.person;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.batch.infrastructure.item.ItemProcessor;

/**
 * The "mild" processor: uppercases the names as items pass between reader and
 * writer. An {@link ItemProcessor} is where business transformation/validation
 * lives. Returning {@code null} would filter the item out of the chunk.
 *
 * <p>Step 3 (SB6 §4) adds a retry demo: the first time it sees the person named
 * "flaky" it throws a {@link TransientProcessingException}. Because the step's
 * {@code RetryPolicy} includes that type, the framework retries the item; our
 * per-key counter lets the second attempt succeed.
 *
 * <p>Note the SB6 package move: {@code ItemProcessor} now lives under
 * {@code org.springframework.batch.infrastructure.item} (was
 * {@code org.springframework.batch.item} in Batch 5).
 */
public class PersonItemProcessor implements ItemProcessor<Person, Person> {

    private final Map<String, Integer> attempts = new ConcurrentHashMap<>();

    @Override
    public Person process(Person person) throws InterruptedException {
        // Step 6 (SB6 §7): simulate a hard crash (kill -9) mid-run when -Dapp.crash=true.
        // Runtime.halt() bypasses shutdown hooks, so the framework never marks the
        // execution FAILED -> it is left stuck in STARTED, exactly like a real JVM kill.
        if (Boolean.getBoolean("app.crash") && "user05".equalsIgnoreCase(person.getFirstName())) {
            System.out.println(">>> [SB6 §7] simulating a hard JVM crash while processing " + person.getFirstName());
            Runtime.getRuntime().halt(2);
        }

        if ("flaky".equalsIgnoreCase(person.getFirstName())) {
            int attempt = attempts.merge("flaky", 1, Integer::sum);
            if (attempt == 1) {
                System.out.println(">>> [SB6 §4] processor: transient failure on 'flaky' (attempt "
                        + attempt + ") -> RetryPolicy will retry");
                throw new TransientProcessingException("temporary glitch processing flaky");
            }
            System.out.println(">>> [SB6 §4] processor: 'flaky' recovered on attempt " + attempt);
        }

        // Step 4 (SB6 §5): a small delay makes concurrency observable, and we log the
        // worker thread so you can SEE multiple consumer threads draining the queue.
        // Step 7 (SB6 §8/§9): -Dapp.slowMs lets us slow the job down enough to send a
        // stop signal mid-run and watch it stop at a chunk boundary.
        Thread.sleep(Long.getLong("app.slowMs", 40L));
        System.out.printf(">>> [SB6 §5] [%s] processing %s%n",
                Thread.currentThread().getName(), person.getFirstName());

        return new Person(
                person.getFirstName().toUpperCase(),
                person.getLastName().toUpperCase()
        );
    }
}
