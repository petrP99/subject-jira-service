package com.example.subject.controller;

import com.example.subject.dto.SubjectStatus;
import com.example.subject.dto.SubmitSubjectRequest;
import com.example.subject.service.SubjectService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Принимает субъектов на рассмотрение и показывает результат доставки в Jira.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class SubjectController implements SubjectApi {

    private final SubjectService subjectService;

    @Override
    public ResponseEntity<SubjectStatus> submit(UUID id, SubmitSubjectRequest request) {
        SubjectStatus status = subjectService.submit(id, request.description());
        if (!status.description().equals(request.description())) {
            log.info("Повторная отправка отклонена из-за изменения описания, subjectId={}", id);
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }
        log.info("Запрос на рассмотрение принят, subjectId={}", id);
        return ResponseEntity.accepted().body(status);
    }

    @Override
    public ResponseEntity<SubjectStatus> find(UUID id) {
        return ResponseEntity.of(subjectService.find(id));
    }
}
