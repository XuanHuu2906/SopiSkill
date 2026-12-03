package com.sopiskill.core.review;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sopiskill.core.common.ApiException;
import com.sopiskill.core.common.IdCodec;
import com.sopiskill.core.config.SopiProperties;
import com.sopiskill.core.gamification.GamificationService;
import com.sopiskill.core.internal.AiEngineClient;
import com.sopiskill.core.lesson.PublicBlockProjector;
import com.sopiskill.core.memory.LearnerMemoryService;
import com.sopiskill.core.security.AuthPrincipal;
import com.sopiskill.core.security.CsrfValidator;
import com.sopiskill.core.security.RateLimiterService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Learner profile, Beta-Binomial x FSRS-6 OLM mastery, soft prerequisite DAG learning path,
 * recommendation exposure logging, and FSRS-6 spaced repetition reviews (`/v1/reviews/*`).
 */
@RestController
public class LearnerController {

    private static final TypeReference<List<Map<String, Object>>> LIST_OF_MAPS = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final SopiProperties props;
    private final CsrfValidator csrf;
    private final RateLimiterService rateLimiter;
    private final GamificationService gamification;
    private final Fsrs6Scheduler fsrs;
    private final BayesianMasteryService bayesianMastery;
    private final PublicBlockProjector projector;
    private final ObjectMapper mapper;
    private final AiEngineClient aiEngine;
    private final TransactionTemplate txTemplate;
    private final LearnerMemoryService learnerMemory;

    public LearnerController(
            JdbcClient jdbc,
            SopiProperties props,
            CsrfValidator csrf,
            RateLimiterService rateLimiter,
            GamificationService gamification,
            Fsrs6Scheduler fsrs,
            BayesianMasteryService bayesianMastery,
            PublicBlockProjector projector,
            ObjectMapper mapper,
            AiEngineClient aiEngine,
            TransactionTemplate txTemplate,
            LearnerMemoryService learnerMemory
    ) {
        this.jdbc = jdbc;
        this.props = props;
        this.csrf = csrf;
        this.rateLimiter = rateLimiter;
        this.gamification = gamification;
        this.fsrs = fsrs;
        this.bayesianMastery = bayesianMastery;
        this.projector = projector;
        this.mapper = mapper;
        this.aiEngine = aiEngine;
        this.txTemplate = txTemplate;
        this.learnerMemory = learnerMemory;
    }

    public record ReviewGradeRequest(
            @NotNull @Min(1) @Max(4) Integer rating,
            @NotBlank String clientReviewId,
            Integer durationMs
    ) {}

    public record ReviewSubmitRequest(
            @NotNull Object answer,
            @NotBlank String clientReviewId,
            Integer durationMs,
            Boolean hintUsed,
            Integer blockIndex,
            Long epochDay
    ) {}

    public record RecommendationEventRequest(@NotBlank String recommendationToken) {}

    @GetMapping("/v1/courses/{courseId}/mastery")
    public Map<String, Object> courseMastery(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId
    ) {
        requireP50Enabled();
        UUID cid = IdCodec.parse(courseId, "crs");
        UUID uid = principal.userId();
        verifyOwnedCourse(uid, cid);

        Instant now = Instant.now();
        List<Map<String, Object>> items = jdbc.sql("""
                SELECT s.id, s.skill_key, s.title, s.bloom_level, s.order_index,
                       s.transferred_from_skill_id, s.transfer_similarity,
                       sc.topic AS transferred_from_course_title,
                       COALESCE(sm.mastery_score, 0.0) AS mastery_score,
                       COALESCE(sm.alpha, 1.0) AS alpha,
                       COALESCE(sm.beta, 1.5) AS beta,
                       COALESCE(sm.effective_evidence, 0.0) AS effective_evidence,
                       COALESCE(sm.stability, 1.0) AS stability,
                       COALESCE(sm.difficulty, 5.0) AS difficulty,
                       sm.last_review_at,
                       COALESCE(sm.olm_state, 'unseen') AS olm_state,
                       COALESCE(sm.method, 'beta_fsrs6') AS method,
                       COALESCE(sm.attempts, 0) AS attempts,
                       COALESCE(sm.correct, 0) AS correct,
                       COALESCE(sm.total, 0) AS total,
                       COALESCE(sm.pass_threshold, 0.7) AS pass_threshold,
                       sm.last_attempt_at,
                       (SELECT COUNT(*) FROM core.learner_mistakes lm
                        WHERE lm.user_id = :uid AND lm.skill_id = s.id AND lm.status = 'open') AS open_mistakes_count
                FROM core.skills s
                LEFT JOIN core.skills src ON src.id = s.transferred_from_skill_id
                LEFT JOIN core.courses sc ON sc.id = src.course_id
                LEFT JOIN core.skill_mastery sm ON sm.skill_id = s.id AND sm.user_id = :uid
                WHERE s.course_id = :cid
                ORDER BY s.order_index ASC, s.skill_key ASC
                """)
                .param("uid", uid)
                .param("cid", cid)
                .query((rs, rowNum) -> {
                    int attempts = rs.getInt("attempts");
                    double alpha = rs.getDouble("alpha");
                    double beta = rs.getDouble("beta");
                    double effectiveEvidence = rs.getDouble("effective_evidence");
                    double stability = rs.getDouble("stability");
                    double difficulty = rs.getDouble("difficulty");
                    var lrTs = rs.getTimestamp("last_review_at");
                    Instant lastReviewAt = lrTs == null ? null : lrTs.toInstant();
                    int openMistakes = rs.getInt("open_mistakes_count");

                    double proficiency = alpha + beta > 0.0 ? alpha / (alpha + beta) : 0.0;
                    double retrievability = attempts > 0
                            ? bayesianMastery.computeLiveRetrievability(stability, lastReviewAt, now)
                            : (rs.getDouble("transfer_similarity") > 0.0 ? 1.0 : 0.0);
                    double effectiveMastery = attempts > 0
                            ? proficiency * retrievability
                            : rs.getDouble("mastery_score");
                    double confidence = effectiveEvidence / (effectiveEvidence + 4.0);
                    String olmState = BayesianMasteryService.classifyOlmState(
                            attempts, proficiency, retrievability, effectiveEvidence, openMistakes);

                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("skillId", IdCodec.format("skl", rs.getObject("id", UUID.class)));
                    m.put("skillKey", rs.getString("skill_key"));
                    m.put("title", rs.getString("title"));
                    m.put("bloomLevel", rs.getString("bloom_level"));
                    m.put("masteryScore", Math.round(effectiveMastery * 1000.0) / 1000.0);
                    m.put("proficiencyScore", Math.round(proficiency * 1000.0) / 1000.0);
                    m.put("retrievability", Math.round(retrievability * 1000.0) / 1000.0);
                    m.put("effectiveMastery", Math.round(effectiveMastery * 1000.0) / 1000.0);
                    m.put("confidence", Math.round(confidence * 1000.0) / 1000.0);
                    m.put("stability", Math.round(stability * 100.0) / 100.0);
                    m.put("difficulty", Math.round(difficulty * 100.0) / 100.0);
                    m.put("olmState", olmState);
                    m.put("openMistakesCount", openMistakes);
                    Double transferSim = rs.getObject("transfer_similarity") == null
                            ? null : rs.getDouble("transfer_similarity");
                    m.put("transferSimilarity", transferSim);
                    m.put("transferredFromCourseTitle", rs.getString("transferred_from_course_title"));
                    m.put("method", rs.getString("method"));
                    m.put("attempts", attempts);
                    m.put("correct", rs.getInt("correct"));
                    m.put("total", rs.getInt("total"));
                    var la = rs.getTimestamp("last_attempt_at");
                    m.put("lastAttemptAt", la == null ? null : la.toInstant().toString());
                    m.put("passThreshold", rs.getDouble("pass_threshold"));
                    return m;
                })
                .list();

        double avg = items.isEmpty()
                ? 0.0
                : items.stream().mapToDouble(i -> ((Number) i.get("effectiveMastery")).doubleValue()).average().orElse(0.0);
        int dueCount = jdbc.sql("SELECT COUNT(*) FROM core.review_cards WHERE user_id = :uid AND course_id = :cid AND due_at <= now()")
                .param("uid", uid).param("cid", cid).query(Integer.class).single();

        return Map.of(
                "items", items,
                "coursePercent", (int) Math.round(avg * 100),
                "reviewDueCount", dueCount
        );
    }

