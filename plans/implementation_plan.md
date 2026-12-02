# Kế hoạch Triển khai Phase 11: Neuro-Symbolic Adaptive ITS & Open Learner Model (`Phase 11A → 11E`)

> [!IMPORTANT]
> **Mục tiêu kép đã khóa qua phỏng vấn thiết kế (`/grill-me`):**
> 1. **Tự học thực tế cá nhân (0đ lãng phí API, học sâu nhớ bền):** Chấm dứt điểm 100% ảo bằng *2-Try Graduated Hint*, tách riêng **XP khích lệ** với **Độ hiểu thực chất ($y_{\text{eff}}$)**, biến `/review` thành **Active Recall 100%**, giữ **Cảnh báo mềm DAG** (không khóa cứng đường học) và chỉ sinh **Bài luyện bù 3 phút (`kind='remedial'`)** khi người học chủ động bấm.
> 2. **Bảo vệ Đồ án / Nghiên cứu Học thuật:** Định vị kiến trúc **Neuro-Symbolic Intelligent Tutoring System (ITS)** giải quyết bài toán *Cold-Start Knowledge Tracing (`N = 1`)* nhờ **Q-Matrix khái niệm + Phương án nhiễu chẩn đoán + Hậu nghiệm Beta-Binomial có trọng số Bloom × Đường cong quên FSRS-6 DSR + Liên thông tri thức xuyên khóa trên `pgvector`**, kèm **Mô hình Người học Mở (Open Learner Model — OLM)** và bộ **Ablation Study 4 biến thể** xuất bảng số liệu chuẩn cho luận văn.

---

## 1. Bối cảnh & Ràng buộc Bất biến (`AGENTS.md` + `DEC-019..029`)

- **Nhánh hiện tại:** `feat/phase10b-k8s-helm-chaos` (sẽ tách nhánh mới `feat/phase11-neuro-symbolic-its` để an toàn và dễ rollback).
- **Ranh giới Domain Polyglot:**
  - **`core-api/` (Spring Boot 3.4 · Java 21 · Flyway `V9`):** Chủ sở hữu duy nhất của schema `core.*`; thực thi **100% toán học xác suất & lập lịch (`Beta-Binomial`, `FSRS-6 DSR`, `DAG Topological Check`, `Objective Review Rating`) trong `< 1ms`, `0` gọi LLM**.
  - **`ai-engine/` (Python 3.12 · Alembic `0004`):** Chủ sở hữu duy nhất của schema `rag.*` (`pgvector`); sinh `concepts[]` + `Q-Matrix` + `distractorDiagnostics[]` ngay trong lượt tạo đề cương/bài học (**`0` thêm lượt gọi LLM**), tính vector liên thông xuyên khóa qua `EmbeddingProvider` sẵn có (`Hashing` 0đ mặc định hoặc `OpenAICompatible`), và chạy Sopi Socratic / Bài luyện bù.
  - **Bảo mật Đáp án (`0 Answer Key Leak`):** Mọi metadata chẩn đoán (`conceptKey`, `cognitiveLevel`, `distractorDiagnostics`, `misconceptionCode`) đều bị [PublicBlockProjector.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/lesson/PublicBlockProjector.java) tước sạch khỏi `GET /v1/lessons/{id}` và `GET /v1/reviews/due`. Sopi Tutor tuyệt đối không nhận đáp án đúng chưa mở khóa.
  - **Tương thích ngược 100%:** Toàn bộ 15 JUnit tests, 69 Pytest tests và 12 kịch bản Playwright E2E hiện hữu phải tiếp tục PASS xanh.

---

## 2. Kiến trúc Tổng thể & Thứ tự Phụ thuộc 5 Phase (`11A → 11E`)

