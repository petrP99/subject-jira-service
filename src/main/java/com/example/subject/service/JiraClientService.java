package com.example.subject.service;

import com.example.subject.config.JiraProperties;
import com.example.subject.dto.JiraIssueRequest;
import com.example.subject.dto.JiraOutboxEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Objects;

/**
 * Создаёт задачу в Jira с постоянным ключом идемпотентности.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JiraClientService {

    private static final String ISSUES_PATH = "/projects/{project}/issues";

    private final RestClient jiraRestClient;
    private final JiraProperties properties;

    /**
     * Повторяет POST при сетевой ошибке или ответе 5xx. Дальнейшие повторы выполняет outbox.
     *
     * @param event зарезервированное событие с описанием и UUID задачи
     * @throws RestClientException если Jira не подтвердила доставку
     */
    public void createIssue(JiraOutboxEvent event) {
        JiraIssueRequest request = new JiraIssueRequest(event.subjectId(), event.description());
        for (int attempt = 1; attempt <= properties.maxAttempts(); attempt++) {
            try {
                postIssue(event.jiraIssueId().toString(), request);
                return;
            } catch (ResourceAccessException | HttpServerErrorException ex) {
                if (attempt == properties.maxAttempts() || Thread.currentThread().isInterrupted()) {
                    throw ex;
                }
                log.debug("Повтор запроса к Jira, issueId={}, attempt={}", event.jiraIssueId(), attempt + 1);
            }
        }
    }

    /**
     * Проверяет только статус ответа, чтобы тело ошибки Jira не попало в лог.
     */
    private void postIssue(String issueId, JiraIssueRequest request) {
        HttpStatusCode status = jiraRestClient.post()
                .uri(ISSUES_PATH, properties.project())
                .header("Idempotency-Key", issueId)
                .body(request)
                .exchange((httpRequest, response) -> response.getStatusCode());

        if (Objects.requireNonNull(status).is5xxServerError()) {
            throw new HttpServerErrorException(status);
        }
        if (!status.is2xxSuccessful()) {
            throw new RestClientException("Jira не подтвердила доставку задачи. HTTP " + status);
        }
    }
}
