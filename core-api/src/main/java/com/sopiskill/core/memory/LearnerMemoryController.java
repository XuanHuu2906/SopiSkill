package com.sopiskill.core.memory;

import com.sopiskill.core.common.IdCodec;
import com.sopiskill.core.security.AuthPrincipal;
import com.sopiskill.core.security.CsrfValidator;
import com.sopiskill.core.security.RateLimiterService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Phase 12A: Inspectable Learner Memory CRUD & manual L3 consolidation endpoints.
 */
@RestController
@RequestMapping("/v1/me/memory")
public class LearnerMemoryController {

    private final LearnerMemoryService memoryService;
    private final CsrfValidator csrf;
    private final RateLimiterService rateLimiter;

    public LearnerMemoryController(
            LearnerMemoryService memoryService,
            CsrfValidator csrf,
            RateLimiterService rateLimiter
    ) {
        this.memoryService = memoryService;
        this.csrf = csrf;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping
    public Map<String, Object> listMemory(@AuthenticationPrincipal AuthPrincipal principal) {
        return memoryService.listMemory(principal.userId());
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> createMemory(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        rateLimiter.check(request, "memory-create", 30, 60);
        Map<String, Object> safeBody = body == null ? Map.of() : body;
        String layer = safeBody.get("layer") instanceof String s ? s : LearnerMemoryService.LAYER_L2_PREFERENCE;
        String content = safeBody.get("content") instanceof String s ? s : "";
        String courseId = safeBody.get("courseId") instanceof String s ? s : null;
        Map<String, Object> created = memoryService.createManualNote(principal.userId(), layer, content, courseId);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PatchMapping("/{memoryId}")
    public Map<String, Object> updateMemory(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String memoryId,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        UUID memUuid = IdCodec.parse(memoryId, "mem");
        Map<String, Object> safeBody = body == null ? Map.of() : body;
        String content = safeBody.get("content") instanceof String s ? s : null;
        Boolean enabled = safeBody.get("enabled") instanceof Boolean b ? b : null;
        return memoryService.updateNote(principal.userId(), memUuid, content, enabled);
    }

    @DeleteMapping("/{memoryId}")
    public ResponseEntity<Void> deleteMemory(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String memoryId,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        UUID memUuid = IdCodec.parse(memoryId, "mem");
        memoryService.deleteNote(principal.userId(), memUuid);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/consolidate")
    public Map<String, Object> consolidateMemory(
            @AuthenticationPrincipal AuthPrincipal principal,
            HttpServletRequest request
    ) {
        csrf.verify(request);
        rateLimiter.check(request, "memory-consolidate", 6, 60);
        String corrId = request.getHeader("X-Correlation-Id");
        Map<String, Object> consolidation = memoryService.consolidateForUser(
                principal.userId(),
                null,
                List.of(),
                corrId
        );
        Map<String, Object> refreshed = memoryService.listMemory(principal.userId());
        Map<String, Object> out = new LinkedHashMap<>(refreshed);
        out.put("consolidation", consolidation);
        return out;
    }
}
