package com.se100.clinic.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Enables {@code @Async}. The pool behind it is Spring Boot's default executor, sized by {@code
 * spring.task.execution.pool.*} in application.yml. No other bean of type {@code Executor} may be
 * added casually: it would make Boot drop that default.
 */
@Configuration
@EnableAsync
public class AsyncConfig {}
