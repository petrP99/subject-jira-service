package com.example.subject.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;

/**
 * Параметры получателя задач.
 *
 * @param baseUrl     базовый адрес HTTP-интеграции
 * @param project     проект для создания задач
 * @param maxAttempts максимум HTTP-запросов за одну попытку доставки, включая первый
 */
@Validated
@ConfigurationProperties("jira")
public record JiraProperties(
        URI baseUrl,
        @NotBlank String project,
        @Positive int maxAttempts) {
}
