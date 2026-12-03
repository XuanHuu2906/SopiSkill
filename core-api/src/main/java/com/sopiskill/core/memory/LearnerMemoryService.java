package com.sopiskill.core.memory;

import com.fasterxml.jackson.core.type.TypeReference;
import com.sopiskill.core.common.ApiException;
import com.sopiskill.core.common.IdCodec;
import com.sopiskill.core.common.JsonHelper;
import com.sopiskill.core.config.SopiProperties;
import com.sopiskill.core.internal.AiEngineClient;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Phase 12A/12B: Inspectable Multi-Layer Learner Memory (L2/L3) service.
 * Enforces strict user ownership, max 50 notes/user, prompt-injection sanitization,
 * deterministic mistake promotion (0đ), user_locked immutability, and bounded prompt slicing (<=8 notes).
 */
@Service
public class LearnerMemoryService {

    private static final Logger log = LoggerFactory.getLogger(LearnerMemoryService.class);

    public static final int MAX_NOTES_PER_USER = 50;
    public static final int MAX_CONTENT_LENGTH = 280;
    public static final int MAX_PROMPT_SLICE = 8;
    public static final String LAYER_L2_PREFERENCE = "l2_preference";
    public static final String LAYER_L2_MISCONCEPTION = "l2_misconception";
    public static final String LAYER_L2_FACT = "l2_fact";
    public static final String LAYER_L3_PROFILE = "l3_profile";

    public static final String ORIGIN_AUTO_TUTOR = "auto_tutor";
    public static final String ORIGIN_AUTO_MISTAKE = "auto_mistake";
    public static final String ORIGIN_USER_MANUAL = "user_manual";

