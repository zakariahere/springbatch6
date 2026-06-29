package com.elzakaria.springbatch6.person;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Plain domain object that flows through the chunk: read from CSV, transformed
 * by the processor, written to Postgres.
 *
 * <p>Lombok {@code @Data} gives us getters/setters. We need:
 * <ul>
 *   <li>setters → the CSV reader's field-set mapper populates the object,</li>
 *   <li>getters → the JDBC writer's {@code beanMapped()} reads {@code :firstName}
 *       / {@code :lastName} named parameters from them.</li>
 * </ul>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Person {
    private String firstName;
    private String lastName;
}
