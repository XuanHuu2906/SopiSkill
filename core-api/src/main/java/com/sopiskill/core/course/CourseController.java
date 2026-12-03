package com.sopiskill.core.course;

import com.fasterxml.jackson.core.type.TypeReference;
import com.sopiskill.core.common.ApiException;
import com.sopiskill.core.common.IdCodec;
import com.sopiskill.core.common.JsonHelper;
import com.sopiskill.core.config.SopiProperties;
import com.sopiskill.core.internal.AiEngineClient;
import com.sopiskill.core.memory.LearnerMemoryService;
import com.sopiskill.core.review.BayesianMasteryService;
import com.sopiskill.core.security.AuthPrincipal;
import com.sopiskill.core.security.CsrfValidator;
import com.sopiskill.core.security.RateLimiterService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/courses")
public class CourseController {

    private final JdbcClient jdbc;
    private final JsonHelper json;
    private final CsrfValidator csrf;
    private final RateLimiterService rateLimiter;
    private final AiEngineClient aiEngine;
    private final SopiProperties props;
    private final LearnerMemoryService learnerMemory;

    public CourseController(
            JdbcClient jdbc,
            JsonHelper json,
            CsrfValidator csrf,
            RateLimiterService rateLimiter,
            AiEngineClient aiEngine,
            SopiProperties props,
            LearnerMemoryService learnerMemory
    ) {
        this.jdbc = jdbc;
        this.json = json;
        this.csrf = csrf;
        this.rateLimiter = rateLimiter;
        this.aiEngine = aiEngine;
        this.props = props;
        this.learnerMemory = learnerMemory;
    }

    public record CreateCourseRequest(
            @NotBlank @Size(min = 1, max = 300) String topic,
            String language,
            String sourceId,
            List<String> selectedSectionAnchors
    ) {}

    public record InterviewAnswerRequest(
            @NotNull Integer position,
            @NotBlank @Size(min = 1, max = 2000) String answer
    ) {}

    public record ProposalUnitIn(
            @NotBlank String title,
            String blurb,
            @NotNull List<String> lessonTitles
    ) {}

    public record ProposalUpdateRequest(
            @NotNull Integer expectedVersion,
            @NotBlank String name,
            @NotBlank String objective,
            @NotNull List<ProposalUnitIn> units,
            @NotNull List<String> outcomes
    ) {}

    @PostMapping
    @Transactional
    public ResponseEntity<Map<String, Object>> createCourse(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody CreateCourseRequest body,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        rateLimiter.check(request, "course_create", 30, 60);
        String lang = body.language() == null ? "vi" : body.language().trim().toLowerCase();
        if (!"vi".equals(lang) && !"en".equals(lang)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_LANGUAGE", "Ngôn ngữ chỉ hỗ trợ vi hoặc en.");
        }

        String topic = body.topic().trim();
        TopicGuard.validateOrThrow(topic);

        List<String> selectedAnchors = sanitizeSelectedSectionAnchors(body.selectedSectionAnchors());

        Map<String, Object> sourceBrief = null;
        UUID linkedSourceUuid = null;
        if (body.sourceId() != null && !body.sourceId().isBlank()) {
            linkedSourceUuid = IdCodec.parse(body.sourceId(), "src");
            var briefStrOpt = jdbc.sql("SELECT brief::text FROM core.sources WHERE id = :sid AND (owner_id = :uid OR visibility = 'public')")
                    .param("sid", linkedSourceUuid)
                    .param("uid", principal.userId())
                    .query(String.class)
                    .optional();
            if (briefStrOpt.isPresent() && briefStrOpt.get() != null) {
                sourceBrief = scopeBriefToSelectedSections(
                        json.fromJson(briefStrOpt.get(), new TypeReference<>() {}),
                        selectedAnchors
                );
            }
        }

        UUID courseId = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO core.courses (id, user_id, topic, language, status)
                VALUES (:id, :uid, :topic, :lang, 'interviewing')
                """)
                .param("id", courseId)
                .param("uid", principal.userId())
                .param("topic", topic)
                .param("lang", lang)
                .update();

        if (linkedSourceUuid != null) {
            String anchorsJson = selectedAnchors.isEmpty() ? null : json.toJson(selectedAnchors);
            jdbc.sql("""
                    INSERT INTO core.course_sources (id, course_id, source_id, selected_section_anchors)
                    VALUES (:id, :cid, :sid, CAST(:anchors AS jsonb))
                    ON CONFLICT (course_id, source_id) DO UPDATE
                    SET selected_section_anchors = EXCLUDED.selected_section_anchors
                    """)
                    .param("id", UUID.randomUUID())
                    .param("cid", courseId)
                    .param("sid", linkedSourceUuid)
                    .param("anchors", anchorsJson, java.sql.Types.VARCHAR)
                    .update();
        }

        List<Map<String, Object>> structuredQuestions = aiEngine.fetchStructuredInterviewQuestions(
                IdCodec.format("crs", courseId), topic, lang, sourceBrief, null
        );
        jdbc.sql("""
                INSERT INTO core.course_interviews (id, course_id, questions, answers, completed_count)
                VALUES (:id, :cid, CAST(:qs AS jsonb), '[]'::jsonb, 0)
                """)
                .param("id", UUID.randomUUID())
                .param("cid", courseId)
                .param("qs", json.toJson(structuredQuestions))
                .update();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", IdCodec.format("crs", courseId));
        out.put("courseId", IdCodec.format("crs", courseId));
        out.put("topic", topic);
        out.put("language", lang);
        out.put("status", "interviewing");
        return ResponseEntity.status(HttpStatus.CREATED).body(out);
    }

    @GetMapping
    public Map<String, Object> listCourses(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(defaultValue = "0") int offset
    ) {
        int safeLimit = Math.max(1, Math.min(limit, 50));
        int safeOffset = Math.max(0, offset);
        UUID uid = principal.userId();

        int total = jdbc.sql("SELECT COUNT(*) FROM core.courses WHERE user_id = :uid")
                .param("uid", uid).query(Integer.class).single();

        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT id, topic, language, status, created_at, updated_at
                FROM core.courses
                WHERE user_id = :uid
                ORDER BY created_at DESC
                LIMIT :limit OFFSET :offset
                """)
                .param("uid", uid)
                .param("limit", safeLimit)
                .param("offset", safeOffset)
                .query((rs, rowNum) -> {
                    UUID cid = rs.getObject("id", UUID.class);
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", IdCodec.format("crs", cid));
                    item.put("topic", rs.getString("topic"));
                    item.put("language", rs.getString("language"));
                    item.put("status", rs.getString("status"));
                    var ca = rs.getTimestamp("created_at");
                    var ua = rs.getTimestamp("updated_at");
                    item.put("createdAt", ca == null ? null : ca.toInstant().toString());
                    item.put("updatedAt", ua == null ? null : ua.toInstant().toString());
                    return item;
                })
                .list();

        for (Map<String, Object> item : rows) {
            UUID cid = IdCodec.parse(String.valueOf(item.get("id")), "crs");
            populateCourseProgressSummary(uid, cid, item);
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("items", rows);
        resp.put("total", total);
        resp.put("limit", safeLimit);
        resp.put("offset", safeOffset);
        resp.put("hasMore", safeOffset + rows.size() < total);
        return resp;
    }

