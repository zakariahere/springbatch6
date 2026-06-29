package com.elzakaria.springbatch6.person;

/**
 * A made-up "temporary glitch" the processor throws once to demonstrate SB6 §4
 * fault tolerance. Because we list this type in the {@code RetryPolicy} includes,
 * the framework retries the item instead of failing the step.
 */
public class TransientProcessingException extends RuntimeException {
    public TransientProcessingException(String message) {
        super(message);
    }
}
