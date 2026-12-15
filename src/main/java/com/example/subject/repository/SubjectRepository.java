package com.example.subject.repository;

import com.example.subject.dto.JiraOutboxEvent;
import com.example.subject.dto.SubjectStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.support.DataAccessUtils;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * Регистрирует отправку субъекта, читает её статус и управляет доставкой в Jira.
 * В очередь входят строки с пустым {@code delivered_at}. Поле {@code next_attempt_at}
 * задаёт время окончания резерва или следующего повтора после ошибки.
 */
@Repository
@RequiredArgsConstructor
public class SubjectRepository {

    private static final RowMapper<SubjectStatus> STATUS_MAPPER = new DataClassRowMapper<>(SubjectStatus.class);
    private static final RowMapper<JiraOutboxEvent> EVENT_MAPPER = new DataClassRowMapper<>(JiraOutboxEvent.class);

    private final JdbcTemplate jdbc;

    /**
     * Создаёт субъект и задание для Jira в одной строке. Повторный запрос сохраняет исходный UUID задачи.
     *
     * @param id          UUID субъекта
     * @param description описание для задачи в Jira
     * @throws DataAccessException при ошибке записи в PostgreSQL
     */
    public void insertIfAbsent(UUID id, String description) {
        jdbc.update("INSERT INTO subject (id, description) VALUES (?, ?) ON CONFLICT (id) DO NOTHING",
                id, description);
    }

    /**
     * Возвращает UUID задачи только после подтверждения доставки в Jira.
     *
     * @param id UUID субъекта
     * @return статус отправки или пустое значение для неизвестного субъекта
     * @throws DataAccessException при ошибке чтения из PostgreSQL
     */
    public Optional<SubjectStatus> findStatus(UUID id) {
        String sql = """
                SELECT id, description, submitted_at,
                       CASE WHEN delivered_at IS NOT NULL THEN jira_issue_id END AS jira_issue_id
                FROM subject
                WHERE id = ?
                """;
        return DataAccessUtils.optionalResult(jdbc.query(sql, STATUS_MAPPER, id));
    }

    /**
     * Резервирует одно готовое событие, пропуская заблокированные строки.
     * После завершения транзакции другие обработчики видят новый срок и номер попытки.
     *
     * @param leaseDuration срок резерва до повторной выдачи события
     * @return зарезервированное событие или пустое значение, если очередь не содержит готовых событий
     * @throws DataAccessException при ошибке резервирования в PostgreSQL
     */
    @Transactional
    public Optional<JiraOutboxEvent> claimNext(Duration leaseDuration) {
        String sql = """
                UPDATE subject
                SET attempt = attempt + 1,
                    next_attempt_at = statement_timestamp() + ? * interval '1 millisecond'
                WHERE id = (
                    SELECT id FROM subject
                    WHERE delivered_at IS NULL AND next_attempt_at <= statement_timestamp()
                    ORDER BY next_attempt_at, id
                    LIMIT 1
                    FOR UPDATE SKIP LOCKED
                )
                RETURNING id AS subject_id, description, jira_issue_id, attempt
                """;
        return DataAccessUtils.optionalResult(jdbc.query(sql, EVENT_MAPPER, leaseDuration.toMillis()));
    }

    /**
     * Подтверждает доставку, если номер попытки остаётся актуальным.
     *
     * @param event зарезервированное событие
     * @return {@code true}, если подтверждение сохранено
     * @throws DataAccessException при ошибке записи в PostgreSQL
     */
    @Transactional
    public boolean complete(JiraOutboxEvent event) {
        return jdbc.update("""
                UPDATE subject SET delivered_at = statement_timestamp()
                WHERE jira_issue_id = ? AND attempt = ? AND delivered_at IS NULL
                """, event.jiraIssueId(), event.attempt()) == 1;
    }

    /**
     * Назначает повтор только для актуальной попытки.
     *
     * @param event зарезервированное событие
     * @param delay пауза после ошибки Jira
     * @return {@code true}, если повтор назначен
     * @throws DataAccessException при ошибке записи в PostgreSQL
     */
    @Transactional
    public boolean retryLater(JiraOutboxEvent event, Duration delay) {
        return jdbc.update("""
                UPDATE subject SET next_attempt_at = statement_timestamp() + ? * interval '1 millisecond'
                WHERE jira_issue_id = ? AND attempt = ? AND delivered_at IS NULL
                """, delay.toMillis(), event.jiraIssueId(), event.attempt()) == 1;
    }
}
