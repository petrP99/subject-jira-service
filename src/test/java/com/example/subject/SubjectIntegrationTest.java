package com.example.subject;

import com.example.subject.config.OutboxProperties;
import com.example.subject.dto.JiraOutboxEvent;
import com.example.subject.dto.SubjectStatus;
import com.example.subject.repository.SubjectRepository;
import com.example.subject.service.JiraClientService;
import com.example.subject.service.JiraDeliveryJob;
import com.example.subject.service.SubjectService;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import lombok.RequiredArgsConstructor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.created;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@DirtiesContext
@Sql(statements = "TRUNCATE subject")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
class SubjectIntegrationTest {

    private static final String SUBJECT_PATH = "/subjects/{id}";
    private static final String SUBMIT_SUBJECT_PATH = SUBJECT_PATH + "/submit";
    private static final String ISSUES_PATH = "/projects/SBER/issues";
    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final String DESCRIPTION = "Проверить документы субъекта";

    @AutoClose
    private static EmbeddedPostgres postgres;

    @AutoClose("stop")
    private static WireMockServer jira;

    private final MockMvc mvc;
    private final SubjectService subjects;
    private final SubjectRepository subjectRepository;
    private final JiraDeliveryJob job;
    private final JdbcTemplate jdbc;
    private final OutboxProperties outbox;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws IOException {
        postgres = EmbeddedPostgres.builder().setServerConfig("listen_addresses", "127.0.0.1").start();
        registry.add("spring.datasource.url", () -> postgres.getJdbcUrl("postgres", "postgres"));

        jira = new WireMockServer(wireMockConfig().dynamicPort().bindAddress("127.0.0.1").http2PlainDisabled(true));
        jira.start();
        registry.add("jira.base-url", jira::baseUrl);
    }

    @AfterEach
    void resetJira() {
        var unmatched = jira.findAllUnmatchedRequests();
        jira.resetAll();
        assertThat(unmatched).isEmpty();
    }