```mermaid
flowchart TD
    P11A["Phase 11A: Flyway V9 + 2-Try Hint + Toán học Kép (Beta-Proficiency x FSRS-6 DSR) + DAG Learning Path"]
    P11B["Phase 11B: Q-Matrix Khái niệm, Diagnostic Distractors & Liên thông Xuyên khóa pgvector (Alembic 0004)"]
    P11C["Phase 11C: Active Recall /review 100%, Sổ tay Ngộ nhận & Quy đổi FSRS-6 Khách quan"]
    P11D["Phase 11D: Sopi Socratic Ngữ cảnh Lỗi, Bài Luyện Bù 3 phút (remedial) & Giao diện OLM 3 màn hình"]
    P11E["Phase 11E: Bộ Thực nghiệm Định lượng Ablation Study (4 mô hình x 5 persona) & Full E2E Gate"]

    P11A --> P11B
    P11A --> P11C
    P11B --> P11C
    P11B --> P11D
    P11C --> P11D
    P11D --> P11E
```

---

## 3. Đặc tả Toán học Chuẩn hóa (Đưa trực tiếp vào Báo cáo Đồ án)

### 3.1. Bằng chứng Độ hiểu Thực chất ($y_{\text{eff}} \in [0, 1]$) & Lọc Đoán mò
Với mỗi câu hỏi $i$ thuộc bài học ở lượt học đầu tiên trên `contentVersion` hiện hành, gọi $r_i$ là số lần bấm kiểm tra sai trước đó trong `core.block_check_events`, $s_i \in \{0, 1\}$ là cờ đã mở đáp án mẫu, và $\Delta t_i$ là thời gian làm câu đó (`durationMs`):
- Nếu câu trả lời cuối cùng sai hoặc đã mở đáp án mẫu ($s_i = 1$): $y_{\text{raw}} = 0.0$.
- Nếu đúng ngay lần đầu ($r_i = 0$): $y_{\text{raw}} = 1.0$ (riêng câu `short` đạt mức `almost`: $y_{\text{raw}} = 0.85$).
- Nếu đúng ở lần thử thứ 2 sau khi đọc gợi ý chẩn đoán ($r_i = 1, s_i = 0$): $y_{\text{raw}} = 0.60$.
- Nếu đúng sau $r_i \ge 2$ lần thử sai hoặc đã mở Sopi hỏi tại đúng block đó: $y_{\text{raw}} = 0.25$.
- **Điều chỉnh Đoán mò Siêu tốc (Rapid-Guessing Penalty):** Với các block đọc hiểu (`mc`, `blank`, `short`, `order`, `match`), nếu $\Delta t_i > 0$ và $\Delta t_i < 2000\text{ms}$: $y_{\text{eff}} = \min(y_{\text{raw}}, 0.50)$. Ngược lại $y_{\text{eff}} = y_{\text{raw}}$.

### 3.2. Độ hiểu Khái niệm Hậu nghiệm Beta-Binomial có Trọng số Bloom ($P_k$)
Mỗi khái niệm $k$ của người học duy trì trạng thái $(\alpha_k, \beta_k)$:
- **Khởi tạo Prior $(\alpha_0, \beta_0)$:**
  - Nếu có khái niệm tương đồng ngữ nghĩa từ khóa học trước trên `pgvector` ($\text{sim}_{\cos} \ge 0.82$) với điểm hiểu $P_{\text{prev}}$: truyền prior có chiết khấu $\alpha_0 = 1.0 + 3.0 \cdot \text{sim}_{\cos} \cdot P_{\text{prev}}$, $\beta_0 = 1.0 + 3.0 \cdot \text{sim}_{\cos} \cdot (1 - P_{\text{prev}})$.
  - Nếu khái niệm hoàn toàn mới: khởi tạo theo `learnerProfile.currentLevel` (`beginner`: $\alpha_0 = 1.0, \beta_0 = 1.5$; `intermediate`: $\alpha_0 = 1.5, \beta_0 = 1.5$; `advanced`: $\alpha_0 = 2.0, \beta_0 = 1.0$).
