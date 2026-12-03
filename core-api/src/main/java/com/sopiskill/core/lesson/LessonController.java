package com.sopiskill.core.lesson;

import com.fasterxml.jackson.core.type.TypeReference;
import com.sopiskill.core.common.ApiException;
import com.sopiskill.core.common.IdCodec;
import com.sopiskill.core.common.JsonHelper;
import com.sopiskill.core.config.SopiProperties;
import com.sopiskill.core.gamification.GamificationService;
import com.sopiskill.core.internal.AiEngineClient;
import com.sopiskill.core.memory.LearnerMemoryService;
import com.sopiskill.core.review.BayesianMasteryService;
import com.sopiskill.core.review.Fsrs6Scheduler;
import com.sopiskill.core.security.AuthPrincipal;
import com.sopiskill.core.security.CsrfValidator;
import com.sopiskill.core.security.RateLimiterService;
import com.sopiskill.core.sources.CitationLinkResolver;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lesson retrieval (0 answer keys), single-transaction Attempt + XP + Streak + Mastery + FSRS,
 * and Wave 4 per-block grading + bounded AI short-answer dispute.
 */
@RestController
@RequestMapping("/v1/lessons")
public class LessonController {

    private final JdbcClient jdbc;
    private final JsonHelper json;
    private final PublicBlockProjector projector;
    private final CsrfValidator csrf;
    private final RateLimiterService rateLimiter;
    private final AiEngineClient aiEngine;
    private final GamificationService gamification;
    private final SopiProperties props;
    private final BayesianMasteryService masteryService;
    private final Fsrs6Scheduler fsrs;
    private final TransactionTemplate txTemplate;
    private final LearnerMemoryService learnerMemory;

    public LessonController(
            JdbcClient jdbc,
            JsonHelper json,
            PublicBlockProjector projector,
            CsrfValidator csrf,
            RateLimiterService rateLimiter,
            AiEngineClient aiEngine,
            GamificationService gamification,
            SopiProperties props,
            BayesianMasteryService masteryService,
            Fsrs6Scheduler fsrs,
            TransactionTemplate txTemplate,
            LearnerMemoryService learnerMemory
    ) {
        this.jdbc = jdbc;
        this.json = json;
        this.projector = projector;
        this.csrf = csrf;
        this.rateLimiter = rateLimiter;
        this.aiEngine = aiEngine;
        this.gamification = gamification;
        this.props = props;
        this.masteryService = masteryService;
        this.fsrs = fsrs;
        this.txTemplate = txTemplate;
        this.learnerMemory = learnerMemory;
    }

    public record AnswerItem(@NotNull Integer index, Object answer, Integer durationMs) {}

    public record AttemptRequest(
            @NotBlank String clientAttemptId,
            @NotNull Integer contentVersion,
            @NotNull List<AnswerItem> answers,
            Integer totalDurationMs
    ) {}

    public record BlockGradeRequest(
            @NotNull Integer contentVersion,
            Object answer,
            Boolean dispute,
            String disputeReason,
            Integer durationMs
    ) {}

    public record DisputeGradeRequest(String reason) {}

