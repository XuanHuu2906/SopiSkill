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
 * Phase 12E integration test:
 *  - Sopi Tutor streams `event: visual` for a plot request
 *  - Persists `visuals_json` and `capabilities_json` into `core.tutor_messages`
 *  - `GET /threads/{threadId}` returns persisted `visuals` and `capabilities`
 *  - Redis Stream `Last-Event-ID` resume replays the `visual` frame
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "sopiskill.stream-llm-key=test:queue:ai:llm:phase12e",
        "sopiskill.rate-limit-enabled=false"
})
class Phase12VisualTutorTest {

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
    void tutorVisualStreamsPersistsInThreadAndReplaysFromRedis() throws Exception {
        String email = "phase12e-" + UUID.randomUUID().toString().substring(0, 8) + "@sopi.test";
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
        List<String> cookies = regResp.headers().allValues("set-cookie");
        String access = extractCookie(cookies, "access_token");
        String csrf = extractCookie(cookies, "csrf_token");
        String cookieHeader = "access_token=" + access + "; csrf_token=" + csrf;

        UUID userId = IdCodec.parse(String.valueOf(parseMap(regResp.body()).get("id")), "usr");
        UUID courseUuid = UUID.randomUUID();
        UUID unitUuid = UUID.randomUUID();
        UUID lessonUuid = UUID.randomUUID();
        String courseId = IdCodec.format("crs", courseUuid);
        String lessonId = IdCodec.format("lsn", lessonUuid);

        jdbc.sql("INSERT INTO core.courses (id, user_id, topic, language, status) VALUES (:cid, :uid, 'Giải tích', 'vi', 'ready')")
                .param("cid", courseUuid).param("uid", userId).update();
        jdbc.sql("INSERT INTO core.units (id, course_id, order_index, title) VALUES (:uid, :cid, 0, 'Đạo hàm')")
                .param("uid", unitUuid).param("cid", courseUuid).update();
        List<Map<String, Object>> blocks = List.of(
                Map.of("type", "teach", "title", "Hàm bậc hai", "paragraphs", List.of("Hàm số y = a*x^2 có đồ thị parabol."))
        );
        jdbc.sql("INSERT INTO core.lessons (id, course_id, unit_id, order_index, title, status, content_version, content_json) VALUES (:lid, :cid, :uid, 0, 'Hàm số bậc hai', 'ready', 1, CAST(:blocks AS jsonb))")
                .param("lid", lessonUuid).param("cid", courseUuid).param("uid", unitUuid)
                .param("blocks", objectMapper.writeValueAsString(blocks)).update();

        // 1. Send visual request to Sopi Tutor
        HttpResponse<String> sseResp = http.send(
                HttpRequest.newBuilder(URI.create(url("/v1/courses/" + courseId + "/tutor/messages")))
                        .header("Content-Type", "application/json")
                        .header("Accept", "text/event-stream")
                        .header("Cookie", cookieHeader)
                        .header("X-CSRF-Token", csrf)
                        .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(Map.of(
                                "clientMessageId", "cm-" + UUID.randomUUID(),
                                "text", "Vẽ đồ thị minh họa hàm bậc hai và giải thích hệ số a",
                                "entryPoint", "tab",
                                "contextRef", Map.of("lessonId", lessonId, "blockIndex", 0)
                        ))))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(sseResp.statusCode()).isEqualTo(200);
        String sseBody = sseResp.body();
        assertThat(sseBody).contains("event:visual");
        assertThat(sseBody).contains("\"kind\":\"plot\"");
        assertThat(sseBody).contains("event:done");

        String threadId = sseResp.headers().firstValue("X-Tutor-Thread-Id").orElseThrow();
        String messageId = sseResp.headers().firstValue("X-Tutor-Message-Id").orElseThrow();

        // 2. Reload thread -> persisted visuals & capabilities must be returned
        HttpResponse<String> threadResp = http.send(
                HttpRequest.newBuilder(URI.create(url("/v1/courses/" + courseId + "/tutor/threads/" + threadId)))
                        .header("Cookie", cookieHeader)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(threadResp.statusCode()).isEqualTo(200);
        Map<String, Object> threadMap = parseMap(threadResp.body());
        List<Map<String, Object>> messages = (List<Map<String, Object>>) threadMap.get("messages");
        Map<String, Object> assistantMsg = messages.stream()
                .filter(m -> "assistant".equals(m.get("role")))
                .findFirst()
                .orElseThrow();
        List<Map<String, Object>> visuals = (List<Map<String, Object>>) assistantMsg.get("visuals");
        assertThat(visuals).hasSize(1);
        assertThat(visuals.get(0).get("kind")).isEqualTo("plot");
        List<String> caps = (List<String>) assistantMsg.get("capabilities");
        assertThat(caps).isNotEmpty();

        // 3. Redis Stream replay from 0-0 must include visual frame
        HttpResponse<String> replayResp = http.send(
                HttpRequest.newBuilder(URI.create(url("/v1/courses/" + courseId + "/tutor/messages/" + messageId + "/stream?lastEventId=0-0")))
                        .header("Accept", "text/event-stream")
                        .header("Cookie", cookieHeader)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(replayResp.statusCode()).isEqualTo(200);
        assertThat(replayResp.body()).contains("event:visual");
    }

    private Map<String, Object> parseMap(String raw) throws Exception {
        return objectMapper.readValue(raw, new TypeReference<>() {});
    }

    private String extractCookie(List<String> headers, String name) {
        for (String h : headers) {
            if (h.startsWith(name + "=")) {
                return h.substring((name + "=").length()).split(";", 2)[0];
            }
        }
        throw new AssertionError("Missing cookie " + name);
    }
}