    @GetMapping("/v1/courses/{courseId}/learning-path")
    public Map<String, Object> learningPath(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId
    ) {
        requireP50Enabled();
        UUID cid = IdCodec.parse(courseId, "crs");
        UUID uid = principal.userId();
        verifyOwnedCourse(uid, cid);

        var nextOpt = jdbc.sql("""
                SELECT l.id, l.title
                FROM core.lessons l
                JOIN core.units u ON u.id = l.unit_id
                WHERE l.course_id = :cid AND l.status = 'ready'
                  AND NOT EXISTS (
                      SELECT 1 FROM core.lesson_attempts la
                      WHERE la.lesson_id = l.id AND la.user_id = :uid
                        AND la.content_version = l.content_version AND la.completed = TRUE
                  )
                ORDER BY u.order_index ASC, l.order_index ASC
                LIMIT 1
                """)
                .param("cid", cid)
                .param("uid", uid)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("rawId", rs.getObject("id", UUID.class));
                    m.put("lessonId", IdCodec.format("lsn", rs.getObject("id", UUID.class)));
                    m.put("title", rs.getString("title"));
                    m.put("reason", Map.of("code", "NEXT_UNFINISHED", "message", "Bài tiếp theo trong lộ trình"));
                    return m;
                })
                .optional();

        int dueCount = jdbc.sql("SELECT COUNT(*) FROM core.review_cards WHERE user_id = :uid AND course_id = :cid AND due_at <= now()")
                .param("uid", uid).param("cid", cid).query(Integer.class).single();

        Instant now = Instant.now();
        List<Map<String, Object>> skillRows = jdbc.sql("""
                SELECT s.id, s.skill_key, s.title, s.bloom_level,
                       COALESCE(sm.alpha, 1.0) AS alpha,
                       COALESCE(sm.beta, 1.5) AS beta,
                       COALESCE(sm.stability, 1.0) AS stability,
                       COALESCE(sm.attempts, 0) AS attempts,
                       sm.last_review_at
                FROM core.skills s
                LEFT JOIN core.skill_mastery sm ON sm.skill_id = s.id AND sm.user_id = :uid
                WHERE s.course_id = :cid
                ORDER BY s.order_index ASC, s.skill_key ASC
                """)
                .param("cid", cid)
                .param("uid", uid)
                .query((rs, rowNum) -> {
                    int attempts = rs.getInt("attempts");
                    double alpha = rs.getDouble("alpha");
                    double beta = rs.getDouble("beta");
                    double stability = rs.getDouble("stability");
                    var lrTs = rs.getTimestamp("last_review_at");
                    double prof = alpha + beta > 0.0 ? alpha / (alpha + beta) : 0.0;
                    double ret = attempts > 0
                            ? bayesianMastery.computeLiveRetrievability(stability, lrTs == null ? null : lrTs.toInstant(), now)
                            : 0.0;
                    double eff = attempts > 0 ? prof * ret : 0.0;

                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", IdCodec.format("skl", rs.getObject("id", UUID.class)));
                    m.put("skillKey", rs.getString("skill_key"));
                    m.put("title", rs.getString("title"));
                    m.put("bloomLevel", rs.getString("bloom_level"));
                    m.put("effectiveMastery", Math.round(eff * 1000.0) / 1000.0);
                    return m;
                })
                .list();

        Map<String, Map<String, Object>> skillsByKey = new HashMap<>();
        List<Map<String, Object>> nodes = new ArrayList<>();
        for (var sk : skillRows) {
            skillsByKey.put((String) sk.get("skillKey"), sk);
            nodes.add(Map.of(
                    "id", sk.get("id"),
                    "skillKey", sk.get("skillKey"),
                    "title", sk.get("title"),
                    "bloomLevel", sk.get("bloomLevel"),
                    "effectiveMastery", sk.get("effectiveMastery")
            ));
        }

        List<Map<String, Object>> edges = new ArrayList<>();
        jdbc.sql("SELECT skill_key, prerequisites_json::text AS prereq_json FROM core.skills WHERE course_id = :cid")
                .param("cid", cid)
                .query((rs, rowNum) -> {
                    String toKey = rs.getString("skill_key");
                    for (var edge : parseJsonList(rs.getString("prereq_json"))) {
                        String fromKey = String.valueOf(edge.getOrDefault("fromSkillKey", edge.getOrDefault("from", ""))).trim();
                        if (fromKey.isEmpty() || fromKey.equals(toKey)) continue;
                        double minMastery = edge.get("minMastery") instanceof Number n ? n.doubleValue() : 0.65;
                        var fromSkill = skillsByKey.get(fromKey);
                        var toSkill = skillsByKey.get(toKey);
                        Map<String, Object> cleanEdge = new LinkedHashMap<>();
                        cleanEdge.put("fromSkillKey", fromKey);
                        cleanEdge.put("fromTitle", fromSkill != null ? fromSkill.get("title") : fromKey);
                        cleanEdge.put("toSkillKey", toKey);
                        cleanEdge.put("toTitle", toSkill != null ? toSkill.get("title") : toKey);
                        cleanEdge.put("minMastery", minMastery);
                        edges.add(cleanEdge);
                    }
                    return toKey;
                })
                .list();

        List<Map<String, Object>> blockedBy = new ArrayList<>();
        Map<String, Object> nextLessonOut = null;
        if (nextOpt.isPresent()) {
            var nl = new LinkedHashMap<>(nextOpt.get());
            UUID nextLessonUuid = (UUID) nl.remove("rawId");
            nextLessonOut = nl;

            List<String> targetSkillKeys = jdbc.sql("""
                    SELECT s.skill_key
                    FROM core.lesson_skills ls
                    JOIN core.skills s ON s.id = ls.skill_id
                    WHERE ls.lesson_id = :lid
                    """)
                    .param("lid", nextLessonUuid)
                    .query(String.class)
                    .list();

            for (var edge : edges) {
                String toKey = (String) edge.get("toSkillKey");
                if (!targetSkillKeys.contains(toKey)) continue;
                String fromKey = (String) edge.get("fromSkillKey");
                double reqMastery = ((Number) edge.get("minMastery")).doubleValue();
                var prereqSkill = skillsByKey.get(fromKey);
                if (prereqSkill == null) continue;
                double current = ((Number) prereqSkill.get("effectiveMastery")).doubleValue();
                if (current < reqMastery) {
                    blockedBy.add(Map.of(
                            "skillId", prereqSkill.get("id"),
                            "skillKey", fromKey,
                            "title", prereqSkill.get("title"),
                            "currentMastery", current,
                            "requiredMastery", reqMastery,
                            "softWarning", true
                    ));
                }
            }
        }

        // Weakest learned lesson with unresolved mistakes or low effective mastery for optional refresh
        String reviewLessonId = jdbc.sql("""
                SELECT l.id
                FROM core.lessons l
                JOIN core.lesson_skills ls ON ls.lesson_id = l.id
                LEFT JOIN core.skill_mastery sm ON sm.skill_id = ls.skill_id AND sm.user_id = :uid
                WHERE l.course_id = :cid AND l.status = 'ready'
                  AND EXISTS (
                      SELECT 1 FROM core.lesson_attempts la
                      WHERE la.lesson_id = l.id AND la.user_id = :uid AND la.completed = TRUE
                  )
                GROUP BY l.id
                ORDER BY COALESCE(AVG(sm.mastery_score), 1.0) ASC
                LIMIT 1
                """)
                .param("cid", cid)
                .param("uid", uid)
                .query((rs, rowNum) -> {
                    UUID lid = rs.getObject("id", UUID.class);
                    return IdCodec.format("lsn", lid);
                })
                .optional()
                .orElse(null);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("nextLesson", nextLessonOut);
        out.put("reviewLessonId", reviewLessonId);
        out.put("reviewDueCount", dueCount);
        out.put("blockedBy", blockedBy);
        out.put("prerequisitesDag", Map.of("nodes", nodes, "edges", edges));
        out.put("recommendationToken", null);
        return out;
    }

    @PostMapping("/v1/courses/{courseId}/recommendation-events")
    @Transactional
    public Map<String, Object> recordRecommendation(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String courseId,
            @Valid @RequestBody RecommendationEventRequest body,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        UUID cid = IdCodec.parse(courseId, "crs");
        verifyOwnedCourse(principal.userId(), cid);

        String tokenHash;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            tokenHash = HexFormat.of().formatHex(md.digest(body.recommendationToken().getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }

        UUID eventId = UUID.randomUUID();
        int inserted = jdbc.sql("""
                INSERT INTO core.recommendation_events (id, user_id, course_id, token_hash)
                VALUES (:id, :uid, :cid, :hash)
                ON CONFLICT (user_id, course_id, token_hash) DO NOTHING
                """)
                .param("id", eventId)
                .param("uid", principal.userId())
                .param("cid", cid)
                .param("hash", tokenHash)
                .update();

        return Map.of(
                "recorded", inserted > 0,
                "duplicate", inserted == 0,
                "exposureId", IdCodec.format("exp", eventId),
                "reason", inserted > 0 ? "recorded" : "duplicate"
        );
    }

    @GetMapping("/v1/reviews/due")
    public Map<String, Object> dueReviews(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam(required = false) String courseId,
            @RequestParam(defaultValue = "20") int limit
    ) {
        requireP50Enabled();
        UUID uid = principal.userId();
        int safeLimit = Math.max(1, Math.min(limit, 50));
        UUID cid = (courseId != null && !courseId.isBlank()) ? IdCodec.parse(courseId, "crs") : null;

        // Load open mistakes indexed by lessonId so /review prioritizes previously missed items
        Map<UUID, List<Map<String, Object>>> openMistakesByLesson = new HashMap<>();
        jdbc.sql("""
                SELECT lesson_id, block_index, misconception_code, misconception_note, error_count, consecutive_correct
                FROM core.learner_mistakes
                WHERE user_id = :uid AND status = 'open'
                ORDER BY last_seen_at DESC
                """)
                .param("uid", uid)
                .query((rs, rowNum) -> {
                    UUID lid = rs.getObject("lesson_id", UUID.class);
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("blockIndex", rs.getInt("block_index"));
                    row.put("misconceptionCode", rs.getString("misconception_code"));
                    row.put("misconceptionNote", rs.getString("misconception_note"));
                    row.put("errorCount", rs.getInt("error_count"));
                    row.put("consecutiveCorrect", rs.getInt("consecutive_correct"));
                    openMistakesByLesson.computeIfAbsent(lid, k -> new ArrayList<>()).add(row);
                    return row;
                })
                .list();

        String sql = cid == null
                ? """
                  SELECT rc.id, rc.course_id, rc.lesson_id, rc.skill_id, rc.card_kind, rc.target_block_index,
                         rc.due_at, rc.state, rc.stability, rc.difficulty, rc.last_review_at,
                         l.title AS lesson_title, l.content_json::text AS content_json,
                         COALESCE((
                             SELECT jsonb_agg(jsonb_build_object('term', g.term, 'definition', g.definition))
                             FROM core.course_glossary_terms g WHERE g.lesson_id = l.id
                         ), '[]'::jsonb)::text AS glossary_json,
                         c.topic AS course_topic, s.title AS skill_title
                  FROM core.review_cards rc
                  JOIN core.lessons l ON l.id = rc.lesson_id
                  JOIN core.courses c ON c.id = rc.course_id
                  LEFT JOIN core.skills s ON s.id = rc.skill_id
                  WHERE rc.user_id = :uid AND rc.due_at <= now()
                  ORDER BY rc.due_at ASC
                  LIMIT :limit
                  """
                : """
                  SELECT rc.id, rc.course_id, rc.lesson_id, rc.skill_id, rc.card_kind, rc.target_block_index,
                         rc.due_at, rc.state, rc.stability, rc.difficulty, rc.last_review_at,
                         l.title AS lesson_title, l.content_json::text AS content_json,
                         COALESCE((
                             SELECT jsonb_agg(jsonb_build_object('term', g.term, 'definition', g.definition))
                             FROM core.course_glossary_terms g WHERE g.lesson_id = l.id
                         ), '[]'::jsonb)::text AS glossary_json,
                         c.topic AS course_topic, s.title AS skill_title
                  FROM core.review_cards rc
                  JOIN core.lessons l ON l.id = rc.lesson_id
                  JOIN core.courses c ON c.id = rc.course_id
                  LEFT JOIN core.skills s ON s.id = rc.skill_id
                  WHERE rc.user_id = :uid AND rc.course_id = :cid AND rc.due_at <= now()
                  ORDER BY rc.due_at ASC
                  LIMIT :limit
                  """;

        var stmt = jdbc.sql(sql).param("uid", uid).param("limit", safeLimit);
        if (cid != null) stmt = stmt.param("cid", cid);

        Instant now = Instant.now();
        long epochDay = now.getEpochSecond() / 86400L;
        List<Map<String, Object>> items = stmt.query((rs, rowNum) -> {
            UUID cardUuid = rs.getObject("id", UUID.class);
            UUID lessonUuid = rs.getObject("lesson_id", UUID.class);
            Instant dueAt = rs.getTimestamp("due_at").toInstant();
            long overdueDays = Math.max(0L, Duration.between(dueAt, now).toDays());
            double stability = rs.getDouble("stability");
            var lrTs = rs.getTimestamp("last_review_at");
            double retrievability = bayesianMastery.computeLiveRetrievability(
                    stability, lrTs == null ? null : lrTs.toInstant(), now);

            List<Map<String, Object>> contentBlocks = parseBlocksJson(rs.getString("content_json"));
            List<Map<String, Object>> glossary = parseJsonList(rs.getString("glossary_json"));
            Integer targetIdx = rs.getObject("target_block_index") == null ? null : rs.getInt("target_block_index");
            List<Map<String, Object>> lessonMistakes = openMistakesByLesson.getOrDefault(lessonUuid, List.of());

            ActiveRecallPick picked = pickActiveRecallBlock(
                    cardUuid,
                    rs.getString("card_kind"),
                    targetIdx,
                    contentBlocks,
                    glossary,
                    lessonMistakes,
                    epochDay
            );
            Map<String, Object> promptBlock = picked.block() == null
                    ? null
                    : projector.toReviewPromptBlock(cardUuid, epochDay, picked.block());

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("cardId", IdCodec.format("crd", cardUuid));
            m.put("courseId", IdCodec.format("crs", rs.getObject("course_id", UUID.class)));
            m.put("lessonId", IdCodec.format("lsn", lessonUuid));
            m.put("courseTopic", rs.getString("course_topic"));
            m.put("lessonTitle", rs.getString("lesson_title"));
            m.put("conceptTitle", rs.getString("skill_title"));
            m.put("cardKind", picked.cardKind());
            m.put("dueAt", dueAt.toString());
            m.put("state", rs.getInt("state"));
            m.put("retrievability", Math.round(retrievability * 1000.0) / 1000.0);
            m.put("overdueDays", overdueDays);
            m.put("openMistakesCount", lessonMistakes.size());
            m.put("promptEpochDay", epochDay);
            m.put("promptBlockIndex", picked.blockIndex());
            if (picked.misconceptionNote() != null) {
                m.put("misconceptionNote", picked.misconceptionNote());
            }
            if (promptBlock != null) {
                m.put("promptBlock", promptBlock);
            }
            return m;
        }).list();

        return Map.of("items", items, "total", items.size());
    }

    /**
     * Phase 11C Active Recall review grading endpoint:
     * Grades the user's recalled answer server-side, maps objectively to FSRS-6 ratings (1..4),
     * updates Beta-Binomial x FSRS-6 skill mastery + learner mistake resolution, and only refills
     * a heart on correct recall.
     */
    @PostMapping("/v1/reviews/{cardId}/submit")
    public Map<String, Object> submitActiveRecallReview(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String cardId,
            @Valid @RequestBody ReviewSubmitRequest body,
            HttpServletRequest request
    ) {
        requireP50Enabled();
        csrf.verify(request);
        rateLimiter.check(request, "review_submit", 60, 60);

        UUID cid = IdCodec.parse(cardId, "crd");
        UUID uid = principal.userId();
        Instant now = Instant.now();
        long epochDay = body.epochDay() != null ? body.epochDay() : now.getEpochSecond() / 86400L;

        // Read-only lookup first so any System-1/2 AI grading happens OUTSIDE PostgreSQL FOR UPDATE lock
        var preCard = jdbc.sql("""
                SELECT rc.id, rc.course_id, rc.lesson_id, rc.skill_id, rc.card_kind, rc.target_block_index,
                       l.content_version, l.content_json::text AS content_json, c.language,
                       COALESCE((
                           SELECT jsonb_agg(jsonb_build_object('term', g.term, 'definition', g.definition))
                           FROM core.course_glossary_terms g WHERE g.lesson_id = l.id
                       ), '[]'::jsonb)::text AS glossary_json
                FROM core.review_cards rc
                JOIN core.lessons l ON l.id = rc.lesson_id
                JOIN core.courses c ON c.id = rc.course_id
                WHERE rc.id = :cid AND rc.user_id = :uid
                """)
                .param("cid", cid)
                .param("uid", uid)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("courseId", rs.getObject("course_id", UUID.class));
                    m.put("lessonId", rs.getObject("lesson_id", UUID.class));
                    m.put("cardKind", rs.getString("card_kind"));
                    m.put("targetBlockIndex", rs.getObject("target_block_index") == null ? null : rs.getInt("target_block_index"));
                    m.put("contentVersion", rs.getInt("content_version"));
                    m.put("contentJson", rs.getString("content_json"));
                    m.put("glossaryJson", rs.getString("glossary_json"));
                    m.put("language", rs.getString("language"));
                    return m;
                })
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CARD_NOT_FOUND", "Không tìm thấy thẻ ôn tập."));

        UUID preLessonId = (UUID) preCard.get("lessonId");
        List<Map<String, Object>> preBlocks = parseBlocksJson((String) preCard.get("contentJson"));
        List<Map<String, Object>> preGlossary = parseJsonList((String) preCard.get("glossaryJson"));
        List<Map<String, Object>> preMistakes = jdbc.sql("""
                SELECT block_index, misconception_code, misconception_note, error_count, consecutive_correct
                FROM core.learner_mistakes
                WHERE user_id = :uid AND lesson_id = :lid AND status = 'open'
                ORDER BY last_seen_at DESC
                """)
                .param("uid", uid).param("lid", preLessonId)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("blockIndex", rs.getInt("block_index"));
                    m.put("misconceptionCode", rs.getString("misconception_code"));
                    m.put("misconceptionNote", rs.getString("misconception_note"));
                    return m;
                }).list();

        ActiveRecallPick prePicked = (body.blockIndex() != null && body.blockIndex() >= 0 && body.blockIndex() < preBlocks.size()
                && projector.isGradable(preBlocks.get(body.blockIndex())))
                ? new ActiveRecallPick(
                        (String) preCard.get("cardKind"),
                        body.blockIndex(),
                        preBlocks.get(body.blockIndex()),
                        null
                )
                : pickActiveRecallBlock(
                        cid,
                        (String) preCard.get("cardKind"),
                        (Integer) preCard.get("targetBlockIndex"),
                        preBlocks,
                        preGlossary,
                        preMistakes,
                        epochDay
                );

        if (prePicked.block() == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REVIEW_BLOCK_UNAVAILABLE", "Không tìm thấy câu hỏi ôn tập phù hợp.");
        }

        ReviewOpenGrade preOpenGrade = evaluateReviewOpenOutsideTx(
                preLessonId,
                prePicked.blockIndex(),
                String.valueOf(preCard.getOrDefault("language", "vi")),
                prePicked.block(),
                body.answer()
        );

        return txTemplate.execute(txStatus -> {
        var card = jdbc.sql("""
                SELECT rc.id, rc.course_id, rc.lesson_id, rc.skill_id, rc.card_kind, rc.target_block_index,
                       rc.state, rc.stability, rc.difficulty, rc.reps, rc.lapses, rc.due_at, rc.last_review_at,
                       l.content_version, l.content_json::text AS content_json,
                       COALESCE((
                           SELECT jsonb_agg(jsonb_build_object('term', g.term, 'definition', g.definition))
                           FROM core.course_glossary_terms g WHERE g.lesson_id = l.id
                       ), '[]'::jsonb)::text AS glossary_json
                FROM core.review_cards rc
                JOIN core.lessons l ON l.id = rc.lesson_id
                WHERE rc.id = :cid AND rc.user_id = :uid
                FOR UPDATE OF rc
                """)
                .param("cid", cid)
                .param("uid", uid)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getObject("id", UUID.class));
                    m.put("courseId", rs.getObject("course_id", UUID.class));
                    m.put("lessonId", rs.getObject("lesson_id", UUID.class));
                    m.put("skillId", rs.getObject("skill_id", UUID.class));
                    m.put("cardKind", rs.getString("card_kind"));
                    m.put("targetBlockIndex", rs.getObject("target_block_index") == null ? null : rs.getInt("target_block_index"));
                    m.put("state", rs.getInt("state"));
                    m.put("stability", rs.getDouble("stability"));
                    m.put("difficulty", rs.getDouble("difficulty"));
                    m.put("reps", rs.getInt("reps"));
                    m.put("lapses", rs.getInt("lapses"));
                    m.put("dueAt", rs.getTimestamp("due_at").toInstant());
                    var lr = rs.getTimestamp("last_review_at");
                    m.put("lastReviewAt", lr == null ? null : lr.toInstant());
                    m.put("contentVersion", rs.getInt("content_version"));
                    m.put("contentJson", rs.getString("content_json"));
                    m.put("glossaryJson", rs.getString("glossary_json"));
                    return m;
                })
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CARD_NOT_FOUND", "Không tìm thấy thẻ ôn tập."));

        var existing = jdbc.sql("""
                SELECT id FROM core.review_events
                WHERE card_id = :cid AND user_id = :uid AND client_review_id = :crid
                """)
                .param("cid", cid)
                .param("uid", uid)
                .param("crid", body.clientReviewId().trim())
                .query(UUID.class)
                .optional();

        if (existing.isPresent()) {
            Instant due = (Instant) card.get("dueAt");
            Instant lr = (Instant) card.get("lastReviewAt");
            return Map.of(
                    "card", Map.of(
                            "cardId", IdCodec.format("crd", cid),
                            "lessonId", IdCodec.format("lsn", (UUID) card.get("lessonId")),
                            "state", card.get("state"),
                            "dueAt", due.toString(),
                            "lastReviewAt", lr == null ? "" : lr.toString()
                    ),
                    "eventId", IdCodec.format("rev", existing.get()),
                    "duplicate", true
            );
        }

        UUID courseId = (UUID) card.get("courseId");
        UUID lessonId = (UUID) card.get("lessonId");
        int contentVersion = ((Number) card.get("contentVersion")).intValue();

        List<Map<String, Object>> blocks = parseBlocksJson((String) card.get("contentJson"));
        List<Map<String, Object>> glossary = parseJsonList((String) card.get("glossaryJson"));
        List<Map<String, Object>> lessonMistakes = jdbc.sql("""
                SELECT block_index, misconception_code, misconception_note, error_count, consecutive_correct
                FROM core.learner_mistakes
                WHERE user_id = :uid AND lesson_id = :lid AND status = 'open'
                ORDER BY last_seen_at DESC
                """)
                .param("uid", uid).param("lid", lessonId)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("blockIndex", rs.getInt("block_index"));
                    m.put("misconceptionCode", rs.getString("misconception_code"));
                    m.put("misconceptionNote", rs.getString("misconception_note"));
                    return m;
                }).list();

        ActiveRecallPick picked;
        if (body.blockIndex() != null && body.blockIndex() >= 0 && body.blockIndex() < blocks.size()
                && projector.isGradable(blocks.get(body.blockIndex()))) {
            picked = new ActiveRecallPick(
                    (String) card.get("cardKind"),
                    body.blockIndex(),
                    blocks.get(body.blockIndex()),
                    null
            );
        } else {
            picked = pickActiveRecallBlock(
                    cid,
                    (String) card.get("cardKind"),
                    (Integer) card.get("targetBlockIndex"),
                    blocks,
                    glossary,
                    lessonMistakes,
                    epochDay
            );
        }
        if (picked.block() == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REVIEW_BLOCK_UNAVAILABLE", "Không tìm thấy câu hỏi ôn tập phù hợp.");
        }

        Map<String, Object> block = picked.block();
        String btype = String.valueOf(block.getOrDefault("type", ""));
        String shortVerdict = null;
        boolean correct;
        Double calibratedScore = null;
        Double sensorConfidence = null;
        String aiMisconceptionCode = null;
        String aiDiagnosticHint = null;
        List<Map<String, Object>> keyPointChecks = List.of();
        if (preOpenGrade != null) {
            correct = preOpenGrade.correct();
            shortVerdict = preOpenGrade.shortVerdict();
            calibratedScore = preOpenGrade.calibratedScore();
            sensorConfidence = preOpenGrade.sensorConfidence();
            aiMisconceptionCode = preOpenGrade.misconceptionCode();
            aiDiagnosticHint = preOpenGrade.diagnosticHint();
            keyPointChecks = preOpenGrade.keyPointChecks();
        } else {
            correct = projector.gradeReviewBlock(cid, epochDay, block, body.answer());
        }

        boolean hintUsed = Boolean.TRUE.equals(body.hintUsed());
        int rating = Fsrs6Scheduler.inferObjectiveRating(correct, hintUsed, body.durationMs(), shortVerdict);

        int curState = ((Number) card.get("state")).intValue();
        double stability = ((Number) card.get("stability")).doubleValue();
        double difficulty = ((Number) card.get("difficulty")).doubleValue();
        int reps = ((Number) card.get("reps")).intValue();
        int lapses = ((Number) card.get("lapses")).intValue();
        Instant lastReviewAt = (Instant) card.get("lastReviewAt");
        double elapsedDays = lastReviewAt == null
                ? 0.0
                : Math.max(0.0, Duration.between(lastReviewAt, now).toSeconds() / 86400.0);

        Fsrs6Scheduler.ReviewOutcome outcome = fsrs.review(
                new Fsrs6Scheduler.CardState(curState, stability, difficulty, reps, lapses),
                rating,
                elapsedDays
        );
        Instant nextDue = now.plusSeconds(outcome.intervalHours() * 3600L);
        UUID eventId = UUID.randomUUID();

        jdbc.sql("""
                INSERT INTO core.review_events (id, card_id, user_id, client_review_id, rating, duration_ms)
                VALUES (:eid, :cid, :uid, :crid, :rating, :dur)
                """)
                .param("eid", eventId)
                .param("cid", cid)
                .param("uid", uid)
                .param("crid", body.clientReviewId().trim())
                .param("rating", rating)
                .param("dur", body.durationMs())
                .update();

        jdbc.sql("""
                UPDATE core.review_cards
                SET state = :state, stability = :stab, difficulty = :diff,
                    reps = :reps, lapses = :lapses, elapsed_days = :elapsedDays,
                    scheduled_days = :scheduledDays, due_at = :due, last_review_at = :now
                WHERE id = :cid
                """)
                .param("state", outcome.nextState())
                .param("stab", outcome.nextStability())
                .param("diff", outcome.nextDifficulty())
                .param("reps", outcome.nextReps())
                .param("lapses", outcome.nextLapses())
                .param("elapsedDays", outcome.elapsedDays())
                .param("scheduledDays", outcome.scheduledDays())
                .param("due", Timestamp.from(nextDue))
                .param("now", Timestamp.from(now))
                .param("cid", cid)
                .update();

        var diag = correct ? null : projector.extractDiagnosticHint(block, body.answer());
        String misconceptionCode = correct ? null : (aiMisconceptionCode != null ? aiMisconceptionCode : (diag == null ? null : diag.misconceptionCode()));
        String diagnosticHint = correct ? null : (aiDiagnosticHint != null ? aiDiagnosticHint : (diag == null ? null : diag.diagnosticHint()));

        // Update learner_mistakes resolution (requires >= 2 consecutive correct recalls to mark resolved)
        boolean mistakeResolved = false;
        if (picked.blockIndex() >= 0) {
            if (correct) {
                int updatedRows = jdbc.sql("""
                        UPDATE core.learner_mistakes
                        SET consecutive_correct = consecutive_correct + 1,
                            status = CASE WHEN consecutive_correct + 1 >= 2 THEN 'resolved' ELSE 'open' END,
                            resolved_at = CASE WHEN consecutive_correct + 1 >= 2 THEN :now ELSE resolved_at END,
                            last_seen_at = :now
                        WHERE user_id = :uid AND lesson_id = :lid AND block_index = :bidx AND status = 'open'
                        """)
                        .param("now", Timestamp.from(now))
                        .param("uid", uid).param("lid", lessonId).param("bidx", picked.blockIndex())
                        .update();
                if (updatedRows > 0) {
                    Integer resolvedCnt = jdbc.sql("""
                            SELECT COUNT(*) FROM core.learner_mistakes
                            WHERE user_id = :uid AND lesson_id = :lid AND block_index = :bidx AND status = 'resolved'
                            """)
                            .param("uid", uid).param("lid", lessonId).param("bidx", picked.blockIndex())
                            .query(Integer.class).single();
                    mistakeResolved = resolvedCnt != null && resolvedCnt > 0;
                }
            } else {
                String ansJson;
                try {
                    ansJson = mapper.writeValueAsString(body.answer());
                } catch (Exception ex) {
                    ansJson = "null";
                }
                UUID mistakeSkillId = resolveSkillIdForReview(courseId, lessonId, (UUID) card.get("skillId"), block);
                Integer errCount = jdbc.sql("""
                        INSERT INTO core.learner_mistakes (
                            id, user_id, course_id, lesson_id, skill_id, block_index, content_version,
                            block_type, misconception_code, misconception_note, wrong_answer_json,
                            error_count, consecutive_correct, status, last_seen_at
                        ) VALUES (
                            :id, :uid, :cid, :lid, :sid, :bidx, :ver,
                            :btype, :mcode, :mnote, CAST(:wans AS jsonb),
                            1, 0, 'open', :now
                        )
                        ON CONFLICT (user_id, lesson_id, content_version, block_index) DO UPDATE SET
                            misconception_code = COALESCE(EXCLUDED.misconception_code, core.learner_mistakes.misconception_code),
                            misconception_note = COALESCE(EXCLUDED.misconception_note, core.learner_mistakes.misconception_note),
                            wrong_answer_json = EXCLUDED.wrong_answer_json,
                            error_count = core.learner_mistakes.error_count + 1,
                            consecutive_correct = 0,
                            status = 'open',
                            resolved_at = NULL,
                            last_seen_at = :now
                        RETURNING error_count
                        """)
                        .param("id", UUID.randomUUID())
                        .param("uid", uid).param("cid", courseId).param("lid", lessonId).param("sid", mistakeSkillId)
                        .param("bidx", picked.blockIndex()).param("ver", contentVersion).param("btype", btype)
                        .param("mcode", misconceptionCode).param("mnote", diagnosticHint)
                        .param("wans", ansJson).param("now", Timestamp.from(now))
                        .query(Integer.class)
                        .single();
                if (errCount != null && errCount >= 2) {
                    learnerMemory.upsertDeterministicMistakeMemory(uid, courseId, misconceptionCode, diagnosticHint, errCount);
                }
            }
        }

        // Update Beta-Binomial x FSRS-6 skill mastery on linked skill (Soft-Evidence Beta when sensor available)
        UUID targetSkillId = resolveSkillIdForReview(courseId, lessonId, (UUID) card.get("skillId"), block);
        if (targetSkillId != null) {
            double credit = BayesianMasteryService.computeSoftEffectiveCredit(
                    correct, hintUsed ? 1 : 0, false, false, body.durationMs(), btype, shortVerdict, calibratedScore);
            double weight = BayesianMasteryService.sensorAdjustedWeight(
                    BayesianMasteryService.bloomWeight(projector.extractCognitiveLevel(block)),
                    sensorConfidence
            );
            updateSingleSkillMastery(uid, courseId, targetSkillId, credit, weight, correct, outcome.nextStability(), outcome.nextDifficulty(), now);
        }

        // Hearts refill strictly requires correct Active Recall
        Map<String, Object> heartInfo = correct
                ? gamification.refillHeartOnFsrsReview(uid, now)
                : currentHeartSnapshot(uid);

        Map<String, Object> cardOut = new LinkedHashMap<>();
        cardOut.put("cardId", IdCodec.format("crd", cid));
        cardOut.put("lessonId", IdCodec.format("lsn", lessonId));
        cardOut.put("state", outcome.nextState());
        cardOut.put("stability", Math.round(outcome.nextStability() * 100.0) / 100.0);
        cardOut.put("difficulty", Math.round(outcome.nextDifficulty() * 100.0) / 100.0);
        cardOut.put("reps", outcome.nextReps());
        cardOut.put("lapses", outcome.nextLapses());
        cardOut.put("scheduledDays", Math.round(outcome.scheduledDays() * 100.0) / 100.0);
        cardOut.put("dueAt", nextDue.toString());
        cardOut.put("lastReviewAt", now.toString());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("card", cardOut);
        out.put("eventId", IdCodec.format("rev", eventId));
        out.put("duplicate", false);
        out.put("correct", correct);
        out.put("inferredRating", rating);
        out.put("mistakeResolved", mistakeResolved);
        out.put("solution", projector.solutionFor(block));
        if (misconceptionCode != null) out.put("misconceptionCode", misconceptionCode);
        if (diagnosticHint != null) out.put("diagnosticHint", diagnosticHint);
        if (!keyPointChecks.isEmpty()) {
            out.put("keyPointChecks", keyPointChecks);
            int passedCnt = (int) keyPointChecks.stream()
                    .filter(m -> Boolean.TRUE.equals(m.get("passed"))).count();
            out.put("keyPointSummary", Map.of("passedCount", passedCnt, "totalCount", keyPointChecks.size()));
        }
        if (calibratedScore != null) {
            out.put("calibratedScore", calibratedScore);
            out.put("sensorConfidence", sensorConfidence);
        }
        out.put("hearts", heartInfo.get("hearts"));
        out.put("heartsMax", heartInfo.get("heartsMax"));
        out.put("heartsRefilled", heartInfo.get("heartsRefilled"));
        out.put("heartsRefillAt", heartInfo.get("heartsRefillAt"));
        out.put("newlyEarnedMilestones", heartInfo.getOrDefault("newlyEarnedMilestones", List.of()));
        return out;
        });
    }

    @PostMapping("/v1/reviews/{cardId}/grade")
    @Transactional
    public Map<String, Object> gradeReview(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String cardId,
            @Valid @RequestBody ReviewGradeRequest body,
            HttpServletRequest request
    ) {
        requireP50Enabled();
        csrf.verify(request);
        rateLimiter.check(request, "review_grade", 60, 60);

        UUID cid = IdCodec.parse(cardId, "crd");
        UUID uid = principal.userId();

        var card = jdbc.sql("""
                SELECT id, lesson_id, skill_id, state, stability, difficulty, reps, lapses, due_at, last_review_at
                FROM core.review_cards
                WHERE id = :cid AND user_id = :uid
                FOR UPDATE
                """)
                .param("cid", cid)
                .param("uid", uid)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getObject("id", UUID.class));
                    m.put("lessonId", rs.getObject("lesson_id", UUID.class));
                    m.put("skillId", rs.getObject("skill_id", UUID.class));
                    m.put("state", rs.getInt("state"));
                    m.put("stability", rs.getDouble("stability"));
                    m.put("difficulty", rs.getDouble("difficulty"));
                    m.put("reps", rs.getInt("reps"));
                    m.put("lapses", rs.getInt("lapses"));
                    m.put("dueAt", rs.getTimestamp("due_at").toInstant());
                    var lr = rs.getTimestamp("last_review_at");
                    m.put("lastReviewAt", lr == null ? null : lr.toInstant());
                    return m;
                })
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CARD_NOT_FOUND", "Không tìm thấy thẻ ôn tập."));

        var existing = jdbc.sql("""
                SELECT id FROM core.review_events
                WHERE card_id = :cid AND user_id = :uid AND client_review_id = :crid
                """)
                .param("cid", cid)
                .param("uid", uid)
                .param("crid", body.clientReviewId().trim())
                .query(UUID.class)
                .optional();

        if (existing.isPresent()) {
            Instant due = (Instant) card.get("dueAt");
            Instant lr = (Instant) card.get("lastReviewAt");
            return Map.of(
                    "card", Map.of(
                            "cardId", IdCodec.format("crd", cid),
                            "lessonId", IdCodec.format("lsn", (UUID) card.get("lessonId")),
                            "state", card.get("state"),
                            "dueAt", due.toString(),
                            "lastReviewAt", lr == null ? "" : lr.toString()
                    ),
                    "eventId", IdCodec.format("rev", existing.get()),
                    "duplicate", true
            );
        }

        // FSRS-6 DSR progression (1=Again, 2=Hard, 3=Good, 4=Easy)
        Instant now = Instant.now();
        int curState = ((Number) card.get("state")).intValue();
        double stability = ((Number) card.get("stability")).doubleValue();
        double difficulty = ((Number) card.get("difficulty")).doubleValue();
        int reps = ((Number) card.get("reps")).intValue();
        int lapses = ((Number) card.get("lapses")).intValue();
        Instant lastReviewAt = (Instant) card.get("lastReviewAt");
        double elapsedDays = lastReviewAt == null
                ? 0.0
                : Math.max(0.0, Duration.between(lastReviewAt, now).toSeconds() / 86400.0);

        int rating = body.rating();
        Fsrs6Scheduler.ReviewOutcome outcome = fsrs.review(
                new Fsrs6Scheduler.CardState(curState, stability, difficulty, reps, lapses),
                rating,
                elapsedDays
        );

        Instant nextDue = now.plusSeconds(outcome.intervalHours() * 3600L);
        UUID eventId = UUID.randomUUID();

        jdbc.sql("""
                INSERT INTO core.review_events (id, card_id, user_id, client_review_id, rating, duration_ms)
                VALUES (:eid, :cid, :uid, :crid, :rating, :dur)
                """)
                .param("eid", eventId)
                .param("cid", cid)
                .param("uid", uid)
                .param("crid", body.clientReviewId().trim())
                .param("rating", rating)
                .param("dur", body.durationMs())
                .update();

        jdbc.sql("""
                UPDATE core.review_cards
                SET state = :state, stability = :stab, difficulty = :diff,
                    reps = :reps, lapses = :lapses, elapsed_days = :elapsedDays,
                    scheduled_days = :scheduledDays, due_at = :due, last_review_at = :now
                WHERE id = :cid
                """)
                .param("state", outcome.nextState())
                .param("stab", outcome.nextStability())
                .param("diff", outcome.nextDifficulty())
                .param("reps", outcome.nextReps())
                .param("lapses", outcome.nextLapses())
                .param("elapsedDays", outcome.elapsedDays())
                .param("scheduledDays", outcome.scheduledDays())
                .param("due", Timestamp.from(nextDue))
                .param("now", Timestamp.from(now))
                .param("cid", cid)
                .update();

        UUID skillId = (UUID) card.get("skillId");
        if (skillId != null) {
            jdbc.sql("""
                    UPDATE core.skill_mastery
                    SET stability = :stab, difficulty = :diff, last_review_at = :now
                    WHERE user_id = :uid AND skill_id = :sid
                    """)
                    .param("stab", outcome.nextStability())
                    .param("diff", outcome.nextDifficulty())
                    .param("now", Timestamp.from(now))
                    .param("uid", uid)
                    .param("sid", skillId)
                    .update();
        }

        Map<String, Object> heartInfo = gamification.refillHeartOnFsrsReview(uid, now);

        Map<String, Object> cardOut = new LinkedHashMap<>();
        cardOut.put("cardId", IdCodec.format("crd", cid));
        cardOut.put("lessonId", IdCodec.format("lsn", (UUID) card.get("lessonId")));
        cardOut.put("state", outcome.nextState());
        cardOut.put("stability", Math.round(outcome.nextStability() * 100.0) / 100.0);
        cardOut.put("difficulty", Math.round(outcome.nextDifficulty() * 100.0) / 100.0);
        cardOut.put("reps", outcome.nextReps());
        cardOut.put("lapses", outcome.nextLapses());
        cardOut.put("scheduledDays", Math.round(outcome.scheduledDays() * 100.0) / 100.0);
        cardOut.put("dueAt", nextDue.toString());
        cardOut.put("lastReviewAt", now.toString());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("card", cardOut);
        out.put("eventId", IdCodec.format("rev", eventId));
        out.put("duplicate", false);
        out.put("hearts", heartInfo.get("hearts"));
        out.put("heartsMax", heartInfo.get("heartsMax"));
        out.put("heartsRefilled", heartInfo.get("heartsRefilled"));
        out.put("heartsRefillAt", heartInfo.get("heartsRefillAt"));
        out.put("newlyEarnedMilestones", heartInfo.get("newlyEarnedMilestones"));
        return out;
    }

    private record ActiveRecallPick(
            String cardKind,
            int blockIndex,
            Map<String, Object> block,
            String misconceptionNote
    ) {}

    private ActiveRecallPick pickActiveRecallBlock(
            UUID cardId,
            String defaultCardKind,
            Integer targetBlockIdx,
            List<Map<String, Object>> blocks,
            List<Map<String, Object>> glossary,
            List<Map<String, Object>> openMistakes,
            long epochDay
    ) {
        if (blocks == null) blocks = List.of();

        // 1. Prioritize unresolved mistakes from this lesson
        if (openMistakes != null) {
            for (var mk : openMistakes) {
                int idx = mk.get("blockIndex") instanceof Number n ? n.intValue() : -1;
                if (idx >= 0 && idx < blocks.size() && projector.isGradable(blocks.get(idx))) {
                    String note = mk.get("misconceptionNote") == null ? null : String.valueOf(mk.get("misconceptionNote"));
                    return new ActiveRecallPick("mistake_retry", idx, blocks.get(idx), note);
                }
            }
        }

        // 2. Explicit target block on card (if gradable)
        if (targetBlockIdx != null && targetBlockIdx >= 0 && targetBlockIdx < blocks.size()
                && projector.isGradable(blocks.get(targetBlockIdx))) {
            return new ActiveRecallPick(
                    defaultCardKind == null ? "lesson_recall" : defaultCardKind,
                    targetBlockIdx,
                    blocks.get(targetBlockIdx),
                    null
            );
        }

        // 3. Collect gradable blocks and pick by high cognitive weight + daily rotation
        List<Integer> gradableIndices = new ArrayList<>();
        for (int i = 0; i < blocks.size(); i++) {
            if (projector.isGradable(blocks.get(i))) {
                gradableIndices.add(i);
            }
        }
        if (!gradableIndices.isEmpty()) {
            // Sort descending by cognitive weight while breaking ties deterministically per day + cardId
            int rot = Math.floorMod((int) (epochDay + cardId.hashCode()), gradableIndices.size());
            int chosenIdx = gradableIndices.get(rot);
            return new ActiveRecallPick(
                    defaultCardKind == null ? "lesson_recall" : defaultCardKind,
                    chosenIdx,
                    blocks.get(chosenIdx),
                    null
            );
        }

        // 4. Glossary cloze fallback
        if (glossary != null && !glossary.isEmpty()) {
            int gIdx = Math.floorMod((int) (epochDay + cardId.hashCode()), glossary.size());
            Map<String, Object> termRow = glossary.get(gIdx);
            String term = String.valueOf(termRow.getOrDefault("term", "")).trim();
            String def = String.valueOf(termRow.getOrDefault("definition", termRow.getOrDefault("meaning", ""))).trim();
            if (!term.isBlank() && !def.isBlank()) {
                Map<String, Object> cloze = new LinkedHashMap<>();
                cloze.put("type", "blank");
                cloze.put("sentence", "Khái niệm được mô tả là \"" + def + "\" gọi là ____.");
                cloze.put("answer", term);
                return new ActiveRecallPick("glossary_cloze", -1, cloze, null);
            }
        }
        return new ActiveRecallPick(defaultCardKind == null ? "lesson_recall" : defaultCardKind, -1, null, null);
    }

    private UUID resolveSkillIdForReview(UUID courseId, UUID lessonId, UUID cardSkillId, Map<String, Object> block) {
        String ckey = projector.extractConceptKey(block);
        if (ckey != null && !ckey.isBlank()) {
            var opt = jdbc.sql("SELECT id FROM core.skills WHERE course_id = :cid AND skill_key = :key LIMIT 1")
                    .param("cid", courseId).param("key", ckey).query(UUID.class).optional();
            if (opt.isPresent()) return opt.get();
        }
        if (cardSkillId != null) return cardSkillId;
        return jdbc.sql("SELECT skill_id FROM core.lesson_skills WHERE lesson_id = :lid LIMIT 1")
                .param("lid", lessonId).query(UUID.class).optional().orElse(null);
    }

    private void updateSingleSkillMastery(
            UUID userId,
            UUID courseId,
            UUID skillId,
            double effectiveCredit,
            double weight,
            boolean correct,
            double stability,
            double difficulty,
            Instant now
    ) {
        var existingOpt = jdbc.sql("""
                SELECT alpha, beta, effective_evidence, attempts, correct, total
                FROM core.skill_mastery
                WHERE user_id = :uid AND skill_id = :sid
                """)
                .param("uid", userId).param("sid", skillId)
                .query((rs, rowNum) -> Map.of(
                        "alpha", rs.getDouble("alpha"),
                        "beta", rs.getDouble("beta"),
                        "evidence", rs.getDouble("effective_evidence"),
                        "attempts", rs.getInt("attempts"),
                        "correct", rs.getInt("correct"),
                        "total", rs.getInt("total")
                ))
                .optional();

        double curAlpha = existingOpt.map(m -> ((Number) m.get("alpha")).doubleValue()).orElse(1.0);
        double curBeta = existingOpt.map(m -> ((Number) m.get("beta")).doubleValue()).orElse(1.5);
        double curEv = existingOpt.map(m -> ((Number) m.get("evidence")).doubleValue()).orElse(0.0);
        int curAtt = existingOpt.map(m -> ((Number) m.get("attempts")).intValue()).orElse(0);
        int curCorr = existingOpt.map(m -> ((Number) m.get("correct")).intValue()).orElse(0);
        int curTotal = existingOpt.map(m -> ((Number) m.get("total")).intValue()).orElse(0);

        Integer openMistakes = jdbc.sql("""
                SELECT COUNT(*) FROM core.learner_mistakes
                WHERE user_id = :uid AND skill_id = :sid AND status = 'open'
                """)
                .param("uid", userId).param("sid", skillId).query(Integer.class).single();

        var update = bayesianMastery.updateSkillMastery(
                curAlpha, curBeta, curEv, stability, difficulty, now, curAtt,
                effectiveCredit, weight, openMistakes == null ? 0 : openMistakes, now
        );

        jdbc.sql("""
                INSERT INTO core.skill_mastery (
                    id, user_id, course_id, skill_id, mastery_score, alpha, beta, effective_evidence,
                    stability, difficulty, last_review_at, olm_state, method,
                    attempts, correct, total, last_attempt_at
                ) VALUES (
                    :id, :uid, :cid, :sid, :ms, :alpha, :beta, :ev,
                    :stab, :diff, :lr, :olm, 'beta_fsrs6',
                    :att, :corr, :tot, :lr
                )
                ON CONFLICT (user_id, skill_id) DO UPDATE SET
                    mastery_score = EXCLUDED.mastery_score,
                    alpha = EXCLUDED.alpha,
                    beta = EXCLUDED.beta,
                    effective_evidence = EXCLUDED.effective_evidence,
                    stability = EXCLUDED.stability,
                    difficulty = EXCLUDED.difficulty,
                    last_review_at = EXCLUDED.last_review_at,
                    olm_state = EXCLUDED.olm_state,
                    method = 'beta_fsrs6',
                    attempts = EXCLUDED.attempts,
                    correct = EXCLUDED.correct,
                    total = EXCLUDED.total,
                    last_attempt_at = EXCLUDED.last_attempt_at
                """)
                .param("id", UUID.randomUUID())
                .param("uid", userId)
                .param("cid", courseId)
                .param("sid", skillId)
                .param("ms", update.effectiveMastery())
                .param("alpha", update.alpha())
                .param("beta", update.beta())
                .param("ev", update.effectiveEvidence())
                .param("stab", stability)
                .param("diff", difficulty)
                .param("lr", Timestamp.from(now))
                .param("olm", update.olmState())
                .param("att", curAtt + 1)
                .param("corr", curCorr + (correct ? 1 : 0))
                .param("tot", curTotal + 1)
                .update();
    }

    private Map<String, Object> currentHeartSnapshot(UUID userId) {
        return jdbc.sql("SELECT hearts, hearts_refill_at FROM core.users WHERE id = :uid")
                .param("uid", userId)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("hearts", rs.getInt("hearts"));
                    m.put("heartsMax", 5);
                    m.put("heartsRefilled", 0);
                    var ts = rs.getTimestamp("hearts_refill_at");
                    m.put("heartsRefillAt", ts == null ? null : ts.toInstant().toString());
                    m.put("newlyEarnedMilestones", List.of());
                    return m;
                })
                .single();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> parseBlocksJson(String json) {
        if (json == null || json.isBlank()) return List.of();
        String trimmed = json.trim();
        if (trimmed.startsWith("[")) {
            return parseJsonList(trimmed);
        }
        Map<String, Object> obj = parseJsonMap(trimmed);
        return obj.get("blocks") instanceof List<?> rawList
                ? (List<Map<String, Object>>) rawList
                : List.of();
    }

    private Map<String, Object> parseJsonMap(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return mapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private List<Map<String, Object>> parseJsonList(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return mapper.readValue(json, LIST_OF_MAPS);
        } catch (Exception ex) {
            return List.of();
        }
    }

    private void requireP50Enabled() {
        if (!props.p50Enabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "P50_DISABLED", "Tính năng ôn tập & lộ trình chưa được bật.");
        }
    }

    private record ReviewOpenGrade(
            boolean correct,
            String shortVerdict,
            Double calibratedScore,
            Double sensorConfidence,
            String misconceptionCode,
            String diagnosticHint,
            List<Map<String, Object>> keyPointChecks
    ) {}

    @SuppressWarnings("unchecked")
    private ReviewOpenGrade evaluateReviewOpenOutsideTx(
            UUID lessonId,
            int blockIndex,
            String language,
            Map<String, Object> block,
            Object answer
    ) {
        if (!projector.isOpenResponseBlock(block)) {
            return null;
        }
        String btype = String.valueOf(block.getOrDefault("type", "short"));
        List<String> keyPoints = projector.extractKeyPoints(block);
        if (projector.gradeOpenExact(block, answer)) {
            List<Map<String, Object>> allChecks = new ArrayList<>();
            for (int i = 0; i < keyPoints.size(); i++) {
                allChecks.add(Map.of("index", i, "text", keyPoints.get(i), "probability", 1.0, "passed", true));
            }
            return new ReviewOpenGrade(true, "exact", 1.0, 1.0, null, null, allChecks);
        }

        String rawAnswer = answer == null ? "" : String.valueOf(answer).trim();
        if (rawAnswer.isEmpty()) {
            return new ReviewOpenGrade(false, "wrong", 0.0, 1.0, "EMPTY_ANSWER", null, List.of());
        }

        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("lessonId", IdCodec.format("lsn", lessonId));
            payload.put("blockIndex", blockIndex);
            payload.put("language", "en".equals(language) ? "en" : "vi");
            payload.put("blockType", "blank".equals(btype) ? "blank" : "short");
            payload.put("prompt", projector.extractOpenPrompt(block));
            payload.put("learnerAnswer", rawAnswer);
            payload.put("acceptedAnswers", projector.extractAcceptedAnswers(block));
            payload.put("keyPoints", keyPoints);
            if (block.get("distractorDiagnostics") instanceof List<?> diags) {
                payload.put("distractorDiagnostics", diags);
            }
            payload.put("dispute", false);

            Map<String, Object> aiResp = aiEngine.postJson(
                    "/internal/lessons/grade-short",
                    payload,
                    null,
                    Duration.ofSeconds(3)
            );
            boolean ok = Boolean.TRUE.equals(aiResp.get("correct"));
            String verdict = String.valueOf(aiResp.getOrDefault("verdict", ok ? "got_it" : "not_yet"));
            String shortVerdict = ok ? ("almost".equals(verdict) ? "almost" : "exact") : ("almost".equals(verdict) ? "almost" : "wrong");
            Double cScore = aiResp.get("calibratedScore") instanceof Number n ? n.doubleValue() : null;
            Double sConf = aiResp.get("sensorConfidence") instanceof Number n ? n.doubleValue() : null;
            String mCode = aiResp.get("misconceptionCode") == null ? null : String.valueOf(aiResp.get("misconceptionCode"));
            String dHint = aiResp.get("diagnosticHint") == null ? null : String.valueOf(aiResp.get("diagnosticHint"));
            List<Map<String, Object>> kpChecks = aiResp.get("keyPointChecks") instanceof List<?> rawChecks
                    ? rawChecks.stream().filter(Map.class::isInstance).map(m -> (Map<String, Object>) m).toList()
                    : List.of();
            return new ReviewOpenGrade(ok, shortVerdict, cScore, sConf, mCode, dHint, kpChecks);
        } catch (Exception ex) {
            if ("short".equals(btype)) {
                if (projector.gradeShortExact(block, answer)) {
                    return new ReviewOpenGrade(true, "exact", null, null, null, null, List.of());
                } else if (projector.gradeShortSemantic(block, answer)) {
                    return new ReviewOpenGrade(true, "almost", null, null, null, null, List.of());
                } else {
                    return new ReviewOpenGrade(false, "wrong", null, null, null, null, List.of());
                }
            }
            boolean ok = projector.gradeBlank(block, answer);
            return new ReviewOpenGrade(ok, ok ? "exact" : "wrong", null, null, null, null, List.of());
        }
    }

    private void verifyOwnedCourse(UUID userId, UUID courseId) {
        Integer found = jdbc.sql("SELECT COUNT(*) FROM core.courses WHERE id = :cid AND user_id = :uid")
                .param("cid", courseId).param("uid", userId).query(Integer.class).single();
        if (found == null || found == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "COURSE_NOT_FOUND", "Không tìm thấy khóa học.");
        }
    }
}
