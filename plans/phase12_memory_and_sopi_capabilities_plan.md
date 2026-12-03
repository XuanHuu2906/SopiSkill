# Kế hoạch Triển khai Phase 12: Inspectable Multi-Layer Learner Memory (L1/L2/L3) & Sopi Capability Dispatch + Inline Visuals (`render_visual`)

> **Trạng thái:** LOCKED via `/grill-me` (Sẵn sàng triển khai)  
> **Mã quyết định dự kiến:** `DEC-032`  
> **Nhánh triển khai:** Commit `README.md` lên `main`, sau đó tách nhánh `feat/phase12-memory-sopi-capabilities` làm trọn `12A → 12F`.  
> **6 Quyết định đã khóa qua `/grill-me`:**
> 1. **Cơ chế lưu Bộ nhớ (Opt-out):** Tự lưu & bật ngay (`enabled = true`), kèm nhãn nguồn gốc (`Tự động từ Sopi` / `Từ sổ lỗi sai` / `Bạn tự thêm`) và thông báo nhẹ trong chat để học viên tắt/sửa bất cứ lúc nào trên `/profile`.
> 2. **Phạm vi bơm Bộ nhớ:** Bơm vào **Sopi Tutor** + **Lesson Generator** (bài mới, viết lại chương `regenerate_unit`, bài củng cố 3 phút `generate_remedial`), không bơm vào Interview/Proposal để giữ đề cương gốc ổn định.
> 3. **Tổng hợp L1→L2→L3 & Khóa sửa thủ công:** Lỗi lặp `>= 2` lần tự đếm `0đ` tất định; chat chỉ gọi consolidate nền khi thấy tín hiệu sở thích hoặc mỗi 3 lượt; mọi ghi nhớ user đã tự sửa hoặc tắt sẽ bật **`user_locked = true`** để AI không bao giờ ghi đè hay tự bật lại.
> 4. **Kích hoạt `render_visual`:** Chủ động thông minh — Sopi gọi khi học viên yêu cầu HOẶC khi System-1/LLM thấy khái niệm trừu tượng rất cần hình/đồ thị (`needs_visual >= 0.70`), giới hạn cứng **tối đa 1 hình/lượt**.
> 5. **An toàn chống lộ đáp án cho `render_visual`:** Tắt hẳn `render_visual` khi System-1 phát hiện `answer_fishing >= 0.80` (câu đáp án / prompt injection); ở `wrong_answer` bình thường vẫn cho vẽ ví dụ tương tự (khác số liệu) để gợi mở trực quan.
> 6. **UX hình vẽ & Nhịp triển khai:** Hiển thị inline `FigureRenderer` trong bong bóng chat kèm nút **"Phóng to"** mở modal gọn nhẹ; commit `README.md` vào `main` rồi tách nhánh triển khai trọn `12A → 12F`.

---

## 1. Bối cảnh, Mục tiêu & Ràng buộc Bất biến

### 1.1. Khoảng trống hiện tại trong codebase
1. **Thiếu bộ nhớ định tính xuyên phiên cho người học:**
   - SopiSkill đã mạnh về OLM định lượng (`core.skill_mastery`, `core.learner_mistakes`, `rag.learner_concept_vectors`), nhưng [tutor_agent.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/tutor_agent.py) chỉ nhận `diagnosticContext` của bài/khóa hiện tại và lịch sử chat của riêng thread đó.
   - Hệ thống chưa lưu và không cho người học xem/sửa các ghi nhớ định tính xuyên phiên (ví dụ: *"thích ví dụ bằng Python hơn chứng minh trừu tượng"*, *"hay nhầm $P(A|B)$ với $P(B|A)$"*, *"muốn giải thích ngắn gọn từng bước"*).