    @GetMapping("/{lessonId}")
    public Map<String, Object> getLesson(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String lessonId,
            @RequestParam(defaultValue = "0") int prefetch,
            @RequestHeader(value = "X-Client-Blocks", required = false) String clientBlocksHeader,
            HttpServletResponse response
    ) {
        UUID lid = IdCodec.parse(lessonId, "lsn");
        var lesson = loadOwnedLesson(principal.userId(), lid);
        if (prefetch == 1) {
            response.setHeader("Cache-Control", "private, max-age=30");
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> privateBlocks = (List<Map<String, Object>>) lesson.get("blocks");
        int contentVersion = ((Number) lesson.get("contentVersion")).intValue();
        var clientCaps = PublicBlockProjector.parseClientCapabilities(clientBlocksHeader);

        List<Map<String, Object>> citations = jdbc.sql("""
                SELECT lc.id, lc.source_id, lc.source_version, lc.chunk_id, lc.page_number,
                       lc.section_anchor, lc.evidence_text, lc.validation_status,
                       s.title AS source_title, s.canonical_url AS source_url,
                       s.author AS source_author, s.publisher AS source_publisher,
                       s.license_info AS source_license, s.pedagogy_tier AS source_tier,
                       s.verification_status AS source_verification_status
                FROM core.lesson_citations lc
                JOIN core.sources s ON s.id = lc.source_id
                WHERE lc.lesson_id = :lid
                """)
                .param("lid", lid)
                .query((rs, rowNum) -> {
                    String canonicalUrl = rs.getString("source_url");
                    String anchor = rs.getString("section_anchor");
                    String title = rs.getString("source_title");
                    String author = rs.getString("source_author");
                    String publisher = rs.getString("source_publisher");
                    String licenseInfo = rs.getString("source_license");
                    Map<String, Object> c = new LinkedHashMap<>();
                    c.put("citationId", IdCodec.format("cit", rs.getObject("id", UUID.class)));
                    c.put("sourceId", IdCodec.format("src", rs.getObject("source_id", UUID.class)));
                    c.put("sourceVersion", rs.getString("source_version"));
                    c.put("chunkId", rs.getString("chunk_id"));
                    c.put("pageNumber", rs.getObject("page_number"));
                    c.put("sectionAnchor", anchor);
                    c.put("evidenceText", rs.getString("evidence_text"));
                    c.put("validationStatus", rs.getString("validation_status"));
                    c.put("sourceTitle", title);
                    c.put("sourceUrl", CitationLinkResolver.resolveDeepLink(canonicalUrl, anchor));
                    c.put("author", author);
                    c.put("publisher", publisher);
                    c.put("licenseInfo", licenseInfo);
                    c.put("attributionText", formatAttributionText(title, author, publisher, licenseInfo, canonicalUrl));
                    c.put("sourceVerificationStatus", rs.getString("source_verification_status"));
                    return c;
                })
                .list();

        UUID courseUuid = (UUID) lesson.get("courseUuid");
        List<Map<String, Object>> attributions = jdbc.sql("""
                SELECT DISTINCT s.id, s.title, s.author, s.publisher, s.license_info,
                       s.canonical_url, s.pedagogy_tier, s.commercial_safe
                FROM core.course_sources cs
                JOIN core.sources s ON s.id = cs.source_id
                WHERE cs.course_id = :cid
                ORDER BY s.title ASC
                """)
                .param("cid", courseUuid)
                .query((rs, rowNum) -> {
                    String title = rs.getString("title");
                    String author = rs.getString("author");
                    String publisher = rs.getString("publisher");
                    String licenseInfo = rs.getString("license_info");
                    String canonicalUrl = rs.getString("canonical_url");
                    Map<String, Object> a = new LinkedHashMap<>();
                    a.put("sourceId", IdCodec.format("src", rs.getObject("id", UUID.class)));
                    a.put("title", title);
                    a.put("author", author);
                    a.put("publisher", publisher);
                    a.put("licenseInfo", licenseInfo);
                    a.put("canonicalUrl", canonicalUrl);
                    a.put("pedagogyTier", rs.getString("pedagogy_tier"));
                    a.put("commercialSafe", rs.getBoolean("commercial_safe"));
                    a.put("attributionText", formatAttributionText(title, author, publisher, licenseInfo, canonicalUrl));
                    return a;
                })
                .list();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", IdCodec.format("lsn", lid));
        out.put("courseId", IdCodec.format("crs", courseUuid));
        out.put("title", lesson.get("title"));
        out.put("orderIndex", lesson.get("orderIndex"));
        out.put("contentVersion", contentVersion);
        out.put("status", lesson.get("status"));
        out.put("estimatedMinutes", lesson.get("estimatedMinutes"));
        out.put("kind", lesson.get("kind"));
        out.put("format", lesson.get("format"));
        out.put("blocks", projector.toPublicBlocks(lid, contentVersion, privateBlocks, clientCaps));
        out.put("reel", props.reelEnabled() ? lesson.get("reel") : null);
        out.put("reelStatus", props.reelEnabled() ? lesson.get("reelStatus") : "disabled");
        out.put("grounding", lesson.get("grounding"));
        out.put("citations", citations);
        out.put("attributions", attributions);
        out.put("evidenceNotice", lesson.get("evidenceNotice"));
        return out;
    }

    private static final java.util.regex.Pattern SAFE_REEL_CLIP_ID =
            java.util.regex.Pattern.compile("^[a-zA-Z0-9_-]{1,80}\\.(wav|mp3|ogg|webm)$");
    private static final java.util.Set<String> ALLOWED_AUDIO_MIME = java.util.Set.of(
            "audio/wav", "audio/mpeg", "audio/ogg", "audio/webm"
    );

    @GetMapping("/{lessonId}/reel/audio/{clipId}")
    public ResponseEntity<byte[]> getReelAudio(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String lessonId,
            @PathVariable String clipId,
            HttpServletRequest request
    ) {
        if (!props.reelEnabled()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "REEL_DISABLED", "Tính năng Reel đang tắt.");
        }
        rateLimiter.check(request, "reel_audio", 240, 60);
        if (!SAFE_REEL_CLIP_ID.matcher(clipId).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REEL_CLIP", "Mã âm thanh Reel không hợp lệ.");
        }

        UUID lid = IdCodec.parse(lessonId, "lsn");
        var lesson = loadOwnedLesson(principal.userId(), lid);
        UUID courseUuid = (UUID) lesson.get("courseUuid");

        // Verify this clip actually belongs to this owned lesson in core.media_calls (no cross-lesson traversal)
        var mediaRow = jdbc.sql("""
                        SELECT content_type
                        FROM core.media_calls
                        WHERE lesson_id = :lid AND clip_id = :clip
                        ORDER BY created_at DESC
                        LIMIT 1
                        """)
                .param("lid", lid)
                .param("clip", clipId)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "REEL_AUDIO_NOT_FOUND", "Không tìm thấy tệp âm thanh Reel."));

        String formattedCourseId = IdCodec.format("crs", courseUuid);
        String formattedLessonId = IdCodec.format("lsn", lid);
        String internalPath = "/internal/reels/audio/" + formattedCourseId + "/" + formattedLessonId + "/" + clipId;
        var upstream = aiEngine.getBinary(internalPath, "reel_" + clipId);
        if (upstream.statusCode() == 404) {
            throw new ApiException(HttpStatus.NOT_FOUND, "REEL_AUDIO_NOT_FOUND", "Không tìm thấy tệp âm thanh Reel.");
        }
        if (upstream.statusCode() < 200 || upstream.statusCode() >= 300) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "REEL_AUDIO_UPSTREAM_ERROR", "Không thể tải âm thanh Reel.");
        }

        String rawType = upstream.headers().firstValue("content-type").orElse(mediaRow).split(";")[0].trim().toLowerCase();
        String safeType = ALLOWED_AUDIO_MIME.contains(rawType) ? rawType : "audio/wav";

        return ResponseEntity.ok()
                .header("Content-Type", safeType)
                .header("Cache-Control", "private, max-age=86400")
                .header("Accept-Ranges", "bytes")
                .header("X-Content-Type-Options", "nosniff")
                .body(upstream.body());
    }

    private static String formatAttributionText(
            String title,
            String author,
            String publisher,
            String licenseInfo,
            String canonicalUrl
    ) {
        StringBuilder sb = new StringBuilder();
        if (title != null && !title.isBlank()) sb.append(title.trim());
        if (author != null && !author.isBlank()) sb.append(" — ").append(author.trim());
        if (publisher != null && !publisher.isBlank()) sb.append(" (").append(publisher.trim()).append(")");
        if (licenseInfo != null && !licenseInfo.isBlank()) sb.append(" · ").append(licenseInfo.trim());
        if (canonicalUrl != null && canonicalUrl.toLowerCase().contains("openstax.org")) {
            sb.append(" · Access for free at openstax.org");
        }
        return sb.toString();
    }

    @PostMapping("/{lessonId}/retry")
    @Transactional
    public Map<String, Object> retryLesson(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String lessonId,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        rateLimiter.check(request, "lesson_retry", 20, 60);
        UUID lid = IdCodec.parse(lessonId, "lsn");
        var lesson = loadOwnedLesson(principal.userId(), lid);
        UUID cid = (UUID) lesson.get("courseUuid");

        String unitTitle = jdbc.sql("""
                SELECT u.title FROM core.units u
                JOIN core.lessons l ON l.unit_id = u.id
                WHERE l.id = :lid
                """).param("lid", lid).query(String.class).single();
        String topic = jdbc.sql("SELECT topic FROM core.courses WHERE id = :cid")
                .param("cid", cid).query(String.class).single();

        jdbc.sql("UPDATE core.lessons SET status = 'queued', updated_at = now() WHERE id = :lid")
                .param("lid", lid)
                .update();

        UUID jobId = UUID.randomUUID();
        String idempKey = "retry_lsn_" + lid + "_" + jobId;
        jdbc.sql("""
                INSERT INTO core.generation_jobs (
                    id, course_id, idempotency_key, status, stage, lessons_done, lessons_total, attempts, dispatched
                ) VALUES (
                    :jid, :cid, :idem, 'queued', 'lessons', 0, 1, 1, TRUE
                )
                """)
                .param("jid", jobId)
                .param("cid", cid)
                .param("idem", idempKey)
                .update();

        aiEngine.enqueueLlmJob(Map.of(
                "jobId", IdCodec.format("job", jobId),
                "idempotencyKey", idempKey,
                "jobType", "generate_lesson",
                "ownerId", IdCodec.format("usr", principal.userId()),
                "courseId", IdCodec.format("crs", cid),
                "correlationId", "cor_" + jobId.toString().replace("-", "").substring(0, 16),
                "attempt", 1,
                "payload", Map.of(
                        "topic", topic,
                        "language", lesson.getOrDefault("language", "vi"),
                        "unitTitle", unitTitle,
                        "lessonTitle", lesson.get("title"),
                        "lessonIds", List.of(IdCodec.format("lsn", lid)),
                        "contentVersion", ((Number) lesson.get("contentVersion")).intValue(),
                        "reelEnabled", props.reelEnabled()
                )
        ));

        return Map.of(
                "lessonId", IdCodec.format("lsn", lid),
                "jobId", IdCodec.format("job", jobId),
                "status", "queued"
        );
    }

    @PostMapping("/{lessonId}/attempts")
    public Map<String, Object> submitAttempt(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String lessonId,
            @Valid @RequestBody AttemptRequest body,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        rateLimiter.check(request, "lesson_attempt", 60, 60);

        UUID uid = principal.userId();
        UUID lid = IdCodec.parse(lessonId, "lsn");
        var lesson = loadOwnedLesson(uid, lid);
        UUID courseId = (UUID) lesson.get("courseUuid");
        int currentVersion = ((Number) lesson.get("contentVersion")).intValue();
        String language = String.valueOf(lesson.getOrDefault("language", "vi"));

        if (!body.contentVersion().equals(currentVersion)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "CONTENT_VERSION_STALE",
                    "Nội dung bài học đã được cập nhật, hãy tải lại trang.",
                    Map.of("currentVersion", currentVersion)
            );
        }

        // Lock user row (`SELECT ... FOR UPDATE`) to serialize concurrent attempt XP/streak/hearts/mastery/milestones/league writes!
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> privateBlocks = (List<Map<String, Object>>) lesson.get("blocks");
        Map<Integer, Object> answersByIndex = new LinkedHashMap<>();
        Map<Integer, Integer> durationsByIndex = new LinkedHashMap<>();
        for (AnswerItem item : body.answers()) {
            answersByIndex.put(item.index(), item.answer());
            if (item.durationMs() != null && item.durationMs() > 0) {
                durationsByIndex.put(item.index(), Math.min(item.durationMs(), 600_000));
            }
        }

        // Pre-resolve open-ended blocks (`short` & non-exact single `blank`) OUTSIDE any PostgreSQL write lock
        Map<Integer, OpenGradeEvaluation> openGradesByIndex = new LinkedHashMap<>();
        for (int i = 0; i < privateBlocks.size(); i++) {
            Map<String, Object> blk = privateBlocks.get(i);
            if (!projector.isGradable(blk) || !projector.isOpenResponseBlock(blk)) continue;
            Object givenAns = answersByIndex.get(i);
            if (projector.gradeOpenExact(blk, givenAns)) {
                List<String> kps = projector.extractKeyPoints(blk);
                openGradesByIndex.put(i, new OpenGradeEvaluation(
                        true, "got_it", "exact", "Chính xác!", kps,
                        1.0, 1.0, 0.0, null, null, buildAllPassedChecks(kps), false
                ));
                continue;
            }
            String ansStr = givenAns == null ? "" : String.valueOf(givenAns).trim();
            OpenGradeEvaluation cached = ansStr.isEmpty()
                    ? null
                    : findCachedOpenGrade(uid, lid, currentVersion, i, ansStr);
            if (cached != null) {
                openGradesByIndex.put(i, cached);
            } else {
                openGradesByIndex.put(i, evaluateOpenBlockOutsideTx(lid, i, language, blk, givenAns, false));
            }
        }

        return txTemplate.execute(txStatus -> {
        Instant now = Instant.now();
        var userRow = jdbc.sql("""
                SELECT xp, streak_days, best_streak_days, last_active_day, last_active_date,
                       streak_freezes, hearts, hearts_refill_at, timezone
                FROM core.users
                WHERE id = :uid
                FOR UPDATE
                """)
                .param("uid", uid)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("xp", rs.getInt("xp"));
                    m.put("streakDays", rs.getInt("streak_days"));
                    m.put("bestStreakDays", rs.getInt("best_streak_days"));
                    var lad = rs.getDate("last_active_day");
                    if (lad == null) lad = rs.getDate("last_active_date");
                    m.put("lastActiveDay", lad == null ? null : lad.toLocalDate());
                    m.put("streakFreezes", rs.getInt("streak_freezes"));
                    m.put("hearts", rs.getInt("hearts"));
                    var ra = rs.getTimestamp("hearts_refill_at");
                    m.put("heartsRefillAt", ra == null ? null : ra.toInstant());
                    m.put("timezone", rs.getString("timezone"));
                    return m;
                })
                .single();

        int currentXp = ((Number) userRow.get("xp")).intValue();

        // Idempotency check AFTER locking user row so 20 concurrent requests with same clientAttemptId never double-award XP!
        var existingOpt = jdbc.sql("""
                SELECT id, correct, total, results_json
                FROM core.lesson_attempts
                WHERE lesson_id = :lid AND user_id = :uid AND client_attempt_id = :cid
                """)
                .param("lid", lid)
                .param("uid", uid)
                .param("cid", body.clientAttemptId().trim())
                .query((rs, rowNum) -> {
                    List<Map<String, Object>> storedResults = json.fromJson(
                            rs.getString("results_json"),
                            new TypeReference<List<Map<String, Object>>>() {}
                    );
                    var effectiveHearts = gamification.computeEffectiveHearts(
                            ((Number) userRow.get("hearts")).intValue(),
                            (Instant) userRow.get("heartsRefillAt"),
                            now
                    );
                    Map<String, Object> rewards = new LinkedHashMap<>();
                    rewards.put("xp", currentXp);
                    rewards.put("xpEarned", 0);
                    rewards.put("streakDays", userRow.get("streakDays"));
                    rewards.put("bestStreakDays", userRow.get("bestStreakDays"));
                    rewards.put("streakFreezes", userRow.get("streakFreezes"));
                    rewards.put("freezeConsumed", false);
                    rewards.put("freezeEarned", false);
                    rewards.put("hearts", effectiveHearts.hearts());
                    rewards.put("heartsMax", effectiveHearts.heartsMax());
                    rewards.put("heartsRefillAt", effectiveHearts.heartsRefillAt() == null ? null : effectiveHearts.heartsRefillAt().toString());
                    rewards.put("heartLost", false);

                    Map<String, Object> dupOut = new LinkedHashMap<>();
                    dupOut.put("attemptId", IdCodec.format("att", rs.getObject("id", UUID.class)));
                    dupOut.put("duplicate", true);
                    dupOut.put("score", Map.of("correct", rs.getInt("correct"), "total", rs.getInt("total")));
                    dupOut.put("rewards", rewards);
                    dupOut.put("results", storedResults);
                    dupOut.put("unitBreakdown", GamificationService.buildUnitBreakdown(storedResults));
                    dupOut.put("newlyEarnedMilestones", List.of());
                    dupOut.put("reviewCardCreated", false);
                    return dupOut;
                })
                .optional();

        if (existingOpt.isPresent()) {
            return existingOpt.get();
        }

        // Enforce Hearts availability (409 OUT_OF_HEARTS when HEARTS_ENFORCEMENT_ENABLED=true and hearts==0)
        gamification.checkHeartsAvailableOrThrow(
                ((Number) userRow.get("hearts")).intValue(),
                (Instant) userRow.get("heartsRefillAt"),
                now
        );

        // Load prior per-block check telemetry (2-Try Graduated Hint + solution reveal tracking)
        Map<Integer, int[]> priorCheckStats = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT block_index,
                       COUNT(*) FILTER (WHERE correct = FALSE) AS failures,
                       MAX(CASE WHEN solution_revealed THEN 1 ELSE 0 END) AS revealed,
                       MIN(duration_ms) AS min_dur
                FROM core.block_check_events
                WHERE user_id = :uid AND lesson_id = :lid AND content_version = :ver
                GROUP BY block_index
                """)
                .param("uid", uid)
                .param("lid", lid)
                .param("ver", currentVersion)
                .query((rs, rowNum) -> {
                    int bIdx = rs.getInt("block_index");
                    int fails = rs.getInt("failures");
                    int rev = rs.getInt("revealed");
                    Integer minDur = rs.getObject("min_dur", Integer.class);
                    priorCheckStats.put(bIdx, new int[] { fails, rev, minDur == null ? -1 : minDur });
                    return bIdx;
                })
                .list();

        // Detect blocks where learner consulted Sopi Tutor before submitting
        String formattedLid = IdCodec.format("lsn", lid);
        java.util.Set<Integer> tutorConsultedBlocks = new java.util.HashSet<>(jdbc.sql("""
                SELECT DISTINCT (m.context_ref->>'blockIndex')::int
                FROM core.tutor_messages m
                JOIN core.tutor_threads t ON t.id = m.thread_id
                WHERE m.user_id = :uid AND t.course_id = :cid AND m.role = 'user'
                  AND m.context_ref->>'lessonId' = :flid
                  AND m.context_ref->>'blockIndex' IS NOT NULL
                """)
                .param("uid", uid)
                .param("cid", courseId)
                .param("flid", formattedLid)
                .query(Integer.class)
                .list());

        // Load skills mapped to this lesson (supports 1..N concepts per lesson via Q-Matrix)
        List<Map<String, Object>> lessonSkills = jdbc.sql("""
                SELECT s.id, s.skill_key, s.title, s.bloom_level,
                       s.transferred_from_skill_id, s.transfer_similarity
                FROM core.lesson_skills ls
                JOIN core.skills s ON s.id = ls.skill_id
                WHERE ls.lesson_id = :lid
                ORDER BY s.order_index ASC, s.skill_key ASC
                """)
                .param("lid", lid)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getObject("id", UUID.class));
                    m.put("skillKey", rs.getString("skill_key"));
                    m.put("title", rs.getString("title"));
                    m.put("bloomLevel", rs.getString("bloom_level"));
                    m.put("transferredFromSkillId", rs.getObject("transferred_from_skill_id", UUID.class));
                    m.put("transferSimilarity", rs.getObject("transfer_similarity", Double.class));
                    return m;
                })
                .list();

        String learnerLevel = jdbc.sql("""
                SELECT payload->'learnerProfile'->>'currentLevel'
                FROM core.course_proposals
                WHERE course_id = :cid
                ORDER BY version DESC LIMIT 1
                """)
                .param("cid", courseId)
                .query(String.class)
                .optional()
                .orElse("beginner");

        List<Map<String, Object>> results = new ArrayList<>();
        int correct = 0;
        int total = 0;
        double effectiveSum = 0.0;
        int totalDurationMs = body.totalDurationMs() != null && body.totalDurationMs() > 0
                ? Math.min(body.totalDurationMs(), 3_600_000)
                : 0;
        boolean computeDurationSum = (totalDurationMs == 0);
        Integer firstWeakBlockIdx = null;
        double lowestBlockEff = 2.0;

        // Per-skill evidence accumulator for this attempt
        Map<UUID, List<double[]>> skillEvidence = new LinkedHashMap<>(); // [yEff, bloomWeight]
        Map<String, Map<String, Object>> conceptAgg = new LinkedHashMap<>();
        List<Map<String, Object>> detectedMisconceptions = new ArrayList<>();

        for (int i = 0; i < privateBlocks.size(); i++) {
            Map<String, Object> blk = privateBlocks.get(i);
            String btype = String.valueOf(blk.getOrDefault("type", ""));
            if (!projector.isGradable(blk)) continue;
            total++;
            Object givenAns = answersByIndex.get(i);
            OpenGradeEvaluation openEval = openGradesByIndex.get(i);
            boolean ok = openEval != null
                    ? openEval.correct()
                    : projector.gradeBlock(lid, currentVersion, i, blk, givenAns);
            if (ok) correct++;

            int[] stats = priorCheckStats.get(i);
            int priorFailures = stats == null ? 0 : stats[0];
            boolean solRevealed = stats != null && stats[1] == 1;
            Integer durMs = durationsByIndex.get(i);
            if (durMs == null && stats != null && stats[2] > 0) durMs = stats[2];
            if (computeDurationSum && durMs != null) totalDurationMs += durMs;
            boolean consulted = tutorConsultedBlocks.contains(i);

            String shortVerdict = openEval != null ? openEval.verdict() : null;
            Double calibratedScore = openEval != null ? openEval.calibratedScore() : null;
            Double sensorConfidence = openEval != null ? openEval.sensorConfidence() : null;

            double yEff = BayesianMasteryService.computeSoftEffectiveCredit(
                    ok, priorFailures, solRevealed, consulted, durMs, btype, shortVerdict, calibratedScore
            );
            effectiveSum += yEff;
            if (yEff < lowestBlockEff) {
                lowestBlockEff = yEff;
                firstWeakBlockIdx = i;
            }

            String cogLevel = projector.extractCognitiveLevel(blk);
            double weight = BayesianMasteryService.sensorAdjustedWeight(
                    BayesianMasteryService.bloomWeight(cogLevel),
                    sensorConfidence
            );
            String conceptKey = projector.extractConceptKey(blk);

            List<Map<String, Object>> matchedSkills = List.of();
            if (conceptKey != null) {
                matchedSkills = lessonSkills.stream()
                        .filter(s -> conceptKey.equals(s.get("skillKey")))
                        .toList();
            }
            if (matchedSkills.isEmpty()) {
                matchedSkills = lessonSkills;
            }
            UUID primarySkillId = matchedSkills.isEmpty() ? null : (UUID) matchedSkills.getFirst().get("id");
            for (Map<String, Object> sk : matchedSkills) {
                UUID sid = (UUID) sk.get("id");
                skillEvidence.computeIfAbsent(sid, k -> new ArrayList<>()).add(new double[] { yEff, weight });
                String sKey = String.valueOf(sk.get("skillKey"));
                Map<String, Object> cAgg = conceptAgg.computeIfAbsent(sKey, k -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("skillKey", sKey);
                    m.put("title", String.valueOf(sk.get("title")));
                    m.put("bloomLevel", String.valueOf(sk.get("bloomLevel")));
                    m.put("correct", 0);
                    m.put("total", 0);
                    m.put("firstTryCorrect", 0);
                    m.put("yEffSum", 0.0);
                    return m;
                });
                cAgg.put("total", ((Number) cAgg.get("total")).intValue() + 1);
                if (ok) cAgg.put("correct", ((Number) cAgg.get("correct")).intValue() + 1);
                if (ok && priorFailures == 0 && !solRevealed) {
                    cAgg.put("firstTryCorrect", ((Number) cAgg.get("firstTryCorrect")).intValue() + 1);
                }
                cAgg.put("yEffSum", ((Number) cAgg.get("yEffSum")).doubleValue() + yEff);
            }

            if (yEff < 0.80) {
                var diag = projector.extractDiagnosticHint(blk, givenAns);
                String mcode = openEval != null && openEval.misconceptionCode() != null
                        ? openEval.misconceptionCode()
                        : diag.misconceptionCode();
                String mhint = openEval != null && openEval.diagnosticHint() != null
                        ? openEval.diagnosticHint()
                        : diag.diagnosticHint();
                upsertLearnerMistake(
                        uid, courseId, lid, primarySkillId, i, currentVersion, btype,
                        mcode, mhint, givenAns
                );
                detectedMisconceptions.add(Map.of(
                        "blockIndex", i,
                        "code", mcode,
                        "hint", mhint,
                        "conceptKey", conceptKey == null ? "" : conceptKey
                ));
            } else if (yEff >= 0.99) {
                incrementMistakeResolvedProgress(uid, lid, currentVersion, i);
            }

            Map<String, Object> resItem = new LinkedHashMap<>();
            resItem.put("index", i);
            resItem.put("type", btype);
            resItem.put("correct", ok);
            resItem.put("effectiveCredit", Math.round(yEff * 100.0) / 100.0);
            resItem.put("priorFailures", priorFailures);
            if (conceptKey != null) resItem.put("conceptKey", conceptKey);
            resItem.put("solution", projector.solutionFor(blk));
            results.add(resItem);
        }

        boolean completed = PublicBlockProjector.isCompleted(correct, total);
        double effectiveScore = total == 0 ? 1.0 : (effectiveSum / total);
        int rawXp = gamification.computeRawLessonXp(correct, total, completed);

        Integer prevAwarded = jdbc.sql("""
                SELECT COALESCE(SUM(xp_earned), 0)
                FROM core.lesson_attempts
                WHERE user_id = :uid AND lesson_id = :lid AND content_version = :ver
                """)
                .param("uid", uid)
                .param("lid", lid)
                .param("ver", currentVersion)
                .query(Integer.class)
                .single();
        int alreadyAwarded = prevAwarded == null ? 0 : prevAwarded;
        int xpEarned = Math.max(0, rawXp - alreadyAwarded);

        Map<String, Object> telemetryMap = new LinkedHashMap<>();
        telemetryMap.put("firstTryCorrect", results.stream().filter(r -> Boolean.TRUE.equals(r.get("correct")) && ((Number) r.get("priorFailures")).intValue() == 0).count());
        telemetryMap.put("effectiveScore", Math.round(effectiveScore * 1000.0) / 1000.0);
        telemetryMap.put("tutorConsultedBlocks", tutorConsultedBlocks.size());

        UUID attemptId = UUID.randomUUID();
        try {
            jdbc.sql("""
                    INSERT INTO core.lesson_attempts (
                        id, lesson_id, user_id, client_attempt_id, content_version,
                        correct, total, completed, xp_earned, answers_json, results_json,
                        duration_ms, effective_score, telemetry_json
                    ) VALUES (
                        :id, :lid, :uid, :caid, :ver, :correct, :total, :completed, :xpEarned,
                        CAST(:answers AS jsonb), CAST(:results AS jsonb),
                        :durMs, :effScore, CAST(:tel AS jsonb)
                    )
                    """)
                    .param("id", attemptId)
                    .param("lid", lid)
                    .param("uid", uid)
                    .param("caid", body.clientAttemptId().trim())
                    .param("ver", currentVersion)
                    .param("correct", correct)
                    .param("total", total)
                    .param("completed", completed)
                    .param("xpEarned", xpEarned)
                    .param("answers", json.toJson(body.answers()))
                    .param("results", json.toJson(results))
                    .param("durMs", totalDurationMs > 0 ? totalDurationMs : null)
                    .param("effScore", effectiveScore)
                    .param("tel", json.toJson(telemetryMap))
                    .update();
        } catch (DataIntegrityViolationException dup) {
            return Map.of(
                    "attemptId", IdCodec.format("att", attemptId),
                    "duplicate", true,
                    "score", Map.of("correct", correct, "total", total),
                    "rewards", Map.of("xp", currentXp, "xpEarned", 0),
                    "results", results,
                    "unitBreakdown", GamificationService.buildUnitBreakdown(results),
                    "newlyEarnedMilestones", List.of(),
                    "reviewCardCreated", false
            );
        }

        // Update XP + Timezone Streak/Freeze + Hearts + Daily Activity + Milestones + League inside 1 ACID transaction
        var gamResult = gamification.applyAttemptRewards(
                uid, courseId, lid, userRow, correct, total, completed, xpEarned, now
        );

        if (xpEarned > 0) {
            jdbc.sql("""
                    INSERT INTO core.xp_events (id, user_id, lesson_id, attempt_id, amount, reason)
                    VALUES (:id, :uid, :lid, :aid, :amt, 'lesson_attempt')
                    """)
                    .param("id", UUID.randomUUID())
                    .param("uid", uid)
                    .param("lid", lid)
                    .param("aid", attemptId)
                    .param("amt", xpEarned)
                    .update();
        }

        // Update Neuro-Symbolic Beta-Binomial Proficiency + FSRS-6 Stability inside the same ACID transaction
        UUID weakestSkillId = null;
        double lowestSkillScore = 2.0;
        for (Map<String, Object> sk : lessonSkills) {
            UUID skillId = (UUID) sk.get("id");
            List<double[]> evList = skillEvidence.getOrDefault(skillId, List.of());
            if (evList.isEmpty() && total > 0) {
                evList = List.of(new double[] { effectiveScore, 1.0 });
            }
            if (evList.isEmpty()) continue;

            var existingRow = jdbc.sql("""
                    SELECT alpha, beta, effective_evidence, stability, difficulty, last_review_at,
                           attempts, correct, total
                    FROM core.skill_mastery
                    WHERE user_id = :uid AND skill_id = :sid
                    """)
                    .param("uid", uid)
                    .param("sid", skillId)
                    .query((rs, rowNum) -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("alpha", rs.getDouble("alpha"));
                        m.put("beta", rs.getDouble("beta"));
                        m.put("effectiveEvidence", rs.getDouble("effective_evidence"));
                        m.put("stability", rs.getDouble("stability"));
                        m.put("difficulty", rs.getDouble("difficulty"));
                        var lra = rs.getTimestamp("last_review_at");
                        m.put("lastReviewAt", lra == null ? null : lra.toInstant());
                        m.put("attempts", rs.getInt("attempts"));
                        m.put("correct", rs.getInt("correct"));
                        m.put("total", rs.getInt("total"));
                        return m;
                    })
                    .optional();

            double curAlpha;
            double curBeta;
            double curEvidence = 0.0;
            double curStability = 1.0;
            double curDifficulty = 5.0;
            Instant curLastReview = null;
            int prevAttempts = 0;

            if (existingRow.isPresent()) {
                var r = existingRow.get();
                curAlpha = ((Number) r.get("alpha")).doubleValue();
                curBeta = ((Number) r.get("beta")).doubleValue();
                curEvidence = ((Number) r.get("effectiveEvidence")).doubleValue();
                curStability = ((Number) r.get("stability")).doubleValue();
                curDifficulty = ((Number) r.get("difficulty")).doubleValue();
                curLastReview = (Instant) r.get("lastReviewAt");
                prevAttempts = ((Number) r.get("attempts")).intValue();
            } else {
                UUID transferredId = (UUID) sk.get("transferredFromSkillId");
                Double transferSim = (Double) sk.get("transferSimilarity");
                Double transferredProf = null;
                if (transferredId != null) {
                    transferredProf = jdbc.sql("""
                            SELECT alpha / NULLIF(alpha + beta, 0)
                            FROM core.skill_mastery
                            WHERE user_id = :uid AND skill_id = :tsid
                            """)
                            .param("uid", uid)
                            .param("tsid", transferredId)
                            .query(Double.class)
                            .optional()
                            .orElse(null);
                }
                var prior = BayesianMasteryService.initialPrior(learnerLevel, transferSim, transferredProf);
                curAlpha = prior.alpha();
                curBeta = prior.beta();
            }

            int openMistakes = jdbc.sql("""
                    SELECT COUNT(*) FROM core.learner_mistakes
                    WHERE user_id = :uid AND skill_id = :sid AND status = 'open'
                    """)
                    .param("uid", uid).param("sid", skillId).query(Integer.class).single();

            BayesianMasteryService.MasteryUpdate lastUpd = null;
            for (int eIdx = 0; eIdx < evList.size(); eIdx++) {
                double[] ev = evList.get(eIdx);
                lastUpd = masteryService.updateSkillMastery(
                        curAlpha, curBeta, curEvidence, curStability, curDifficulty,
                        curLastReview, prevAttempts + eIdx, ev[0], ev[1], openMistakes, now
                );
                curAlpha = lastUpd.alpha();
                curBeta = lastUpd.beta();
                curEvidence = lastUpd.effectiveEvidence();
                curStability = lastUpd.stability();
                curDifficulty = lastUpd.difficulty();
                curLastReview = now;
            }
            if (lastUpd == null) continue;

            if (lastUpd.effectiveMastery() < lowestSkillScore) {
                lowestSkillScore = lastUpd.effectiveMastery();
                weakestSkillId = skillId;
            }

            jdbc.sql("""
                    INSERT INTO core.skill_mastery (
                        id, user_id, course_id, skill_id, mastery_score, method,
                        attempts, correct, total, pass_threshold, last_attempt_at,
                        alpha, beta, effective_evidence, stability, difficulty, last_review_at, olm_state
                    ) VALUES (
                        :id, :uid, :cid, :sid, :score, 'neuro_symbolic_beta_fsrs6',
                        1, :correct, :total, 0.7, now(),
                        :alpha, :beta, :ev, :stab, :diff, :lra, :olm
                    )
                    ON CONFLICT (user_id, skill_id) DO UPDATE SET
                        mastery_score = :score,
                        method = 'neuro_symbolic_beta_fsrs6',
                        attempts = core.skill_mastery.attempts + 1,
                        correct = core.skill_mastery.correct + :correct,
                        total = core.skill_mastery.total + :total,
                        last_attempt_at = now(),
                        alpha = :alpha,
                        beta = :beta,
                        effective_evidence = :ev,
                        stability = :stab,
                        difficulty = :diff,
                        last_review_at = :lra,
                        olm_state = :olm
                    """)
                    .param("id", UUID.randomUUID())
                    .param("uid", uid)
                    .param("cid", courseId)
                    .param("sid", skillId)
                    .param("score", lastUpd.effectiveMastery())
                    .param("correct", correct)
                    .param("total", total)
                    .param("alpha", lastUpd.alpha())
                    .param("beta", lastUpd.beta())
                    .param("ev", lastUpd.effectiveEvidence())
                    .param("stab", lastUpd.stability())
                    .param("diff", lastUpd.difficulty())
                    .param("lra", java.sql.Timestamp.from(now))
                    .param("olm", lastUpd.olmState())
                    .update();
        }

        // Create initial FSRS-6 review card calibrated from clean effectiveScore on first attempt
        int initRating = Fsrs6Scheduler.initialRatingFromEffectiveScore(effectiveScore);
        Fsrs6Scheduler.ReviewOutcome initCard = fsrs.initialState(initRating);
        Instant initDue = now.plusSeconds(initCard.intervalHours() * 3600L);
        int createdCard = jdbc.sql("""
                INSERT INTO core.review_cards (
                    id, user_id, course_id, lesson_id, skill_id, card_kind, target_block_index,
                    state, stability, difficulty, due_at, last_review_at, scheduler_version,
                    reps, lapses, elapsed_days, scheduled_days
                )
                VALUES (
                    :id, :uid, :cid, :lid, :sid, :ckind, :tbidx,
                    :state, :stab, :diff, :due, :lra, :sver,
                    1, :lapses, 0.0, :sdays
                )
                ON CONFLICT (user_id, lesson_id) DO NOTHING
                """)
                .param("id", UUID.randomUUID())
                .param("uid", uid)
                .param("cid", courseId)
                .param("lid", lid)
                .param("sid", weakestSkillId)
                .param("ckind", firstWeakBlockIdx != null && lowestBlockEff < 0.80 ? "mistake_retry" : "lesson_recall")
                .param("tbidx", firstWeakBlockIdx)
                .param("state", initCard.nextState())
                .param("stab", initCard.nextStability())
                .param("diff", initCard.nextDifficulty())
                .param("due", java.sql.Timestamp.from(initDue))
                .param("lra", java.sql.Timestamp.from(now))
                .param("sver", Fsrs6Scheduler.SCHEDULER_VERSION)
                .param("lapses", initCard.nextLapses())
                .param("sdays", initCard.scheduledDays())
                .update();

        List<Map<String, Object>> conceptBreakdown = new ArrayList<>();
        for (Map<String, Object> c : conceptAgg.values()) {
            int tot = ((Number) c.get("total")).intValue();
            int okCnt = ((Number) c.get("correct")).intValue();
            int firstOk = ((Number) c.get("firstTryCorrect")).intValue();
            double ySum = ((Number) c.get("yEffSum")).doubleValue();
            conceptBreakdown.add(Map.of(
                    "skillKey", c.get("skillKey"),
                    "title", c.get("title"),
                    "bloomLevel", c.get("bloomLevel"),
                    "correct", okCnt,
                    "total", tot,
                    "firstTryCorrect", firstOk,
                    "effectivePercent", tot == 0 ? 100 : (int) Math.round((ySum / tot) * 100.0)
            ));
        }

        Map<String, Object> rewards = new LinkedHashMap<>();
        rewards.put("xp", gamResult.newXp());
        rewards.put("xpEarned", gamResult.xpEarned());
        rewards.put("streakDays", gamResult.streak().streakDays());
        rewards.put("bestStreakDays", gamResult.streak().bestStreakDays());
        rewards.put("streakFreezes", gamResult.streak().streakFreezes());
        rewards.put("freezeConsumed", gamResult.streak().freezeConsumed());
        rewards.put("freezeEarned", gamResult.streak().freezeEarned());
        rewards.put("hearts", gamResult.hearts().hearts());
        rewards.put("heartsMax", gamResult.hearts().heartsMax());
        rewards.put("heartsRefillAt", gamResult.hearts().heartsRefillAt() == null ? null : gamResult.hearts().heartsRefillAt().toString());
        rewards.put("heartLost", gamResult.heartLost());

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("attemptId", IdCodec.format("att", attemptId));
        resp.put("duplicate", false);
        resp.put("score", Map.of("correct", correct, "total", total));
        resp.put("effectiveAccuracyPercent", (int) Math.round(effectiveScore * 100.0));
        resp.put("rewards", rewards);
        resp.put("results", results);
        resp.put("unitBreakdown", GamificationService.buildUnitBreakdown(results));
        resp.put("conceptBreakdown", conceptBreakdown);
        resp.put("detectedMisconceptions", detectedMisconceptions);
        resp.put("newlyEarnedMilestones", gamResult.newlyEarnedMilestones());
        resp.put("reviewCardCreated", createdCard > 0);
        return resp;
        });
    }

    @PostMapping("/{lessonId}/blocks/{blockIndex}/grade")
    public Map<String, Object> gradeSingleBlock(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String lessonId,
            @PathVariable int blockIndex,
            @Valid @RequestBody BlockGradeRequest body,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        rateLimiter.check(request, "block_grade", 120, 60);

        UUID uid = principal.userId();
        UUID lid = IdCodec.parse(lessonId, "lsn");
        var lesson = loadOwnedLesson(uid, lid);
        int currentVersion = ((Number) lesson.get("contentVersion")).intValue();
        String language = String.valueOf(lesson.getOrDefault("language", "vi"));
        if (!body.contentVersion().equals(currentVersion)) {
            throw new ApiException(HttpStatus.CONFLICT, "CONTENT_VERSION_STALE", "Nội dung bài học đã cập nhật.");
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> privateBlocks = (List<Map<String, Object>>) lesson.get("blocks");
        if (blockIndex < 0 || blockIndex >= privateBlocks.size()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "BLOCK_INDEX_INVALID", "Chỉ số block không hợp lệ.");
        }

        Map<String, Object> block = privateBlocks.get(blockIndex);
        String btype = String.valueOf(block.getOrDefault("type", ""));
        if (!projector.isGradable(block)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "BLOCK_NOT_GRADABLE", "Block bài giảng/tổng kết không chấm điểm.");
        }

        boolean isOpenBlock = projector.isOpenResponseBlock(block);
        OpenGradeEvaluation openEval = null;
        boolean ok;
        String grader;
        String feedback;
        String verdict = null;
        List<String> keyPointsOut = null;
        List<Integer> correctIndices = List.of();
        String selectedOutcome = null;

        if (isOpenBlock) {
            // Tier-0 exact match (<1ms, 0 AI calls) or System-1/2 outside any PostgreSQL lock
            openEval = evaluateOpenBlockOutsideTx(lid, blockIndex, language, block, body.answer(), Boolean.TRUE.equals(body.dispute()));
            ok = openEval.correct();
            verdict = openEval.verdict();
            grader = openEval.grader();
            feedback = openEval.feedback();
            keyPointsOut = openEval.passedKeyPoints();
        } else {
            ok = projector.gradeBlock(lid, currentVersion, blockIndex, block, body.answer());
            grader = "deterministic";
            correctIndices = projector.computeCorrectIndices(lid, currentVersion, blockIndex, block, body.answer());
            selectedOutcome = projector.selectedOutcomeFor(block, body.answer());
            feedback = ok
                    ? "Chính xác!"
                    : (selectedOutcome != null
                            ? selectedOutcome
                            : (!correctIndices.isEmpty()
                                    ? "Bạn đã đúng một phần! Các vị trí đúng đã được giữ lại — hãy thử lại phần còn lại."
                                    : "Chưa chính xác. Hãy xem lại gợi ý và thử lại."));
        }

        final OpenGradeEvaluation finalOpenEval = openEval;
        final List<Integer> finalCorrectIndices = correctIndices;
        final String finalSelectedOutcome = selectedOutcome;
        final String initialFeedback = feedback;
        final String finalVerdict = verdict;
        final List<String> finalKeyPointsOut = keyPointsOut;

        return txTemplate.execute(txStatus -> {
            String gradeId = null;
            if (isOpenBlock && finalOpenEval != null) {
                UUID sagId = UUID.randomUUID();
                jdbc.sql("""
                        INSERT INTO core.short_answer_grades (
                            id, lesson_id, user_id, block_index, content_version, learner_answer,
                            verdict, correct, grader, key_points, feedback, disputed, dispute_reason,
                            calibrated_score, sensor_confidence, contradiction_prob, misconception_code,
                            key_point_checks, escalated_to_llm
                        ) VALUES (
                            :id, :lid, :uid, :bidx, :ver, :ans,
                            :verdict, :correct, :grader, CAST(:kps AS jsonb), :fb, :disputed, :reason,
                            :cscore, :sconf, :cprob, :mcode, CAST(:kpChecks AS jsonb), :escalated
                        )
                        """)
                        .param("id", sagId)
                        .param("lid", lid)
                        .param("uid", uid)
                        .param("bidx", blockIndex)
                        .param("ver", currentVersion)
                        .param("ans", body.answer() == null ? "" : String.valueOf(body.answer()).trim())
                        .param("verdict", finalVerdict == null ? (ok ? "got_it" : "not_yet") : finalVerdict)
                        .param("correct", ok)
                        .param("grader", grader)
                        .param("kps", json.toJson(finalKeyPointsOut == null ? List.of() : finalKeyPointsOut))
                        .param("fb", initialFeedback)
                        .param("disputed", Boolean.TRUE.equals(body.dispute()))
                        .param("reason", body.disputeReason())
                        .param("cscore", finalOpenEval.calibratedScore())
                        .param("sconf", finalOpenEval.sensorConfidence())
                        .param("cprob", finalOpenEval.contradictionProb())
                        .param("mcode", finalOpenEval.misconceptionCode())
                        .param("kpChecks", json.toJson(finalOpenEval.keyPointChecks()))
                        .param("escalated", finalOpenEval.escalatedToLlm())
                        .update();
                gradeId = IdCodec.format("sag", sagId);
            }

            // 2-Try Graduated Hint: hide solution & unpassed keyPoint texts on first failure; record check event & mistake
            int[] checkAgg = jdbc.sql("""
                    SELECT COUNT(*) AS total_cnt,
                           COUNT(*) FILTER (WHERE correct = FALSE) AS fail_cnt
                    FROM core.block_check_events
                    WHERE user_id = :uid AND lesson_id = :lid AND content_version = :ver AND block_index = :bidx
                    """)
                    .param("uid", uid)
                    .param("lid", lid)
                    .param("ver", currentVersion)
                    .param("bidx", blockIndex)
                    .query((rs, rowNum) -> new int[] { rs.getInt("total_cnt"), rs.getInt("fail_cnt") })
                    .single();
            int attemptNo = checkAgg[0] + 1;
            int priorFailures = checkAgg[1];
            boolean revealSolution = ok || priorFailures >= 1;

            var diag = ok ? null : projector.extractDiagnosticHint(block, body.answer());
            String misconceptionCode = ok
                    ? null
                    : (finalOpenEval != null && finalOpenEval.misconceptionCode() != null
                            ? finalOpenEval.misconceptionCode()
                            : (diag == null ? null : diag.misconceptionCode()));
            String diagnosticHint = ok
                    ? null
                    : (finalOpenEval != null && finalOpenEval.diagnosticHint() != null
                            ? finalOpenEval.diagnosticHint()
                            : (diag == null ? null : diag.diagnosticHint()));

            String outFeedback = initialFeedback;
            if (!ok && diagnosticHint != null && (finalSelectedOutcome == null || finalSelectedOutcome.isBlank()) && !isOpenBlock) {
                outFeedback = diagnosticHint;
            }
            if (!ok && !revealSolution && !"multi-blank".equals(btype) && !"speed".equals(btype)) {
                outFeedback = outFeedback + " (Lần thử 1 — hãy đọc gợi ý hoặc hỏi Sopi rồi thử lại trước khi mở đáp án!)";
            }

            UUID courseId = (UUID) lesson.get("courseUuid");
            Integer safeDur = body.durationMs() != null && body.durationMs() > 0
                    ? Math.min(body.durationMs(), 600_000)
                    : null;
            jdbc.sql("""
                    INSERT INTO core.block_check_events (
                        id, user_id, course_id, lesson_id, content_version, block_index, block_type,
                        attempt_no, correct, solution_revealed, duration_ms, misconception_code, answer_json,
                        calibrated_score, sensor_confidence, grader
                    ) VALUES (
                        :id, :uid, :cid, :lid, :ver, :bidx, :btype,
                        :attNo, :ok, :rev, :dur, :mcode, CAST(:ans AS jsonb),
                        :cscore, :sconf, :grader
                    )
                    """)
                    .param("id", UUID.randomUUID())
                    .param("uid", uid)
                    .param("cid", courseId)
                    .param("lid", lid)
                    .param("ver", currentVersion)
                    .param("bidx", blockIndex)
                    .param("btype", btype)
                    .param("attNo", attemptNo)
                    .param("ok", ok)
                    .param("rev", !ok && revealSolution)
                    .param("dur", safeDur)
                    .param("mcode", misconceptionCode)
                    .param("ans", json.toJson(body.answer()))
                    .param("cscore", finalOpenEval == null ? null : finalOpenEval.calibratedScore())
                    .param("sconf", finalOpenEval == null ? null : finalOpenEval.sensorConfidence())
                    .param("grader", grader)
                    .update();

            if (!ok) {
                UUID primarySkillId = resolvePrimarySkillForBlock(lid, block);
                upsertLearnerMistake(
                        uid, courseId, lid, primarySkillId, blockIndex, currentVersion, btype,
                        misconceptionCode, diagnosticHint, body.answer()
                );
            }

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("blockIndex", blockIndex);
            out.put("type", btype);
            out.put("correct", ok);
            out.put("grader", grader);
            out.put("feedback", outFeedback);
            out.put("solution", revealSolution ? projector.solutionFor(block) : null);
            out.put("disputeAllowed", "short".equals(btype) && !ok);
            out.put("attemptNumber", attemptNo);
            out.put("retryAllowed", !ok && !revealSolution);
            out.put("solutionRevealed", !ok && revealSolution);
            out.put("suggestSopiWrongAnswer", !ok);
            if (misconceptionCode != null) out.put("misconceptionCode", misconceptionCode);
            if (diagnosticHint != null) out.put("diagnosticHint", diagnosticHint);
            if (!finalCorrectIndices.isEmpty()) out.put("correctIndices", finalCorrectIndices);
            if (finalSelectedOutcome != null) out.put("outcome", finalSelectedOutcome);
            if (finalVerdict != null) out.put("verdict", finalVerdict);
            if (gradeId != null) out.put("gradeId", gradeId);
            if (finalKeyPointsOut != null) out.put("keyPoints", finalKeyPointsOut);
            if (finalOpenEval != null && !finalOpenEval.keyPointChecks().isEmpty()) {
                int totalCnt = finalOpenEval.keyPointChecks().size();
                int passedCnt = (int) finalOpenEval.keyPointChecks().stream()
                        .filter(m -> Boolean.TRUE.equals(m.get("passed")))
                        .count();
                out.put("keyPointSummary", Map.of("passedCount", passedCnt, "totalCount", totalCnt));
                // 0 Answer Key Leak: only expose per-keyPoint text breakdown on Try 2+ or pass
                if (ok || revealSolution) {
                    out.put("keyPointChecks", finalOpenEval.keyPointChecks());
                }
            }
            if (finalOpenEval != null && finalOpenEval.calibratedScore() != null) {
                out.put("calibratedScore", finalOpenEval.calibratedScore());
                out.put("sensorConfidence", finalOpenEval.sensorConfidence());
            }
            return out;
        });
    }

    @PostMapping("/{lessonId}/grades/{gradeId}/dispute")
    public Map<String, Object> disputeShortAnswerGrade(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String lessonId,
            @PathVariable String gradeId,
            @RequestBody(required = false) DisputeGradeRequest body,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        rateLimiter.check(request, "grade_dispute", 30, 60);

        UUID uid = principal.userId();
        UUID lid = IdCodec.parse(lessonId, "lsn");
        UUID gid = IdCodec.parse(gradeId, "sag");
        var lesson = loadOwnedLesson(uid, lid);
        String language = String.valueOf(lesson.getOrDefault("language", "vi"));

        var gradeRow = jdbc.sql("""
                SELECT id, block_index, learner_answer, verdict, correct, key_points, feedback, disputed
                FROM core.short_answer_grades
                WHERE id = :gid AND lesson_id = :lid AND user_id = :uid
                """)
                .param("gid", gid)
                .param("lid", lid)
                .param("uid", uid)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("blockIndex", rs.getInt("block_index"));
                    m.put("learnerAnswer", rs.getString("learner_answer"));
                    m.put("verdict", rs.getString("verdict"));
                    m.put("correct", rs.getBoolean("correct"));
                    m.put("keyPoints", json.fromJson(rs.getString("key_points"), new TypeReference<List<String>>() {}));
                    m.put("feedback", rs.getString("feedback"));
                    m.put("disputed", rs.getBoolean("disputed"));
                    return m;
                })
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "GRADE_NOT_FOUND", "Không tìm thấy kết quả chấm."));

        int blockIndex = ((Number) gradeRow.get("blockIndex")).intValue();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> privateBlocks = (List<Map<String, Object>>) lesson.get("blocks");
        if (blockIndex < 0 || blockIndex >= privateBlocks.size()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "BLOCK_INDEX_INVALID", "Chỉ số block không hợp lệ.");
        }
        Map<String, Object> block = privateBlocks.get(blockIndex);

        // Execute System-1 + System-2 LLM call OUTSIDE any PostgreSQL lock
        OpenGradeEvaluation eval = evaluateOpenBlockOutsideTx(
                lid, blockIndex, language, block, gradeRow.get("learnerAnswer"), true
        );

        return txTemplate.execute(txStatus -> {
            jdbc.sql("""
                    UPDATE core.short_answer_grades
                    SET verdict = :verdict, correct = :correct, grader = :grader,
                        feedback = :fb, key_points = CAST(:kps AS jsonb),
                        calibrated_score = :cscore, sensor_confidence = :sconf,
                        contradiction_prob = :cprob, misconception_code = :mcode,
                        key_point_checks = CAST(:kpChecks AS jsonb), escalated_to_llm = :escalated,
                        disputed = TRUE, dispute_reason = :reason, updated_at = now()
                    WHERE id = :gid AND lesson_id = :lid AND user_id = :uid
                    """)
                    .param("verdict", eval.verdict())
                    .param("correct", eval.correct())
                    .param("grader", eval.grader())
                    .param("fb", eval.feedback())
                    .param("kps", json.toJson(eval.passedKeyPoints()))
                    .param("cscore", eval.calibratedScore())
                    .param("sconf", eval.sensorConfidence())
                    .param("cprob", eval.contradictionProb())
                    .param("mcode", eval.misconceptionCode())
                    .param("kpChecks", json.toJson(eval.keyPointChecks()))
                    .param("escalated", eval.escalatedToLlm())
                    .param("reason", body == null ? null : body.reason())
                    .param("gid", gid)
                    .param("lid", lid)
                    .param("uid", uid)
                    .update();

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("gradeId", IdCodec.format("sag", gid));
            out.put("blockIndex", blockIndex);
            out.put("verdict", eval.verdict());
            out.put("correct", eval.correct());
            out.put("grader", eval.grader());
            out.put("feedback", eval.feedback());
            out.put("keyPoints", eval.passedKeyPoints());
            if (!eval.keyPointChecks().isEmpty()) {
                out.put("keyPointChecks", eval.keyPointChecks());
                int passedCnt = (int) eval.keyPointChecks().stream()
                        .filter(m -> Boolean.TRUE.equals(m.get("passed"))).count();
                out.put("keyPointSummary", Map.of("passedCount", passedCnt, "totalCount", eval.keyPointChecks().size()));
            }
            out.put("disputed", true);
            out.put("solution", projector.solutionFor(block));
            return out;
        });
    }

    private Map<String, Object> loadOwnedLesson(UUID userId, UUID lessonId) {
        return jdbc.sql("""
                SELECT l.id, l.course_id, l.title, l.order_index, l.status, l.content_version,
                       l.content_json, l.grounding, l.evidence_notice, l.estimated_minutes,
                       l.kind, l.format, l.reel_manifest::text AS reel_manifest_text, l.reel_status,
                       c.language
                FROM core.lessons l
                JOIN core.courses c ON c.id = l.course_id
                WHERE l.id = :lid AND c.user_id = :uid
                """)
                .param("lid", lessonId)
                .param("uid", userId)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getObject("id", UUID.class));
                    m.put("courseUuid", rs.getObject("course_id", UUID.class));
                    m.put("title", rs.getString("title"));
                    m.put("orderIndex", rs.getInt("order_index"));
                    m.put("status", rs.getString("status"));
                    m.put("contentVersion", rs.getInt("content_version"));
                    m.put("blocks", json.fromJson(rs.getString("content_json"), new TypeReference<List<Map<String, Object>>>() {}));
                    m.put("grounding", rs.getString("grounding"));
                    m.put("evidenceNotice", rs.getString("evidence_notice"));
                    m.put("estimatedMinutes", rs.getInt("estimated_minutes"));
                    m.put("kind", rs.getString("kind"));
                    m.put("format", rs.getString("format"));
                    String reelJson = rs.getString("reel_manifest_text");
                    m.put("reel", reelJson == null ? null : json.fromJson(reelJson, new TypeReference<Map<String, Object>>() {}));
                    m.put("reelStatus", rs.getString("reel_status"));
                    m.put("language", rs.getString("language"));
                    return m;
                })
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "LESSON_NOT_FOUND", "Không tìm thấy bài học."));
    }

    private UUID resolvePrimarySkillForBlock(UUID lessonId, Map<String, Object> block) {
        String conceptKey = projector.extractConceptKey(block);
        if (conceptKey != null) {
            var matched = jdbc.sql("""
                    SELECT s.id FROM core.lesson_skills ls
                    JOIN core.skills s ON s.id = ls.skill_id
                    WHERE ls.lesson_id = :lid AND s.skill_key = :ckey
                    LIMIT 1
                    """)
                    .param("lid", lessonId)
                    .param("ckey", conceptKey)
                    .query(UUID.class)
                    .optional();
            if (matched.isPresent()) return matched.get();
        }
        return jdbc.sql("""
                SELECT skill_id FROM core.lesson_skills
                WHERE lesson_id = :lid
                LIMIT 1
                """)
                .param("lid", lessonId)
                .query(UUID.class)
                .optional()
                .orElse(null);
    }

    private void upsertLearnerMistake(
            UUID userId,
            UUID courseId,
            UUID lessonId,
            UUID skillId,
            int blockIndex,
            int contentVersion,
            String blockType,
            String misconceptionCode,
            String misconceptionNote,
            Object wrongAnswer
    ) {
        String safeCode = misconceptionCode == null ? null : (misconceptionCode.length() > 64 ? misconceptionCode.substring(0, 64) : misconceptionCode);
        Integer errorCount = jdbc.sql("""
                INSERT INTO core.learner_mistakes (
                    id, user_id, course_id, lesson_id, skill_id, block_index, content_version,
                    block_type, misconception_code, misconception_note, wrong_answer_json,
                    error_count, consecutive_correct, status, last_seen_at
                ) VALUES (
                    :id, :uid, :cid, :lid, :sid, :bidx, :ver,
                    :btype, :mcode, :mnote, CAST(:wans AS jsonb),
                    1, 0, 'open', now()
                )
                ON CONFLICT (user_id, lesson_id, content_version, block_index) DO UPDATE SET
                    skill_id = COALESCE(EXCLUDED.skill_id, core.learner_mistakes.skill_id),
                    misconception_code = COALESCE(EXCLUDED.misconception_code, core.learner_mistakes.misconception_code),
                    misconception_note = COALESCE(EXCLUDED.misconception_note, core.learner_mistakes.misconception_note),
                    wrong_answer_json = EXCLUDED.wrong_answer_json,
                    error_count = core.learner_mistakes.error_count + 1,
                    consecutive_correct = 0,
                    status = 'open',
                    resolved_at = NULL,
                    last_seen_at = now()
                RETURNING error_count
                """)
                .param("id", UUID.randomUUID())
                .param("uid", userId)
                .param("cid", courseId)
                .param("lid", lessonId)
                .param("sid", skillId)
                .param("bidx", blockIndex)
                .param("ver", contentVersion)
                .param("btype", blockType)
                .param("mcode", safeCode)
                .param("mnote", misconceptionNote)
                .param("wans", json.toJson(wrongAnswer))
                .query(Integer.class)
                .single();
        if (errorCount != null && errorCount >= 2) {
            learnerMemory.upsertDeterministicMistakeMemory(userId, courseId, safeCode, misconceptionNote, errorCount);
        }
    }

    private record OpenGradeEvaluation(
            boolean correct,
            String verdict,
            String grader,
            String feedback,
            List<String> passedKeyPoints,
            Double calibratedScore,
            Double sensorConfidence,
            Double contradictionProb,
            String misconceptionCode,
            String diagnosticHint,
            List<Map<String, Object>> keyPointChecks,
            boolean escalatedToLlm
    ) {}

    private List<Map<String, Object>> buildAllPassedChecks(List<String> keyPoints) {
        List<Map<String, Object>> checks = new ArrayList<>();
        for (int i = 0; i < keyPoints.size(); i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("index", i);
            item.put("text", keyPoints.get(i));
            item.put("probability", 1.0);
            item.put("passed", true);
            checks.add(item);
        }
        return checks;
    }

    private OpenGradeEvaluation findCachedOpenGrade(
            UUID uid,
            UUID lid,
            int contentVersion,
            int blockIndex,
            String learnerAnswer
    ) {
        return jdbc.sql("""
                SELECT correct, verdict, grader, feedback, key_points,
                       calibrated_score, sensor_confidence, contradiction_prob,
                       misconception_code, key_point_checks, escalated_to_llm
                FROM core.short_answer_grades
                WHERE user_id = :uid AND lesson_id = :lid AND content_version = :ver
                  AND block_index = :bidx AND learner_answer = :ans
                ORDER BY updated_at DESC
                LIMIT 1
                """)
                .param("uid", uid)
                .param("lid", lid)
                .param("ver", contentVersion)
                .param("bidx", blockIndex)
                .param("ans", learnerAnswer)
                .query((rs, rowNum) -> {
                    List<String> kps = json.fromJson(rs.getString("key_points"), new TypeReference<List<String>>() {});
                    List<Map<String, Object>> kpChecks = json.fromJson(
                            rs.getString("key_point_checks"),
                            new TypeReference<List<Map<String, Object>>>() {}
                    );
                    return new OpenGradeEvaluation(
                            rs.getBoolean("correct"),
                            rs.getString("verdict"),
                            rs.getString("grader"),
                            rs.getString("feedback"),
                            kps == null ? List.of() : kps,
                            rs.getObject("calibrated_score", Double.class),
                            rs.getObject("sensor_confidence", Double.class),
                            rs.getObject("contradiction_prob", Double.class),
                            rs.getString("misconception_code"),
                            null,
                            kpChecks == null ? List.of() : kpChecks,
                            rs.getBoolean("escalated_to_llm")
                    );
                })
                .optional()
                .orElse(null);
    }

    @SuppressWarnings("unchecked")
    private OpenGradeEvaluation evaluateOpenBlockOutsideTx(
            UUID lessonId,
            int blockIndex,
            String language,
            Map<String, Object> block,
            Object answer,
            boolean dispute
    ) {
        String btype = String.valueOf(block.getOrDefault("type", "short"));
        List<String> keyPoints = projector.extractKeyPoints(block);
        if (!dispute && projector.gradeOpenExact(block, answer)) {
            return new OpenGradeEvaluation(
                    true, "got_it", "exact", "Chính xác!", keyPoints,
                    1.0, 1.0, 0.0, null, null, buildAllPassedChecks(keyPoints), false
            );
        }

        String rawAnswer = answer == null ? "" : String.valueOf(answer).trim();
        if (rawAnswer.isEmpty() && !dispute) {
            return new OpenGradeEvaluation(
                    false, "not_yet", "deterministic",
                    "en".equals(language) ? "Answer is empty." : "Câu trả lời đang để trống.",
                    List.of(), 0.0, 1.0, 0.0, "EMPTY_ANSWER", null, List.of(), false
            );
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
            payload.put("dispute", dispute);

            Map<String, Object> aiResp = aiEngine.postJson(
                    "/internal/lessons/grade-short",
                    payload,
                    null,
                    Duration.ofSeconds(3)
            );
            boolean ok = Boolean.TRUE.equals(aiResp.get("correct"));
            String verdict = String.valueOf(aiResp.getOrDefault("verdict", ok ? "got_it" : "not_yet"));
            String method = String.valueOf(aiResp.getOrDefault("method", "jev_system1"));
            String grader = switch (method) {
                case "llm_dispute" -> "llm_rubric";
                default -> method;
            };
            String feedback = String.valueOf(aiResp.getOrDefault("feedback", ok ? "Chính xác!" : "Chưa khớp tiêu chí."));
            List<String> passedKps = aiResp.get("keyPoints") instanceof List<?> rawKps
                    ? rawKps.stream().map(String::valueOf).toList()
                    : List.of();
            Double cScore = aiResp.get("calibratedScore") instanceof Number n ? n.doubleValue() : null;
            Double sConf = aiResp.get("sensorConfidence") instanceof Number n ? n.doubleValue() : null;
            Double cProb = aiResp.get("contradictionProb") instanceof Number n ? n.doubleValue() : null;
            String mCode = aiResp.get("misconceptionCode") == null ? null : String.valueOf(aiResp.get("misconceptionCode"));
            String dHint = aiResp.get("diagnosticHint") == null ? null : String.valueOf(aiResp.get("diagnosticHint"));
            List<Map<String, Object>> kpChecks = aiResp.get("keyPointChecks") instanceof List<?> rawChecks
                    ? rawChecks.stream()
                            .filter(Map.class::isInstance)
                            .map(m -> (Map<String, Object>) m)
                            .toList()
                    : List.of();
            boolean escalated = Boolean.TRUE.equals(aiResp.get("escalatedToLlm"));
            return new OpenGradeEvaluation(
                    ok, verdict, grader, feedback, passedKps,
                    cScore, sConf, cProb, mCode, dHint, kpChecks, escalated
            );
        } catch (Exception ex) {
            if ("short".equals(btype)) {
                var eval = projector.evaluateShortThreeLevel(block, answer);
                return new OpenGradeEvaluation(
                        eval.correct(),
                        eval.verdict(),
                        dispute ? "fallback" : eval.grader(),
                        dispute
                                ? "Không thể gọi chấm lại AI lúc này. Hãy đối chiếu với đáp án mẫu."
                                : eval.feedback(),
                        eval.matchedKeyPoints(),
                        null, null, null, null, null, List.of(), false
                );
            }
            boolean ok = projector.gradeBlank(block, answer);
            return new OpenGradeEvaluation(
                    ok, ok ? "got_it" : "not_yet", "deterministic",
                    ok ? "Chính xác!" : "Chưa chính xác. Hãy xem lại gợi ý và thử lại.",
                    List.of(), null, null, null, null, null, List.of(), false
            );
        }
    }

    private void incrementMistakeResolvedProgress(UUID userId, UUID lessonId, int contentVersion, int blockIndex) {
        jdbc.sql("""
                UPDATE core.learner_mistakes
                SET consecutive_correct = consecutive_correct + 1,
                    status = CASE WHEN consecutive_correct + 1 >= 2 THEN 'resolved' ELSE status END,
                    resolved_at = CASE WHEN consecutive_correct + 1 >= 2 THEN now() ELSE resolved_at END,
                    last_seen_at = now()
                WHERE user_id = :uid AND lesson_id = :lid AND content_version = :ver
                  AND block_index = :bidx AND status = 'open'
                """)
                .param("uid", userId)
                .param("lid", lessonId)
                .param("ver", contentVersion)
                .param("bidx", blockIndex)
                .update();
    }
}