- **Cập nhật khi có bằng chứng $y_{\text{eff}}$ ở cấp độ tư duy Bloom $w_b \in \{0.80, 1.00, 1.25, 1.50\}$** (`remember`, `understand`, `apply`, `analyze`) với hệ số chiết khấu lịch sử $\gamma = 0.92$:
  $$\alpha_k \leftarrow \max(0.5, \gamma \alpha_k) + w_b \cdot y_{\text{eff}}, \qquad \beta_k \leftarrow \max(0.5, \gamma \beta_k) + w_b \cdot (1 - y_{\text{eff}})$$
- **Ước lượng Độ hiểu & Độ tự tin:**
  $$P_k = \frac{\alpha_k}{\alpha_k + \beta_k}, \qquad c_k = 1 - \frac{1}{1 + n_{\text{eff}, k}}$$

### 3.3. Mô hình Trí nhớ FSRS-6 DSR & Độ thành thạo Hiệu dụng ($M_{\text{eff}}$)
Cài đặt chuẩn mô hình **DSR (Difficulty $D \in [1, 10]$, Stability $S > 0$, Retrievability $R \in (0, 1]$)** của FSRS-6 (21 trọng số chuẩn mở $w_0..w_{20}$, mặc định $w_{20} = 0.5$, $\text{factor} = 0.9^{-1/w_{20}} - 1$):
- **Đường cong quên hàm lũy thừa sau $t$ ngày trôi qua:**
  $$R_k(t, S_k) = \left(1 + \text{factor} \cdot \frac{t}{S_k}\right)^{-w_{20}}$$
- **Khoảng cách ôn tối ưu cho mục tiêu nhớ $R_{\text{target}} = 0.90$:**
  $$I(S'_k) = \frac{S'_k}{\text{factor}} \cdot \left(R_{\text{target}}^{-1/w_{20}} - 1\right)$$
- **Độ thành thạo Hiệu dụng thời gian thực & Phân lớp OLM:**
  $$M_{\text{eff}, k}(t) = P_k \times R_k(t, S_k)$$
  - `unseen`: chưa có lượt làm bài ($n_{\text{attempts}} = 0$).
  - `struggling` (*Cần củng cố*): $P_k < 0.70$ hoặc đang có ngộ nhận lặp lại chưa giải quyết.
  - `rusty` (*Đang phai nhạt*): $P_k \ge 0.70$ nhưng $R_k(t, S_k) < 0.85$.
  - `mastered` (*Nắm vững*): $P_k \ge 0.75$, $R_k(t, S_k) \ge 0.85$ và $n_{\text{eff}, k} \ge 2.0$.

---

## 4. Chi tiết Từng Phase Triển khai

### Phase 11A — Clean Telemetry, 2-Try Graduated Hinting & Toán học Kép (`Flyway V9` · `core-api`)

