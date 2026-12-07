package com.edition.editorial.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Background processing stays opt-in until Flyway V1-V8 has been explicitly
 * adopted in the target database and the service is deployed in its worker role.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "edition.workers.enabled", havingValue = "true")
public class EditorialWorkerConfiguration {
}