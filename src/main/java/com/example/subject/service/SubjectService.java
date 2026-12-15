package com.example.subject.service;

import com.example.subject.dto.SubjectStatus;
import com.example.subject.repository.SubjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Регистрирует отправку субъекта и возвращает состояние доставки в Jira.
 */
@Service
@RequiredArgsConstructor
public class SubjectService {

    private final SubjectRepository subjectRepository;

    /**
     * Ставит в очередь только первую отправку. При конкуренции уникальность обеспечивает PostgreSQL.
     *
     * @param id          идентификатор субъекта
     * @param description текст для задачи в Jira
     * @return состояние первой отправки с UUID задачи после подтверждения доставки
     * @throws DataAccessException   при ошибке записи или чтения в PostgreSQL
     * @throws IllegalStateException если после регистрации субъект отсутствует в БД
     */
    @Transactional
    public SubjectStatus submit(UUID id, String description) {
        subjectRepository.insertIfAbsent(id, description);
        return subjectRepository.findStatus(id)
                .orElseThrow(() -> new IllegalStateException("Субъект " + id + " не найден после регистрации"));
    }

    /**
     * Читает состояние отправки без обращения к Jira.
     *
     * @param id идентификатор субъекта
     * @return субъект с результатом доставки или пустое значение до первой отправки
     * @throws DataAccessException при ошибке чтения из БД
     */
    public Optional<SubjectStatus> find(UUID id) {
        return subjectRepository.findStatus(id);
    }
}