- **Mục tiêu:** Chặn đứng lỗ hổng điểm 100% ảo, nâng cấp lõi toán học lên `Beta-Binomial × FSRS-6 DSR`, lưu sổ tay lỗi `core.learner_mistakes`, và khôi phục lộ trình DAG thông minh trên `core-api`.
- **Modules & Files tác động:**
  1. `core-api/src/main/resources/db/migration/V9__neuro_symbolic_mastery_fsrs6_and_mistakes.sql` *(tạo mới — thuần additive)*:
     - Tạo bảng `core.block_check_events` (lưu lịch sử kiểm tra từng câu theo `(user_id, lesson_id, content_version, block_index)`).
     - Tạo bảng `core.learner_mistakes` (`id`, `user_id`, `course_id`, `lesson_id`, `skill_id`, `block_index`, `content_version`, `block_type`, `misconception_code`, `misconception_note`, `wrong_answer_json`, `error_count`, `consecutive_correct`, `status` `'open'|'resolved'`, `last_seen_at`, `resolved_at`).
     - Mở rộng `core.lesson_attempts` (`duration_ms`, `effective_score`, `telemetry_json`), `core.skills` (`description`, `order_index`, `transferred_from_skill_id`, `transfer_similarity`), `core.skill_mastery` (`alpha`, `beta`, `effective_evidence`, `stability`, `difficulty`, `last_review_at`, `olm_state`), và `core.review_cards` (`skill_id`, `card_kind`, `target_block_index`, `lapses`, `reps`, `elapsed_days`, `scheduled_days`).
  2. `core-api/src/main/java/com/sopiskill/core/review/Fsrs6Scheduler.java` *(tạo mới)*: Cài đặt thuần Java 21 thuật toán FSRS-6 DSR (`initialState(rating)`, `review(card, rating, elapsedDays)`, `retrievability(elapsedDays, stability)`, `nextIntervalDays(stability, desiredRetention)`).
  3. `core-api/src/main/java/com/sopiskill/core/review/BayesianMasteryService.java` *(tạo mới)*: Tính $y_{\text{eff}}$, cập nhật $(\alpha_k, \beta_k)$, kết hợp $R_k(t, S_k)$, phân loại 4 trạng thái `olmState` và ghi/cập nhật `core.learner_mistakes`.
  4. [LessonController.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/lesson/LessonController.java) & [PublicBlockProjector.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/lesson/PublicBlockProjector.java):
     - Mở rộng `BlockGradeRequest` & `AnswerItem` nhận tùy chọn `durationMs` (giữ 100% tương thích khi client cũ không gửi).
     - Trong `gradeSingleBlock`: đếm số lần sai trước đó từ `core.block_check_events`; ở **lần sai thứ 1**, đặt `solution = null`, trả `diagnosticHint` + `misconceptionCode` + `retryAllowed = true` + `suggestSopiWrongAnswer = true`; từ **lần sai thứ 2+** mới trả `solution`.
     - Trong `submitAttempt`: giữ nguyên cách tính XP/Streak/Hearts khích lệ, nhưng dùng `BayesianMasteryService` tính `y_eff` từ lần thử đầu + khởi tạo thẻ `review_cards` chuẩn FSRS-6 theo `y_eff` (`<0.5 -> Again(1)`, `<0.75 -> Hard(2)`, `<0.95 -> Good(3)`, `>=0.95 -> Easy(4)`).
  5. [LearnerController.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/review/LearnerController.java):
     - Nâng cấp `courseMastery` trả thêm các trường additive: `proficiencyScore`, `retrievability`, `effectiveMastery`, `confidence`, `olmState`, `transferredFromCourseTitle`, `openMistakesCount` (giữ nguyên `masteryScore = effectiveMastery` để tương thích UI cũ).
     - Khôi phục đầy đủ `learningPath`: đọc `prerequisites_json` từ `core.skills`, trả cảnh báo mềm `softWarnings` / `blockedBy` (không khóa cứng truy cập bài học!), `prerequisitesDag.edges` thật, và `reviewLessonId` trỏ tới bài có `effectiveMastery` thấp nhất.
- **Gate kiểm thử Phase 11A:** Unit tests `Fsrs6SchedulerTest` + `BayesianMasteryServiceTest` + JUnit tích hợp kiểm chứng 2-Try Hint (sai lần 1 `solution == null`, sai lần 2 có `solution`, nộp lại vẫn nhận 100 XP nhưng `y_eff = 0.25` và ghi vào `core.learner_mistakes`) + toàn bộ 15 JUnit cũ xanh 100%.

---

### Phase 11B — Q-Matrix Khái niệm, Diagnostic Distractors & Liên thông Xuyên khóa `pgvector` (`Alembic 0004` · `ai-engine` ↔ `core-api`)

