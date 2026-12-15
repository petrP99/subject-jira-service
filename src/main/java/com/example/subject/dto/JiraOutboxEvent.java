package com.example.subject.dto;

import java.util.UUID;

/**
 * Данные зарезервированной попытки доставки в Jira.
 *
 * @param subjectId   UUID отправленного субъекта
 * @param description описание, сохранённое при первой отправке
 * @param jiraIssueId UUID задачи, общий для всех попыток доставки
 * @param attempt     номер попытки для защиты от запоздалых результатов
 */
public record JiraOutboxEvent(UUID subjectId, String description, UUID jiraIssueId, long attempt) {
}
