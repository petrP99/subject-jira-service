package com.example.subject.service;

import com.example.subject.config.OutboxProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Отправляет накопленные события независимо от транзакции отправки субъекта.
 */
@Component
@RequiredArgsConstructor
public class JiraDeliveryJob {

    private final JiraDeliveryService deliveryService;
    private final OutboxProperties settings;

    /**
     * Обрабатывает готовые события без паузы до лимита за запуск.
     * При серии ошибок Jira оставляет остальные события до следующего опроса.
     *
     * @throws DataAccessException при недоступности PostgreSQL
     */
    @Scheduled(scheduler = "jiraScheduler", fixedDelayString = "${outbox.poll-interval}",
            initialDelayString = "${outbox.initial-delay}")
    public void deliver() {
        int consecutiveFailures = 0;
        for (int i = 0; i < settings.batchSize(); i++) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            switch (deliveryService.deliverNext()) {
                case EMPTY -> {
                    return;
                }
                case DELIVERED -> consecutiveFailures = 0;
                case FAILED -> consecutiveFailures++;
            }
            if (consecutiveFailures >= settings.maxConsecutiveFailures()) {
                return;
            }
        }
    }
}