- **Mục tiêu:** Mịn hóa bài học thành 2–3 khái niệm con có cấp độ Bloom & cạnh DAG tiên quyết, gài chẩn đoán ngộ nhận vào từng phương án nhiễu ngay lúc sinh bài (`0` thêm lượt gọi LLM), và tự động truyền prior năng lực xuyên khóa học bằng `pgvector`.
- **Modules & Files tác động:**
  1. `ai-engine/alembic/versions/0004_learner_concept_vectors.py` *(tạo mới)* & [repository.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/rag/repository.py):
     - Tạo bảng `rag.learner_concept_vectors` (`id`, `owner_id`, `course_id`, `skill_id`, `concept_title`, `concept_summary`, `bloom_level`, `embedding vector(256)` + HNSW cosine index `ix_rag_concept_vectors_hnsw`, kèm nhánh SQLite `embedding_json` cho offline pytest).
     - Cập nhật `delete_by_user` & `delete_by_course` xóa sạch cả `rag.learner_concept_vectors`.
  2. [internal.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/api/internal.py) & `contracts/internal-ai.yaml`:
     - Thêm endpoint ký HMAC `POST /internal/concepts/index-and-match`: nhúng vector cho các khái niệm của khóa mới bằng `get_embedding_provider()`, tìm khái niệm gần nhất của **cùng `ownerId` ở các khóa học khác** (`cosine_similarity >= 0.82`), lưu vector mới và trả danh sách khớp để `core-api` truyền prior $(\alpha_0, \beta_0)$.
  3. [tool_schemas.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/tool_schemas.py), [planner_agent.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/planner_agent.py), [lesson_generator.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/lesson_generator.py), [validator_qa.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/validator_qa.py), [providers.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/providers.py):
     - Mở rộng `save_proposal` xuất `concepts[]` (2–3 khái niệm/bài, `bloomLevel: remember|understand|apply|analyze`, `prerequisites[]`) kèm bộ kiểm tra DAG không chu trình bằng thuật toán Kahn (`normalize_and_validate_concept_dag`).
     - Mở rộng `save_lesson` & `MockProvider` gắn `conceptKey`, `cognitiveLevel`, và `distractorDiagnostics[]` (`{optionIndex/wrongTerm, misconceptionCode, diagnosticHint}`) cho các block chấm điểm, cộng thêm 1 câu `short` kiểu *Feynman Teach-Back* ở bài cuối mỗi Unit.
  4. [PublicBlockProjector.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/lesson/PublicBlockProjector.java), [CourseController.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/course/CourseController.java) & [InternalCallbackController.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/internal/InternalCallbackController.java):
     - Lưu thật `concepts[]` + `prerequisites_json` vào `core.skills` & `core.lesson_skills` khi `approveCourse`, gọi `/internal/concepts/index-and-match` để khởi tạo prior liên thông từ khóa cũ!
     - Đảm bảo `PublicBlockProjector.toPublicBlock` lọc sạch 100% `conceptKey`, `cognitiveLevel`, `distractorDiagnostics`.
- **Gate kiểm thử Phase 11B:** Pytest kiểm chứng Kahn cycle-rejection, `0` cross-tenant leak trên `rag.learner_concept_vectors`, `PublicBlockProjectorTest` đảm bảo 0 byte `distractorDiagnostics` lộ ra wire, và JUnit test tạo Khóa 2 tự nhận diện khái niệm đã học ở Khóa 1!

---

### Phase 11C — Active Recall `/review` 100% & Quy đổi FSRS-6 Khách quan (`core-api` + `frontend`)