    /**
     * Проверяет, что OpenAPI видит обе операции и схемы из интерфейса контроллера.
     */
    @Test
    void exposesSubjectApi() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['%s'].post.operationId", SUBMIT_SUBJECT_PATH).value("submitSubject"))
                .andExpect(jsonPath("$.paths['%s'].post.responses['202']", SUBMIT_SUBJECT_PATH).exists())
                .andExpect(jsonPath("$.paths['%s'].get.operationId", SUBJECT_PATH).value("getSubjectStatus"))
                .andExpect(jsonPath("$.components.schemas.SubmitSubjectRequest.required[0]").value("description"))
                .andExpect(jsonPath("$.components.schemas.SubjectStatus.properties.jiraIssueId.format").value("uuid"));
        mvc.perform(get("/v3/api-docs.yaml")).andExpect(status().isOk());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }

    /**
     * После ответа Jira 202 повторная отправка субъекта не создаёт вторую задачу.
     */
    @Test
    void submitsAndDeliversOnlyOnce() throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(get(SUBJECT_PATH, id)).andExpect(status().isNotFound());
        mvc.perform(submitRequest(id, DESCRIPTION))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.description").value(DESCRIPTION))
                .andExpect(jsonPath("$.jiraIssueId").doesNotExist());
        SubjectStatus first = subjects.find(id).orElseThrow();
        UUID issueId = issueIdFor(id);
        jira.verify(0, anyRequestedFor(anyUrl()));

        jira.stubFor(issueRequest(issueId).willReturn(aResponse().withStatus(202)));
        job.deliver();
        mvc.perform(submitRequest(id, DESCRIPTION))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jiraIssueId").value(issueId.toString()));
        job.deliver();

        assertThat(subjects.find(id).orElseThrow().submittedAt()).isEqualTo(first.submittedAt());
        mvc.perform(get(SUBJECT_PATH, id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value(DESCRIPTION))
                .andExpect(jsonPath("$.jiraIssueId").value(issueId.toString()));
        verifyIssueRequests(1, issueId, id);
        jira.verify(1, anyRequestedFor(anyUrl()));
    }

    /**
     * Пустое описание отклоняется, а повтор с другим текстом не меняет исходное задание.
     */
    @Test
    void rejectsBlankOrConflictingDescription() throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(post(SUBMIT_SUBJECT_PATH, id).contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
        mvc.perform(submitRequest(id, "  ")).andExpect(status().isBadRequest());
        assertThat(subjects.find(id)).isEmpty();

        mvc.perform(submitRequest(id, DESCRIPTION)).andExpect(status().isAccepted());
        UUID issueId = issueIdFor(id);
        mvc.perform(submitRequest(id, "Другой текст")).andExpect(status().isConflict());
        jira.stubFor(issueRequest(issueId).willReturn(created()));
        job.deliver();
        verifyIssueRequests(1, issueId, id);
    }

    /**
     * Конкурентные запросы регистрируют один UUID задачи.
     */
    @Test
    void concurrentSubmissionsEnqueueOnce() throws Exception {
        UUID id = UUID.randomUUID();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = IntStream.range(0, 12).mapToObj(i -> executor.submit(() -> {
                start.await();
                return subjects.submit(id, DESCRIPTION);
            })).toList();
            start.countDown();
            SubjectStatus first = results.getFirst().get();
            for (var result : results) {
                assertThat(result.get()).isEqualTo(first);
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subject", Integer.class)).isOne();
        assertThat(issueIdFor(id)).isNotNull();
    }

    /**
     * Если PostgreSQL отклоняет запись задания, субъект остаётся неотправленным.
     */
    @Test
    void doesNotRegisterSubjectWhenInsertFails() {
        UUID id = UUID.randomUUID();
        jdbc.execute("ALTER TABLE subject ADD CONSTRAINT reject_insert CHECK (false)");
        try {
            assertThatThrownBy(() -> subjects.submit(id, DESCRIPTION))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(subjects.find(id)).isEmpty();
            assertThat(subjectRepository.claimNext(outbox.leaseDuration())).isEmpty();
        } finally {
            jdbc.execute("ALTER TABLE subject DROP CONSTRAINT reject_insert");
        }
    }

    /**
     * Клиент сразу повторяет 5xx. При 4xx и после исчерпания попыток повтором управляет outbox.
     */
    @ParameterizedTest
    @CsvSource({"503, 2", "400, 1"})
    @ExtendWith(OutputCaptureExtension.class)
    void retriesAfterOutageAndDoesNotBlockOtherSubjects(int statusCode, int attempts, CapturedOutput output) {
        UUID failed = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID failedIssue = submitAndGetIssueId(failed);
        UUID otherIssue = submitAndGetIssueId(other);
        jira.stubFor(issueRequest(failedIssue)
                .willReturn(aResponse().withStatus(statusCode).withBody("private-jira-response")));
        jira.stubFor(issueRequest(otherIssue).willReturn(aResponse().withStatus(200)));

        job.deliver();
        job.deliver();

        assertThat(deliveredIssueId(failed)).isNull();
        assertThat(deliveredIssueId(other)).isEqualTo(otherIssue);
        assertThat(output.getAll())
                .contains(failed.toString(), failedIssue.toString(), "attempt=1", String.valueOf(statusCode))
                .contains("at " + JiraClientService.class.getName() + ".createIssue(")
                .doesNotContain("private-jira-response");
        verifyIssueRequests(attempts, failedIssue, failed);
        verifyIssueRequests(1, otherIssue, other);

        makeDue(failed);
        jira.stubFor(issueRequest(failedIssue).atPriority(1).willReturn(noContent()));
        job.deliver();

        assertThat(deliveredIssueId(failed)).isEqualTo(failedIssue);
        verifyIssueRequests(attempts + 1, failedIssue, failed);
    }

    /**
     * После таймаута клиент повторяет POST с тем же ключом и текстом за один запуск планировщика.
     */
    @Test
    void retriesSameIssueAfterTimeout() {
        UUID id = UUID.randomUUID();
        UUID issueId = submitAndGetIssueId(id);
        jira.stubFor(issueRequest(issueId).inScenario("timeout").whenScenarioStateIs(Scenario.STARTED)
                .willSetStateTo("retry").willReturn(created().withFixedDelay(2500)));
        jira.stubFor(issueRequest(issueId).inScenario("timeout").whenScenarioStateIs("retry").willReturn(noContent()));

        job.deliver();

        assertThat(deliveredIssueId(id)).isEqualTo(issueId);
        verifyIssueRequests(2, issueId, id);
    }

    /**
     * При обрывах соединения обработчик делает паузу, после восстановления разбирает очередь за один запуск.
     */
    @Test
    void pausesAfterConnectionFailuresAndDrainsBacklog() {
        int backlog = 12;
        IntStream.range(0, backlog).forEach(i -> subjects.submit(UUID.randomUUID(), DESCRIPTION));
        jira.stubFor(WireMock.post(ISSUES_PATH).willReturn(aResponse().withFault(Fault.RANDOM_DATA_THEN_CLOSE)));

        job.deliver();
        var failed = jira.findAll(postRequestedFor(urlEqualTo(ISSUES_PATH)));
        assertThat(failed).hasSize(4);
        assertThat(failed.stream().map(request -> request.getHeader(IDEMPOTENCY_KEY)).distinct()).hasSize(2);

        jdbc.update("UPDATE subject SET next_attempt_at = now() WHERE next_attempt_at > now()");
        jira.stubFor(WireMock.post(ISSUES_PATH).atPriority(1).willReturn(noContent()));
        job.deliver();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM subject WHERE delivered_at IS NULL", Integer.class))
                .isZero();
        jira.verify(backlog + failed.size(), postRequestedFor(urlEqualTo(ISSUES_PATH)));
    }

    /**
     * После ошибки фиксации результата тот же POST можно повторить по истечении резерва.
     */
    @Test
    void retriesSameIssueWhenSavingConfirmationFails() {
        UUID id = UUID.randomUUID();
        UUID issueId = submitAndGetIssueId(id);
        jira.stubFor(issueRequest(issueId).willReturn(created()));
        jdbc.execute("ALTER TABLE subject ADD CONSTRAINT reject_delivery CHECK (delivered_at IS NULL)");
        try {
            assertThatThrownBy(job::deliver).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(deliveredIssueId(id)).isNull();
        } finally {
            jdbc.execute("ALTER TABLE subject DROP CONSTRAINT reject_delivery");
        }
        job.deliver();
        verifyIssueRequests(1, issueId, id);

        makeDue(id);
        job.deliver();
        verifyIssueRequests(2, issueId, id);
        assertThat(deliveredIssueId(id)).isEqualTo(issueId);
    }

    /**
     * После истечения резерва событие доступно повторно, а результат старой попытки игнорируется.
     */
    @Test
    void reclaimsExpiredEventAndIgnoresStaleResults() {
        UUID subjectId = UUID.randomUUID();
        subjects.submit(subjectId, DESCRIPTION);
        JiraOutboxEvent first = claimNext();

        job.deliver();
        jira.verify(0, anyRequestedFor(anyUrl()));

        makeDue(subjectId);
        JiraOutboxEvent second = claimNext();

        assertThat(second.jiraIssueId()).isEqualTo(first.jiraIssueId());
        assertThat(second.attempt()).isEqualTo(first.attempt() + 1);
        assertThat(subjectRepository.complete(first)).isFalse();
        assertThat(subjectRepository.retryLater(first, Duration.ofSeconds(1))).isFalse();
        assertThat(subjectRepository.complete(second)).isTrue();
        assertThat(deliveredIssueId(subjectId)).isEqualTo(first.jiraIssueId());
    }

    /**
     * Резервирует следующее событие без отправки в Jira.
     */
    private JiraOutboxEvent claimNext() {
        return subjectRepository.claimNext(outbox.leaseDuration()).orElseThrow();
    }

    /**
     * Регистрирует субъект и возвращает UUID задачи из outbox.
     */
    private UUID submitAndGetIssueId(UUID subjectId) {
        subjects.submit(subjectId, DESCRIPTION);
        return issueIdFor(subjectId);
    }

    /**
     * Читает UUID задачи, сохранённый до первого HTTP-запроса.
     */
    private UUID issueIdFor(UUID id) {
        return jdbc.queryForObject("SELECT jira_issue_id FROM subject WHERE id = ?", UUID.class, id);
    }

    /**
     * Возвращает UUID задачи только после подтверждения доставки.
     */
    private UUID deliveredIssueId(UUID subjectId) {
        return subjects.find(subjectId).orElseThrow().jiraIssueId();
    }

    /**
     * Готовит запрос на рассмотрение с указанным описанием.
     */
    private MockHttpServletRequestBuilder submitRequest(UUID id, String description) {
        return post(SUBMIT_SUBJECT_PATH, id)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"description":"%s"}
                        """.formatted(description));
    }

    /**
     * Различает запросы к одному адресу Jira по ключу задачи.
     */
    private MappingBuilder issueRequest(UUID issueId) {
        return WireMock.post(ISSUES_PATH).withHeader(IDEMPOTENCY_KEY, equalTo(issueId.toString()));
    }

    /**
     * Проверяет ключ идемпотентности и тело каждого запроса к Jira.
     */
    private void verifyIssueRequests(int count, UUID issueId, UUID subjectId) {
        jira.verify(count, postRequestedFor(urlEqualTo(ISSUES_PATH))
                .withHeader(IDEMPOTENCY_KEY, equalTo(issueId.toString()))
                .withHeader("Authorization", absent())
                .withRequestBody(equalToJson("""
                        {"subjectId":"%s","description":"%s"}
                        """.formatted(subjectId, DESCRIPTION))));
    }

    /**
     * Сдвигает срок следующей попытки, чтобы тест не ждал окончания паузы.
     */
    private void makeDue(UUID id) {
        int updated = jdbc.update("""
                UPDATE subject SET next_attempt_at = now()
                WHERE id = ? AND next_attempt_at > now() AND delivered_at IS NULL
                """, id);
        assertThat(updated).isOne();
    }
}
