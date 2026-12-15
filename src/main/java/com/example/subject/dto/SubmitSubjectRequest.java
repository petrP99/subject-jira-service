package com.example.subject.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/**
 * Данные для отправки субъекта на рассмотрение.
 *
 * @param description текст для задачи в Jira
 */
public record SubmitSubjectRequest(
        @Schema(description = "Что нужно проверить", example = "Проверить документы субъекта")
        @NotBlank String description) {
}