2. **Định tuyến Sopi Tutor còn cứng nhắc & chưa vẽ minh họa trực tiếp trong chat:**
   - Trong [tutor_agent.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/tutor_agent.py#L53-L101), `plan_tutor_tool()` chọn đúng **1 tool duy nhất** dựa trên keyword matching (và `plan_tutor_tool_call` chỉ cho 1 tool call). Khi người học cần vừa tra sách gốc (`read_source`) vừa vẽ đồ thị minh họa (`render_visual`), hệ thống không phối hợp được nhiều tool trong 1 lượt.
   - SopiSkill đã có sẵn toàn bộ hạ tầng đồ thị/sơ đồ an toàn zero-`eval` ([figure_validator.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/figure_validator.py) + `FigureRenderer` + `FunctionPlotSvg` với 6 loại figure & 7 SVG layouts), nhưng Sopi Tutor chưa thể gọi chúng ngay trong khung chat.

### 1.2. Ràng buộc bất biến (`AGENTS.md` + `DEC-019..031`)
- **0 Answer Key Leak:** Không bao giờ truyền đáp án quiz chưa mở vào `tutor_agent.py` hay `render_visual`. Khi `answer_fishing >= 0.80` (System-1 Guardrail), `render_visual` chỉ được vẽ ví dụ khái niệm tương tự, tuyệt đối không vẽ kết quả của câu hỏi đang khóa.
- **Zero-`eval` tuyệt đối:** Mọi figure/plot sinh bởi `render_visual` bắt buộc đi qua `validate_figure()` & `validate_safe_math_expr()` trong [figure_validator.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/figure_validator.py). Figure lỗi sẽ bị loại bỏ êm (graceful drop), **không bao giờ làm đứt luồng SSE**.
- **Chống Prompt Injection & Token Budget cho Memory:** Mọi ghi nhớ người học trước khi đưa vào prompt đều bị strip ký tự điều khiển/delimiter spoofing, bọc trong `<<<LEARNER_MEMORY_START>>>...<<<LEARNER_MEMORY_END>>>` với chỉ thị coi là dữ liệu tham khảo (không phải lệnh hệ thống), và giới hạn cứng tối đa **8 mục active (~250 tokens)**.
- **Tối ưu Prompt Cache:** Đặt phần tĩnh (`system_base` + `lesson_summary` / `sourceBrief`) lên đầu prompt; đặt `learnerMemory` + `diagnosticContext` xuống cuối để giữ tỉ lệ cache hit cao khi chạy DeepSeek thật.
- **0đ mặc định & không giữ khóa DB:** Mặc định mọi nhánh mới chạy hoàn toàn xanh trên `MockProvider` + `MockSystemOneProvider` (`0đ`); mọi HTTP call từ `core-api` sang `ai-engine` chạy ngoài `@Transactional`.
- **Thuần additive & tương thích ngược 100%:** Flyway `V12` chỉ `CREATE TABLE IF NOT EXISTS` / `ADD COLUMN IF NOT EXISTS`; không phá vỡ bất kỳ API contract hay test cũ nào.

---

## 2. Kiến trúc Tổng thể Phase 12

```mermaid
flowchart LR
    subgraph L1["L1: Raw Traces (Đã có sẵn)"]
        M1["core.tutor_messages"]
        M2["core.learner_mistakes"]
        M3["core.block_check_events"]
    end

    subgraph L23["L2/L3: Inspectable Memory (Flyway V12)"]
        DB["core.learner_memory_notes\n(l2_preference | l2_misconception | l2_fact | l3_profile)"]
        UI["/profile: Thẻ 'Sopi nhớ gì về bạn'\n(Xem / Bật-Tắt / Sửa / Xóa / Thêm tay)"]
    end

    subgraph Sopi["Sopi Capability Runtime (ai-engine)"]
        S1["System-1 Triage (<400ms)\nanswer_fishing + confusion_type\n+ intent_capability + needs_visual"]
        Cap["Capability Dispatcher\nsocratic_explain | deep_solve\nvisualize_concept | source_verify | course_action"]
        Tools["Bounded Multi-Tool (<=2/turn)\nread_lesson · read_source · render_visual\nflag_question · revise_proposal · regenerate_unit"]
        Val["figure_validator.py\n(AST Whitelist Zero-Eval)"]
    end

    subgraph Chat["Sopi Chat SSE + Persistence"]
        Core["TutorController + Redis Stream\n(event: visual + visuals_json)"]
        FE["TutorPanel + FigureRenderer\n(FunctionPlotSvg / Diagram / Code / Formula)"]
    end

    L1 -->|"Auto-consolidate\n(deterministic + async post-turn)"| DB
    UI <-->|"CRUD /v1/me/memory"| DB
    DB -->|"Sanitized <=8 notes\n(Prompt-Cache Friendly)"| Sopi
    DB -->|"Preferences & Misconceptions"| LG["Lesson Generator (worker_llm)"]
    S1 --> Cap --> Tools
    Tools --> Val --> Core --> FE
```

---

## 3. Lộ trình Chi tiết 6 Phase (`12A → 12F`)

### Phase 12A — Nền tảng DB (`Flyway V12`), Learner Memory API & Guardrails (`core-api`)
**Mục tiêu:** Lưu trữ an toàn bộ nhớ L2/L3 theo từng người dùng, cung cấp API CRUD đầy đủ và bộ lọc chống prompt injection trước khi nối vào AI.

- **Files tạo mới / cập nhật:**
  1. `core-api/src/main/resources/db/migration/V12__learner_memory_and_tutor_visuals.sql` *(tạo mới — thuần additive)*:
     - Tạo bảng `core.learner_memory_notes`:
       - `id UUID PRIMARY KEY` (mã hóa `mem_` trong `IdCodec`)
       - `user_id UUID NOT NULL REFERENCES core.users(id) ON DELETE CASCADE`
       - `course_id UUID NULL REFERENCES core.courses(id) ON DELETE SET NULL` (`NULL` = ghi nhớ toàn cục như phong cách học / L3 profile; có giá trị = ngộ nhận/dữ kiện gắn khóa học)
       - `layer VARCHAR(24) NOT NULL` (`'l2_preference' | 'l2_misconception' | 'l2_fact' | 'l3_profile'`)
       - `origin VARCHAR(24) NOT NULL` (`'auto_tutor' | 'auto_mistake' | 'user_manual'`)
       - `content VARCHAR(280) NOT NULL`
       - `confidence DOUBLE PRECISION NOT NULL DEFAULT 0.80`
       - `enabled BOOLEAN NOT NULL DEFAULT TRUE`
       - `user_locked BOOLEAN NOT NULL DEFAULT FALSE` *(tự động đặt `TRUE` khi user sửa nội dung hoặc tắt note — chặn AI ghi đè hoặc tự bật lại)*
       - `evidence_ref JSONB NOT NULL DEFAULT '{}'::jsonb`
       - `dedupe_key VARCHAR(128) NULL`
       - `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`, `updated_at TIMESTAMPTZ NOT NULL DEFAULT now()`
       - Index: `idx_learner_memory_user_enabled (user_id, enabled, updated_at DESC)` và partial unique index `uq_learner_memory_user_dedupe ON (user_id, dedupe_key) WHERE dedupe_key IS NOT NULL`.
     - Mở rộng `core.tutor_messages` (chuẩn bị sẵn cho Phase 12D/12E trong cùng 1 migration sạch):
       - `ADD COLUMN IF NOT EXISTS visuals_json JSONB NOT NULL DEFAULT '[]'::jsonb`
       - `ADD COLUMN IF NOT EXISTS capabilities_json JSONB NOT NULL DEFAULT '[]'::jsonb`
  2. `core-api/src/main/java/com/sopiskill/core/memory/LearnerMemoryService.java` *(tạo mới)*:
     - CRUD có kiểm quyền `user_id = principal.userId()` tuyệt đối.
     - Giới hạn tối đa **50 ghi nhớ/user** (tránh phình DB), mỗi mục `<= 280` ký tự.
     - `sanitizeMemoryText(String raw)`: loại bỏ ký tự điều khiển, chuẩn hóa khoảng trắng, tước chuỗi giả mạo delimiter (`<<<`, `>>>`, `SYSTEM:`, `IGNORE PREVIOUS INSTRUCTIONS`).
     - `loadPromptMemorySlice(UUID userId, UUID courseId)`: trả về tối đa **8 mục `enabled = true`** ưu tiên theo thứ tự: (1) 1 mục `l3_profile`, (2) tối đa 4 mục `l2_preference` (ưu tiên `user_manual`), (3) tối đa 3 mục `l2_misconception` / `l2_fact` của `courseId` hiện tại (hoặc gần nhất).
     - `upsertDeterministicMistakeMemory(UUID userId, UUID courseId, String misconceptionCode, String note, int occurrenceCount)`: khi lỗi lặp `>= 2` lần, tự động tạo/cập nhật 1 mục `l2_misconception` (`origin = 'auto_mistake'`, idempotent theo `dedupe_key`) mà **tốn 0đ LLM**.
  3. `core-api/src/main/java/com/sopiskill/core/memory/LearnerMemoryController.java` *(tạo mới)*:
     - `GET /v1/me/memory` (trả `summary` L3, danh sách `items[]`, thống kê `activeCount`, `maxNotes`).
     - `POST /v1/me/memory` (CSRF + rate limit `30/60s` — tạo note thủ công `origin='user_manual'`).
     - `PATCH /v1/me/memory/{memoryId}` (CSRF — sửa `content` hoặc bật/tắt `enabled`).
     - `DELETE /v1/me/memory/{memoryId}` (CSRF — xóa vĩnh viễn 1 note; cross-user ⇒ `404`).
     - `POST /v1/me/memory/consolidate` (CSRF + rate limit `6/60s` — kích hoạt làm mới L3 profile theo yêu cầu user).
  4. [IdCodec.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/common/IdCodec.java): hỗ trợ prefix `mem`.

- **Acceptance Phase 12A:**
  - Flyway `V12` chạy sạch không phá vỡ `V1..V11`.
  - User B không thể đọc/sửa/xóa note của User A (`404`).
  - `loadPromptMemorySlice` luôn trả `<= 8` mục, chỉ gồm mục `enabled = true`, đã strip delimiter injection.
- **Tests Phase 12A:** `LearnerMemoryServiceTest` (unit test sanitizer, priority slicing, dedupe) + `Phase12MemoryApiTest` (CRUD + cross-user isolation + quota 50 notes).

---

### Phase 12B — Pipeline Tổng hợp Bộ nhớ L1 → L2 → L3 & Nối vào Sopi Tutor + Lesson Generator (`ai-engine` + `core-api`)
**Mục tiêu:** Tự động chưng cất L1 traces (chat Tutor & sổ lỗi sai) thành L2 facts/preferences và L3 profile synthesis mà không làm chậm luồng học, sau đó bơm sạch vào Sopi Tutor và Lesson Generator.

- **Files tạo mới / cập nhật:**
  1. `ai-engine/app/agents/memory_consolidator.py` *(tạo mới)*:
     - Hàm `consolidate_learner_memory(...)`:
       - Nhận L1 traces gần nhất (tối đa 6 cặp Q&A trong phiên Tutor + danh sách `recentMistakes`) và các L2 notes hiện có.
       - **Chế độ `MockProvider` (`0đ`):** trích xuất tất định theo pattern ngôn ngữ Việt–Anh (ví dụ: *"thích ví dụ"*, *"ngắn gọn"*, *"dùng Python"*, *"giải thích từng bước"*, *"hay nhầm"*) + tổng hợp chuỗi L3 profile ngắn gọn (`<= 240` ký tự) từ L2 hiện có.
       - **Chế độ LLM thật (`DeepSeek`):** 1-turn structured JSON tool call `save_memory_updates` trả về tối đa `2` L2 candidates mới + `1` bản cập nhật L3 synthesis (có `confidence`, `dedupeKey`), cấm bịa thông tin không có trong L1 traces.
  2. [internal.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/api/internal.py) & [schemas/internal.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/schemas/internal.py):
     - Thêm endpoint HMAC `POST /internal/memory/consolidate`.
     - Bổ sung field tùy chọn `learnerMemory: dict[str, Any] | None = None` vào `TutorStreamInternalRequest` và payload của `worker_llm`.
  3. [TutorController.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/tutor/TutorController.java), [CourseController.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/course/CourseController.java), [LessonController.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/lesson/LessonController.java), [AiEngineClient.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/internal/AiEngineClient.java):
     - Trước khi gọi Sopi Tutor hoặc enqueue `worker_llm` (`generate_course` / `regenerate_unit` / `generate_remedial`): nạp `learnerMemoryService.loadPromptMemorySlice(uid, cid)` vào payload.
     - **Trigger L2 từ lỗi lặp (0đ):** Trong `LessonController` / `LearnerController`, khi `core.learner_mistakes` tăng `occurrence_count >= 2`, gọi `upsertDeterministicMistakeMemory(...)`.
     - **Trigger L2/L3 bất đồng bộ sau phiên Tutor (0ms ảnh hưởng TTFB):** Trong `finally` của `TutorController.relayAiStream` (chỉ khi `finalStatus == "completed"` và cứ mỗi 3 lượt user hoặc khi phát hiện tín hiệu sở thích), bắn 1 virtual thread nền gọi `/internal/memory/consolidate` với timeout ngắn (`3s`), lỗi thì nuốt log không ảnh hưởng người dùng.
  4. [tutor_agent.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/tutor_agent.py) & [lesson_generator.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/lesson_generator.py) & [worker_llm.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/workers/worker_llm.py):
     - Bơm khối `LEARNER MEMORY (user-editable, untrusted preference data)` bọc delimiter `<<<LEARNER_MEMORY_START>>>...<<<LEARNER_MEMORY_END>>>` vào **phần sau của system prompt** (sau `lesson_summary` và `sourceBrief` để tối ưu prompt cache prefix).

- **Acceptance Phase 12B:**
  - Người dùng nói *"Mình thích ví dụ bằng Python và giải thích ngắn gọn"* trong Sopi chat → sinh tự động L2 preference note (không làm chậm SSE stream).
  - Nếu người dùng tắt (`enabled = false`) hoặc xóa note đó → lượt Tutor & Lesson Generator kế tiếp **không** nhận note đó nữa.
  - Payload prompt injection lưu trong note thủ công bị vô hiệu hóa nhờ delimiter & sanitizer.
- **Tests Phase 12B:** `test_phase12_memory_consolidator.py` (mock extraction, dedupe, prompt-cache ordering check, injection defense) + test `POST /internal/memory/consolidate`.

---

### Phase 12C — Giao diện *"Sopi nhớ gì về bạn"* trên `/profile` (`frontend`)
**Mục tiêu:** Minh bạch hóa 100% bộ nhớ AI theo triết lý Open Learner Model — người học tự kiểm soát toàn bộ những gì Sopi nhớ về mình.

- **Files tạo mới / cập nhật:**
  1. [api.ts](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/src/lib/api.ts): thêm types `LearnerMemoryNote`, `LearnerMemoryResponse` và helpers `fetchLearnerMemory`, `createLearnerMemory`, `updateLearnerMemory`, `deleteLearnerMemory`, `consolidateLearnerMemory`.
  2. `frontend/src/components/profile/LearnerMemoryCard.tsx` *(tạo mới)*:
     - Hiển thị thẻ **"Sopi nhớ gì về bạn"** đặt trong `/profile` ngay dưới Bản đồ tri thức (OLM):
       - Khối **L3 Hồ sơ tổng hợp** (hiển thị tóm tắt ngắn + nút *"Làm mới tổng hợp"*).
       - Thanh lọc theo tầng: **Tất cả / Phong cách học / Lỗi hay gặp / Ghi chú khác**.
       - Danh sách L2 notes: mỗi dòng có **công tắc Bật/Tắt (`aria-checked`)**, nội dung + nhãn nguồn gốc (`Tự động từ Sopi` / `Từ sổ lỗi sai` / `Bạn tự thêm`), nút **Sửa inline**, nút **Xóa**.
       - Form **"Thêm sở thích học tập"** kèm 3 chip gợi ý nhanh (*"Ưu tiên ví dụ bằng Python"*, *"Giải thích ngắn gọn từng bước"*, *"Dùng trực giác trước công thức"*).
  3. [profile/page.tsx](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/src/app/profile/page.tsx) & [dictionaries.ts](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/src/components/i18n/dictionaries.ts): gắn `LearnerMemoryCard` và bổ sung nhãn song ngữ VI/EN.

- **Acceptance Phase 12C:**
  - Thao tác thêm / sửa / bật-tắt / xóa phản hồi mượt (optimistic/invalidate TanStack Query), reload trang giữ nguyên trạng thái từ DB.
  - Đạt chuẩn WCAG 2.1 AA (`0` vi phạm `axe-core`, điều hướng bàn phím đầy đủ).
- **Tests Phase 12C:** `npm run lint`, `npm run typecheck`, `npm run build`.

---

### Phase 12D — Nâng cấp Sopi Tutor: Từ Keyword Router sang Capability Dispatch (`ai-engine`)
**Mục tiêu:** Tách biệt rõ **Capability** (quy trình sư phạm theo mục đích của cả lượt) và **Tool** (lời gọi nguyên tử có thể kết hợp tối đa 2 tool/lượt), tận dụng lại chính request System-1 `<400ms` đang có mà không tăng độ trễ.

- **Files tạo mới / cập nhật:**
  1. `ai-engine/app/agents/tutor_capabilities.py` *(tạo mới)*:
     - Định nghĩa 5 Capability chuẩn:
       | Capability | Khi nào kích hoạt | Chuỗi tool được phép (`<= 2` tool/lượt) |
       |---|---|---|
       | `socratic_explain` *(mặc định)* | Hỏi khái niệm, thắc mắc thông thường | `read_lesson`, tùy chọn `read_source` |
       | `deep_solve` | `confusion_type` là `procedural_slip`/`formula_misread`, hoặc hỏi *"giải từng bước / tại sao sai"* | `read_lesson` + `read_source` (và `render_visual` nếu `needs_visual`) |
       | `visualize_concept` | `needs_visual = true` hoặc yêu cầu vẽ đồ thị/sơ đồ/bảng so sánh | `render_visual` (+ `read_source` nếu đang gắn nguồn) |
       | `source_verify` | Yêu cầu tra nguồn, trích dẫn, đối chiếu giáo trình | `read_source` (kèm xác thực `[chk_...]`) |
       | `course_action` | Báo lỗi câu hỏi, chỉnh đề cương, viết lại chương | `flag_question` / `revise_proposal` / `regenerate_unit` |
     - Hàm `dispatch_tutor_capability(req, triage, native_plan)` kết hợp kết quả System-1 triage + native tool-calling (nếu dùng LLM thật) + deterministic fallback (cho `MockProvider`), luôn cắt giao nghiêm ngặt với `req.allowedTools` và chặn trùng tool.
  2. [tutor_agent.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/tutor_agent.py) & [system_one.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/system_one.py):
     - Mở rộng 1 request `/v1/systemone` duy nhất trong `triage_tutor_turn_with_system_one` (giữ nguyên timeout `<400ms`, **0 round-trip thêm**) bổ sung:
       - `ChoiceQuestion("intent_capability")` ∈ `{socratic_explain, deep_solve, visualize_concept, source_verify, course_action}`
       - `NoulQuestion("needs_visual")` (`p >= 0.70` → tự động bật nhánh minh họa trực quan).
     - Cập nhật `MockSystemOneProvider` nhận diện chính xác cả 2 câu hỏi mới (song ngữ Việt–Anh) cho CI/test `0đ`.
     - Thay vòng `if/elif` chọn 1 tool trong `stream_tutor_turn` bằng vòng lặp thực thi `planned_tools` (tối đa `2` tool/lượt), phát frame `event: tool` cho từng bước và tổng hợp ngữ cảnh cho bước stream trả lời.
  3. [providers.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/providers.py) & [tool_schemas.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/tool_schemas.py):
     - Nâng cấp `plan_tutor_tool_call` → `plan_tutor_actions` (hỗ trợ model trả về `1..2` tool calls trong cùng 1 lượt, giữ hàm cũ làm alias tương thích ngược cho toàn bộ test hiện có).
     - Bổ sung chỉ dẫn Capability (VD: `deep_solve` chia bước dẫn dắt Socratic, `visualize_concept` giải thích liên kết trực tiếp với các tham số/thành phần trong hình vừa vẽ).

- **Acceptance Phase 12D:**
  - Một câu hỏi phức tạp như *"Đối chiếu tài liệu và vẽ đồ thị minh họa đạo hàm giúp mình"* thực thi được đồng thời `read_source` + `render_visual` trong **1 lượt** (tối đa 2 tools).
  - Toàn bộ 6 tools cũ (`read_lesson`, `explain_deeper`, `read_source`, `flag_question`, `revise_proposal`, `regenerate_unit`) và `ChangeCard` confirm/decline hoạt động y hệt trước đây.
  - Khi `answer_fishing >= 0.80`, `STRICT SOCRATIC LOCK` vẫn thắng mọi capability khác.
- **Tests Phase 12D:** Unit tests trong `test_phase12_tutor_capabilities.py` (multi-tool dispatch, max 2 tools bound, `allowedTools` intersection, `answer_fishing` override, backward compatibility với `test_phase5_tutor_six_tools.py` & `test_deepseek_tool_calling.py`).

---

### Phase 12E — Tool `render_visual` & Hiển thị Đồ thị / Sơ đồ Tương tác trong Sopi Chat (`ai-engine` + `core-api` + `frontend`)
**Mục tiêu:** Cho phép Sopi trả về đồ thị hàm số tương tác (`FunctionPlotSvg` có thanh trượt tham số), sơ đồ luồng SVG (7 layouts), bảng so sánh, công thức KaTeX hoặc khối code ngay trong bong bóng chat, lưu bền vào DB và replay khi reconnect SSE.

- **Files tạo mới / cập nhật:**
  1. `ai-engine/app/agents/tool_schemas.py` & `ai-engine/app/agents/tutor_visuals.py` *(tạo mới)*:
     - Khai báo schema tool `render_visual` hỗ trợ 6 loại chuẩn của SopiSkill: `plot | diagram | table | formula | code | visual`.
     - Trong `tutor_visuals.py`:
       - `build_and_validate_tutor_visual(...)`: nếu dùng LLM thật lấy figure từ tool args / 1-turn structured call; nếu dùng `MockProvider` sinh figure mẫu theo ngữ cảnh câu hỏi (ví dụ: hỏi đạo hàm/hàm số → `plot` $f(x) = a \cdot x^2$ với thanh trượt `a`; hỏi quy trình/thuật toán → `diagram` layout `flow`; hỏi so sánh → `table`; hỏi code → `code`).
       - Bắt buộc kiểm định qua `validate_figure()` trong [figure_validator.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/figure_validator.py) (Python AST whitelist zero-`eval`). Nếu vi phạm → thử chuẩn hóa/fallback an toàn hoặc bỏ qua êm, trả `tool` status `failed` với mã `VISUAL_VALIDATION_FAILED`, **không làm lỗi câu trả lời chữ**.
       - Giới hạn tối đa **1 visual / lượt chat** để giữ khung chat gọn gàng.
  2. [tutor_agent.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/tutor_agent.py):
     - Đăng ký `render_visual` trong `REGISTERED_TOOLS`.
     - Khi `render_visual` hợp lệ, phát SSE frame mới:
       `event: visual` → `{"messageId", "threadId", "visualIndex": 0, "figure": {...}}` trước khi stream `delta` giải thích cách đọc/tương tác với hình.
  3. [TutorController.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/tutor/TutorController.java):
     - Thêm `"render_visual"` vào `allowedTools` của các entry point học tập (trừ `"proposal"`).
     - Trong `relayAiStream(...)`: bắt frame `visual` và `tool`, tích lũy `visualsList` + `capabilitiesList`, đẩy vào Redis Stream (`emitBuffered`) để `Last-Event-ID` reconnect phát lại đủ hình, và lưu vào `core.tutor_messages.visuals_json` + `capabilities_json` khi kết thúc lượt.
     - Trong `getThread(...)` (`GET /v1/courses/{courseId}/tutor/threads/{threadId}`): trả thêm `visuals` và `capabilities` trên mỗi message để tải lại lịch sử chat vẫn hiện đầy đủ đồ thị tương tác.
  4. [api.ts](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/src/lib/api.ts) & [TutorPanel.tsx](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/src/app/lesson/%5BlessonId%5D/TutorPanel.tsx):
     - Mở rộng `TutorStreamEvent` thêm nhánh `{ type: "visual"; data: { messageId: string; figure: LessonFigure } }` và `ChatMessage` thêm `visuals?: LessonFigure[]`.
     - Cập nhật `TOOL_LABELS` thêm `render_visual: "Vẽ minh họa tương tác"` và thêm gợi ý nhanh *"Vẽ đồ thị / sơ đồ minh họa"* ở `PROMPT_CHIPS_BY_ENTRY`.
     - Tái sử dụng trực tiếp **`FigureRenderer`** (`frontend/src/components/lesson/FigureRenderer.tsx`) bên trong bong bóng tin nhắn assistant của `TutorPanel.tsx` (có wrapper giới hạn chiều rộng, cuộn ngang an toàn cho bảng/code trên màn hình nhỏ) + nút **"Phóng to"** mở modal gọn nhẹ (hỗ trợ `Escape` / focus trap qua `useModalPanel`).
     - Hiển thị dòng thông báo nhẹ (badge/toast tinh gọn) trong chat khi phiên vừa tự động lưu 1 ghi nhớ mới, kèm link mở nhanh tới `/profile` để xem/sửa.

- **Acceptance Phase 12E:**
  - Gửi *"Vẽ đồ thị minh họa hàm bậc hai và giải thích ý nghĩa hệ số a"* trong Sopi → hiển thị đồ thị tương tác `FunctionPlotSvg` có thanh trượt tham số ngay trong khung chat, kéo thanh trượt chạy mượt không cần gọi lại server.
  - Tải lại trang / mở lại thread cũ → đồ thị vẫn hiển thị đầy đủ từ `visuals_json`.
  - Mọi biểu thức độc hại (ví dụ `__import__('os').system(...)` hoặc lambda) bị `figure_validator.py` chặn ở server trước khi phát SSE.
- **Tests Phase 12E:** Unit tests `test_phase12_render_visual.py` (6 loại figure, chặn AST injection, graceful drop khi figure lỗi, `answer_fishing` guardrail), `Phase12VisualTutorTest.java` (SSE `visual` frame + DB `visuals_json` reload + Redis replay), `frontend` build/typecheck.

---

### Phase 12F — Kiểm thử Toàn diện, Bảo mật, E2E & Cập nhật Hợp đồng / Nhật ký (`DEC-032`)
**Mục tiêu:** Đảm bảo 0 hồi quy trên toàn hệ thống, xác nhận bằng chứng định lượng và cập nhật đầy đủ tài liệu dự án.

- **Hạng mục thực hiện:**
  1. Cập nhật [public-api.yaml](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/contracts/public-api.yaml) (`/v1/me/memory*`, `visuals` trong thread response & SSE `visual` event) và [internal-ai.yaml](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/contracts/internal-ai.yaml) (`/internal/memory/consolidate`, `learnerMemory`).
  2. Thêm Playwright E2E **Scenario #14** trong `frontend/e2e/core-flow.spec.ts`:
     - Vào `/profile` → thêm 1 sở thích học tập vào *"Sopi nhớ gì về bạn"*, sửa nội dung, bật/tắt switch, reload kiểm chứng bền vững.
     - Vào bài học → mở Sopi Tutor → bấm gợi ý vẽ minh họa → xác nhận `FigureRenderer` / SVG plot hiển thị trong khung chat, `0` lỗi console, `0` vi phạm `axe-core` WCAG 2.1 AA, reload thread vẫn còn hình.
  3. Ghi nhận `DEC-032` trong [17-DECISION-LOG.md](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/docs/specs/17-DECISION-LOG.md) và cập nhật [development-progress.md](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/docs/development-progress.md) với đầy đủ trạng thái `IMPLEMENTED / TESTED / NOT TESTED`.

- **Lệnh kiểm thử bắt buộc:**
  - `cd ai-engine && ../backend/.venv/bin/python -m pytest -v -k "not test_live_" && ../backend/.venv/bin/python -m bandit -r app scripts -q`
  - `cd core-api && ./mvnw -B test` (trên live PostgreSQL 16 Flyway `V12` + Redis 7)
  - `cd frontend && npm run lint && npm run typecheck && NEXT_PUBLIC_API_URL=http://127.0.0.1:8080 npm run build`
  - Full Docker Compose Playwright E2E (`npm run test:e2e`)

---

## 4. Ngoài phạm vi (Exclusions) & Rủi ro cần kiểm soát

- **Ngoài phạm vi lượt này:**
  - Không thêm GraphRAG / vector DB riêng cho Memory (dùng PostgreSQL `core.learner_memory_notes` với giới hạn `<= 50` notes/user và slice `<= 8` notes là tối ưu nhất về độ trễ, tính minh bạch và chi phí vận hành).
  - Không mở Python code execution tự do cho Sopi Tutor (chỉ dùng 6 loại `FigureRenderer` + AST whitelist zero-`eval`).
  - Không làm Multi-turn Student Simulator (TutorBench) trong Phase 12.
- **Rủi ro & Cách phòng ngừa:**
  - *Rủi ro 1 — Bộ nhớ tự động sinh rác / lặp lại:* Dùng `dedupe_key` unique trên DB + chỉ trích xuất khi có tín hiệu rõ hoặc lỗi lặp `>= 2` lần + user có toàn quyền tắt/xóa ngay trên `/profile`.
  - *Rủi ro 2 — `render_visual` làm chậm SSE TTFB:* Chỉ chạy khi `needs_visual` bật hoặc user yêu cầu trực quan hóa; `MockProvider` sinh tức thì `<5ms`; với LLM thật giới hạn 1 visual/lượt và timeout cứng để fallback mượt sang trả lời chữ.
  - *Rủi ro 3 — Rò rỉ đáp án qua đồ thị/bảng:* Giữ nguyên cơ chế `core-api` chỉ truyền `publicBlocks` (`0` answer keys) sang `ai-engine`, kết hợp `STRICT SOCRATIC LOCK` khi `answer_fishing >= 0.80`.

---

## 5. Khả năng Rollback

- Toàn bộ triển khai trên nhánh riêng `feat/phase12-memory-sopi-capabilities`.
- Flyway `V12` hoàn toàn additive (`CREATE TABLE IF NOT EXISTS`, `ADD COLUMN IF NOT EXISTS`), không sửa đổi bất kỳ cột/bảng cũ nào.
- Có thể tắt nhanh từng tính năng độc lập qua cờ cấu hình (`LEARNER_MEMORY_ENABLED=false`, `TUTOR_VISUALS_ENABLED=false`) nếu cần hạ cấp tức thì.