    @GetMapping("/{courseId}")
    public Map<String, Object> getCourseDetail(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId
    ) {
        UUID cid = IdCodec.parse(courseId, "crs");
        Map<String, Object> course = loadOwnedCourse(principal.userId(), cid);

        List<Map<String, Object>> units = jdbc.sql("""
                SELECT id, order_index, kicker, title, blurb, tone
                FROM core.units
                WHERE course_id = :cid
                ORDER BY order_index ASC
                """)
                .param("cid", cid)
                .query((rs, rowNum) -> {
                    Map<String, Object> u = new LinkedHashMap<>();
                    u.put("id", IdCodec.format("unit", rs.getObject("id", UUID.class)));
                    u.put("orderIndex", rs.getInt("order_index"));
                    u.put("kicker", rs.getString("kicker"));
                    u.put("title", rs.getString("title"));
                    u.put("blurb", rs.getString("blurb"));
                    u.put("tone", rs.getString("tone"));
                    return u;
                })
                .list();

        int completedCount = 0;
        int totalCount = 0;
        for (Map<String, Object> u : units) {
            UUID unitUuid = IdCodec.parse(String.valueOf(u.get("id")), "unit");
            List<Map<String, Object>> lessons = jdbc.sql("""
                    SELECT l.id, l.order_index, l.title, l.status, l.content_version,
                           l.estimated_minutes, l.kind, l.format,
                           EXISTS(
                               SELECT 1 FROM core.lesson_attempts la
                               WHERE la.lesson_id = l.id
                                 AND la.user_id = :uid
                                 AND la.content_version = l.content_version
                                 AND la.completed = TRUE
                           ) AS completed
                    FROM core.lessons l
                    WHERE l.unit_id = :unitId
                    ORDER BY l.order_index ASC
                    """)
                    .param("unitId", unitUuid)
                    .param("uid", principal.userId())
                    .query((rs, rowNum) -> {
                        Map<String, Object> l = new LinkedHashMap<>();
                        String st = rs.getString("status");
                        l.put("id", IdCodec.format("lsn", rs.getObject("id", UUID.class)));
                        l.put("orderIndex", rs.getInt("order_index"));
                        l.put("title", rs.getString("title"));
                        l.put("status", st);
                        l.put("state", "queued".equals(st) || "generating".equals(st) ? "preparing" : st);
                        l.put("contentVersion", rs.getInt("content_version"));
                        l.put("estimatedMinutes", rs.getInt("estimated_minutes"));
                        l.put("kind", rs.getString("kind"));
                        l.put("format", rs.getString("format"));
                        l.put("completed", rs.getBoolean("completed"));
                        return l;
                    })
                    .list();
            for (Map<String, Object> l : lessons) {
                totalCount++;
                if (Boolean.TRUE.equals(l.get("completed"))) completedCount++;
            }
            u.put("lessons", lessons);
        }

        int percent = totalCount == 0 ? 0 : (int) Math.round((completedCount * 100.0) / totalCount);
        course.put("units", units);
        course.put("progress", Map.of("completed", completedCount, "total", totalCount, "percent", percent));
        return course;
    }

    @GetMapping("/{courseId}/path")
    @SuppressWarnings("unchecked")
    public Map<String, Object> getCoursePath(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId
    ) {
        Map<String, Object> detail = getCourseDetail(principal, courseId);
        List<Map<String, Object>> units = (List<Map<String, Object>>) detail.get("units");
        boolean assignedNext = false;
        boolean hasPreparing = false;
        for (Map<String, Object> u : units) {
            List<Map<String, Object>> lessons = (List<Map<String, Object>>) u.get("lessons");
            for (Map<String, Object> l : lessons) {
                boolean completed = Boolean.TRUE.equals(l.get("completed"));
                String status = String.valueOf(l.get("status"));
                String state;
                if (completed) {
                    state = "done";
                } else if ("queued".equals(status) || "generating".equals(status)) {
                    state = "preparing";
                    hasPreparing = true;
                } else if ("failed".equals(status)) {
                    state = "failed";
                } else if (!assignedNext) {
                    state = "next";
                    assignedNext = true;
                } else {
                    state = "open";
                }
                l.put("state", state);
            }
        }
        detail.put("hasPreparingLessons", hasPreparing);
        return detail;
    }

    @DeleteMapping("/{courseId}")
    @Transactional
    public ResponseEntity<Void> deleteCourse(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        rateLimiter.check(request, "course_delete", 20, 60);
        UUID cid = IdCodec.parse(courseId, "crs");
        // Idempotent owner-scoped delete (never reveals existence of another user's course)
        int deleted = jdbc.sql("DELETE FROM core.courses WHERE id = :cid AND user_id = :uid")
                .param("cid", cid)
                .param("uid", principal.userId())
                .update();
        if (deleted > 0) {
            String formattedCid = IdCodec.format("crs", cid);
            aiEngine.deleteRagResourceBestEffort("/internal/rag/courses/" + formattedCid, null);
            aiEngine.deleteRagResourceBestEffort("/internal/reels/audio/" + formattedCid, null);
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{courseId}/interview")
    public Map<String, Object> getInterview(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId
    ) {
        UUID cid = IdCodec.parse(courseId, "crs");
        Map<String, Object> course = loadOwnedCourse(principal.userId(), cid);
        String topic = String.valueOf(course.get("topic"));
        String language = String.valueOf(course.get("language"));
        return jdbc.sql("SELECT questions, answers, completed_count FROM core.course_interviews WHERE course_id = :cid")
                .param("cid", cid)
                .query((rs, rowNum) -> {
                    List<String> savedAnswers = json.fromJson(rs.getString("answers"), new TypeReference<List<String>>() {});
                    return buildInterviewOut(
                            rs.getString("questions"),
                            savedAnswers,
                            rs.getInt("completed_count"),
                            topic,
                            language
                    );
                })
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "INTERVIEW_NOT_FOUND", "Không tìm thấy phỏng vấn."));
    }

