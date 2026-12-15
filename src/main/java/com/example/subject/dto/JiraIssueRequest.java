package com.example.subject.dto;

import java.util.UUID;

/**
 * Тело запроса на создание задачи в Jira.
 *
 * @param subjectId   UUID субъекта
 * @param description текст задачи
 */
public record JiraIssueRequest(UUID subjectId, String description) {
}