    private static final Set<String> VALID_USER_LAYERS = Set.of(
            LAYER_L2_PREFERENCE,
            LAYER_L2_MISCONCEPTION,
            LAYER_L2_FACT
    );
    private static final Set<String> VALID_ALL_LAYERS = Set.of(
            LAYER_L2_PREFERENCE,
            LAYER_L2_MISCONCEPTION,
            LAYER_L2_FACT,
            LAYER_L3_PROFILE
    );
    private static final Set<String> VALID_ORIGINS = Set.of(
            ORIGIN_AUTO_TUTOR,
            ORIGIN_AUTO_MISTAKE,
            ORIGIN_USER_MANUAL
    );

    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cc}\\p{Cf}]+");
    private static final Pattern INJECTION_MARKERS = Pattern.compile(
            "(?i)(<<<|>>>|LEARNER_MEMORY_START|LEARNER_MEMORY_END|"
                    + "\\bSYSTEM\\s*:|\\bASSISTANT\\s*:|\\bDEVELOPER\\s*:|"
                    + "IGNORE\\s+(ALL\\s+)?PREVIOUS\\s+INSTRUCTIONS?|"
                    + "DISREGARD\\s+(ALL\\s+)?(ABOVE|PREVIOUS)|"
                    + "OVERRIDE\\s+SYSTEM\\s+PROMPT|"
                    + "REVEAL\\s+ANSWER\\s+KEY)"
    );
    private static final Pattern MULTI_WHITESPACE = Pattern.compile("\\s+");

    public record MemoryRow(
            UUID id,
            UUID userId,
            UUID courseId,
            String layer,
            String origin,
            String content,
            double confidence,
            boolean enabled,
            boolean userLocked,
            Map<String, Object> evidenceRef,
            String dedupeKey,
            Instant createdAt,
            Instant updatedAt
    ) {}

    private final JdbcClient jdbc;
    private final JsonHelper json;
    private final SopiProperties props;
    private final AiEngineClient aiEngineClient;

    public LearnerMemoryService(
            JdbcClient jdbc,
            JsonHelper json,
            SopiProperties props,
            AiEngineClient aiEngineClient
    ) {
        this.jdbc = jdbc;
        this.json = json;
        this.props = props;
        this.aiEngineClient = aiEngineClient;
    }

    /**
     * Strips control characters, delimiter spoofing, and common prompt-injection directives.
     */
    public static String sanitizeMemoryText(String raw) {
        if (raw == null) {
            return "";
        }
        String cleaned = CONTROL_CHARS.matcher(raw).replaceAll(" ");
        cleaned = INJECTION_MARKERS.matcher(cleaned).replaceAll(" ");
        cleaned = MULTI_WHITESPACE.matcher(cleaned).replaceAll(" ").trim();
        if (cleaned.length() > MAX_CONTENT_LENGTH) {
            cleaned = cleaned.substring(0, MAX_CONTENT_LENGTH).trim();
        }
        return cleaned;
    }

    /**
     * Selects at most 8 active notes for LLM prompts with deterministic priority:
     *  1. Up to 1 `l3_profile` (most recent) -> exposed as `summary`
     *  2. Up to 4 `l2_preference` (user_manual first, then confidence desc, updated_at desc)
     *  3. Up to 3 `l2_misconception` / `l2_fact` (matching courseId first, then updated_at desc)
     *  4. Fill remaining slots up to 8 from leftover enabled L2 notes if any category had fewer.
     */
    public static Map<String, Object> selectPromptSlice(List<MemoryRow> enabledRows, UUID courseId) {
        if (enabledRows == null || enabledRows.isEmpty()) {
            return Map.of("summary", "", "notes", List.of());
        }

        List<MemoryRow> active = enabledRows.stream()
                .filter(MemoryRow::enabled)
                .toList();
        if (active.isEmpty()) {
            return Map.of("summary", "", "notes", List.of());
        }

        MemoryRow l3 = active.stream()
                .filter(r -> LAYER_L3_PROFILE.equals(r.layer()))
                .max(Comparator.comparing(MemoryRow::updatedAt))
                .orElse(null);

        List<MemoryRow> prefs = active.stream()
                .filter(r -> LAYER_L2_PREFERENCE.equals(r.layer()))
                .sorted(Comparator
                        .comparing((MemoryRow r) -> ORIGIN_USER_MANUAL.equals(r.origin()) ? 0 : 1)
                        .thenComparing(Comparator.comparingDouble(MemoryRow::confidence).reversed())
                        .thenComparing(Comparator.comparing(MemoryRow::updatedAt).reversed()))
                .toList();

        List<MemoryRow> courseFacts = active.stream()
                .filter(r -> LAYER_L2_MISCONCEPTION.equals(r.layer()) || LAYER_L2_FACT.equals(r.layer()))
                .sorted(Comparator
                        .comparing((MemoryRow r) -> courseId != null && courseId.equals(r.courseId()) ? 0 : 1)
                        .thenComparing((MemoryRow r) -> LAYER_L2_MISCONCEPTION.equals(r.layer()) ? 0 : 1)
                        .thenComparing(Comparator.comparing(MemoryRow::updatedAt).reversed()))
                .toList();

        List<MemoryRow> chosen = new ArrayList<>(MAX_PROMPT_SLICE);
        int l2Budget = MAX_PROMPT_SLICE - (l3 != null ? 1 : 0);

        int prefTake = Math.min(4, Math.min(prefs.size(), l2Budget));
        for (int i = 0; i < prefTake; i++) {
            chosen.add(prefs.get(i));
        }

        int factTake = Math.min(3, Math.min(courseFacts.size(), l2Budget - chosen.size()));
        for (int i = 0; i < factTake; i++) {
            chosen.add(courseFacts.get(i));
        }

        // Fill remaining budget up to l2Budget
        for (int i = prefTake; i < prefs.size() && chosen.size() < l2Budget; i++) {
            chosen.add(prefs.get(i));
        }
        for (int i = factTake; i < courseFacts.size() && chosen.size() < l2Budget; i++) {
            chosen.add(courseFacts.get(i));
        }

        String summary = l3 != null ? sanitizeMemoryText(l3.content()) : "";
        List<Map<String, Object>> noteMaps = new ArrayList<>();
        for (MemoryRow row : chosen) {
            String safeContent = sanitizeMemoryText(row.content());
            if (safeContent.isBlank()) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", IdCodec.format("mem", row.id()));
            m.put("layer", row.layer());
            m.put("origin", row.origin());
            m.put("content", safeContent);
            m.put("courseScoped", row.courseId() != null);
            noteMaps.add(m);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("summary", summary);
        result.put("notes", noteMaps);
        return result;
    }

    public Map<String, Object> listMemory(UUID userId) {
        List<MemoryRow> rows = findAllByUser(userId);
        Map<String, Object> summaryItem = null;
        List<Map<String, Object>> items = new ArrayList<>();
        int activeCount = 0;

        for (MemoryRow row : rows) {
            if (row.enabled()) {
                activeCount++;
            }
            Map<String, Object> dto = toDto(row);
            if (LAYER_L3_PROFILE.equals(row.layer()) && summaryItem == null) {
                summaryItem = dto;
            }
            items.add(dto);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", props.learnerMemoryEnabled());
        out.put("summary", summaryItem);
        out.put("items", items);
        out.put("activeCount", activeCount);
        out.put("totalCount", rows.size());
        out.put("maxNotes", MAX_NOTES_PER_USER);
        return out;
    }

    public Map<String, Object> createManualNote(UUID userId, String rawLayer, String rawContent, String rawCourseId) {
        String layer = (rawLayer == null || rawLayer.isBlank()) ? LAYER_L2_PREFERENCE : rawLayer.trim();
        if (!VALID_USER_LAYERS.contains(layer)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MEMORY_LAYER", "Loại ghi nhớ không hợp lệ.");
        }
        String content = sanitizeMemoryText(rawContent);
        if (content.length() < 3) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MEMORY_CONTENT", "Nội dung ghi nhớ cần tối thiểu 3 ký tự hợp lệ.");
        }

        long count = countByUser(userId);
        if (count >= MAX_NOTES_PER_USER) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "MEMORY_QUOTA_EXCEEDED",
                    "Bạn đã đạt giới hạn tối đa " + MAX_NOTES_PER_USER + " ghi nhớ. Hãy xóa bớt ghi nhớ cũ."
            );
        }

        UUID courseId = null;
        if (rawCourseId != null && !rawCourseId.isBlank()) {
            courseId = IdCodec.parse(rawCourseId, "crs");
            Integer owned = jdbc.sql("SELECT COUNT(*) FROM core.courses WHERE id = :cid AND user_id = :uid")
                    .param("cid", courseId)
                    .param("uid", userId)
                    .query(Integer.class)
                    .single();
            if (owned == null || owned == 0) {
                throw new ApiException(HttpStatus.NOT_FOUND, "COURSE_NOT_FOUND", "Không tìm thấy khóa học.");
            }
        }

        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.sql("""
                INSERT INTO core.learner_memory_notes
                (id, user_id, course_id, layer, origin, content, confidence, enabled, user_locked, evidence_ref, dedupe_key, created_at, updated_at)
                VALUES (:id, :uid, :cid, :layer, :origin, :content, 1.0, true, true, '{}'::jsonb, NULL, :now, :now)
                """)
                .param("id", id)
                .param("uid", userId)
                .param("cid", courseId)
                .param("layer", layer)
                .param("origin", ORIGIN_USER_MANUAL)
                .param("content", content)
                .param("now", Timestamp.from(now))
                .update();

        return toDto(new MemoryRow(
                id, userId, courseId, layer, ORIGIN_USER_MANUAL, content,
                1.0, true, true, Map.of(), null, now, now
        ));
    }

    public Map<String, Object> updateNote(UUID userId, UUID memoryId, String rawContent, Boolean enabled) {
        MemoryRow existing = findByIdAndUser(memoryId, userId);
        if (existing == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "MEMORY_NOT_FOUND", "Không tìm thấy ghi nhớ.");
        }

        String nextContent = existing.content();
        if (rawContent != null) {
            String sanitized = sanitizeMemoryText(rawContent);
            if (sanitized.length() < 3) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MEMORY_CONTENT", "Nội dung ghi nhớ cần tối thiểu 3 ký tự hợp lệ.");
            }
            nextContent = sanitized;
        }
        boolean nextEnabled = enabled != null ? enabled : existing.enabled();
        Instant now = Instant.now();

        jdbc.sql("""
                UPDATE core.learner_memory_notes
                SET content = :content,
                    enabled = :enabled,
                    user_locked = true,
                    updated_at = :now
                WHERE id = :id AND user_id = :uid
                """)
                .param("content", nextContent)
                .param("enabled", nextEnabled)
                .param("now", Timestamp.from(now))
                .param("id", memoryId)
                .param("uid", userId)
                .update();

        return toDto(new MemoryRow(
                existing.id(), existing.userId(), existing.courseId(), existing.layer(),
                existing.origin(), nextContent, existing.confidence(), nextEnabled,
                true, existing.evidenceRef(), existing.dedupeKey(), existing.createdAt(), now
        ));
    }

    public void deleteNote(UUID userId, UUID memoryId) {
        int deleted = jdbc.sql("DELETE FROM core.learner_memory_notes WHERE id = :id AND user_id = :uid")
                .param("id", memoryId)
                .param("uid", userId)
                .update();
        if (deleted == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "MEMORY_NOT_FOUND", "Không tìm thấy ghi nhớ.");
        }
    }

    public Map<String, Object> loadPromptMemorySlice(UUID userId, UUID courseId) {
        if (!props.learnerMemoryEnabled() || userId == null) {
            return Map.of("summary", "", "notes", List.of());
        }
        List<MemoryRow> enabledRows = jdbc.sql("""
                SELECT id, user_id, course_id, layer, origin, content, confidence, enabled, user_locked,
                       evidence_ref::text AS evidence_ref, dedupe_key, created_at, updated_at
                FROM core.learner_memory_notes
                WHERE user_id = :uid AND enabled = true
                ORDER BY updated_at DESC
                LIMIT 50
                """)
                .param("uid", userId)
                .query(this::mapRow)
                .list();
        return selectPromptSlice(enabledRows, courseId);
    }

    /**
     * Deterministic 0đ promotion: when a learner repeats a mistake >= 2 times,
     * upsert an `l2_misconception` note unless the user explicitly locked/disabled it.
     */
    public boolean upsertDeterministicMistakeMemory(
            UUID userId,
            UUID courseId,
            String misconceptionCode,
            String note,
            int occurrenceCount
    ) {
        if (!props.learnerMemoryEnabled() || userId == null || occurrenceCount < 2) {
            return false;
        }
        String code = (misconceptionCode == null || misconceptionCode.isBlank())
                ? "repeated_error"
                : misconceptionCode.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_:-]+", "_");
        String rawText = (note != null && !note.isBlank())
                ? "Hay nhầm (" + occurrenceCount + " lần): " + note.trim()
                : "Hay gặp lỗi lặp lại (" + occurrenceCount + " lần) ở dạng: " + code.replace('_', ' ');
        String dedupeKey = "mistake:" + (courseId != null ? courseId : "global") + ":" + code;
        if (dedupeKey.length() > 128) {
            dedupeKey = dedupeKey.substring(0, 128);
        }
        return upsertAutoNote(
                userId,
                courseId,
                LAYER_L2_MISCONCEPTION,
                ORIGIN_AUTO_MISTAKE,
                rawText,
                Math.min(0.95, 0.75 + 0.05 * Math.min(occurrenceCount, 4)),
                dedupeKey,
                Map.of("misconceptionCode", code, "occurrenceCount", occurrenceCount)
        );
    }

    /**
     * Upserts an AI/deterministic memory note while strictly respecting `user_locked = true`.
     * Returns true if a note was inserted or updated.
     */
    public boolean upsertAutoNote(
            UUID userId,
            UUID courseId,
            String layer,
            String origin,
            String rawContent,
            double confidence,
            String dedupeKey,
            Map<String, Object> evidenceRef
    ) {
        if (!props.learnerMemoryEnabled() || userId == null) {
            return false;
        }
        if (!VALID_ALL_LAYERS.contains(layer) || !VALID_ORIGINS.contains(origin)) {
            return false;
        }
        String content = sanitizeMemoryText(rawContent);
        if (content.length() < 3) {
            return false;
        }
        String normalizedDedupe = (dedupeKey == null || dedupeKey.isBlank())
                ? null
                : dedupeKey.trim().toLowerCase(Locale.ROOT).substring(0, Math.min(128, dedupeKey.trim().length()));
        double clampedConf = Math.max(0.1, Math.min(1.0, confidence));
        String evidenceJson = json.toJson(evidenceRef == null ? Map.of() : evidenceRef);
        Instant now = Instant.now();

        if (normalizedDedupe != null) {
            List<MemoryRow> existingList = jdbc.sql("""
                    SELECT id, user_id, course_id, layer, origin, content, confidence, enabled, user_locked,
                           evidence_ref::text AS evidence_ref, dedupe_key, created_at, updated_at
                    FROM core.learner_memory_notes
                    WHERE user_id = :uid AND dedupe_key = :dk
                    LIMIT 1
                    """)
                    .param("uid", userId)
                    .param("dk", normalizedDedupe)
                    .query(this::mapRow)
                    .list();
            if (!existingList.isEmpty()) {
                MemoryRow existing = existingList.get(0);
                if (existing.userLocked()) {
                    // Decision #3: never overwrite or re-enable a user-locked memory note
                    return false;
                }
                jdbc.sql("""
                        UPDATE core.learner_memory_notes
                        SET content = :content,
                            confidence = :conf,
                            evidence_ref = CAST(:ev AS jsonb),
                            updated_at = :now
                        WHERE id = :id AND user_id = :uid AND user_locked = false
                        """)
                        .param("content", content)
                        .param("conf", clampedConf)
                        .param("ev", evidenceJson)
                        .param("now", Timestamp.from(now))
                        .param("id", existing.id())
                        .param("uid", userId)
                        .update();
                return true;
            }
        }

        if (countByUser(userId) >= MAX_NOTES_PER_USER) {
            return false;
        }

        jdbc.sql("""
                INSERT INTO core.learner_memory_notes
                (id, user_id, course_id, layer, origin, content, confidence, enabled, user_locked, evidence_ref, dedupe_key, created_at, updated_at)
                VALUES (:id, :uid, :cid, :layer, :origin, :content, :conf, true, false, CAST(:ev AS jsonb), :dk, :now, :now)
                ON CONFLICT (user_id, dedupe_key) WHERE dedupe_key IS NOT NULL DO NOTHING
                """)
                .param("id", UUID.randomUUID())
                .param("uid", userId)
                .param("cid", courseId)
                .param("layer", layer)
                .param("origin", origin)
                .param("content", content)
                .param("conf", clampedConf)
                .param("ev", evidenceJson)
                .param("dk", normalizedDedupe)
                .param("now", Timestamp.from(now))
                .update();
        return true;
    }

    /**
     * Runs L1 -> L2 -> L3 consolidation via ai-engine (outside any DB transaction),
     * with deterministic local L3 fallback if ai-engine is unreachable.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> consolidateForUser(
            UUID userId,
            UUID courseId,
            List<Map<String, Object>> recentTurns,
            String correlationId
    ) {
        if (!props.learnerMemoryEnabled() || userId == null) {
            return Map.of("addedCount", 0, "updatedL3", false, "addedNotes", List.of());
        }

        List<MemoryRow> currentNotes = findAllByUser(userId);
        List<Map<String, Object>> existingL2 = currentNotes.stream()
                .filter(r -> !LAYER_L3_PROFILE.equals(r.layer()))
                .limit(20)
                .map(r -> Map.<String, Object>of(
                        "layer", r.layer(),
                        "content", r.content(),
                        "enabled", r.enabled(),
                        "dedupeKey", r.dedupeKey() == null ? "" : r.dedupeKey()
                ))
                .toList();

        List<Map<String, Object>> recentMistakes = jdbc.sql("""
                SELECT misconception_code, misconception_note, error_count, status
                FROM core.learner_mistakes
                WHERE user_id = :uid AND status = 'open'
                ORDER BY error_count DESC, last_seen_at DESC
                LIMIT 8
                """)
                .param("uid", userId)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("misconceptionCode", rs.getString("misconception_code") == null ? "" : rs.getString("misconception_code"));
                    m.put("note", rs.getString("misconception_note") == null ? "" : rs.getString("misconception_note"));
                    m.put("errorCount", rs.getInt("error_count"));
                    return m;
                })
                .list();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", IdCodec.format("usr", userId));
        if (courseId != null) {
            payload.put("courseId", IdCodec.format("crs", courseId));
        }
        payload.put("recentTurns", recentTurns == null ? List.of() : recentTurns);
        payload.put("recentMistakes", recentMistakes);
        payload.put("existingNotes", existingL2);
        payload.put("language", "vi");

        List<Map<String, Object>> candidateNotes = List.of();
        String l3Summary = null;

        try {
            Map<String, Object> aiResp = aiEngineClient.postJson(
                    "/internal/memory/consolidate",
                    payload,
                    correlationId == null ? UUID.randomUUID().toString() : correlationId,
                    Duration.ofSeconds(4)
            );
            Object rawNew = aiResp.get("newNotes");
            if (rawNew instanceof List<?> list) {
                candidateNotes = list.stream()
                        .filter(Map.class::isInstance)
                        .map(item -> (Map<String, Object>) item)
                        .limit(2)
                        .toList();
            }
            Object rawL3 = aiResp.get("l3Summary");
            if (rawL3 instanceof String s && !s.isBlank()) {
                l3Summary = s;
            }
        } catch (Exception ex) {
            log.warn("learner_memory_consolidate_fallback userId={} err={}", userId, ex.getMessage());
            l3Summary = buildLocalL3Fallback(currentNotes);
        }

        List<String> addedContents = new ArrayList<>();
        for (Map<String, Object> cand : candidateNotes) {
            String layer = String.valueOf(cand.getOrDefault("layer", LAYER_L2_PREFERENCE));
            if (!VALID_USER_LAYERS.contains(layer)) {
                layer = LAYER_L2_PREFERENCE;
            }
            String content = String.valueOf(cand.getOrDefault("content", ""));
            String dedupeKey = String.valueOf(cand.getOrDefault("dedupeKey", ""));
            double conf = 0.80;
            if (cand.get("confidence") instanceof Number n) {
                conf = n.doubleValue();
            }
            UUID noteCourseId = Boolean.TRUE.equals(cand.get("courseScoped")) ? courseId : null;
            boolean saved = upsertAutoNote(
                    userId,
                    noteCourseId,
                    layer,
                    ORIGIN_AUTO_TUTOR,
                    content,
                    conf,
                    dedupeKey.isBlank() ? "auto:" + layer + ":" + Integer.toHexString(content.toLowerCase(Locale.ROOT).hashCode()) : dedupeKey,
                    Map.of("source", "tutor_consolidation")
            );
            if (saved) {
                addedContents.add(sanitizeMemoryText(content));
            }
        }

        boolean updatedL3 = false;
        if (l3Summary != null && !l3Summary.isBlank()) {
            updatedL3 = upsertAutoNote(
                    userId,
                    null,
                    LAYER_L3_PROFILE,
                    ORIGIN_AUTO_TUTOR,
                    l3Summary,
                    0.85,
                    "l3:profile:primary",
                    Map.of("source", "l3_synthesis")
            );
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("addedCount", addedContents.size());
        out.put("updatedL3", updatedL3);
        out.put("addedNotes", addedContents);
        return out;
    }

    private String buildLocalL3Fallback(List<MemoryRow> currentNotes) {
        List<String> activeContents = currentNotes.stream()
                .filter(r -> r.enabled() && !LAYER_L3_PROFILE.equals(r.layer()))
                .limit(3)
                .map(MemoryRow::content)
                .toList();
        if (activeContents.isEmpty()) {
            return "";
        }
        return sanitizeMemoryText("Hồ sơ học tập: " + String.join("; ", activeContents));
    }

    private List<MemoryRow> findAllByUser(UUID userId) {
        return jdbc.sql("""
                SELECT id, user_id, course_id, layer, origin, content, confidence, enabled, user_locked,
                       evidence_ref::text AS evidence_ref, dedupe_key, created_at, updated_at
                FROM core.learner_memory_notes
                WHERE user_id = :uid
                ORDER BY updated_at DESC
                """)
                .param("uid", userId)
                .query(this::mapRow)
                .list();
    }

    private MemoryRow findByIdAndUser(UUID memoryId, UUID userId) {
        List<MemoryRow> list = jdbc.sql("""
                SELECT id, user_id, course_id, layer, origin, content, confidence, enabled, user_locked,
                       evidence_ref::text AS evidence_ref, dedupe_key, created_at, updated_at
                FROM core.learner_memory_notes
                WHERE id = :id AND user_id = :uid
                LIMIT 1
                """)
                .param("id", memoryId)
                .param("uid", userId)
                .query(this::mapRow)
                .list();
        return list.isEmpty() ? null : list.get(0);
    }

    private long countByUser(UUID userId) {
        Long count = jdbc.sql("SELECT COUNT(*) FROM core.learner_memory_notes WHERE user_id = :uid")
                .param("uid", userId)
                .query(Long.class)
                .single();
        return count == null ? 0L : count;
    }

    private MemoryRow mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        UUID id = rs.getObject("id", UUID.class);
        UUID uid = rs.getObject("user_id", UUID.class);
        UUID cid = rs.getObject("course_id", UUID.class);
        String evText = rs.getString("evidence_ref");
        Map<String, Object> evMap = Map.of();
        if (evText != null && !evText.isBlank()) {
            try {
                evMap = json.fromJson(evText, new TypeReference<>() {});
            } catch (Exception ignored) {
                evMap = Map.of();
            }
        }
        Timestamp createdTs = rs.getTimestamp("created_at");
        Timestamp updatedTs = rs.getTimestamp("updated_at");
        return new MemoryRow(
                id,
                uid,
                cid,
                rs.getString("layer"),
                rs.getString("origin"),
                rs.getString("content"),
                rs.getDouble("confidence"),
                rs.getBoolean("enabled"),
                rs.getBoolean("user_locked"),
                evMap,
                rs.getString("dedupe_key"),
                createdTs != null ? createdTs.toInstant() : Instant.now(),
                updatedTs != null ? updatedTs.toInstant() : Instant.now()
        );
    }

    private Map<String, Object> toDto(MemoryRow row) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", IdCodec.format("mem", row.id()));
        m.put("courseId", row.courseId() == null ? null : IdCodec.format("crs", row.courseId()));
        m.put("layer", row.layer());
        m.put("origin", row.origin());
        m.put("content", row.content());
        m.put("confidence", row.confidence());
        m.put("enabled", row.enabled());
        m.put("userLocked", row.userLocked());
        m.put("evidenceRef", row.evidenceRef());
        m.put("createdAt", row.createdAt().toString());
        m.put("updatedAt", row.updatedAt().toString());
        return m;
    }
}