    @PostMapping("/{courseId}/interview/answer")
    @Transactional
    public Map<String, Object> submitInterviewAnswer(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId,
            @Valid @RequestBody InterviewAnswerRequest body,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        rateLimiter.check(request, "interview_answer", 60, 60);
        UUID cid = IdCodec.parse(courseId, "crs");
        Map<String, Object> course = loadOwnedCourse(principal.userId(), cid);
        String topic = String.valueOf(course.get("topic"));
        String language = String.valueOf(course.get("language"));

        var row = jdbc.sql("SELECT questions, answers, completed_count FROM core.course_interviews WHERE course_id = :cid FOR UPDATE")
                .param("cid", cid)
                .query((rs, rowNum) -> Map.<String, Object>of(
                        "questionsRaw", rs.getString("questions"),
                        "answers", json.fromJson(rs.getString("answers"), new TypeReference<List<String>>() {}),
                        "completed_count", rs.getInt("completed_count")
                ))
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "INTERVIEW_NOT_FOUND", "Không tìm thấy phỏng vấn."));

        String questionsRaw = String.valueOf(row.get("questionsRaw"));
        List<String> questions = extractQuestionPrompts(questionsRaw);
        @SuppressWarnings("unchecked")
        List<String> answers = new ArrayList<>((List<String>) row.get("answers"));
        int pos = body.position();
        if (pos < 0 || pos >= questions.size()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_POSITION", "Vị trí câu hỏi không hợp lệ.");
        }
        while (answers.size() <= pos) {
            answers.add("");
        }
        answers.set(pos, body.answer().trim());
        int completedCount = (int) answers.stream().filter(a -> a != null && !a.isBlank()).count();

        jdbc.sql("""
                UPDATE core.course_interviews
                SET answers = CAST(:answers AS jsonb), completed_count = :done, updated_at = now()
                WHERE course_id = :cid
                """)
                .param("answers", json.toJson(answers))
                .param("done", completedCount)
                .param("cid", cid)
                .update();

        if (completedCount >= questions.size()) {
            createInitialProposalIfAbsent(cid, topic, language, questions, answers);
        }

        return buildInterviewOut(questionsRaw, answers, completedCount, topic, language);
    }

    @SuppressWarnings("unchecked")
    private List<String> extractQuestionPrompts(String questionsJson) {
        List<Object> rawList = json.fromJson(questionsJson, new TypeReference<>() {});
        List<String> prompts = new ArrayList<>(rawList.size());
        for (Object item : rawList) {
            if (item instanceof Map<?, ?> m) {
                Object p = m.get("prompt");
                prompts.add(p == null ? "" : String.valueOf(p));
            } else {
                prompts.add(String.valueOf(item));
            }
        }
        return prompts;
    }

    private Map<String, Object> buildInterviewOut(
            String questionsJson,
            List<String> answers,
            int completedCount,
            String topic,
            String language
    ) {
        List<Object> rawList = json.fromJson(questionsJson, new TypeReference<>() {});
        List<Map<String, Object>> structured = aiEngine.ensureStructuredChoices(rawList, topic, language);
        List<String> prompts = new ArrayList<>(structured.size());
        for (Map<String, Object> q : structured) {
            prompts.add(String.valueOf(q.get("prompt")));
        }
        List<String> safeAnswers = answers == null ? List.of() : answers;
        return Map.of(
                "questions", prompts,
                "structuredQuestions", structured,
                "answers", safeAnswers,
                "completedCount", completedCount
        );
    }

    @GetMapping("/{courseId}/proposal")
    public Map<String, Object> getProposal(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId
    ) {
        UUID cid = IdCodec.parse(courseId, "crs");
        loadOwnedCourse(principal.userId(), cid);
        return loadLatestProposal(cid);
    }

    @PatchMapping("/{courseId}/proposal")
    @Transactional
    public Map<String, Object> updateProposal(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId,
            @Valid @RequestBody ProposalUpdateRequest body,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        rateLimiter.check(request, "proposal_update", 30, 60);
        UUID cid = IdCodec.parse(courseId, "crs");

        // Lock course row to serialize concurrent edits
        String status = jdbc.sql("SELECT status FROM core.courses WHERE id = :cid AND user_id = :uid FOR UPDATE")
                .param("cid", cid)
                .param("uid", principal.userId())
                .query(String.class)
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "COURSE_NOT_FOUND", "Không tìm thấy khóa học."));

        if ("generating".equals(status) || "ready".equals(status)) {
            throw new ApiException(HttpStatus.CONFLICT, "PROPOSAL_LOCKED", "Đề xuất đã được duyệt và không thể chỉnh sửa.");
        }

        Map<String, Object> latest = loadLatestProposal(cid);
        int currentVersion = ((Number) latest.get("version")).intValue();
        if (Boolean.TRUE.equals(latest.get("approved"))) {
            throw new ApiException(HttpStatus.CONFLICT, "PROPOSAL_LOCKED", "Đề xuất đã được duyệt.");
        }
        if (!body.expectedVersion().equals(currentVersion)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "PROPOSAL_VERSION_CONFLICT",
                    "Đề xuất đã thay đổi ở phiên bản mới hơn.",
                    Map.of("currentVersion", currentVersion)
            );
        }

        if (body.units().isEmpty() || body.units().stream().allMatch(u -> u.lessonTitles().isEmpty())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "PROPOSAL_INVALID", "Cần ít nhất một chương và một bài học.");
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> oldPayload = (Map<String, Object>) latest.get("payload");
        Map<String, Object> newPayload = new LinkedHashMap<>();
        newPayload.put("name", body.name().trim());
        newPayload.put("objective", body.objective().trim());
        newPayload.put("outcomes", body.outcomes().stream().map(String::trim).filter(s -> !s.isEmpty()).toList());
        List<Map<String, Object>> unitMaps = body.units().stream().map(u -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("title", u.title().trim());
            m.put("blurb", u.blurb() == null ? "" : u.blurb().trim());
            m.put("lessonTitles", u.lessonTitles().stream().map(String::trim).filter(s -> !s.isEmpty()).toList());
            return m;
        }).toList();
        newPayload.put("units", unitMaps);
        if (oldPayload.containsKey("learnerProfile")) {
            newPayload.put("learnerProfile", oldPayload.get("learnerProfile"));
        }

        int nextVersion = currentVersion + 1;
        jdbc.sql("""
                INSERT INTO core.course_proposals (id, course_id, version, approved, payload)
                VALUES (:id, :cid, :ver, FALSE, CAST(:payload AS jsonb))
                """)
                .param("id", UUID.randomUUID())
                .param("cid", cid)
                .param("ver", nextVersion)
                .param("payload", json.toJson(newPayload))
                .update();

        jdbc.sql("UPDATE core.courses SET topic = :topic, updated_at = now() WHERE id = :cid")
                .param("topic", body.name().trim())
                .param("cid", cid)
                .update();

        return Map.of("version", nextVersion, "approved", false, "payload", newPayload);
    }

    @PostMapping("/{courseId}/approve")
    @Transactional
    public Map<String, Object> approveCourse(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        rateLimiter.check(request, "course_approve", 20, 60);
        UUID cid = IdCodec.parse(courseId, "crs");

        var courseRow = jdbc.sql("SELECT topic, language, status FROM core.courses WHERE id = :cid AND user_id = :uid FOR UPDATE")
                .param("cid", cid)
                .param("uid", principal.userId())
                .query((rs, rowNum) -> Map.of(
                        "topic", rs.getString("topic"),
                        "title", rs.getString("topic"),
                        "language", rs.getString("language"),
                        "status", rs.getString("status")
                ))
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "COURSE_NOT_FOUND", "Không tìm thấy khóa học."));

        Map<String, Object> latestProposal = loadLatestProposal(cid);
        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) latestProposal.get("payload");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> units = (List<Map<String, Object>>) payload.getOrDefault("units", List.of());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rawConcepts = (List<Map<String, Object>>) payload.getOrDefault("concepts", List.of());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rawPrereqs = (List<Map<String, Object>>) payload.getOrDefault("prerequisites", List.of());
        @SuppressWarnings("unchecked")
        Map<String, Object> learnerProfileMap = payload.get("learnerProfile") instanceof Map<?, ?> lp
                ? (Map<String, Object>) lp : Map.of();
        String learnerLevel = String.valueOf(learnerProfileMap.getOrDefault("currentLevel", "beginner"));

        jdbc.sql("UPDATE core.course_proposals SET approved = TRUE WHERE course_id = :cid AND version = :ver")
                .param("cid", cid)
                .param("ver", ((Number) latestProposal.get("version")).intValue())
                .update();

        // Group prerequisite edges by target skillKey for storage in core.skills.prerequisites_json
        Map<String, List<Map<String, Object>>> prereqsByTarget = new HashMap<>();
        for (var e : rawPrereqs) {
            String fromKey = String.valueOf(e.getOrDefault("fromSkillKey", e.getOrDefault("from", ""))).trim();
            String toKey = String.valueOf(e.getOrDefault("toSkillKey", e.getOrDefault("to", ""))).trim();
            if (fromKey.isEmpty() || toKey.isEmpty() || fromKey.equals(toKey)) continue;
            double minMastery = e.get("minMastery") instanceof Number n ? n.doubleValue() : 0.65;
            prereqsByTarget.computeIfAbsent(toKey, k -> new ArrayList<>())
                    .add(Map.of("fromSkillKey", fromKey, "minMastery", minMastery));
        }

        // Create fine-grained Q-Matrix skills, units, and queued lessons idempotently
        Integer existingUnits = jdbc.sql("SELECT COUNT(*) FROM core.units WHERE course_id = :cid")
                .param("cid", cid).query(Integer.class).single();
        int totalLessons = 0;
        if (existingUnits == null || existingUnits == 0) {
            Map<String, UUID> skillIdsByKey = new LinkedHashMap<>();
            List<Map<String, Object>> transferCandidates = new ArrayList<>();
            int conceptOrder = 0;
            for (var c : rawConcepts) {
                String skey = c.get("skillKey") == null ? "" : String.valueOf(c.get("skillKey")).trim();
                String sTitle = c.get("title") == null ? skey : String.valueOf(c.get("title")).trim();
                if (skey.isEmpty() || sTitle.isEmpty() || skillIdsByKey.containsKey(skey)) continue;
                String sDesc = c.get("description") == null ? sTitle : String.valueOf(c.get("description")).trim();
                String bloom = c.get("bloomLevel") == null ? "understand" : String.valueOf(c.get("bloomLevel")).trim().toLowerCase();
                if (!List.of("remember", "understand", "apply", "analyze").contains(bloom)) {
                    bloom = "understand";
                }
                UUID skillId = UUID.randomUUID();
                jdbc.sql("""
                        INSERT INTO core.skills (
                            id, course_id, skill_key, title, bloom_level, outcome, description, order_index, prerequisites_json
                        ) VALUES (
                            :sid, :cid, :key, :title, :bloom, :outcome, :descr, :ord, CAST(:prereq AS jsonb)
                        )
                        ON CONFLICT (course_id, skill_key) DO NOTHING
                        """)
                        .param("sid", skillId)
                        .param("cid", cid)
                        .param("key", skey)
                        .param("title", sTitle)
                        .param("bloom", bloom)
                        .param("outcome", sTitle)
                        .param("descr", sDesc)
                        .param("ord", conceptOrder++)
                        .param("prereq", json.toJson(prereqsByTarget.getOrDefault(skey, List.of())))
                        .update();
                UUID resolvedSid = jdbc.sql("SELECT id FROM core.skills WHERE course_id = :cid AND skill_key = :key")
                        .param("cid", cid).param("key", skey).query(UUID.class).single();
                skillIdsByKey.put(skey, resolvedSid);
                transferCandidates.add(Map.of(
                        "skillId", IdCodec.format("skl", resolvedSid),
                        "skillKey", skey,
                        "title", sTitle,
                        "description", sDesc,
                        "bloomLevel", bloom,
                        "proficiency", 0.40,
                        "stability", 1.0
                ));
            }

            int globalLessonIdx = 0;
            for (int uIdx = 0; uIdx < units.size(); uIdx++) {
                Map<String, Object> u = units.get(uIdx);
                UUID unitId = UUID.randomUUID();
                jdbc.sql("""
                        INSERT INTO core.units (id, course_id, order_index, title, blurb)
                        VALUES (:id, :cid, :idx, :title, :blurb)
                        """)
                        .param("id", unitId)
                        .param("cid", cid)
                        .param("idx", uIdx)
                        .param("title", String.valueOf(u.getOrDefault("title", "Unit " + (uIdx + 1))))
                        .param("blurb", String.valueOf(u.getOrDefault("blurb", "")))
                        .update();

                @SuppressWarnings("unchecked")
                List<String> lessonTitles = (List<String>) u.getOrDefault("lessonTitles", List.of());
                @SuppressWarnings("unchecked")
                List<List<String>> lessonConceptKeys = u.get("lessonConceptKeys") instanceof List<?> lck
                        ? (List<List<String>>) lck : List.of();
                for (int lIdx = 0; lIdx < lessonTitles.size(); lIdx++) {
                    UUID lessonId = UUID.randomUUID();
                    String lTitle = lessonTitles.get(lIdx);
                    jdbc.sql("""
                            INSERT INTO core.lessons (id, course_id, unit_id, order_index, title, status, content_version)
                            VALUES (:id, :cid, :uid, :idx, :title, 'queued', 1)
                            """)
                            .param("id", lessonId)
                            .param("cid", cid)
                            .param("uid", unitId)
                            .param("idx", lIdx)
                            .param("title", lTitle)
                            .update();

                    List<String> mappedKeys = (lIdx < lessonConceptKeys.size() && lessonConceptKeys.get(lIdx) != null)
                            ? lessonConceptKeys.get(lIdx)
                            : List.of();
                    int linkedCount = 0;
                    for (String skey : mappedKeys) {
                        UUID resolvedSid = skillIdsByKey.get(skey);
                        if (resolvedSid != null) {
                            jdbc.sql("""
                                    INSERT INTO core.lesson_skills (lesson_id, skill_id)
                                    VALUES (:lid, :sid)
                                    ON CONFLICT DO NOTHING
                                    """)
                                    .param("lid", lessonId)
                                    .param("sid", resolvedSid)
                                    .update();
                            linkedCount++;
                        }
                    }

                    if (linkedCount == 0) {
                        // Fallback 1-to-1 skill per lesson when proposal predates Q-Matrix concepts
                        String fallbackKey = "skill_" + globalLessonIdx;
                        UUID fallbackSid = UUID.randomUUID();
                        jdbc.sql("""
                                INSERT INTO core.skills (id, course_id, skill_key, title, bloom_level, outcome, description, order_index)
                                VALUES (:sid, :cid, :key, :title, 'apply', :outcome, :descr, :ord)
                                ON CONFLICT (course_id, skill_key) DO NOTHING
                                """)
                                .param("sid", fallbackSid)
                                .param("cid", cid)
                                .param("key", fallbackKey)
                                .param("title", lTitle)
                                .param("outcome", lTitle)
                                .param("descr", lTitle)
                                .param("ord", conceptOrder++)
                                .update();
                        UUID resolvedFallbackSid = jdbc.sql("SELECT id FROM core.skills WHERE course_id = :cid AND skill_key = :key")
                                .param("cid", cid).param("key", fallbackKey).query(UUID.class).single();
                        skillIdsByKey.put(fallbackKey, resolvedFallbackSid);
                        transferCandidates.add(Map.of(
                                "skillId", IdCodec.format("skl", resolvedFallbackSid),
                                "skillKey", fallbackKey,
                                "title", lTitle,
                                "description", lTitle,
                                "bloomLevel", "apply",
                                "proficiency", 0.40,
                                "stability", 1.0
                        ));
                        jdbc.sql("""
                                INSERT INTO core.lesson_skills (lesson_id, skill_id)
                                VALUES (:lid, :sid)
                                ON CONFLICT DO NOTHING
                                """)
                                .param("lid", lessonId)
                                .param("sid", resolvedFallbackSid)
                                .update();
                    }
                    globalLessonIdx++;
                    totalLessons++;
                }
            }

            // Cross-Course Prior Transfer via ai-engine pgvector concept vectors (cosine >= 0.82)
            if (!transferCandidates.isEmpty()) {
                var matches = aiEngine.indexAndMatchConcepts(
                        IdCodec.format("usr", principal.userId()),
                        IdCodec.format("crs", cid),
                        String.valueOf(courseRow.get("title")),
                        transferCandidates,
                        0.82,
                        null
                );
                for (var match : matches) {
                    String skey = String.valueOf(match.getOrDefault("skillKey", ""));
                    UUID targetSkillId = skillIdsByKey.get(skey);
                    String matchedRaw = String.valueOf(match.getOrDefault("matchedSkillId", ""));
                    if (targetSkillId == null || matchedRaw.isBlank()) continue;
                    UUID sourceSkillId;
                    try {
                        sourceSkillId = matchedRaw.startsWith("skl_")
                                ? IdCodec.parse(matchedRaw, "skl")
                                : UUID.fromString(matchedRaw);
                    } catch (IllegalArgumentException ex) {
                        continue;
                    }
                    // Verify user owns source skill in core DB
                    Integer ownsSource = jdbc.sql("""
                            SELECT COUNT(*) FROM core.skills s
                            JOIN core.courses c ON c.id = s.course_id
                            WHERE s.id = :sid AND c.user_id = :uid
                            """)
                            .param("sid", sourceSkillId).param("uid", principal.userId()).query(Integer.class).single();
                    if (ownsSource == null || ownsSource == 0) continue;

                    double sim = match.get("similarity") instanceof Number n ? n.doubleValue() : 0.82;
                    double srcProf = match.get("transferredProficiency") instanceof Number n ? n.doubleValue() : 0.70;
                    double srcStab = match.get("transferredStability") instanceof Number n ? n.doubleValue() : 2.0;

                    jdbc.sql("""
                            UPDATE core.skills
                            SET transferred_from_skill_id = :srcId, transfer_similarity = :sim
                            WHERE id = :tid
                            """)
                            .param("srcId", sourceSkillId)
                            .param("sim", sim)
                            .param("tid", targetSkillId)
                            .update();

                    BayesianMasteryService.Prior transferPrior = BayesianMasteryService.initialPrior(learnerLevel, sim, srcProf);
                    double initP = transferPrior.alpha() / (transferPrior.alpha() + transferPrior.beta());
                    jdbc.sql("""
                            INSERT INTO core.skill_mastery (
                                id, user_id, course_id, skill_id, mastery_score, alpha, beta, effective_evidence,
                                stability, difficulty, olm_state, method, attempts, correct, total, pass_threshold
                            ) VALUES (
                                :smid, :uid, :cid, :sid, :m, :alpha, :beta, :ev, :stab, 5.0, 'rusty', 'cross_course_transfer', 0, 0, 0, 0.7
                            )
                            ON CONFLICT (user_id, skill_id) DO NOTHING
                            """)
                            .param("smid", UUID.randomUUID())
                            .param("uid", principal.userId())
                            .param("cid", cid)
                            .param("sid", targetSkillId)
                            .param("m", initP)
                            .param("alpha", transferPrior.alpha())
                            .param("beta", transferPrior.beta())
                            .param("ev", 3.0 * sim)
                            .param("stab", Math.max(1.0, srcStab * sim))
                            .update();
                }
            }
        } else {
            totalLessons = jdbc.sql("SELECT COUNT(*) FROM core.lessons WHERE course_id = :cid")
                    .param("cid", cid).query(Integer.class).single();
        }

        UUID jobId = UUID.randomUUID();
        String idempKey = "gen_" + cid + "_" + jobId;
        jdbc.sql("""
                INSERT INTO core.generation_jobs (
                    id, course_id, idempotency_key, status, stage, lessons_done, lessons_total, attempts, dispatched
                ) VALUES (
                    :jid, :cid, :idem, 'queued', 'lessons', 0, :total, 1, TRUE
                )
                """)
                .param("jid", jobId)
                .param("cid", cid)
                .param("idem", idempKey)
                .param("total", totalLessons)
                .update();

        jdbc.sql("UPDATE core.courses SET status = 'generating', updated_at = now() WHERE id = :cid")
                .param("cid", cid)
                .update();

        // Collect ordered lesson IDs for Phase 3 Lesson-1-First progressive callbacks
        List<String> orderedLessonIds = jdbc.sql("""
                SELECT l.id FROM core.lessons l
                JOIN core.units u ON u.id = l.unit_id
                WHERE l.course_id = :cid
                ORDER BY u.order_index ASC, l.order_index ASC
                """)
                .param("cid", cid)
                .query(UUID.class)
                .list()
                .stream()
                .map(id -> IdCodec.format("lsn", id))
                .toList();

        // Attach user's Phase 7 onboardingProfile as default pedagogy context when available
        var onboardingStrOpt = jdbc.sql("SELECT onboarding_profile::text FROM core.users WHERE id = :uid")
                .param("uid", principal.userId())
                .query(String.class)
                .optional();
        Map<String, Object> sourceCtx = loadCourseSourceContext(cid);
        Map<String, Object> jobPayload = new LinkedHashMap<>();
        jobPayload.put("topic", courseRow.get("topic"));
        jobPayload.put("language", courseRow.get("language"));
        jobPayload.put("learnerProfile", payload.getOrDefault("learnerProfile", Map.of("currentLevel", "beginner")));
        jobPayload.put("units", units);
        jobPayload.put("concepts", payload.getOrDefault("concepts", List.of()));
        jobPayload.put("lessonIds", orderedLessonIds);
        jobPayload.put("contentVersion", 1);
        jobPayload.put("reelEnabled", props.reelEnabled());
        if (!((List<?>) sourceCtx.get("sourceIds")).isEmpty()) {
            jobPayload.put("sourceIds", sourceCtx.get("sourceIds"));
        }
        if (sourceCtx.get("sourceBrief") != null) {
            jobPayload.put("sourceBrief", sourceCtx.get("sourceBrief"));
        }
        if (!((List<?>) sourceCtx.get("sourceLanguages")).isEmpty()) {
            jobPayload.put("sourceLanguages", sourceCtx.get("sourceLanguages"));
        }
        if (onboardingStrOpt.isPresent() && onboardingStrOpt.get() != null) {
            jobPayload.put("onboardingProfile", json.fromJson(onboardingStrOpt.get(), new TypeReference<Map<String, Object>>() {}));
        }
        Map<String, Object> memorySlice = learnerMemory.loadPromptMemorySlice(principal.userId(), cid);
        if (!((List<?>) memorySlice.getOrDefault("notes", List.of())).isEmpty()
                || !String.valueOf(memorySlice.getOrDefault("summary", "")).isBlank()) {
            jobPayload.put("learnerMemory", memorySlice);
        }

        // Dispatch async generation job to Redis Stream `queue:ai:llm` for `ai-worker-llm`
        Map<String, Object> streamMsg = new LinkedHashMap<>();
        streamMsg.put("jobId", IdCodec.format("job", jobId));
        streamMsg.put("idempotencyKey", idempKey);
        streamMsg.put("jobType", "generate_course");
        streamMsg.put("ownerId", IdCodec.format("usr", principal.userId()));
        streamMsg.put("courseId", IdCodec.format("crs", cid));
        streamMsg.put("correlationId", "cor_" + jobId.toString().replace("-", "").substring(0, 16));
        streamMsg.put("attempt", 1);
        streamMsg.put("payload", jobPayload);
        aiEngine.enqueueLlmJob(streamMsg);

        return Map.of(
                "courseId", IdCodec.format("crs", cid),
                "jobId", IdCodec.format("job", jobId),
                "status", "generating"
        );
    }

    @GetMapping("/{courseId}/generation")
    public Map<String, Object> getGenerationStatus(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId
    ) {
        UUID cid = IdCodec.parse(courseId, "crs");
        loadOwnedCourse(principal.userId(), cid);
        return jdbc.sql("""
                SELECT id, status, stage, lessons_done, lessons_total, error_json, attempts,
                       dispatched, last_error_code, llm_calls, prompt_tokens, completion_tokens,
                       cost_estimate_usd, cost_known
                FROM core.generation_jobs
                WHERE course_id = :cid
                ORDER BY created_at DESC
                LIMIT 1
                """)
                .param("cid", cid)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("jobId", IdCodec.format("job", rs.getObject("id", UUID.class)));
                    m.put("status", rs.getString("status"));
                    m.put("stage", rs.getString("stage"));
                    m.put("lessonsDone", rs.getInt("lessons_done"));
                    m.put("lessonsTotal", rs.getObject("lessons_total"));
                    String errJson = rs.getString("error_json");
                    m.put("error", errJson == null ? null : json.fromJson(errJson, new TypeReference<Map<String, Object>>() {}));
                    m.put("attempts", rs.getInt("attempts"));
                    m.put("dispatched", rs.getBoolean("dispatched"));
                    m.put("lastErrorCode", rs.getString("last_error_code"));
                    m.put("llmCalls", rs.getInt("llm_calls"));
                    m.put("promptTokens", rs.getObject("prompt_tokens"));
                    m.put("completionTokens", rs.getObject("completion_tokens"));
                    m.put("costEstimateUsd", rs.getObject("cost_estimate_usd"));
                    m.put("costKnown", rs.getBoolean("cost_known"));
                    return m;
                })
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "JOB_NOT_FOUND", "Chưa có tác vụ sinh khóa học."));
    }

    @PostMapping("/{courseId}/retry")
    @Transactional
    public Map<String, Object> retryCourse(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId,
            HttpServletRequest request
    ) {
        return approveCourse(principal, courseId, request);
    }

    @GetMapping("/{courseId}/glossary")
    public Map<String, Object> getCourseGlossary(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId,
            @RequestParam(required = false) String lessonId
    ) {
        UUID cid = IdCodec.parse(courseId, "crs");
        loadOwnedCourse(principal.userId(), cid);
        UUID lessonFilter = (lessonId != null && !lessonId.isBlank()) ? IdCodec.parse(lessonId, "lsn") : null;

        String sql = lessonFilter == null
                ? """
                  SELECT g.id, g.term_key, g.term, g.definition, g.example, g.lesson_id, l.title AS lesson_title
                  FROM core.course_glossary_terms g
                  LEFT JOIN core.lessons l ON l.id = g.lesson_id
                  WHERE g.course_id = :cid
                  ORDER BY g.term ASC
                  """
                : """
                  SELECT g.id, g.term_key, g.term, g.definition, g.example, g.lesson_id, l.title AS lesson_title
                  FROM core.course_glossary_terms g
                  LEFT JOIN core.lessons l ON l.id = g.lesson_id
                  WHERE g.course_id = :cid AND g.lesson_id = :lid
                  ORDER BY g.term ASC
                  """;

        var stmt = jdbc.sql(sql).param("cid", cid);
        if (lessonFilter != null) {
            stmt = stmt.param("lid", lessonFilter);
        }
        List<Map<String, Object>> items = stmt.query((rs, rowNum) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", IdCodec.format("gls", rs.getObject("id", UUID.class)));
            m.put("termKey", rs.getString("term_key"));
            m.put("term", rs.getString("term"));
            m.put("definition", rs.getString("definition"));
            m.put("example", rs.getString("example"));
            UUID lid = rs.getObject("lesson_id", UUID.class);
            m.put("lessonId", IdCodec.format("lsn", lid));
            m.put("lessonTitle", rs.getString("lesson_title"));
            return m;
        }).list();

        return Map.of("courseId", IdCodec.format("crs", cid), "total", items.size(), "items", items);
    }

    /**
     * Phase 11D On-Demand 3-Minute Remedial Lesson generator targeting unresolved mistakes / weak concepts in a unit.
     */
    @PostMapping("/{courseId}/units/{unitId}/remedial")
    @Transactional
    public Map<String, Object> generateRemedialLesson(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId,
            @PathVariable String unitId,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        rateLimiter.check(request, "course_remedial", 20, 60);

        UUID cid = IdCodec.parse(courseId, "crs");
        UUID uid = principal.userId();
        UUID targetUnitId = IdCodec.parse(unitId, "unit");

        var unitRow = jdbc.sql("""
                SELECT u.id, u.title AS unit_title, c.topic, c.language
                FROM core.units u
                JOIN core.courses c ON c.id = u.course_id
                WHERE u.id = :unitId AND u.course_id = :cid AND c.user_id = :uid
                """)
                .param("unitId", targetUnitId).param("cid", cid).param("uid", uid)
                .query((rs, rowNum) -> Map.of(
                        "unitTitle", rs.getString("unit_title"),
                        "topic", rs.getString("topic"),
                        "language", rs.getString("language")
                ))
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "UNIT_NOT_FOUND", "Không tìm thấy chương học."));

        // Reuse any active remedial lesson already generating for this unit
        var activeOpt = jdbc.sql("""
                SELECT id, title, status
                FROM core.lessons
                WHERE course_id = :cid AND unit_id = :unitId AND kind = 'remedial' AND status IN ('queued', 'generating')
                ORDER BY created_at DESC
                LIMIT 1
                """)
                .param("cid", cid).param("unitId", targetUnitId)
                .query((rs, rowNum) -> Map.<String, Object>of(
                        "lessonId", IdCodec.format("lsn", rs.getObject("id", UUID.class)),
                        "jobId", "",
                        "title", rs.getString("title"),
                        "status", rs.getString("status"),
                        "reused", true
                ))
                .optional();
        if (activeOpt.isPresent()) {
            return activeOpt.get();
        }

        List<Map<String, Object>> weakConcepts = jdbc.sql("""
                SELECT DISTINCT s.id, s.skill_key, s.title, COALESCE(sm.mastery_score, 0.4) AS effective_mastery
                FROM core.skills s
                LEFT JOIN core.skill_mastery sm ON sm.skill_id = s.id AND sm.user_id = :uid
                WHERE s.course_id = :cid AND COALESCE(sm.mastery_score, 0.4) < 0.70
                ORDER BY effective_mastery ASC
                LIMIT 3
                """)
                .param("uid", uid).param("cid", cid)
                .query((rs, rowNum) -> Map.<String, Object>of(
                        "id", rs.getObject("id", UUID.class),
                        "skillKey", rs.getString("skill_key"),
                        "title", rs.getString("title"),
                        "effectiveMastery", Math.round(rs.getDouble("effective_mastery") * 1000.0) / 1000.0
                ))
                .list();

        String language = unitRow.get("language");
        String unitTitle = unitRow.get("unitTitle");
        String focusTitle = !weakConcepts.isEmpty()
                ? String.valueOf(weakConcepts.get(0).get("title"))
                : unitTitle;
        String remedialTitle = "en".equals(language)
                ? "3-Min Boost: " + focusTitle
                : "Củng cố 3 phút: " + focusTitle;
        if (remedialTitle.length() > 180) {
            remedialTitle = remedialTitle.substring(0, 180);
        }

        Integer maxOrd = jdbc.sql("SELECT COALESCE(MAX(order_index), 0) FROM core.lessons WHERE unit_id = :unitId")
                .param("unitId", targetUnitId).query(Integer.class).single();
        int nextOrd = (maxOrd == null ? 0 : maxOrd) + 1;

        UUID remedialId = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO core.lessons (
                    id, course_id, unit_id, order_index, title, status, content_version, estimated_minutes, kind
                ) VALUES (
                    :lid, :cid, :unitId, :ord, :title, 'queued', 1, 3, 'remedial'
                )
                """)
                .param("lid", remedialId)
                .param("cid", cid)
                .param("unitId", targetUnitId)
                .param("ord", nextOrd)
                .param("title", remedialTitle)
                .update();

        for (var wc : weakConcepts) {
            jdbc.sql("INSERT INTO core.lesson_skills (lesson_id, skill_id) VALUES (:lid, :sid) ON CONFLICT DO NOTHING")
                    .param("lid", remedialId)
                    .param("sid", (UUID) wc.get("id"))
                    .update();
        }

        UUID jobId = UUID.randomUUID();
        String idempKey = "rem_" + cid + "_" + jobId;
        jdbc.sql("""
                INSERT INTO core.generation_jobs (
                    id, course_id, idempotency_key, status, stage, lessons_done, lessons_total, attempts, dispatched
                ) VALUES (
                    :jid, :cid, :idem, 'queued', 'remedial', 0, 1, 1, TRUE
                )
                """)
                .param("jid", jobId).param("cid", cid).param("idem", idempKey).update();

        List<Map<String, Object>> cleanWeak = weakConcepts.stream()
                .map(wc -> Map.<String, Object>of(
                        "skillKey", wc.get("skillKey"),
                        "title", wc.get("title"),
                        "effectiveMastery", wc.get("effectiveMastery")
                ))
                .toList();

        Map<String, Object> jobPayload = new LinkedHashMap<>();
        jobPayload.put("topic", unitRow.get("topic"));
        jobPayload.put("language", language);
        jobPayload.put("learnerProfile", Map.of("currentLevel", "remedial", "_remedialMode", true));
        jobPayload.put("units", List.of(Map.of("title", unitTitle, "lessonTitles", List.of(remedialTitle))));
        jobPayload.put("lessonIds", List.of(IdCodec.format("lsn", remedialId)));
        jobPayload.put("contentVersion", 1);
        jobPayload.put("reelEnabled", false);
        if (!cleanWeak.isEmpty()) {
            jobPayload.put("weakConcepts", cleanWeak);
        }
        Map<String, Object> memorySlice = learnerMemory.loadPromptMemorySlice(uid, cid);
        if (!((List<?>) memorySlice.getOrDefault("notes", List.of())).isEmpty()
                || !String.valueOf(memorySlice.getOrDefault("summary", "")).isBlank()) {
            jobPayload.put("learnerMemory", memorySlice);
        }

        aiEngine.enqueueLlmJob(Map.of(
                "jobId", IdCodec.format("job", jobId),
                "idempotencyKey", idempKey,
                "jobType", "generate_remedial",
                "ownerId", IdCodec.format("usr", uid),
                "courseId", IdCodec.format("crs", cid),
                "correlationId", "cor_" + jobId.toString().replace("-", "").substring(0, 16),
                "attempt", 1,
                "payload", jobPayload
        ));

        return Map.of(
                "lessonId", IdCodec.format("lsn", remedialId),
                "jobId", IdCodec.format("job", jobId),
                "title", remedialTitle,
                "status", "queued",
                "reused", false
        );
    }

    private void createInitialProposalIfAbsent(
            UUID courseId,
            String topic,
            String language,
            List<String> questions,
            List<String> answers
    ) {
        Integer count = jdbc.sql("SELECT COUNT(*) FROM core.course_proposals WHERE course_id = :cid")
                .param("cid", courseId).query(Integer.class).single();
        if (count != null && count > 0) return;

        List<Map<String, String>> qa = new ArrayList<>();
        for (int i = 0; i < questions.size(); i++) {
            qa.add(Map.of("question", questions.get(i), "answer", i < answers.size() ? answers.get(i) : ""));
        }
        Map<String, Object> rawProfile = aiEngine.evaluateInterview(IdCodec.format("crs", courseId), topic, language, qa, null);

        // Normalize depth to frontend display enum (broad|balanced|deep)
        Map<String, Object> profile = new LinkedHashMap<>(rawProfile);
        String rawDepth = String.valueOf(profile.getOrDefault("depth", "practical"));
        String normalizedDepth = switch (rawDepth) {
            case "overview", "broad" -> "broad";
            case "deep" -> "deep";
            default -> "balanced";
        };
        profile.put("depth", normalizedDepth);
        profile.putIfAbsent("warnings", List.of());
        profile.putIfAbsent("goal", answers.size() > 1 ? answers.get(1) : topic);

        boolean en = "en".equals(language);
        Map<String, Object> sourceCtx = loadCourseSourceContext(courseId);
        @SuppressWarnings("unchecked")
        Map<String, Object> primarySourceBrief = (Map<String, Object>) sourceCtx.get("sourceBrief");

        List<Map<String, Object>> units = null;
        List<String> proposalOutcomes = null;
        String proposalName = topic;
        String proposalObjective = en
                ? "Build a solid practical foundation in " + topic + "."
                : "Xây dựng nền tảng vững chắc và thực hành hiệu quả với " + topic + ".";

        Map<String, Object> planned = aiEngine.generateProposal(
                IdCodec.format("crs", courseId), topic, language, profile, primarySourceBrief, null);
        if (planned != null) {
            List<Map<String, Object>> normalizedUnits = normalizePlannerUnits(planned);
            if (!normalizedUnits.isEmpty()) {
                units = normalizedUnits;
                if (planned.get("name") != null && !String.valueOf(planned.get("name")).isBlank()) {
                    proposalName = String.valueOf(planned.get("name"));
                } else if (planned.get("title") != null && !String.valueOf(planned.get("title")).isBlank()) {
                    proposalName = String.valueOf(planned.get("title"));
                }
                if (planned.get("objective") != null && !String.valueOf(planned.get("objective")).isBlank()) {
                    proposalObjective = String.valueOf(planned.get("objective"));
                } else if (planned.get("summary") != null && !String.valueOf(planned.get("summary")).isBlank()) {
                    proposalObjective = String.valueOf(planned.get("summary"));
                }
                if (planned.get("outcomes") instanceof List<?> rawOutcomes) {
                    List<String> cleanedOutcomes = new ArrayList<>();
                    for (Object o : rawOutcomes) {
                        if (o != null && !String.valueOf(o).isBlank()) {
                            cleanedOutcomes.add(String.valueOf(o).trim());
                        }
                    }
                    if (!cleanedOutcomes.isEmpty()) {
                        proposalOutcomes = cleanedOutcomes;
                    }
                }
            }
        }

        if (units == null) {
            units = List.of(
                    Map.of(
                            "title", en ? "Foundations" : "Nền tảng",
                            "blurb", en ? "Core concepts and mental models for " + topic + "." : "Khái niệm cốt lõi cho " + topic + ".",
                            "lessonTitles", List.of(
                                    en ? "What is " + topic + "?" : topic + " là gì?",
                                    en ? "Setting up for " + topic : "Thiết lập ban đầu với " + topic
                            )
                    ),
                    Map.of(
                            "title", en ? "Practice" : "Thực hành",
                            "blurb", en ? "Hands-on exercises and pitfalls in " + topic + "." : "Bài tập áp dụng và lỗi thường gặp với " + topic + ".",
                            "lessonTitles", List.of(
                                    en ? "First exercise with " + topic : "Bài tập đầu tiên với " + topic,
                                    en ? "Common pitfalls when learning " + topic : "Lỗi thường gặp khi học " + topic
                            )
                    )
            );
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", proposalName);
        payload.put("objective", proposalObjective);
        payload.put("outcomes", proposalOutcomes != null
                ? proposalOutcomes
                : (en
                        ? List.of("Explain core concepts of " + topic, "Apply " + topic + " to structured exercises")
                        : List.of("Hiểu rõ khái niệm cốt lõi của " + topic, "Áp dụng " + topic + " vào bài tập thực tế")));
        payload.put("units", units);
        if (planned != null && planned.get("concepts") instanceof List<?> cList && !cList.isEmpty()) {
            payload.put("concepts", cList);
        }
        if (planned != null && planned.get("prerequisites") instanceof List<?> pList) {
            payload.put("prerequisites", pList);
        }
        payload.put("learnerProfile", profile);

        jdbc.sql("""
                INSERT INTO core.course_proposals (id, course_id, version, approved, payload)
                VALUES (:id, :cid, 1, FALSE, CAST(:payload AS jsonb))
                """)
                .param("id", UUID.randomUUID())
                .param("cid", courseId)
                .param("payload", json.toJson(payload))
                .update();

        jdbc.sql("UPDATE core.courses SET status = 'proposal_ready', updated_at = now() WHERE id = :cid")
                .param("cid", courseId)
                .update();
    }

    private Map<String, Object> loadLatestProposal(UUID courseId) {
        return jdbc.sql("""
                SELECT version, approved, payload
                FROM core.course_proposals
                WHERE course_id = :cid
                ORDER BY version DESC
                LIMIT 1
                """)
                .param("cid", courseId)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("version", rs.getInt("version"));
                    m.put("approved", rs.getBoolean("approved"));
                    m.put("payload", json.fromJson(rs.getString("payload"), new TypeReference<Map<String, Object>>() {}));
                    return m;
                })
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PROPOSAL_NOT_FOUND", "Chưa có đề xuất khóa học."));
    }

    private Map<String, Object> loadOwnedCourse(UUID userId, UUID courseId) {
        return jdbc.sql("""
                SELECT id, topic, language, status, created_at, updated_at
                FROM core.courses
                WHERE id = :cid AND user_id = :uid
                """)
                .param("cid", courseId)
                .param("uid", userId)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", IdCodec.format("crs", rs.getObject("id", UUID.class)));
                    m.put("topic", rs.getString("topic"));
                    m.put("language", rs.getString("language"));
                    m.put("status", rs.getString("status"));
                    return m;
                })
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "COURSE_NOT_FOUND", "Không tìm thấy khóa học."));
    }

    private void populateCourseProgressSummary(UUID userId, UUID courseId, Map<String, Object> out) {
        List<Map<String, Object>> lessons = jdbc.sql("""
                SELECT l.id, l.title, l.status,
                       EXISTS(
                           SELECT 1 FROM core.lesson_attempts la
                           WHERE la.lesson_id = l.id AND la.user_id = :uid
                             AND la.content_version = l.content_version AND la.completed = TRUE
                       ) AS completed
                FROM core.lessons l
                JOIN core.units u ON u.id = l.unit_id
                WHERE l.course_id = :cid
                ORDER BY u.order_index ASC, l.order_index ASC
                """)
                .param("cid", courseId)
                .param("uid", userId)
                .query((rs, rowNum) -> Map.<String, Object>of(
                        "id", IdCodec.format("lsn", rs.getObject("id", UUID.class)),
                        "title", rs.getString("title"),
                        "status", rs.getString("status"),
                        "completed", rs.getBoolean("completed")
                ))
                .list();

        int total = lessons.size();
        int completed = 0;
        String resumeId = null;
        String resumeTitle = null;
        String lastCompletedTitle = null;
        for (Map<String, Object> l : lessons) {
            if (Boolean.TRUE.equals(l.get("completed"))) {
                completed++;
                lastCompletedTitle = String.valueOf(l.get("title"));
            } else if (resumeId == null && "ready".equals(l.get("status"))) {
                resumeId = String.valueOf(l.get("id"));
                resumeTitle = String.valueOf(l.get("title"));
            }
        }
        int percent = total == 0 ? 0 : (int) Math.round((completed * 100.0) / total);
        out.put("progress", Map.of("completed", completed, "total", total, "percent", percent));
        out.put("resumeLessonId", resumeId);
        out.put("resumeLessonTitle", resumeTitle);
        out.put("lastCompletedLessonTitle", lastCompletedTitle);
    }

    private List<String> sanitizeSelectedSectionAnchors(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> cleaned = new ArrayList<>();
        for (String item : raw) {
            if (item == null) continue;
            String trimmed = item.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.length() > 120) {
                trimmed = trimmed.substring(0, 120);
            }
            if (!cleaned.contains(trimmed)) {
                cleaned.add(trimmed);
            }
            if (cleaned.size() >= 60) break;
        }
        return cleaned;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> scopeBriefToSelectedSections(Map<String, Object> brief, List<String> selectedAnchors) {
        if (brief == null || selectedAnchors == null || selectedAnchors.isEmpty()) {
            return brief;
        }
        Map<String, Object> scoped = new LinkedHashMap<>(brief);
        Object rawSections = brief.get("sections");
        if (rawSections instanceof List<?> secList && !secList.isEmpty()) {
            java.util.Set<String> allowed = new java.util.LinkedHashSet<>(selectedAnchors);
            List<Object> filtered = new ArrayList<>();
            for (Object item : secList) {
                if (item instanceof Map<?, ?> secMap) {
                    Object anchorObj = secMap.get("anchor");
                    String anchor = anchorObj == null ? "" : String.valueOf(anchorObj).trim();
                    if (!anchor.isEmpty() && allowed.contains(anchor)) {
                        filtered.add(secMap);
                    }
                }
            }
            if (!filtered.isEmpty()) {
                scoped.put("sections", filtered);
                scoped.put("selectedSectionAnchors", selectedAnchors);
            }
        }
        return scoped;
    }

    private Map<String, Object> loadCourseSourceContext(UUID courseId) {
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT s.id, s.language, s.brief::text AS brief_text, cs.selected_section_anchors::text AS anchors_text
                FROM core.course_sources cs
                JOIN core.sources s ON s.id = cs.source_id
                WHERE cs.course_id = :cid
                ORDER BY CASE WHEN cs.role = 'primary' THEN 0 ELSE 1 END ASC, cs.linked_at ASC
                LIMIT 3
                """)
                .param("cid", courseId)
                .query((rs, rowNum) -> {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("id", IdCodec.format("src", rs.getObject("id", UUID.class)));
                    r.put("language", rs.getString("language"));
                    r.put("briefText", rs.getString("brief_text"));
                    r.put("anchorsText", rs.getString("anchors_text"));
                    return r;
                })
                .list();

        List<String> sourceIds = new ArrayList<>();
        List<String> sourceLanguages = new ArrayList<>();
        Map<String, Object> primaryBrief = null;
        for (Map<String, Object> row : rows) {
            sourceIds.add(String.valueOf(row.get("id")));
            String lang = row.get("language") == null ? null : String.valueOf(row.get("language")).trim();
            if (lang != null && !lang.isEmpty() && !sourceLanguages.contains(lang)) {
                sourceLanguages.add(lang);
            }
            if (primaryBrief == null && row.get("briefText") != null) {
                Map<String, Object> parsed = json.fromJson(String.valueOf(row.get("briefText")), new TypeReference<Map<String, Object>>() {});
                List<String> anchors = List.of();
                if (row.get("anchorsText") != null) {
                    anchors = sanitizeSelectedSectionAnchors(
                            json.fromJson(String.valueOf(row.get("anchorsText")), new TypeReference<List<String>>() {})
                    );
                }
                primaryBrief = scopeBriefToSelectedSections(parsed, anchors);
            }
        }
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("sourceIds", sourceIds);
        ctx.put("sourceBrief", primaryBrief);
        ctx.put("sourceLanguages", sourceLanguages);
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> normalizePlannerUnits(Map<String, Object> planned) {
        Object rawUnitsObj = planned.get("units");
        if (!(rawUnitsObj instanceof List<?> rawUnits)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        int uIdx = 0;
        for (Object item : rawUnits) {
            if (!(item instanceof Map<?, ?> uMap)) continue;
            uIdx++;
            String uTitle = uMap.get("title") == null ? "Unit " + uIdx : String.valueOf(uMap.get("title")).trim();
            String blurb = uMap.get("blurb") != null
                    ? String.valueOf(uMap.get("blurb"))
                    : (uMap.get("objective") != null ? String.valueOf(uMap.get("objective")) : uTitle);
            List<String> lessonTitles = new ArrayList<>();
            List<List<String>> lessonConceptKeys = new ArrayList<>();
            if (uMap.get("lessons") instanceof List<?> lList && !lList.isEmpty()) {
                for (Object lo : lList) {
                    if (lo instanceof Map<?, ?> lm && lm.get("title") != null) {
                        String t = String.valueOf(lm.get("title")).trim();
                        if (!t.isEmpty()) {
                            lessonTitles.add(t);
                            List<String> ckeys = new ArrayList<>();
                            if (lm.get("conceptKeys") instanceof List<?> rawCk) {
                                for (Object cko : rawCk) {
                                    if (cko != null && !String.valueOf(cko).isBlank()) {
                                        ckeys.add(String.valueOf(cko).trim());
                                    }
                                }
                            }
                            lessonConceptKeys.add(ckeys);
                        }
                    } else if (lo != null && !String.valueOf(lo).isBlank()) {
                        lessonTitles.add(String.valueOf(lo).trim());
                        lessonConceptKeys.add(List.of());
                    }
                }
            } else if (uMap.get("lessonTitles") instanceof List<?> ltList) {
                for (Object lt : ltList) {
                    if (lt != null && !String.valueOf(lt).isBlank()) {
                        lessonTitles.add(String.valueOf(lt).trim());
                        lessonConceptKeys.add(List.of());
                    }
                }
            }
            if (!lessonTitles.isEmpty()) {
                Map<String, Object> u = new LinkedHashMap<>();
                u.put("title", uTitle);
                u.put("blurb", blurb);
                u.put("lessonTitles", lessonTitles);
                if (lessonConceptKeys.stream().anyMatch(l -> !l.isEmpty())) {
                    u.put("lessonConceptKeys", lessonConceptKeys);
                }
                out.add(u);
            }
        }
        return out;
    }
}
