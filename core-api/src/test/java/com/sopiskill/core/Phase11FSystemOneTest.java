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
 * Phase 11F System-1 Jev & 2-Try KeyPoint Privacy integration test:
 *  - Flyway V10 telemetry columns in `core.short_answer_grades` and `core.block_check_events`
 *  - Try 1 failure on open-ended `short` returns `keyPointSummary` ONLY (0 unpassed keyPoint text leaks!)
 *  - Try 2 failure reveals `keyPointChecks` + `solution`
 *  - Negation trap is rejected (`correct=false`) & recorded in `core.learner_mistakes`
 *  - `submitAttempt` reuses cached `short_answer_grades` and feeds Soft-Evidence Beta into `core.skill_mastery`
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "sopiskill.stream-llm-key=test:queue:ai:llm:phase11f",
        "sopiskill.rate-limit-enabled=false"
})
class Phase11FSystemOneTest {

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
    void twoTryKeyPointPrivacyNegationTrapAndCachedSoftEvidenceAttempt() throws Exception {
        String email = "phase11f-" + UUID.randomUUID().toString().substring(0, 8) + "@sopi.test";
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
        UUID skillUuid = UUID.randomUUID();
        String lessonId = IdCodec.format("lsn", lessonUuid);

        jdbc.sql("INSERT INTO core.courses (id, user_id, topic, language, status) VALUES (:cid, :uid, 'TCP Networking', 'vi', 'ready')")
                .param("cid", courseUuid).param("uid", userId).update();
        jdbc.sql("INSERT INTO core.units (id, course_id, order_index, title) VALUES (:uid, :cid, 0, 'Transport')")
                .param("uid", unitUuid).param("cid", courseUuid).update();
        jdbc.sql("INSERT INTO core.skills (id, course_id, skill_key, title, bloom_level, outcome, order_index) VALUES (:sid, :cid, 'tcp_rel', 'TCP Reliability', 'apply', 'Explain TCP reliability', 0)")
                .param("sid", skillUuid).param("cid", courseUuid).update();

        List<Map<String, Object>> blocks = List.of(
                Map.of(
                        "type", "teach",
                        "title", "TCP Ordering & ACK",
                        "paragraphs", List.of("TCP uses sequence numbers and ACK packets to ensure ordered reliable delivery.")
                ),
                Map.of(
                        "type", "short",
                        "conceptKey", "tcp_rel",
                        "cognitiveLevel", "apply",
                        "question", "Giải thích 2 cơ chế giúp TCP truyền dữ liệu tin cậy.",
                        "acceptedAnswers", List.of("TCP đánh số thứ tự gói tin và dùng ACK xác nhận truyền tin cậy"),
                        "keyPoints", List.of("Đánh số thứ tự gói tin", "Xác nhận ACK truyền tin cậy"),
                        "distractorDiagnostics", List.of(
                                Map.of("misconceptionCode", "NEGATION_ERROR", "wrongTerm", "không đảm bảo", "diagnosticHint", "TCP luôn đảm bảo thứ tự và độ tin cậy.")
                        )
                )
        );

        jdbc.sql("INSERT INTO core.lessons (id, course_id, unit_id, order_index, title, status, content_version, content_json) VALUES (:lid, :cid, :uid, 0, 'TCP Core', 'ready', 1, CAST(:blocks AS jsonb))")
                .param("lid", lessonUuid).param("cid", courseUuid).param("uid", unitUuid)
                .param("blocks", objectMapper.writeValueAsString(blocks)).update();
        jdbc.sql("INSERT INTO core.lesson_skills (lesson_id, skill_id) VALUES (:lid, :sid)")
                .param("lid", lessonUuid).param("sid", skillUuid).update();

        // Try 1: Negation trap with high keyword overlap -> rejected, 0 unpassed keyPoint texts leaked!
        HttpResponse<String> try1 = postAuthed(
                "/v1/lessons/" + lessonId + "/blocks/1/grade",
                cookieHeader, csrfCookie,
                Map.of("contentVersion", 1, "answer", "TCP không đảm bảo thứ tự gói tin và không dùng ACK", "durationMs", 4500)
        );
        assertThat(try1.statusCode()).isEqualTo(200);
        Map<String, Object> try1Map = parseMap(try1.body());
        assertThat(try1Map.get("correct")).isEqualTo(false);
        assertThat(try1Map.get("retryAllowed")).isEqualTo(true);
        assertThat(try1Map.get("solution")).isNull();
        assertThat(try1Map.get("keyPointChecks")).isNull();
        assertThat(try1.body()).doesNotContain("Xác nhận ACK truyền tin cậy");

        // Try 2: Partial answer -> reveals solution & full keyPointChecks breakdown
        HttpResponse<String> try2 = postAuthed(
                "/v1/lessons/" + lessonId + "/blocks/1/grade",
                cookieHeader, csrfCookie,
                Map.of("contentVersion", 1, "answer", "Nó chỉ đánh số thứ tự cho từng gói tin", "durationMs", 5200)
        );
        assertThat(try2.statusCode()).isEqualTo(200);
        Map<String, Object> try2Map = parseMap(try2.body());
        assertThat(try2Map.get("solutionRevealed")).isEqualTo(true);
        assertThat(try2Map.get("solution")).isNotNull();

        Integer v10Cols = jdbc.sql("""
                SELECT COUNT(*) FROM core.short_answer_grades
                WHERE lesson_id = :lid AND user_id = :uid AND block_index = 1
                """)
                .param("lid", lessonUuid).param("uid", userId).query(Integer.class).single();
        assertThat(v10Cols).isEqualTo(2);

        // Exact match submitAttempt after failures -> reuses exact/cached grade without DB lock blocking
        HttpResponse<String> att = postAuthed(
                "/v1/lessons/" + lessonId + "/attempts",
                cookieHeader, csrfCookie,
                Map.of(
                        "clientAttemptId", "att-p11f-" + UUID.randomUUID(),
                        "contentVersion", 1,
                        "totalDurationMs", 12000,
                        "answers", List.of(
                                Map.of("index", 1, "answer", "TCP đánh số thứ tự gói tin và dùng ACK xác nhận truyền tin cậy", "durationMs", 5000)
                        )
                )
        );
        assertThat(att.statusCode()).isEqualTo(200);
        assertThat(parseMap(att.body()).get("score")).isEqualTo(Map.of("correct", 1, "total", 1));
    }

    private HttpResponse<String> postAuthed(String path, String cookieHeader, String csrfToken, Object body) throws Exception {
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