- **Mục tiêu:** Biến `/review` thành phiên luyện **Active Recall thật sự** (làm lại câu từng sai đã đảo phương án hoặc câu điền khuyết khái niệm cốt lõi), tự động tính mức FSRS-6 khách quan và chỉ hồi `+1 tim` khi trả lời đúng.
- **Modules & Files tác động:**
  1. [LearnerController.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/review/LearnerController.java) & [PublicBlockProjector.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/lesson/PublicBlockProjector.java):
     - Mở rộng `GET /v1/reviews/due` đính kèm trường `promptBlock` (0 answer key!) cho từng thẻ đến hạn:
       - Ưu tiên chọn câu đang `open` trong `core.learner_mistakes` của khái niệm/bài đó, xáo trộn lại phương án (`mc`, `order`, `match`, `multi_bank`) bằng seed xoay theo ngày (`HMAC(secret, cardId + ":" + epochDay)`) để chống học vẹt vị trí `A/B/C/D`!
       - Nếu không có câu sai tồn đọng: tự trích xuất câu điền khuyết từ `core.course_glossary_terms` hoặc câu hỏi có cấp độ Bloom cao nhất của bài đó.
     - Bổ sung `POST /v1/reviews/{cardId}/submit` (nhận `{answer, durationMs, hintUsed, clientReviewId}`) **và vẫn giữ nguyên `POST /v1/reviews/{cardId}/grade`** tương thích ngược 100% cho các JUnit test cũ:
       - Chấm câu trả lời trên server:
         - **Trả lời sai:** quy ra `rating = 1 (Again)`, cập nhật FSRS-6 lapse (`due = +4h`), trả `correct = false` + `diagnosticHint` + **chưa cộng `+1 tim`** (cho phép người học làm lại câu đó ở cuối hàng đợi để hiểu bài và nhận tim).
         - **Trả lời đúng:** quy đổi khách quan sang `2 (Hard)` (dùng gợi ý / `durationMs > 25000` / `short = almost`), `3 (Good)` (`8000..25000ms`), hoặc `4 (Easy)` (`2000..8000ms` dứt khoát); cập nhật cả `core.review_cards` (FSRS-6) lẫn `core.skill_mastery` (Beta-Proficiency), tăng `consecutive_correct` trong `core.learner_mistakes` (đạt `2` lần liên tiếp sẽ chuyển lỗi sang `resolved`!), và hồi `+1 tim`!
  2. [api.ts](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/src/lib/api.ts), [page.tsx](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/src/app/lesson/%5BlessonId%5D/page.tsx) & [review/page.tsx](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/src/app/review/page.tsx):
     - Đo thời gian làm từng block (`durationMs`) trên cả `LessonPage` lẫn `ReviewPage` (cập nhật cả `outbox.ts` cho chế độ Offline, server kiểm tra cận trên/dưới an toàn).
     - Thiết kế lại `ReviewPage` hiển thị trực tiếp câu hỏi Active Recall tương tác, hiển thị lý do mức FSRS-6 server chấm (*"Đúng ngay trong 6.2s → FSRS Mức Dễ · Hẹn ôn lại sau 9 ngày"*), đẩy thẻ làm sai xuống cuối hàng đợi phiên ôn cho tới khi vượt qua.
- **Gate kiểm thử Phase 11C:** JUnit kiểm chứng xoay vị trí đáp án theo ngày (0 answer key leak), làm sai không hồi tim + cập nhật FSRS lapse, làm đúng 2 lần liên tiếp đóng `learner_mistakes -> resolved`, `Phase6GamificationTest` cũ vẫn PASS 100%.

---

### Phase 11D — Sopi Socratic Ngữ cảnh Lỗi, Bài Luyện Bù 3 phút (`remedial`) & Giao diện OLM 3 Điểm chạm (`core-api` + `ai-engine` + `frontend`)

