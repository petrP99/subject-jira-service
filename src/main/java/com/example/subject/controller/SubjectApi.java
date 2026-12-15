package com.example.subject.controller;

import com.example.subject.dto.SubjectStatus;
import com.example.subject.dto.SubmitSubjectRequest;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

import java.util.UUID;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

/**
 * HTTP-контракт отправки субъекта на рассмотрение и проверки статуса доставки в Jira.
 */
@OpenAPIDefinition(info = @Info(title = "Рассмотрение субъектов", version = "1.0"))
@Tag(name = "Субъекты")
@RequestMapping("/subjects")
public interface SubjectApi {

    /**
     * Регистрирует отправку без ожидания ответа Jira.
     *
     * @param id      постоянный идентификатор субъекта
     * @param request описание задачи
     * @return HTTP 202 со статусом отправки или HTTP 409, если у субъекта уже есть другое описание
     */
    @PostMapping("/{id}/submit")
    @Operation(summary = "Отправить субъекта на рассмотрение", operationId = "submitSubject",
            description = "Сервис создаёт задачу в Jira асинхронно. Повтор с теми же данными возвращает текущий статус.")
    @ApiResponse(responseCode = "202", description = "Запрос принят",
            content = @Content(mediaType = APPLICATION_JSON_VALUE, schema = @Schema(implementation = SubjectStatus.class)))
    @ApiResponse(responseCode = "400", description = "Неверный UUID, некорректное тело запроса или пустое описание",
            content = @Content)
    @ApiResponse(responseCode = "409", description = "Субъект уже отправлен с другим описанием", content = @Content)
    ResponseEntity<SubjectStatus> submit(@Parameter(description = "UUID субъекта") @PathVariable UUID id,
                                         @Valid @RequestBody SubmitSubjectRequest request);

    /**
     * Показывает, создана ли задача для отправленного субъекта.
     *
     * @param id идентификатор субъекта
     * @return состояние отправки или HTTP 404, если отправок не было
     */
    @GetMapping("/{id}")
    @Operation(summary = "Получить статус отправки", operationId = "getSubjectStatus")
    @ApiResponse(responseCode = "200", description = "Текущий статус отправки",
            content = @Content(mediaType = APPLICATION_JSON_VALUE, schema = @Schema(implementation = SubjectStatus.class)))
    @ApiResponse(responseCode = "400", description = "Неверный UUID субъекта", content = @Content)
    @ApiResponse(responseCode = "404", description = "Субъект ещё не отправлен на рассмотрение", content = @Content)
    ResponseEntity<SubjectStatus> find(@Parameter(description = "UUID субъекта") @PathVariable UUID id);
}
