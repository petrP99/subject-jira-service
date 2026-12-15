package com.example.subject.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Состояние отправки субъекта на рассмотрение.
 *
 * @param id          UUID субъекта
 * @param description описание, принятое на рассмотрение
 * @param submittedAt время первой отправки
 * @param jiraIssueId UUID задачи после подтверждения доставки
 */
@Schema(requiredProperties = {"id", "description", "submittedAt", "jiraIssueId"})
public record SubjectStatus(
        @Schema(description = "UUID субъекта") UUID id,
        @Schema(description = "Описание задачи", example = "Проверить документы субъекта") String description,
        @Schema(description = "Время первой отправки") OffsetDateTime submittedAt,
        @Schema(description = "UUID задачи в Jira. До подтверждения доставки равен null.", types = {"string", "null"})
        UUID jiraIssueId) {
}