- **Mục tiêu:** Khép kín vòng lặp khắc phục sư phạm với Sopi Tutor, nút bấm chủ động tạo Bài luyện bù 3 phút, và trực quan hóa **Open Learner Model (OLM)** trên `/complete`, `/course/[id]` và `/profile`.
- **Modules & Files tác động:**
  1. **Sopi Socratic Grounding (`0` lộ đáp án):**
     - [LessonPage](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/src/app/lesson/%5BlessonId%5D/page.tsx) & [TutorPanel.tsx](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/src/app/lesson/%5BlessonId%5D/TutorPanel.tsx): Khi `activeCheck.correct === false`, hiện nút **"Gỡ rối câu này cùng Sopi"** mở `TutorPanel` với `entryPoint="wrong_answer"`.
     - [TutorController.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/tutor/TutorController.java) & [tutor_agent.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/agents/tutor_agent.py): Tự đọc bản ghi sai gần nhất từ `core.block_check_events` + top 3 `weakConcepts` trong `core.skill_mastery` để truyền `diagnosticContext` sang `ai-engine` (chỉ truyền câu trả lời sai của học viên & nhãn ngộ nhận, **không bao giờ truyền đáp án đúng**). Cập nhật luôn `regenerate_unit` kèm danh sách `weakConcepts` của chương đó.
  2. **Bài Luyện Bù 3 phút theo yêu cầu (`POST /v1/courses/{courseId}/units/{unitId}/remedial`):**
     - [CourseController.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/course/CourseController.java) & [worker_llm.py](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/ai-engine/app/workers/worker_llm.py): Chỉ chạy khi người học bấm nút (rate-limit `10/60s`, idempotent nếu chương đã có bài `remedial` đang chờ), tạo `core.lessons` với `kind='remedial'`, `estimated_minutes=3`, gửi danh sách `weakConcepts` + `openMisconceptions` sang `queue:ai:llm` (`reelEnabled=false` để hoàn tất cực nhanh và tiết kiệm tài nguyên).
  3. **Giao diện Open Learner Model (OLM) trên 3 điểm chạm + API `GET /v1/me/knowledge-map`:**
     - [complete/page.tsx](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/src/app/lesson/%5BlessonId%5D/complete/page.tsx): Hiển thị thẻ **Độ hiểu theo Khái niệm & Ngộ nhận phát hiện được** (kèm tỷ lệ Đúng ngay lần đầu) ngay phía trên/cạnh `unitBreakdown` (giữ nguyên `data-testid="unit-breakdown"`).
     - [course/[courseId]/page.tsx](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/src/app/course/%5BcourseId%5D/page.tsx): Banner Cảnh báo mềm DAG khi khái niệm tiên quyết `< 65%`, nút *"Tạo bài luyện bù 3 phút"* trên chương có điểm hổng, và nâng cấp bảng **Mô hình Người học Mở** hiện rõ 3 huy hiệu (`Nắm vững` · `Đang phai nhạt FSRS` · `Cần củng cố`), thanh kép `Độ hiểu vs Độ nhớ`, và nhãn *"Kế thừa từ khóa [Tên khóa cũ]"*.
     - [GamificationController.java](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/core-api/src/main/java/com/sopiskill/core/gamification/GamificationController.java) & [profile/page.tsx](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/src/app/profile/page.tsx): Thêm `GET /v1/me/knowledge-map` và khu vực **Bản đồ Tri thức Liên khóa & Sổ tay Ngộ nhận** trên trang Hồ sơ (liệt kê khái niệm vững, khái niệm đang quên, các ngộ nhận đang mở / đã triệt tiêu + nút nhảy thẳng sang `/review`).
     - Cập nhật từ điển song ngữ `vi`/`en` trong [dictionaries.ts](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/src/components/i18n/dictionaries.ts) và đạt chuẩn tương phản WCAG 2.1 AA.
- **Gate kiểm thử Phase 11D:** JUnit + Pytest kiểm chứng `diagnosticContext` sang Sopi có `0` byte đáp án đúng, tạo & hoàn thành bài `remedial` 3 phút thành công, và UI build/typecheck/lint `0` lỗi.

---

### Phase 11E — Bộ Thực nghiệm Học thuật (`Ablation Study`) & Kiểm thử Toàn trình E2E

