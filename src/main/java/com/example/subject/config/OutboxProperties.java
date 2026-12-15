package com.example.subject.config;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Параметры обработки очереди.
 *
 * @param pollInterval           пауза между завершением одного опроса и началом следующего
 * @param initialDelay           задержка перед первым опросом, ноль для немедленного запуска
 * @param batchSize              максимальное число событий за запуск
 * @param maxConsecutiveFailures число ошибок Jira подряд, после которого планировщик делает паузу
 * @param leaseDuration          срок резерва одного события
 * @param retryDelay             пауза после ошибки Jira
 */
@Validated
@ConfigurationProperties("outbox")
public record OutboxProperties(
        @NotNull @DurationMin(millis = 1) Duration pollInterval,
        @NotNull @DurationMin(millis = 0) Duration initialDelay,
        @Positive int batchSize,
        @Positive int maxConsecutiveFailures,
        @NotNull @DurationMin(millis = 1) Duration leaseDuration,
        @NotNull @DurationMin(millis = 1) Duration retryDelay) {
}
