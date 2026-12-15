package com.example.subject.service;

import com.example.subject.config.OutboxProperties;
import com.example.subject.dto.JiraOutboxEvent;
import com.example.subject.repository.SubjectRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

import java.util.Optional;

/**
 * Вызывает Jira между двумя короткими транзакциями репозитория.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JiraDeliveryService {

    private final SubjectRepository subjectRepository;
    private final JiraClientService jiraClientService;
    private final OutboxProperties settings;

    /**
     * Берёт одно событие и отправляет запрос после фиксации резерва в PostgreSQL.
     * Если процесс остановится до записи результата, срок резерва истечёт автоматически.
     *
     * @return результат запроса к Jira или {@code EMPTY}, если готовых событий нет
     * @throws DataAccessException при ошибке чтения или записи в PostgreSQL
     */
    public DeliveryResult deliverNext() {
        Optional<JiraOutboxEvent> pending = subjectRepository.claimNext(settings.leaseDuration());
        if (pending.isEmpty()) {
            return DeliveryResult.EMPTY;
        }

        JiraOutboxEvent event = pending.get();
        try {
            jiraClientService.createIssue(event);
        } catch (RestClientException ex) {
            if (subjectRepository.retryLater(event, settings.retryDelay())) {
                log.warn("Доставка в Jira отложена, subjectId={}, issueId={}, attempt={}",
                        event.subjectId(), event.jiraIssueId(), event.attempt(), ex);
            } else {
                log.info("Ошибка устаревшей попытки проигнорирована, issueId={}, attempt={}",
                        event.jiraIssueId(), event.attempt());
            }
            return DeliveryResult.FAILED;
        }

        if (!subjectRepository.complete(event)) {
            log.info("Устаревшее подтверждение Jira проигнорировано, issueId={}, attempt={}",
                    event.jiraIssueId(), event.attempt());
        } else {
            log.info("Доставка в Jira подтверждена, subjectId={}, issueId={}, attempt={}",
                    event.subjectId(), event.jiraIssueId(), event.attempt());
        }
        return DeliveryResult.DELIVERED;
    }
}