- **Mục tiêu:** Cung cấp bằng chứng khoa học định lượng sẵn sàng đưa vào Chương Thực nghiệm của đồ án và khóa chất lượng toàn hệ thống.
- **Modules & Files tác động:**
  1. `ai-engine/tests/eval/eval_adaptive_its.py` *(tạo mới — chạy offline 100%, 0đ chi phí, seed cố định tái lập được)*:
     - Mô phỏng **5 nhóm hành vi người học (Personas)** với trạng thái nhận thức ẩn thực tế ($M_{\text{true}}(t)$):
       1. *Diligent Learner* (học đều, tiến bộ thật),
       2. *Solution Gamer* (bấm kiểm tra xem đáp án rồi sửa nộp 100%),
       3. *Rapid Guesser* (khoanh bừa `< 1.5s`),
       4. *Crammer & Forgetter* (học dồn điểm cao rồi nghỉ 21 ngày không ôn),
       5. *Cross-Course Learner* (học liên thông 2 khóa có khái niệm giao thoa).
     - Chạy đối đầu **4 biến thể Ablation Study:**
       - `M0 (Current Baseline)`: EWMA `0.4/0.6` tĩnh + nhân hệ số ôn tập cố định + điểm nộp thô.
       - `M1 (+Clean Telemetry & Beta)`: `y_eff` lần thử đầu + Beta-Binomial có trọng số Bloom (chưa có đường cong quên).
       - `M2 (+FSRS-6 DSR)`: `Beta-Binomial × FSRS-6 Power-Law Retrievability`.
       - `M3 (Full Neuro-Symbolic ITS)`: `M2 + Q-Matrix Khái niệm + Cross-Course pgvector Prior Transfer + Active Recall`.
     - Đo & xuất báo cáo tự động ra JSON + bảng Markdown (`docs/phase11-ablation-benchmark-report.md`): **Brier Score ($\downarrow$)**, **ECE 10-bin Calibration Error ($\downarrow$)**, **Gaming Estimation Error ($\downarrow$)**, **21-Day Delayed Recall AUC ($\uparrow$)**, và **Cold-Start Course-2 MAE ($\downarrow$)**.
  2. Mở rộng [core-flow.spec.ts](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/frontend/e2e/core-flow.spec.ts) (Kịch bản E2E #13): Kiểm chứng trọn vẹn luồng tạo khóa → làm sai lần 1 hiện gợi ý chẩn đoán (0 lộ đáp án) → mở Sopi gỡ rối → nộp bài xem OLM trên `/complete` → qua `/review` giải Active Recall hồi tim → xem Bản đồ Tri thức trên `/profile` + quét `axe-core` WCAG 2.1 AA **0 violations**.
  3. Cập nhật [development-progress.md](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/docs/development-progress.md), [17-DECISION-LOG.md](file:///home/nguyenhuu/Hoc%20Tap/Reverse%20Engineer/docs/specs/17-DECISION-LOG.md) (`DEC-030`), và `contracts/*.yaml`.

---

## 5. Tiêu chí Nghiệm thu, Lệnh Kiểm chứng & Phạm vi Loại trừ

### 5.1. Lệnh kiểm chứng bắt buộc (Chạy thật trước khi báo cáo `TESTED`)
1. `cd ai-engine && ../backend/.venv/bin/python -m pytest -v -k "not test_live_" && ../backend/.venv/bin/python -m bandit -r app scripts -q`
2. `cd ai-engine && ../backend/.venv/bin/python tests/eval/eval_adaptive_its.py` *(xuất bảng số liệu Ablation Study)*
3. `cd core-api && ./mvnw -B test` *(toàn bộ JUnit cũ + `Phase11AdaptiveItsTest` trên PostgreSQL 16 `pgvector` Flyway `V9`)*
4. `cd frontend && npm run lint && npm run typecheck && NEXT_PUBLIC_API_URL=http://127.0.0.1:8080 npm run build`
5. `cd frontend && E2E_REUSE_SERVERS=1 E2E_BACKEND_PORT=8080 E2E_FRONTEND_PORT=3010 npm run test:e2e` *(đủ 13 kịch bản E2E + `axe-core` 0 lỗi)*

### 5.2. Ngoài phạm vi (Exclusions) & Kế hoạch Rollback
- **Không làm trong Phase 11:** Không huấn luyện mạng nơ-ron DKT/LSTM hay Contextual Bandit ở runtime (giữ đúng ranh giới toán học tường minh cho `N = 1`); không gọi API LLM/Embedding trả phí khi chạy test/benchmark mặc định; không sửa hoặc xóa thư mục `backend/` cũ; không chạy lệnh phá hủy DB/volume.
- **Rollback an toàn:** Mọi thay đổi thực hiện trên nhánh riêng `feat/phase11-neuro-symbolic-its`; Flyway `V9` và Alembic `0004` hoàn toàn additive (tương thích ngược 100% với dữ liệu khóa học đã tạo từ Phase 1–10).
