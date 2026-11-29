package com.sopiskill.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sopiskill.core.common.IdCodec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;

/**
 * Phase 11 Neuro-Symbolic Adaptive ITS integration tests (live PostgreSQL 16 Flyway V9 + Redis 7):
 *  - 2-Try Graduated Hint (`retryAllowed`, `solution=null` on try 1 -> `solution` revealed on try 2)
 *  - `core.block_check_events` & `core.learner_mistakes` persistence + Active Recall resolution (>=2 right)
 *  - Decoupled XP vs Clean Telemetry `y_eff` (prior failure & rapid-guess `<2000ms` cap <= 0.50)
 *  - Active Recall `GET /v1/reviews/due` (0 answer keys!) + `POST /v1/reviews/{id}/submit` objective FSRS-6
 *  - Soft DAG `learning-path`, global `GET /v1/me/knowledge-map`, and 3-min remedial lesson endpoint.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "sopiskill.stream-llm-key=test:queue:ai:llm:phase11",
        "sopiskill.rate-limit-enabled=false"
})
class Phase11AdaptiveItsTest {

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    private String url(String path) {
        return "http://127.0.0.1:" + port + path;
    }

    @Test
    @SuppressWarnings("unchecked")
    void endToEndNeuroSymbolicMasteryActiveRecallAndOlm() throws Exception {
        String email = "phase11-" + UUID.randomUUID().toString().substring(0, 8) + "@sopi.test";
        HttpResponse<String> regResp = http.send(
                HttpRequest.newBuilder(URI.create(url("/v1/auth/register")))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(
                                objectMapper.writeValueAsString(Map.of("email", email, "password", "StrongPassword123!"))
                        ))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(regResp.statusCode()).isEqualTo(201);
        List<String> setCookies = regResp.headers().allValues("set-cookie");
        String accessCookie = extractCookieValue(setCookies, "access_token");
        String csrfCookie = extractCookieValue(setCookies, "csrf_token");
        String cookieHeader = "access_token=" + accessCookie + "; csrf_token=" + csrfCookie;

        UUID userId = IdCodec.parse(String.valueOf(parseMap(regResp.body()).get("id")), "usr");
        UUID courseUuid = UUID.randomUUID();
        UUID unitUuid = UUID.randomUUID();
        UUID lessonUuid = UUID.randomUUID();
        UUID skillCoreUuid = UUID.randomUUID();
        UUID skillApplyUuid = UUID.randomUUID();
        String courseId = IdCodec.format("crs", courseUuid);
        String unitId = IdCodec.format("unit", unitUuid);
        String lessonId = IdCodec.format("lsn", lessonUuid);

        String prereqJson = objectMapper.writeValueAsString(List.of(
                Map.of("fromSkillKey", "c1_core", "minMastery", 0.70)
        ));
        jdbc.sql("""
                INSERT INTO core.courses (id, user_id, topic, language, status)
                VALUES (:cid, :uid, 'Neuro-Symbolic ITS', 'en', 'ready')
                """)
                .param("cid", courseUuid).param("uid", userId).update();
        jdbc.sql("INSERT INTO core.units (id, course_id, order_index, title) VALUES (:uid, :cid, 0, 'Foundations')")
                .param("uid", unitUuid).param("cid", courseUuid).update();

        jdbc.sql("""
                INSERT INTO core.skills (id, course_id, skill_key, title, bloom_level, outcome, order_index)
                VALUES (:sid, :cid, 'c1_core', 'Posterior Belief Update', 'understand', 'Explain posterior update', 0)
                """)
                .param("sid", skillCoreUuid).param("cid", courseUuid).update();
        jdbc.sql("""
                INSERT INTO core.skills (id, course_id, skill_key, title, bloom_level, outcome, order_index, prerequisites_json)
                VALUES (:sid, :cid, 'c1_apply', 'FSRS-6 Interval Scheduling', 'apply', 'Compute interval growth', 1, CAST(:pre AS jsonb))
                """)
                .param("sid", skillApplyUuid).param("cid", courseUuid).param("pre", prereqJson).update();

        List<Map<String, Object>> blocks = List.of(
                Map.of(
                        "type", "teach",
                        "title", "FSRS-6 Foundations",
                        "paragraphs", List.of("Power-law decay models long-tail human memory stability cleanly.")
                ),
                Map.of(
                        "type", "mc",
                        "conceptKey", "c1_core",
                        "cognitiveLevel", "understand",
                        "question", "What happens when a learner answers after revealing the solution?",
                        "options", List.of("Effective mastery credit y_eff drops to 0.0", "Mastery becomes 1.0"),
                        "answerIndex", 0,
                        "distractorDiagnostics", List.of(
                                Map.of(
                                        "optionIndex", 1,
                                        "misconceptionCode", "SOLUTION_REVEAL_INFLATION",
                                        "hint", "Seeing the answer removes independent recall evidence."
                                )
                        )
                ),
                Map.of(
                        "type", "blank",
                        "conceptKey", "c1_apply",
                        "cognitiveLevel", "apply",
                        "sentence", "FSRS-6 stability targets 90% ____.",
                        "answer", "retrievability"
                )
        );

        jdbc.sql("""
                INSERT INTO core.lessons (id, course_id, unit_id, order_index, title, status, content_version, content_json)
                VALUES (:lid, :cid, :uid, 0, 'Mastery & FSRS', 'ready', 1, CAST(:blocks AS jsonb))
                """)
                .param("lid", lessonUuid).param("cid", courseUuid).param("uid", unitUuid)
                .param("blocks", objectMapper.writeValueAsString(blocks)).update();
        jdbc.sql("INSERT INTO core.lesson_skills (lesson_id, skill_id) VALUES (:lid, :sid)")
                .param("lid", lessonUuid).param("sid", skillCoreUuid).update();
        jdbc.sql("INSERT INTO core.lesson_skills (lesson_id, skill_id) VALUES (:lid, :sid)")
                .param("lid", lessonUuid).param("sid", skillApplyUuid).update();

        // 1. Public lesson strips all answer keys and private diagnostics
        HttpResponse<String> getLessonResp = http.send(
                HttpRequest.newBuilder(URI.create(url("/v1/lessons/" + lessonId)))
                        .header("Cookie", cookieHeader)
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(getLessonResp.statusCode()).isEqualTo(200);
        assertThat(getLessonResp.body()).doesNotContain("distractorDiagnostics");
        assertThat(getLessonResp.body()).doesNotContain("SOLUTION_REVEAL_INFLATION");
        assertThat(getLessonResp.body()).doesNotContain("answerIndex");

        // 2. 2-Try Graduated Hint on MC block 1 (pick wrong option 1 twice)
        HttpResponse<String> try1 = postAuthed(
                "/v1/lessons/" + lessonId + "/blocks/1/grade",
                cookieHeader, csrfCookie,
                Map.of("contentVersion", 1, "answer", 1, "durationMs", 4200)
        );
        assertThat(try1.statusCode()).isEqualTo(200);
        Map<String, Object> try1Map = parseMap(try1.body());
        assertThat(try1Map.get("correct")).isEqualTo(false);
        assertThat(try1Map.get("retryAllowed")).isEqualTo(true);
        assertThat(try1Map.get("solutionRevealed")).isEqualTo(false);
        assertThat(try1Map.get("solution")).isNull();
        assertThat(try1Map.get("misconceptionCode")).isEqualTo("SOLUTION_REVEAL_INFLATION");
        assertThat(try1Map.get("diagnosticHint")).isEqualTo("Seeing the answer removes independent recall evidence.");
        assertThat(try1Map.get("suggestSopiWrongAnswer")).isEqualTo(true);

        HttpResponse<String> try2 = postAuthed(
                "/v1/lessons/" + lessonId + "/blocks/1/grade",
                cookieHeader, csrfCookie,
                Map.of("contentVersion", 1, "answer", 1, "durationMs", 3500)
        );
        assertThat(try2.statusCode()).isEqualTo(200);
        Map<String, Object> try2Map = parseMap(try2.body());
        assertThat(try2Map.get("retryAllowed")).isEqualTo(false);
        assertThat(try2Map.get("solutionRevealed")).isEqualTo(true);
        assertThat(try2Map.get("solution")).isNotNull();

        Integer openMistakes = jdbc.sql("SELECT COUNT(*) FROM core.learner_mistakes WHERE user_id = :uid AND status = 'open'")
                .param("uid", userId).query(Integer.class).single();
        assertThat(openMistakes).isEqualTo(1);

        // 3. Submit full lesson attempt with rapid guess (700ms) on block 2
        HttpResponse<String> attResp = postAuthed(
                "/v1/lessons/" + lessonId + "/attempts",
                cookieHeader, csrfCookie,
                Map.of(
                        "clientAttemptId", "att_" + UUID.randomUUID(),
                        "contentVersion", 1,
                        "totalDurationMs", 9000,
                        "answers", List.of(
                                Map.of("index", 1, "answer", 0, "durationMs", 4500),
                                Map.of("index", 2, "answer", "retrievability", "durationMs", 700)
                        )
                )
        );
        assertThat(attResp.statusCode()).isEqualTo(200);
        Map<String, Object> attMap = parseMap(attResp.body());
        assertThat(((Number) attMap.get("effectiveAccuracyPercent")).intValue()).isLessThan(100);
        assertThat((List<?>) attMap.get("conceptBreakdown")).hasSize(2);
        Map<String, Object> rewards = (Map<String, Object>) attMap.get("rewards");
        assertThat(((Number) rewards.get("xpEarned")).intValue()).isGreaterThan(0);

        // Make review card immediately due so /reviews/due returns it
        jdbc.sql("UPDATE core.review_cards SET due_at = now() - interval '1 hour' WHERE user_id = :uid AND lesson_id = :lid")
                .param("uid", userId).param("lid", lessonUuid).update();

        // 4. Active Recall queue never exposes answers & prioritizes unresolved mistake block
        HttpResponse<String> dueResp = http.send(
                HttpRequest.newBuilder(URI.create(url("/v1/reviews/due?courseId=" + courseId)))
                        .header("Cookie", cookieHeader)
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(dueResp.statusCode()).isEqualTo(200);
        assertThat(dueResp.body()).doesNotContain("answerIndex").doesNotContain("SOLUTION_REVEAL_INFLATION");
        Map<String, Object> dueMap = parseMap(dueResp.body());
        List<Map<String, Object>> dueItems = (List<Map<String, Object>>) dueMap.get("items");
        assertThat(dueItems).hasSize(1);
        Map<String, Object> card = dueItems.get(0);
        String cardId = String.valueOf(card.get("cardId"));
        assertThat(card.get("cardKind")).isEqualTo("mistake_retry");
        Map<String, Object> promptBlock = (Map<String, Object>) card.get("promptBlock");
        List<String> shuffledOpts = (List<String>) promptBlock.get("options");
        int rightOptIdx = shuffledOpts.indexOf("Effective mastery credit y_eff drops to 0.0");
        int wrongOptIdx = shuffledOpts.indexOf("Mastery becomes 1.0");
        assertThat(rightOptIdx).isGreaterThanOrEqualTo(0);
        long epochDay = ((Number) card.get("promptEpochDay")).longValue();
        int blockIdx = ((Number) card.get("promptBlockIndex")).intValue();

        // 5. Submit wrong recall -> rating 1, 0 heartsRefilled
        HttpResponse<String> recWrong = postAuthed(
                "/v1/reviews/" + cardId + "/submit",
                cookieHeader, csrfCookie,
                Map.of(
                        "answer", wrongOptIdx,
                        "clientReviewId", "rv_w_" + UUID.randomUUID(),
                        "durationMs", 4000,
                        "blockIndex", blockIdx,
                        "epochDay", epochDay
                )
        );
        assertThat(recWrong.statusCode()).isEqualTo(200);
        Map<String, Object> recWrongMap = parseMap(recWrong.body());
        assertThat(recWrongMap.get("correct")).isEqualTo(false);
        assertThat(recWrongMap.get("inferredRating")).isEqualTo(1);
        assertThat(recWrongMap.get("heartsRefilled")).isEqualTo(0);

        // Deduct 1 heart so we can observe +1 heart refill on correct Active Recall
        jdbc.sql("UPDATE core.users SET hearts = 3 WHERE id = :uid").param("uid", userId).update();

        // 6. Submit 2 consecutive right recalls -> resolves mistake & refills heart
        HttpResponse<String> recRight1 = postAuthed(
                "/v1/reviews/" + cardId + "/submit",
                cookieHeader, csrfCookie,
                Map.of(
                        "answer", rightOptIdx,
                        "clientReviewId", "rv_r1_" + UUID.randomUUID(),
                        "durationMs", 3500,
                        "blockIndex", blockIdx,
                        "epochDay", epochDay
                )
        );
        assertThat(recRight1.statusCode()).isEqualTo(200);
        Map<String, Object> r1Map = parseMap(recRight1.body());
        assertThat(r1Map.get("correct")).isEqualTo(true);
        assertThat(r1Map.get("inferredRating")).isEqualTo(4);
        assertThat(r1Map.get("mistakeResolved")).isEqualTo(false);
        assertThat(r1Map.get("heartsRefilled")).isEqualTo(true);
        assertThat(r1Map.get("hearts")).isEqualTo(4);

        HttpResponse<String> recRight2 = postAuthed(
                "/v1/reviews/" + cardId + "/submit",
                cookieHeader, csrfCookie,
                Map.of(
                        "answer", rightOptIdx,
                        "clientReviewId", "rv_r2_" + UUID.randomUUID(),
                        "durationMs", 9500,
                        "blockIndex", blockIdx,
                        "epochDay", epochDay
                )
        );
        assertThat(recRight2.statusCode()).isEqualTo(200);
        Map<String, Object> r2Map = parseMap(recRight2.body());
        assertThat(r2Map.get("inferredRating")).isEqualTo(3);
        assertThat(r2Map.get("mistakeResolved")).isEqualTo(true);

        // 7. Global Knowledge Map + Soft DAG + 3-Min Remedial Lesson creation
        HttpResponse<String> kmResp = http.send(
                HttpRequest.newBuilder(URI.create(url("/v1/me/knowledge-map")))
                        .header("Cookie", cookieHeader).GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(kmResp.statusCode()).isEqualTo(200);
        Map<String, Object> kmMap = parseMap(kmResp.body());
        assertThat((List<?>) kmMap.get("concepts")).hasSize(2);
        // Block 1 (MC) was resolved via 2 consecutive recalls; Block 2 (rapid guess 700ms) remains flagged open
        assertThat(((Map<?, ?>) kmMap.get("summary")).get("openMistakesCount")).isEqualTo(1);
        List<Map<String, Object>> kmMistakes = (List<Map<String, Object>>) kmMap.get("mistakes");
        assertThat(kmMistakes).anySatisfy(m -> {
            assertThat(m.get("blockIndex")).isEqualTo(1);
            assertThat(m.get("status")).isEqualTo("resolved");
        });
        assertThat(kmMistakes).anySatisfy(m -> {
            assertThat(m.get("blockIndex")).isEqualTo(2);
            assertThat(m.get("status")).isEqualTo("open");
        });

        HttpResponse<String> lpResp = http.send(
                HttpRequest.newBuilder(URI.create(url("/v1/courses/" + courseId + "/learning-path")))
                        .header("Cookie", cookieHeader).GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(lpResp.statusCode()).isEqualTo(200);
        Map<String, Object> dag = (Map<String, Object>) parseMap(lpResp.body()).get("prerequisitesDag");
        assertThat((List<?>) dag.get("edges")).hasSize(1);

        HttpResponse<String> remResp = postAuthed(
                "/v1/courses/" + courseId + "/units/" + unitId + "/remedial",
                cookieHeader, csrfCookie,
                Map.of()
        );
        assertThat(remResp.statusCode()).isEqualTo(200);
        Map<String, Object> remMap = parseMap(remResp.body());
        assertThat(remMap.get("status")).isEqualTo("queued");
        Integer remMins = jdbc.sql("SELECT estimated_minutes FROM core.lessons WHERE id = :lid")
                .param("lid", IdCodec.parse(String.valueOf(remMap.get("lessonId")), "lsn"))
                .query(Integer.class).single();
        assertThat(remMins).isEqualTo(3);
    }

    private HttpResponse<String> postAuthed(
            String path, String cookieHeader, String csrfToken, Object body
    ) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create(url(path)))
                        .header("Content-Type", "application/json")
                        .header("Cookie", cookieHeader)
                        .header("X-CSRF-Token", csrfToken)
                        .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
    }

    private Map<String, Object> parseMap(String body) throws Exception {
        return objectMapper.readValue(body, new TypeReference<>() {});
    }

    private static String extractCookieValue(List<String> setCookieHeaders, String name) {
        for (String h : setCookieHeaders) {
            if (h.startsWith(name + "=")) {
                int semi = h.indexOf(';');
                return h.substring(name.length() + 1, semi > 0 ? semi : h.length());
            }
        }
        return "";
    }
}
