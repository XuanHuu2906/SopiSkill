# Development Progress

> Ghi nhận trạng thái thực tế. Quy ước: **IMPLEMENTED** (có code) / **TESTED** (đã chạy và pass) / **NOT TESTED** (chưa chạy).

## 2026-12-03 — Phase 12 — Inspectable Multi-Layer Learner Memory (L1/L2/L3) & Sopi Capability Dispatch + Inline Visuals (`render_visual`)

- Repository / branch: SopiSkill · nhánh `feat/phase12-memory-sopi-capabilities` (tách từ `main` `918dfef`). Kế hoạch đã khóa: `plans/phase12_memory_and_sopi_capabilities_plan.md` (`DEC-032`).
- **IMPLEMENTED:**
  - **Phase 12A (`core-api` DB & Memory API):**
    - Flyway `V12__learner_memory_and_tutor_visuals.sql`: tạo `core.learner_memory_notes` (`l2_preference | l2_misconception | l2_fact | l3_profile`, `user_locked`, `dedupe_key` partial unique index) và thêm `visuals_json`, `capabilities_json` vào `core.tutor_messages`.
    - `LearnerMemoryService.java` & `LearnerMemoryController.java`: CRUD `/v1/me/memory*` (kiểm quyền tuyệt đối `user_id`, CSRF, rate limit, tối đa 50 notes/user, `sanitizeMemoryText` strip prompt injection/delimiter spoofing, `selectPromptSlice` ưu tiên `<= 8` mục active, `user_locked = true` chặn AI ghi đè, `upsertDeterministicMistakeMemory` tự lưu lỗi lặp `>= 2` lần tốn `0đ`).
    - Cờ tắt nhanh `LEARNER_MEMORY_ENABLED` & `TUTOR_VISUALS_ENABLED` trong `application.yml` & `SopiProperties.java`.
  - **Phase 12B (`ai-engine` + `core-api` Consolidation & Prompt Injection):**
    - `ai-engine/app/agents/memory_consolidator.py` & `POST /internal/memory/consolidate`: trích xuất tất định song ngữ VI/EN + tổng hợp L3 `0đ` trên `MockProvider`, và 1-turn structured JSON trên LLM thật.
    - Bơm `<<<LEARNER_MEMORY_START>>>...<<<LEARNER_MEMORY_END>>>` vào phần cuối system prompt của Sopi Tutor (`tutor_agent.py`) và Lesson Generator (`worker_llm.py`, `providers.py` cho `generate_course`, `regenerate_unit`, `generate_remedial`; không bơm vào Interview/Proposal).
    - Nối trigger lỗi lặp `>= 2` lần trong `LessonController` & `LearnerController`, và trigger consolidate bất đồng bộ qua virtual thread trong `TutorController.relayAiStream` (`0ms` ảnh hưởng TTFB).
  - **Phase 12C (`frontend` `/profile` Learner Memory UI):**
    - `LearnerMemoryCard.tsx` + helpers `api.ts` + i18n `dictionaries.ts`: thẻ **"Sopi nhớ gì về bạn"** trên `/profile` với L3 tổng hợp + nút *"Làm mới tổng hợp"*, bộ lọc theo tầng, công tắc bật/tắt `aria-checked`, sửa inline, xóa, và form thêm tay kèm 3 chip gợi ý nhanh.
  - **Phase 12D (`ai-engine` Sopi Capability Dispatch):**
    - `tutor_capabilities.py`: 5 Capability (`socratic_explain | deep_solve | visualize_concept | source_verify | course_action`), phối hợp tối đa `2` tools/lượt, cắt giao chặt `allowedTools`, tắt hẳn `render_visual` khi `answer_fishing >= 0.80`.
    - Mở rộng 1 request System-1 `<400ms` (`system_one.py`, `tutor_agent.py`) thêm `intent_capability` + `needs_visual` (`0` round-trip thêm) và `plan_tutor_actions` trong `providers.py` (giữ `plan_tutor_tool_call` tương thích ngược).
  - **Phase 12E (`ai-engine` + `core-api` + `frontend` `render_visual`):**
    - `tutor_visuals.py` + `figure_validator.validate_figure`: hỗ trợ 6 loại figure (`plot | diagram | table | formula | code | visual`) qua Python AST whitelist zero-`eval`, tối đa 1 hình/lượt, lỗi thì drop êm (`VISUAL_VALIDATION_FAILED`) không đứt SSE.
    - `TutorController.java`: relay `event: visual` qua Redis Stream (`Last-Event-ID` replay), lưu bền `visuals_json` & `capabilities_json`, trả lại khi mở lại thread.
    - `TutorPanel.tsx`: hiển thị inline `FigureRenderer` kèm nút **"Phóng to"** (modal `useModalPanel` có `Escape`/focus trap) và thông báo nhẹ khi Sopi cập nhật ghi nhớ.
  - **Phase 12F (Contracts, E2E & Decision Log):**
    - Cập nhật `contracts/public-api.yaml`, `contracts/internal-ai.yaml`, `docs/specs/17-DECISION-LOG.md` (`DEC-032`), và Playwright E2E Scenario #14 (`frontend/e2e/core-flow.spec.ts`).
- **TESTED:**
  - `ai-engine`: `cd ai-engine && ../backend/.venv/bin/python -m pytest -v -k "not test_live_"` → **`109 passed, 3 deselected`** (`test_phase12_memory_consolidator.py`, `test_phase12_tutor_capabilities.py`, `test_phase12_render_visual.py`) & `bandit -r app scripts -q` → **`0` findings**.
  - `core-api`: `cd core-api && bash ./mvnw -B test` trên live PG 16 (Flyway `V12`) + Redis 7 + `ai-api` → **`34/34` PASSED** (`LearnerMemoryServiceTest`, `Phase12MemoryApiTest`, `Phase12VisualTutorTest`).
  - `frontend`: `npm run lint` (`0` warnings), `npm run typecheck` (`0` errors), `NEXT_PUBLIC_API_URL=http://127.0.0.1:8080 npm run build` (`16/16` routes).
  - Playwright E2E trên full Docker Compose (`deploy/docker-compose.yml`): `E2E_BACKEND_PORT=8080 E2E_FRONTEND_PORT=3010 E2E_REUSE_SERVERS=1 npx playwright test` → **`14/14` PASSED (`1.3m`, `0` console errors, `0` `axe-core` WCAG 2.1 AA violations)**.
- **NOT TESTED:**
  - Chạy live với `LLM_PROVIDER=deepseek` thật cho nhánh `consolidate_learner_memory` & `plan_tutor_actions` (toàn bộ kiểm thử chạy trên `MockProvider` + `MockSystemOneProvider` `0đ` theo chính sách mặc định; `MockProvider` không phải AI thật).
- **ROLLBACK:** Thuần nhánh `feat/phase12-memory-sopi-capabilities`; Flyway `V12` thuần additive; tắt tức thì qua `LEARNER_MEMORY_ENABLED=false` / `TUTOR_VISUALS_ENABLED=false`.

## 2026-11-29 — Phase 11F — Dual-Process Neuro-Symbolic ITS (`System-1 Jev` + `System-2 LLM` + `Soft-Evidence Beta`)

- Repository / branch: SopiSkill · nhánh `feat/phase11f-system1-jev` (tách từ `feat/phase11-neuro-symbolic-its` `d7138e3`). Kế hoạch đã chốt: `plans/phase11f_system1_jev_plan.md` (`DEC-031`).
- **IMPLEMENTED:**
  - **Neutral `SystemOneProvider` (`ai-engine/app/agents/system_one.py`, `app/core/config.py`):**
    - `MockSystemOneProvider` (mặc định `SYSTEM_ONE_PROVIDER=mock`, `0đ` chi phí) với nhận diện từ phủ định song ngữ Việt–Anh, phát hiện prompt injection, phân loại ngộ nhận & `confusion_type`.
    - `JevSystemOneProvider` (`POST https://api.typesafe.ai/v1/systemone`, `model="jev-latest"`, timeout cứng `800ms`, max `1` retry kết nối, fail-fast `503 SYSTEM_ONE_NOT_CONFIGURED` nếu bật `jev` thiếu API key, không log key/PII).
  - **3 Điểm chạm System-1 (`ai-engine` & `contracts/internal-ai.yaml`):**
    1. **Chấm câu mở (`short_grader.py`, `schemas/internal.py`, `providers.py`, `api/internal.py`):** Giữ `<1ms` cho câu đóng (`mc`/`order`/`match`/`speed`/`multi-blank`) & exact match; áp dụng `Confidence-Gated Cascade` (`y_sensor` theo công thức RLCD `p_valid * (0.60*s_rubric + 0.40*avg(p_kp))`, chặn bẫy phủ định & prompt injection với delimiter `<<<LEARNER_START>>>...<<<LEARNER_END>>>`, truyền bảng kiểm xác suất Jev vào System-2 LLM chống *sycophancy*, hạ cấp an toàn `fallback` khi timeout/5xx).
    2. **Tier-2 Validator QA (`validator_qa.py`):** Gom toàn bộ quiz blocks vào **1 request `/v1/systemone` song song** kiểm tra `wrong_answer | ambiguous | weak_distractors | unanswerable` (`rule="JEV_SYSTEM1_QA_FLAG"`, ngưỡng `>= 0.70`).
    3. **Sopi Tutor Triage (`tutor_agent.py`):** Tiền phân loại `<400ms` (`triage_tutor_turn_with_system_one`, tự bỏ qua nếu quá giờ để bảo vệ SSE TTFB); khi `answer_fishing >= 0.80` khóa cứng Socratic (`STRICT SOCRATIC LOCK`), và chèn `confusion_type` (`prerequisite_gap | concept_confusion | procedural_slip | formula_misread`).
  - **Flyway `V10`, `Soft-Evidence Beta` & Giải phóng khóa DB (`core-api`):**
    - `V10__system_one_calibrated_sensor_telemetry.sql` (thuần `ADD COLUMN IF NOT EXISTS` trên `core.short_answer_grades` & `core.block_check_events`).
    - `BayesianMasteryService.java`: thêm `computeSoftEffectiveCredit(...)` & `sensorAdjustedWeight(...)` giữ tương thích ngược 100%.
    - `PublicBlockProjector.java`, `LessonController.java`, `LearnerController.java`: tách toàn bộ HTTP sang `ai-engine` ra ngoài `TransactionTemplate` (không giữ khóa ghi PostgreSQL), `submitAttempt` tái sử dụng `core.short_answer_grades`, và thực thi **2-Try `0 Answer Key Leak`** (`keyPointSummary` ở lần sai 1, chỉ trả `keyPointChecks` ở lần sai 2+ hoặc khi đạt).
  - **Frontend & Contracts (`contracts/public-api.yaml`, `api.ts`, `lesson/[lessonId]/page.tsx`, `review/page.tsx`, `dictionaries.ts`):**
    - Hiển thị huy hiệu `Đã chạm k/m ý cốt lõi` ở lần sai 1 và bung danh sách kiểm `✓` / `○` từng `keyPoint` từ lần sai 2+ hoặc khi đạt.
  - **Bộ thực nghiệm Học thuật (`eval_system1_jev.py`, `eval_adaptive_its.py` `M4`):**
    - 60 ca STEM song ngữ Việt–Anh (`15` Paraphrase, `15` Negation Trap, `15` Partial/Misconception, `15` Adversarial Prompt Injection) đối đầu `G0..G3` (`docs/phase11f-system1-jev-eval-report.md`).
    - Mở rộng `M4` (`docs/phase11-ablation-benchmark-report.md`).
- **TESTED:**
  - `ai-engine`: `../backend/.venv/bin/python -m pytest -v -k "not test_live_"` → **`84 passed, 3 deselected`** (gồm `test_phase11f_system1_jev.py` qua `httpx.MockTransport`) & `bandit -r app scripts -q` → **`0` findings**.
  - **Live TypeSafe Jev `/v1/systemone` smoke & 60-case STEM eval (`--live`):**
    - `eval_system1_jev.py --live` (`60` ca VI/EN): `G0 (Keyword Overlap)` Macro-F1 `0.3333` / Negation Reject `0.0000` / Brier `0.3687` → **`G2 (System-1 Jev)`** Macro-F1 `0.9773` / Negation Reject `1.0000` / Misconception Top-1 `0.9111` / Brier `0.0487` / P50 `337.0ms` → **`G3 (Dual-Process Cascade, 11.7% escalation)`** **Macro-F1 `1.0000`**, **Negation & Injection Reject `100%`**, **Brier `0.0454`**, **ECE `0.1172`**, **P50 `326.6ms` / P95 `549.8ms`**.
    - Live smoke Validator QA bắt lỗi `wrong_answer` (`p_defect = 0.96`); Live smoke Sopi Triage bắt `answer_fishing` (`p = 0.98`).
  - `eval_adaptive_its.py --write-report` (`200` trajectories × 30 ngày, `0đ`): `M4` giảm tiếp **Brier `0.2107 → 0.1969`** và **ECE `0.1447 → 0.0996`** (`-31.2%` so với `M3`), tăng **21d AUC `0.7683 → 0.7912`**.
  - `core-api`: `./mvnw -B test` trên live PG 16 (Flyway `V10`) + Redis 7 + MinIO + `ai-api` → **`26/26` PASSED** (gồm `Phase11FSystemOneTest` & `BayesianMasteryServiceTest`).
  - `frontend`: `npm run lint` (`0` warnings), `npm run typecheck` (`0` errors), `npm run build` (`16/16` routes), và full Docker Compose Playwright E2E → **`13/13` PASSED (`1.2m`, `0` `axe-core` WCAG 2.1 AA violations)**.
- **NOT TESTED:**
  - Chạy live kết hợp đồng thời `SYSTEM_ONE_PROVIDER=jev` + `LLM_PROVIDER=deepseek` thật trên ca lưỡng lự (trong `--live` benchmark, nhánh System-2 lưỡng lự dùng `MockProvider` theo chính sách không tiêu tốn token DeepSeek khi chưa có key).
- **ROLLBACK:** Thuần nhánh `feat/phase11f-system1-jev`; Flyway `V10` thuần additive (`ADD COLUMN IF NOT EXISTS`), mặc định `SYSTEM_ONE_PROVIDER=mock` (`0đ`).

## 2026-11-29 — Phase 11 — Neuro-Symbolic Adaptive ITS & Open Learner Model (11A → 11E)

- Repository / branch: SopiSkill · nhánh `feat/phase11-neuro-symbolic-its` (tách từ `feat/phase10b-k8s-helm-chaos` commit `ee5634e`). Kế hoạch đã chốt: `plans/implementation_plan.md` (`DEC-030`).
- **IMPLEMENTED:**
  - **Phase 11A (Backend Bayesian Mastery × FSRS-6 DSR & 2-Try Hint):**
    - Flyway `V9__neuro_symbolic_mastery_fsrs6_and_mistakes.sql`: thêm `core.block_check_events`, `core.learner_mistakes` (`uq_core_learner_mistakes_slot`), mở rộng `core.lesson_attempts`, `core.skills`, `core.skill_mastery`, `core.review_cards`.
    - `Fsrs6Scheduler.java` (power-law forgetting curve `w20=0.50`, `R(S,S)=0.90`, `inferObjectiveRating`) & `BayesianMasteryService.java` (clean credit `y_eff`: `1.0 / 0.85(almost) / 0.60(try2) / 0.25(try3+|tutor) / 0.0(wrong|revealed)`, rapid-guess cap `<= 0.50` cho `<2000ms` trừ `speed`, Bloom weights `0.80..1.50`, `gamma = 0.92`, OLM state `unseen|struggling|rusty|mastered`).
    - `LessonController.java` & `PublicBlockProjector.java`: 2-Try Graduated Hint (lần sai 1 ẩn `solution` -> trả `diagnosticHint` + `misconceptionCode` + `suggestSopiWrongAnswer`; lần sai 2 mới mở `solution`), tách XP vs Mastery, lưu `conceptBreakdown` & `detectedMisconceptions`.
  - **Phase 11B (Q-Matrix 2–3 khái niệm/bài, Diagnostic Distractors & Cross-Course Vector Transfer):**
    - Alembic `0004_learner_concept_vectors.py` (`rag.learner_concept_vectors` + HNSW cosine index) & `ensure_sqlite_tables()` trong `session.py`.
    - `RagRepository.upsert_and_match_concepts`, `POST /internal/concepts/index-and-match`, `planner_agent.py` (Kahn topological sort loại bỏ chu trình DAG + tổng hợp 2–3 khái niệm/bài), `providers.py` & `validator_qa.py`, `CourseController.approveCourse` khởi tạo prior cross-course (`cosine >= 0.82`).
  - **Phase 11C (100% Active Recall `/review` & Objective FSRS-6):**
    - `LearnerController`: `GET /v1/reviews/due` gắn `promptBlock` xoay vòng theo ngày (0 answer keys, ưu tiên `learner_mistakes`, fallback glossary cloze), `POST /v1/reviews/{cardId}/submit` chấm server-side -> map objective FSRS-6 rating `1..4`, xóa lỗi khi đúng 2 lần liên tiếp (`consecutive_correct >= 2`), chỉ hồi `+1` tim khi recall đúng.
    - Frontend `lesson/[lessonId]/page.tsx`, `review/page.tsx`, `outbox.ts`, `db.ts`: đo `durationMs`, UI 2-Try Hint + nút *"Gỡ rối cùng Sopi"*, Active Recall UI tương tác đầy đủ cho tất cả block types.
  - **Phase 11D (Sopi Socratic Diagnostic Context, Bài củng cố 3 phút & OLM 3-Screen UI):**
    - `TutorController` + `tutor_agent.py`: truyền `diagnosticContext` sạch (0 answer keys!) cho `wrong_answer` và `weakConcepts` cho `regenerate_unit`.
    - `CourseController.POST /v1/courses/{cid}/units/{uid}/remedial` + `worker_llm.py` (`jobType="generate_remedial"`, `reelEnabled=false`, 3 phút).
    - `GamificationController.GET /v1/me/knowledge-map` & 3 màn hình OLM (`complete/page.tsx`, `course/[courseId]/page.tsx`, `profile/page.tsx` + Sổ lỗi sai).
  - **Phase 11E (Offline Ablation & E2E):** `ai-engine/tests/eval/eval_adaptive_its.py`, `docs/phase11-ablation-benchmark-report.md`, `core-api/.../Phase11AdaptiveItsTest.java`, Playwright E2E Scenario #13.
- **TESTED:**
  - `core-api`: `./mvnw -B test` (live PG 16 Flyway V9 + Redis 7 + MinIO + `ai-api`) → **exit `0` (`25/25` PASSED**, bao gồm `Phase11AdaptiveItsTest`, `Fsrs6SchedulerTest`, `BayesianMasteryServiceTest`, `PublicBlockProjectorTest`).
  - `ai-engine`: `../backend/.venv/bin/python -m pytest -q -k "not test_live_"` → **exit `0` (`76 passed, 3 deselected`)**.
  - Ablation Benchmark (`eval_adaptive_its.py --write-report`, 200 trajectories × 30 ngày, 0đ LLM): Brier `0.2124 → 0.1691` (`-20.4%`), ECE `0.1832 → 0.0768` (`-58.1%`), Gaming MAE `0.6491 → 0.1089` (`-83.2%`), 21-Day Recall AUC `0.7758 → 0.8229`, Cold-Start MAE `0.2961 (M2) → 0.0791 (M3)`.
  - Frontend: `npm run typecheck && npm run lint` → **`0` errors/warnings**; Playwright Scenario #13 trên full Docker Compose stack → **`1 passed (6.9s)`** với `0` vi phạm WCAG (`axe-core`).

## 2026-11-28 — Phase 10B — Đóng gói Kubernetes (`Helm` + `KEDA` + `Split Nginx Ingress` + `kind` Multi-Pod Chaos E2E)

- Repository / branch: SopiSkill · nhánh `feat/phase10b-k8s-helm-chaos` (tách từ `feat/phase10a-reel-engine` commit `28e7a25`).
- **IMPLEMENTED:**
  - **Helm Chart production-grade (`deploy/k8s/sopiskill/`):**
    - `Chart.yaml`, `values.yaml` (production spec: `pgvector` `2Gi/4Gi` RAM, `shared_buffers=1GB`, PVC `20Gi`; `minio` PVC `20Gi`), `values-kind.yaml` (local multi-pod testing keeping `coreApi.replicaCount=2`, `aiApi.replicaCount=2`, `frontend.replicaCount=2`), `templates/_helpers.tpl`, `configmap.yaml`, `secret.yaml`.
    - **Stateless Deployments & HPA (`hpa.yaml`):** `frontend` (HPA 2–6), `core-api` (`2+` replicas, Virtual Threads, `/actuator/health/liveness` & `/readiness`, `terminationGracePeriodSeconds: 60`, `preStop` drain, `X-Pod-Name` header), `ai-api` (`ClusterIP` nội bộ tuyệt đối, `/ready` probe, HPA 2–4).
    - **KEDA Event-Driven Workers (`keda-scaledobjects.yaml`):** `ai-worker-llm` (1–6, `terminationGracePeriodSeconds: 120`) & `ai-worker-ingest` (1–4, `terminationGracePeriodSeconds: 120`) gắn `ScaledObject` loại `redis-streams` tới `sopiskill-redis.<namespace>.svc.cluster.local:6379`.
    - **Stateful Workloads:** `pgvector-db` (`pgvector/pgvector:pg16`), `redis` (`redis:7-alpine --appendonly yes`), `minio` (`pgsty/minio:latest`).
    - **2 Split Nginx Ingress Rules (`ingress.yaml`):**
      - `sopiskill-tutor-sse-ingress`: `/v1/courses/.*/tutor/.*` (`use-regex: "true"`, `proxy-buffering: "off"`, `proxy-read-timeout: "300"`, `proxy-send-timeout: "300"`).
      - `sopiskill-api-media-ingress`: `/v1/library/figures`, `/v1`, `/health`, `/ready`, `/` (`proxy-buffering: "on"`, `proxy-body-size: "30m"`).
    - **Jobs & Scheduled Maintenance:**
      - `Job: core-db-migrate` (`helm.sh/hook: post-install,pre-upgrade`): chạy tuần tự `alembic upgrade head` (`rag.*`) + `core-api` `--sopiskill.migrate-only=true` (`CoreApiApplication.java`, `Flyway V1..V8`).
      - `Job: library-seed` (tùy chọn `librarySeed.enabled`): chạy `python -m scripts.import_open_library`.
      - `CronJob: maintenance` + `InternalCallbackController.POST /internal/maintenance/run` + `ai-engine/scripts/maintenance.py`: chốt cohort League, quét retention nudges 7 loại, trim Redis streams, xóa `reels-audio/` mồ côi trên MinIO, và `pg_dump` kiểm chứng `sha256sum`.
  - **Multi-Pod Chaos & K8s Verification Suite (`deploy/k8s/kind-config.yaml`, `deploy/k8s/chaos_test.py`):** tự động kiểm chứng 3 kịch bản Chaos đa pod, bảo vệ `ClusterIP` cho `ai-api`, KEDA `ScaledObject` `Ready=True`, và `CronJob: maintenance`.
- **TESTED (cụm `kind` Kubernetes 1.32.2 thật + Ingress-Nginx + KEDA 2.21.1, 0đ chi phí):**
  - `helm lint deploy/k8s/sopiskill -f values.yaml` & `-f values-kind.yaml` → **exit `0` (`0` errors)**.
  - `cd ai-engine && ../backend/.venv/bin/python -m pytest -v -k "not test_live_" && ../backend/.venv/bin/python -m bandit -r app scripts -q` → **exit `0`** (**`69/69` PASSED**, gồm `test_phase10b_k8s_maintenance.py`, `0` Bandit findings).
  - `cd core-api && ./mvnw -B test -Dtest=PublicBlockProjectorTest -q` → **exit `0`** (và `mvn package` bên trong Docker image `sopiskill-core-sb:local` pass sạch).
  - Triển khai sống trên cụm `kind` (`sopiskill-k8s`):
    - `job.batch/sopiskill-core-db-migrate` (`post-install` & `pre-upgrade`): **Complete 1/1 (9s)**.
    - `scaledobject.keda.sh`: cả `sopiskill-worker-llm-keda` & `sopiskill-worker-ingest-keda` đạt **`READY=True, HPAActive=True`**.
    - `backend/.venv/bin/python deploy/k8s/chaos_test.py` → **exit `0` (ALL PASS)**:
      1. **Chaos 1 (Pod Kill mid-SSE + `Last-Event-ID`):** mở stream trên pod `m6mpc` → `kubectl delete pod` giữa luồng → reconnect qua Split Ingress rơi vào pod `zghn2` nhận đủ `delta` + `done` (`0` chữ rơi).
      2. **Chaos 2 (Cross-Pod `/stop` qua Redis Pub/Sub):** stream trên pod `7gfxp` → bắn `/stop` vào pod `bwtfj` → pod `7gfxp` ngắt tức thì (`cancelled` trong DB).
      3. **Chaos 3 (Rolling Update `core-api` + `ai-worker-llm` khi job đang chạy):** `kubectl rollout restart` ngay lúc đang sinh khóa học → hoàn tất `4 lessons + Reel` (`0` job thất lạc).
      4. **`CronJob: maintenance`:** hoàn tất `HTTP 200`, `activeReelObjects=264`, `pg_dump` + `sha256sum -c` pass.
  - Full Playwright E2E trực tiếp qua **Split Nginx Ingress (`http://127.0.0.1:8088`)**: `cd frontend && E2E_REUSE_SERVERS=1 E2E_BACKEND_PORT=8088 E2E_FRONTEND_PORT=8088 npm run test:e2e` → **exit `0` (`12/12` PASSED in 1.3m**, `axe-core` **0 violations**).
- **NOT TESTED:**
  - KEDA autoscale tăng từ `1` lên `>1` pod dưới tải thực tế lớn hoặc scale-to-zero (`minReplicaCount=0`), và HPA CPU scaling (do `metrics-server` chưa cài mặc định trên cụm `kind` local).
  - Production TLS (`cert-manager`) và `Job: library-seed` nạp full `491` sách trực tiếp vào cụm `kind` mới.
- **ROLLBACK:** Thuần thư mục `deploy/k8s/` + mở rộng an toàn trên `CoreApiApplication.java`, `InternalCallbackController.java`, `TutorController.java`, `ai-engine/scripts/maintenance.py` (không đổi DB schema).

## 2026-11-28 — Phase 10A — 2-Phase Narrated Reel Engine (`Flyway V8`, Agent #6 `rel_`, Safe AST Plot, Neutral `TTSProvider`, `ReelPlayer` & Offline Audio Cache)

- Repository / branch: SopiSkill · nhánh `feat/phase10a-reel-engine` (tách từ `feat/library-foundation` commit `9a87791`).
- **IMPLEMENTED:**
  - **Flyway `core` V8 (`core-api/src/main/resources/db/migration/V8__lesson_reels_and_media.sql`):**
    - Mở rộng thuần additive trên `core.lessons` (`reel_manifest JSONB`, `reel_status VARCHAR(24)`, `reel_version INT`) và tạo 2 bảng mới `core.lesson_reels` (`rel_`, `UNIQUE(lesson_id, content_version)`) + `core.media_calls` (`mdc_`, chỉ mục `(lesson_id, clip_id)` và `(course_id)`).
  - **`ai-engine/` — Agent #6 (`rel_`) 2-Phase Compiler, Shared Safe AST Plot & Neutral `TTSProvider`:**
    - `ai-engine/app/agents/figure_validator.py`: tái sử dụng trực tiếp `validate_safe_math_expr` (Python `ast` whitelist, **0 `eval()`/`exec()`**) và bổ sung `evaluate_safe_math_ast` + `compile_plot_scene_spec` biên dịch `expr` thành tọa độ SVG `segments`, tiếp tuyến `tangents` (`slope`), đa giác tích phân `areas` và `points`.
    - `ai-engine/app/agents/tts_provider.py`: trừu tượng `TTSProvider` trung lập với 3 adapter: `MockTTSProvider` (mặc định 0đ chi phí, sinh file RIFF PCM `.wav` hợp lệ + `words[{text, startMs, endMs}]` đơn điệu cho `vi`/`en`), `LocalWordBoundaryTTSProvider` (`edge-tts` opt-in), và `OpenAICompatibleTTSProvider` (fail-fast khi thiếu `TTS_API_KEY`).
    - `ai-engine/app/agents/tool_schemas.py` & `providers.py`: hoàn tất **8/8 Agent** bằng `REEL_SCRIPT_TOOL_SCHEMAS` (`save_reel_script`) và `OpenAICompatibleProvider.generate_reel_script` (1-turn forced tool call trên `AsyncOpenAI` / DeepSeek).
    - `ai-engine/app/agents/reel_compiler.py`: Pha 1 sinh `reelScript` (đủ **11 scene kinds**: `title, statement, bullets, term, compare, figure, chart, code, equation, plot, ready` + `fallback` cho scene lỗi, `cues: rise/draw/count/pulse`, hỗ trợ `sourceFigureId` xác thực chặt theo `available_figures` của `rag.source_figures`); Pha 2 biên dịch AST plot + tổng hợp âm thanh TTS + đẩy MinIO prefix riêng `reels-audio/{courseId}/{lessonId}/v{ver}_{sceneId}.{ext}` + lọc sạch phòng thủ mọi khóa đáp án.
    - `ai-engine/app/rag/storage.py`, `app/api/internal.py`, `app/workers/worker_llm.py`, `contracts/internal-ai.yaml`: thêm `delete_prefix` (khóa cứng chỉ cho xóa `reels-audio/`), các endpoint nội bộ ký HMAC `POST /internal/reels/compile`, `GET /internal/reels/audio/{courseId}/{lessonId}/{clipFile}`, `DELETE /internal/reels/audio/{courseId}[/{lessonId}]`, và nối biên dịch Reel + tự dọn audio cũ khi `regenerate_unit` vào `worker_llm.py` sau cờ `REEL_ENABLED`.
  - **`core-api/` (Spring Boot 3.4):**
    - `SopiProperties.java`, `application.yml`, `deploy/docker-compose.yml`: thêm cờ `REEL_ENABLED` (mặc định `true` ở dev/CI, tôn trọng khi tắt).
    - `InternalCallbackController.java`: lưu `reelManifest` + `mediaCalls` vào `core.lessons`, `core.lesson_reels`, `core.media_calls` (tự tước sạch mọi khóa đáp án phòng thủ).
    - `LessonController.java`, `TutorController.java`, `CourseController.java`, `SourcesAndResearchController.java`: trả `reel` trong `GET /v1/lessons/{lessonId}` (0 answer key); thêm `GET /v1/lessons/{lessonId}/reel/audio/{clipId}` khóa chặt quyền sở hữu `loadOwnedLesson` + kiểm tra `core.media_calls` + bucket rate-limit riêng `reel_audio` (`240/60s`, kèm bucket riêng `library_figure` cho `/v1/library/figures/**`); tự xóa audio `reels-audio/` cũ khi `regenerate_unit` hoặc `DELETE /v1/courses/{id}`.
  - **`frontend/` (Next.js 15):**
    - Tách export `FunctionPlotSvg` từ `FigureRenderer.tsx` dùng chung với `CodeBlockCard`, `FormulaMath` (`MathText.tsx`) trong **`frontend/src/components/lesson/ReelPlayer.tsx`** (phát đủ 11 scene kinds + `fallback`, tốc độ `1× / 1.25× / 1.5×`, đồng bộ resync khi lệch `>80ms`, phụ đề karaoke theo từng từ `words[]`, chạy mượt khi tắt tiếng, đạt chuẩn WCAG 2.1 AA / `wcag253`).
    - Nâng cấp `frontend/src/lib/offline/db.ts` (`putCachedReelClip`/`getCachedReelClip` giới hạn 30 clip LRU trong `cached_reel_clips`), `prefetch.ts` (warm 2 clip đầu), `public/sw.js` (cache có giới hạn tối đa 60 ảnh `/v1/library/figures/**` cho chế độ ngoại tuyến), và tích hợp nút `"Xem Reel"` trên `/lesson/[lessonId]`.
- **TESTED (100% offline/mock + live 8-container Docker polyglot stack, 0đ chi phí):**
  - `cd ai-engine && ../backend/.venv/bin/python -m pytest -v -k "not test_live_" && ../backend/.venv/bin/python -m bandit -r app scripts -q` → **exit `0`** (**`68/68` PASSED**, gồm `7/7` test mới `test_phase10a_reel_engine.py`, `0` Bandit findings).
  - `cd frontend && npm run lint && npm run typecheck && NEXT_PUBLIC_API_URL=http://127.0.0.1:8080 npm run build` → **exit `0`** (`0` warnings, `0` errors, `16/16` routes).
  - `cd core-api && ./mvnw -B test` → **exit `0`** (**`15/15` JUnit PASS** trên live PostgreSQL 16 Flyway `V8`, gồm `Phase10AReelEngineTest`).
  - Live Docker rebuild (`docker compose -f deploy/docker-compose.yml up -d --build --wait ai-api ai-worker-llm core-api frontend`) → **9/9 UP & HEALTHY**.
  - `cd frontend && E2E_REUSE_SERVERS=1 E2E_BACKEND_PORT=8080 E2E_FRONTEND_PORT=3010 npm run test:e2e` → **exit `0`** (**`12/12` PASSED in 1.1m**, `axe-core` **0 violations**, kịch bản #12 kiểm chứng 11 scene Reel, `1×/1.25×/1.5×`, chế độ tắt tiếng, karaoke captions, 0 byte đáp án, audio WAV và IndexedDB `cached_reel_clips`).
- **NOT TESTED:**
  - Chạy tổng hợp giọng nói thật qua `TTS_PROVIDER=local` (`edge-tts` cần cài gói tùy chọn + mạng ngoài) hoặc `TTS_PROVIDER=openai_compatible` trả phí; gọi `LLM_PROVIDER=deepseek` thật tới `api.deepseek.com` (đã test đầy đủ `AsyncOpenAI` + `save_reel_script` qua `httpx.MockTransport`).
  - Phần **Phase 10B** (đóng gói Kubernetes Helm + KEDA + `kind` Chaos đa pod — chưa thực hiện trong lượt này).
- **ROLLBACK:** Thuần nhánh `feat/phase10a-reel-engine`; Flyway `V8` thuần additive (`ADD COLUMN IF NOT EXISTS`, `CREATE TABLE IF NOT EXISTS`) và có cờ tắt nhanh `REEL_ENABLED=false`.

## 2026-11-27 — Multimodal Knowledge & Rich Lesson Engine (`Phase M0–M3`: Code, LaTeX, Interactive Plots & Grounded MinIO Figures)

- Repository / branch: SopiSkill · nhánh `feat/library-foundation` + đồng bộ pipeline nguồn tại `/home/nguyenhuu/Hoc Tap/Cào sách` (`docs/multimodal-formulas-code-figures-plan.md`).
- **IMPLEMENTED:**
  - **Phase M0 (P0 — Rich Code, Diagram & Interactive Function Plot GenUI):**
    - `frontend/src/components/lesson/MathText.tsx`: bổ sung `CodeBlockCard` (tokenizer tô màu cú pháp deterministic zero-`eval`, đánh số dòng, highlight dòng, nút Sao chép) cùng parser khối ```` ```lang ... ``` ```` và `` `inline code` `` song song KaTeX `$...$` / `$$...$$` và chip `{termKey}`.
    - `frontend/src/components/lesson/FigureRenderer.tsx`: bỏ cắt cụt nhãn SVG `.slice(0, 18)` bằng `WrappedSvgText` tự xuống dòng tiếng Việt + hiển thị `edge.label` trên `flow`/`branch`/`hub`; bổ sung `kind: "code"` và `kind: "plot"` (`FunctionPlotSvg` dùng parser toán học recursive-descent zero-`eval`, crosshair `(x, y)` và thanh trượt tham số `params`).
    - `ai-engine/app/agents/figure_validator.py` & `providers.py`: mở rộng `ALLOWED_FIGURE_KINDS` thành 6 loại (`formula`, `table`, `visual`, `diagram`, `code`, `plot`), kiểm định `plot` bằng Python `ast` whitelist chặn mọi injection, cập nhật prompt Lesson Writer.
  - **Phase M1 (P1 — Source-First Lossless LaTeX & Original Figures, 0 GPU):**
    - `/home/nguyenhuu/Hoc Tap/Cào sách/src/book_harvester/rich_sources.py` & lệnh `book-harvester enrich-rich`: trích xuất LaTeX gốc `<annotation encoding="application/x-tex">` từ arXiv HTML5/ar5iv (`29` bài `curated_classics`) và chuyển `<m:math>` MathML → LaTeX + ảnh `media/` + `<glossary>` từ 9 bộ OpenStax GitHub CNXML (*Calculus 1–3*, *University Physics 1–3*, *Chemistry 2e*, *Introductory Statistics 2e*, *Precalculus 2e*).
  - **Phase M2 (P2 — Grounded Figure Registry trên MinIO + RAG `read_source` → `sourceFigureId`):**
    - `ai-engine/alembic/versions/0003_source_figures_registry.py` & `app/db/session.py`: tạo bảng `rag.source_figures` (`UNIQUE(owner_id, source_id, figure_id)`).
    - `ai-engine/app/rag/storage.py`, `repository.py`, `scripts/import_open_library.py`: bổ sung ghi/đọc MinIO WebP (`<= 1200px`, `quality=82`), `replace_source_figures`, `list_figures_for_sources`, `get_figure` khóa cứng theo `owner_id`/`PUBLIC_LIBRARY_OWNER_ID`.
    - `ai-engine/app/api/internal.py`, `core-api/.../AiEngineClient.java` & `SourcesAndResearchController.java`: bổ sung `GET /v1/library/figures/{sourceId}/{figureId}` kiểm tra quyền sở hữu / `visibility='public'` trên `core.sources` trước khi proxy byte ảnh có chữ ký HMAC từ `ai-api` → MinIO (`X-Content-Type-Options: nosniff`, allowlist MIME).
    - `ai-engine/app/workers/worker_llm.py` & `app/agents/lesson_generator.py`: `read_source` trả kèm `availableFigures`, `resolve_source_figure_ids` chỉ ánh xạ `sourceFigureId` đã xác thực sang `/v1/library/figures/...` (tự động loại bỏ ID bịa/SSRF và bảo toàn loại trừ lẫn nhau `figure` vs `image`).
  - **Phase M3 (P3 — Selective CPU PDF Vector Figure BBox 200-DPI Extractor):**
    - `/home/nguyenhuu/Hoc Tap/Cào sách/src/book_harvester/pdf_rich_router.py` & lệnh `book-harvester extract-pdf-figures`: trích xuất hình vẽ vector thuần & hybrid trong PDF bằng Caption + Union-BBox 200 DPI → WebP (giải quyết điểm mù của `page.get_images()`).
  - **Làm sạch chất lượng dữ liệu kho live:** vá 4 lỗi `section_pruner.py` & `chunker.py` (cắt `Pre-Lab`/`Post-Lab`/`Chapter Review Questions`/phiếu trống `A, B, C, D` + chặn OCR vỡ chữ `garbled_ocr` + mục lục 20 trang đầu `is_front_toc_page`); gỡ có sao lưu 39 nguồn `archive:*` danh bạ/catalog/báo giấy scan cổ & trùng bản cũ khỏi PostgreSQL.
- **TESTED (live 8-container Docker stack + MinIO + PostgreSQL 16, 0đ chi phí):**
  - `cd frontend && npm run typecheck && npm run lint && npm run build` → **exit `0`** (`0` errors, `0` warnings, `16/16` pages).
  - `cd ai-engine && pytest -v -k "not test_live_pgvector_redis" && bandit -r app scripts -q` → **exit `0`** (**`61/61` PASSED**, `0` Bandit findings, `0` `#nosec`).
  - `cd core-api && ./mvnw -B test -q` → **exit `0`** (**`14/14` JUnit PASS**).
  - `cd "/home/nguyenhuu/Hoc Tap/Cào sách" && uv run pytest -v` → **exit `0`** (**`31/31` PASSED**).
  - Live PostgreSQL (`alembic upgrade head` → `0003_source_figures_registry`) & MinIO (`sopiskill-sources`): **`491` sách** (`20/20` lĩnh vực), **`545,425` chunks** (`10,871` code blocks · `4,465` display LaTeX `$$` · `11,538` inline LaTeX `$`), **`3,202` ảnh WebP** trên `32` đầu sách (`2,945` P1 + `257` P3 gồm `157` hình vector thuần).
  - Live Docker rebuild (`ai-api`, `ai-worker-llm`, `core-api`, `frontend`) & authenticated E2E `GET /v1/library/figures/{sourceId}/{figureId}` verified (`401` unauthenticated, `200 image/webp` RIFF/WEBP authenticated).
- **NOT TESTED:**
  - Sinh bài học thật chọn `sourceFigureId` bằng real LLM trả phí (`LLM_PROVIDER=deepseek`); mở rộng P1/P3 sang các sách STEM còn lại ngoài 32 đầu sách đã nạp ảnh.
- **ROLLBACK:** Thuần Git + Alembic `0003 → 0002` (chỉ thêm bảng mới `rag.source_figures`, không sửa bảng cũ).

## 2026-11-27 — Nạp Toàn Bộ Kho Tri Thức 530 Đầu Sách (`640.656` Chunks · 3 Trụ Cột) & Tối Ưu Discovery `LIMIT 2000`

- Repository / branch: SopiSkill · nhánh `feat/library-foundation` (tiếp nối bản Pilot 25 cuốn bên dưới), kết nối đầy đủ 3 trụ cột từ `/home/nguyenhuu/Hoc Tap/Cào sách/library/sopiskill_manifest.jsonl`.
- **IMPLEMENTED:**
  - `core-api/src/main/java/com/sopiskill/core/sources/SourcesAndResearchController.java`: nâng trần quét nguồn công cộng từ `LIMIT 250` lên `LIMIT 2000` (sắp ưu tiên theo `pedagogy_tier`), tách trọng số từ khóa gốc người dùng gõ (`+35` tiêu đề) vs từ đồng nghĩa song ngữ `VI → EN` (`+14`), khớp theo ranh giới từ (`tokenizeDiscoveryText`) và cân bằng `tierBonus` trong chế độ `deepMode` để `curated_classics` (*Attention Is All You Need*, *Raft*, *MapReduce*) và `official_docs` xếp hạng chính xác.
- **TESTED (live 8-container Docker polyglot stack `deploy/docker-compose.yml`, 0đ chi phí):**
  - `docker compose -f deploy/docker-compose.yml up -d --build --wait core-api && (cd core-api && ./mvnw -B test -q)` → **exit `0` (`14/14` JUnit PASS)**.
  - Nạp toàn bộ 530 đầu sách (`scripts/import_open_library.py --tiers tier1_textbook,tier2_monograph`) → **exit `0`**: `scanned=530, imported=505, skipped=25, failed=0, totalChunks=613584` (cộng `27.072` chunks Pilot = **`640.656` chunks sạch** trong `rag.document_chunks`, dung lượng kể cả `HNSW` + `GIN` = **`3.860 MB`**).
    - Phân bổ thực tế trong `core.sources`: `otl` (`157`, `78` commercial), `openstax` (`60`, `7` commercial), `official_docs` (`10`, `9` commercial), `archive` (`208`, `135` commercial), `doab` (`57`, `43` commercial), `curated_classics` (`38`).
  - Kiểm chứng Idempotent lần 2 (`--tiers tier1_textbook,tier2_monograph`) → **exit `0` (`scanned=530, imported=0, skipped=530, failed=0`)**.
  - Kiểm chứng live authenticated `GET /v1/sources/discover` (xóa sạch user smoke sau test) & `RagRepository.search` (`hybrid_rrf`) trên cả 3 trụ cột:
    - `lập trình python` → `otl:2131`, `openstax:775`, `otl:80` (3/3 giáo trình Python);
    - `Next.js App Router React` → `official_docs:nextjs-docs`, `official_docs:react-docs`, `official_docs:mdn-web-docs`;
    - `cơ sở dữ liệu PostgreSQL` → `official_docs:postgresql-docs` (`p.103 [indexes-multicolumn-indexes]`, `p.13 [planner-optimizer]`), `official_docs:fastapi-docs`, `otl:354`;
    - `hệ phân tán Raft MapReduce` & `trí tuệ nhân tạo Transformer Attention` (`advanced/deep`) → tìm đúng `curated_classics:raft-consensus`, `curated_classics:mapreduce`, `curated_classics:vit`, `curated_classics:attention-is-all-you-need` (`p.4 [scaled-dot-product-attention]`);
    - `official_docs:rust-book` → `p.49 [ch10-03-lifetime-syntax-summary]`, `p.22 [ch04-02-references-and-borrowing]`.
- **NOT TESTED:**
  - Sinh khóa học thực tế trên `530` sách bằng LLM/Embedding trả phí (`LLM_PROVIDER=deepseek`, `EMBEDDING_PROVIDER=openai_compatible`).
- **ROLLBACK:** Thuần code xếp hạng trong `SourcesAndResearchController.java`; dữ liệu sách public nằm tách biệt ở `visibility='public'` / `owner_id='system:public_library'`.

## 2026-11-27 — Cầu nối Manifest sạch (`Phase C6 → L3`), Batch Insert & Nạp Live Đợt 1 (Pilot 25 Giáo trình Tier-1)

- Repository / branch: SopiSkill · nhánh `feat/library-foundation` (nối sau commit `0a5bc65`), kết nối trực tiếp gói bàn giao sạch `/home/nguyenhuu/Hoc Tap/Cào sách/library/sopiskill_manifest.jsonl` (`453` sách / `590.141` chunks `clean-v1`).
- **IMPLEMENTED:**
  - **Manifest-first Importer (`ai-engine/scripts/import_open_library.py`):** Ưu tiên đọc trực tiếp `sopiskill_manifest.jsonl` (`chunks.jsonl` + `brief.json`, `pipelineVersion = cleanerVersion`), tự lọc `curation_status = 'active'` khi fallback `catalog.db`, bổ sung `_strip_nul` lọc sạch byte NUL `\x00` / lone surrogates từ PDF toán/lập trình, và lọc Python tĩnh sạch 0 cảnh báo `bandit B608`.
  - **Batch Insert & PostgreSQL UTF-8 Guard (`ai-engine/app/rag/repository.py`):** Chuyển `replace_document_chunks` sang `executemany` theo lô `500` chunks (và embed theo lô `512`) kèm `_sanitize_pg_text` và khóa độ dài `source_title <= 300`, `section_anchor <= 200`.
  - **Sửa lỗi thực tế phát hiện qua live PostgreSQL 16:**
    - `core-api/.../InternalCallbackController.java`: đổi `CASE WHEN :brief IS NOT NULL THEN CAST(:brief AS jsonb)` sang `COALESCE(CAST(:brief AS jsonb), brief)` / `CAST(:brief AS jsonb)` kèm kiểu tường minh `java.sql.Types.VARCHAR` (hết lỗi `BadSqlGrammarException` khi `brief = null`), lọc `\u0000` khỏi JSONB và khóa độ dài mọi cột (`suggested_topic <= 200`, `external_key <= 160`, `domain_slug <= 64`, `isbn <= 64`, `doi <= 128`).
    - `ai-engine/app/agents/planner_agent.py`: `_normalize_proposal` đọc cả `lessons` lẫn `lessonTitles` (khắc phục lỗi đề cương rơi về 1 bài trên `Phase3IntegrationTest`).
    - Cập nhật `PhaseLibraryFoundationTest.java` (tên cookie `csrf_token`, đọc `id` top-level từ `/v1/auth/register`, assertion `attributions` bền vững khi DB đã có sách thật) & `test_live_pgvector_redis.py` (kỳ vọng revision `0002_public_library_scope_index`) & thêm `test_phase_l3_importer_manifest_and_batch_insert` (`550` chunks đa lô).
- **TESTED (live 8-container Docker polyglot stack `deploy/docker-compose.yml`, 0đ chi phí):**
  - `docker compose -f deploy/docker-compose.yml up -d --build --wait` → **8/8 container UP & HEALTHY** (`Flyway V7` trên `core`, `Alembic 0002` trên `rag`).
  - `cd core-api && ./mvnw -B test -q` → **exit `0` (`14/14` tests PASS, gồm `PhaseLibraryFoundationTest` & `Phase3IntegrationTest`)**.
  - `cd ai-engine && PGVECTOR_TEST_URL=...@127.0.0.1:5439/sopiskill REDIS_TEST_URL=redis://127.0.0.1:6380/0 AI_API_LIVE_URL=http://127.0.0.1:8010 ../backend/.venv/bin/python -m pytest -v` → **exit `0` (`58/58` passed, gồm 3 live tests)**; sau bản vá `\x00`: `pytest -q -k "not test_live_"` → **exit `0` (`55 passed`)**; `bandit -r app scripts -q` → **exit `0` (`0` findings, `0` `#nosec`)**.
  - Nạp live Pilot Đợt 1 (`scripts/import_open_library.py --tiers tier1_textbook --limit 25 --force`) → **exit `0` (`scanned=25, imported=25, skipped=0, failed=0, totalChunks=27072`)**.
  - Kiểm chứng Idempotent lần 2 (`--tiers tier1_textbook --limit 25`) → **exit `0` (`scanned=25, imported=0, skipped=25, failed=0`)**.
  - Kiểm chứng Live Hybrid RAG (`hybrid_rrf`) trên PostgreSQL `pgvector`: `public_library_sources = 25`, `public_library_chunks = 27072`; truy vấn tiếng Việt `"lập trình python vòng lặp và hàm"` tìm khớp trực tiếp vào *Introduction to Python Programming* (OpenStax, `p.48`, `p.72`).
- **NOT TESTED:**
  - Nạp mở rộng toàn bộ `185` cuốn `tier1_textbook` và `453` cuốn trong `sopiskill_manifest.jsonl` (mới nạp Pilot 25 cuốn đầu tiên theo kế hoạch Đợt 1).
  - Sinh bài học thực tế bằng LLM/Embedding trả phí (`LLM_PROVIDER=deepseek`, `EMBEDDING_PROVIDER=openai_compatible`) trên 25 cuốn Pilot (hiện chạy chế độ 0đ `mock` + `hashing-ngram-v1`).
- **ROLLBACK:** Không đổi schema DB; chỉ sửa code cầu nối trên nhánh `feat/library-foundation`.

## 2026-11-27 — Open Library Knowledge Foundation (`PLAN-LIB-001`: Phase L0 → Phase L6)

- Repository / branch: SopiSkill · nhánh `feat/library-foundation` (tách từ `feat/polyglot-phase9` commit `c859bce`); cập nhật song song kho nguồn `/home/nguyenhuu/Hoc Tap/Cào sách` cho Phase L0.
- **IMPLEMENTED:**
  - **Phase L0 (Harvester Cleanup & Structured Markdown):**
    - Sửa phân loại `subject` trong `/home/nguyenhuu/Hoc Tap/Cào sách/src/book_harvester/config.py` (map trực tiếp danh mục gốc OpenStax/OTL, không ép `hint` lên vị trí 0), thêm `infer_pedagogy_tier` (`tier1_textbook | tier2_monograph | tier3_paper`) & `is_commercial_safe_license` (`CC BY`, `CC BY-SA`, `CC0`, `Public Domain`, loại `NC`/`ND`/`arXiv`).
    - Nâng cấp `catalog.py`, `storage.py`, `cli.py` (`reclassify` cập nhật cả `subject`, `domains_json`, `pedagogy_tier`, `commercial_safe` + `books_fts`; `extract --sources openstax,otl --workers 8`), và nâng cấp `extractor.py` ánh xạ bookmark `reader.outline` vào đúng số trang `<!-- page: N -->` với tiêu đề `## / ### / ####`.
  - **Phase L1 (Source → Proposal → Lesson Generator Pipeline):**
    - `contracts/internal-ai.yaml`, `ai-engine/app/schemas/internal.py`, `ai-engine/app/api/internal.py`: thêm `POST /internal/proposal/generate` (Agent #3 `planner_agent.py`), bổ sung `sourceIds` vào `TutorStreamInternalRequest`.
    - `core-api`: nối `AiEngineClient.generateProposal`, `CourseController.createInitialProposalIfAbsent` (sinh Proposal bám `primarySourceBrief`), `CourseController.approveCourse` (truyền `sourceIds`, `sourceBrief`, `sourceLanguages`), `TutorController` (truyền `sourceIds` + `sourceBrief`), và `InternalCallbackController.lessonReady` (lưu `grounding` + ghi idempotent `core.lesson_citations` chỉ chấp nhận `sourceId` thực sự thuộc `core.course_sources`).
    - `ai-engine`: nối `worker_llm.py` & `lesson_generator.py` vào `RagRepository.search`, bọc đoạn trích sách bằng delimiter chống prompt injection `<<<SOURCE_EVIDENCE_START>>> ... <<<SOURCE_EVIDENCE_END>>>`, thu thập `citations[]` (`locator_verified`) và `grounding="source_grounded"`.
  - **Phase L2 (Public Library Scope & Multi-Tenant Isolation):**
    - Flyway additive `core-api/src/main/resources/db/migration/V7__public_library_catalog_and_course_source_roles.sql` (`external_key`, `domain_slug`, `pedagogy_tier`, `commercial_safe`, `isbn`, `doi` trên `core.sources`; `role` + unique partial index `primary` trên `core.course_sources`; `grounding` trên `core.lessons`).
    - Alembic additive `ai-engine/alembic/versions/0002_public_library_scope_index.py` (partial index cho `owner_id = 'system:public_library'`).
    - `ai-engine/app/rag/repository.py`: định nghĩa `PUBLIC_LIBRARY_OWNER_ID = "system:public_library"`, chỉ cho phép đọc chung khi `source_ids` được truyền tường minh (đã kiểm quyền bởi `core-api`), tuyệt đối khóa 0% rò rỉ nguồn `private` giữa user A và B.
    - `core-api/src/main/java/com/sopiskill/core/sources/SourcesAndResearchController.java`: giới hạn tối đa 3 nguồn/khóa học (`primary` + `reference`), kiểm quyền server cho `sourceIds` khi search, fix `owner_id IS NULL` (`system:public_library`), và giữ chặn `404` khi user cố xóa nguồn `public`.
  - **Phase L3 (Heading-Aware Markdown Chunker & System Importer CLI):**
    - `ai-engine/app/rag/extractor.py`: thêm `chunk_markdown_by_headings` (bóc frontmatter, bỏ qua TOC lặp, bảo toàn 100% khối code ```` ``` ```` & LaTeX `$$...$$` / `\begin{...}`, chèn breadcrumb `[Source: ... | Section: ...]`, giữ `page_number` & `section_anchor`).
    - `ai-engine/app/rag/brief_builder.py`: mở rộng `build_source_brief` ưu tiên toàn bộ tiêu đề cấp Chương xuyên suốt từ đầu đến cuối sách (tối đa `60` mục).
    - `ai-engine/scripts/import_open_library.py` + `POST /internal/library/sources/upsert` (HMAC trên `core-api`): CLI nạp thư viện đọc `catalog.db?mode=ro`, idempotent theo `(external_key, content_hash, pipeline_version="md-heading-v1")`, tuân thủ tuyệt đối ranh giới schema `core.*` / `rag.*`.
  - **Phase L4 (Cross-Lingual `VI ↔ EN` Query Bridge & Pedagogical Ranking):**
    - `ai-engine/app/rag/query_bridge.py` + `tool_schemas.py` (`englishQuery`): cầu nối thuật ngữ song ngữ phủ 20 lĩnh vực cho `read_source` & `search_sources`.
    - `SourcesAndResearchController.java` + `SopiProperties.java` (`billingCommercialStrictSources`): triển khai `GET /v1/sources/discover` và `POST/GET/accept /v1/courses/{id}/research-runs` với xếp hạng sư phạm (`tier1_textbook` đứng đầu, loại bỏ `tier3_paper` `arxiv` khỏi khóa `beginner`/`intermediate`).
  - **Phase L5 (Strict Citation QA & Open-License Attribution):**
    - `ai-engine/app/agents/validator_qa.py`: kiểm chứng locator tất định Tầng 1 (`verify_and_strip_ungrounded_block_citations`) tước sạch mọi `block.cite` ảo; truyền `source_excerpts` vào Tầng 2 (`review_lesson_with_tools`) để đối chiếu đáp án quiz với sách gốc.
    - `core-api/.../LessonController.java` & `frontend/src/components/lesson/CitationChip.tsx`: trả về `attributions[]` chuẩn Creative Commons (`Access for free at openstax.org`), giữ nguyên 0 byte answer key trên `GET /v1/lessons/{id}`.
  - **Phase L6 (Quantitative Evaluation Benchmark):**
    - `ai-engine/tests/eval/fixtures_12_topics.json` (`12` chủ đề song ngữ: `9` có sách + `3` âm/adversarial prompt injection) & `ai-engine/tests/eval/eval_library_course_quality.py` (so sánh Chế độ A / B / C).
- **TESTED (offline/mock, 0đ chi phí):**
  - Harvester (`/home/nguyenhuu/Hoc Tap/Cào sách`): `.venv/bin/pytest -v` → **exit `0` (`20 passed in 0.35s`)**; `reclassify` trên `718` sách → sửa `141` sách sai `subject` (`0` sách Xã hội học/Chính trị/Giải phẫu/Nông nghiệp còn trong `computer-science`), `126` sách `commercial_safe=true`.
  - `ai-engine`: `cd ai-engine && ../backend/.venv/bin/python -m pytest -v -k "not test_live_"` → **exit `0` (`54 passed, 3 deselected in 0.82s`)**; `bandit -r app -q` → **exit `0` (0 findings)**.
  - Phase L6 Benchmark: `cd ai-engine && ../backend/.venv/bin/python tests/eval/eval_library_course_quality.py` → **exit `0`**: `Citation Locator Precision = 1.0`, `Cross-Tenant Private Leakage = 0`, `Schema & QA Pass Rate = 1.0`, `promptInjectionDelimited = true`, **`modeScores: A=0.4167, B=0.65, C=1.0`**.
  - CLI Importer Dry-Run trên sách thật: `scripts/import_open_library.py --tiers tier1_textbook --domains computer-science,mathematics --limit 5 --dry-run` → **exit `0` (`scanned=5, imported=5, failed=0, totalChunks=9534`)**.
  - `core-api`: `cd core-api && ./mvnw -B test-compile -q` → **exit `0`** (bao gồm `PhaseLibraryFoundationTest.java`).
  - `frontend`: `cd frontend && npm run lint && npm run typecheck` → **exit `0`** (`0` warnings).
- **NOT TESTED (do 8 container Docker SopiSkill đang tạm dừng theo yêu cầu trước đó):**
  - Chạy live `cd core-api && ./mvnw -B test` (gồm `PhaseLibraryFoundationTest`) trên PostgreSQL 16 (Flyway `V7`) + Redis 7.
  - Chạy live `alembic upgrade head` (`0002_public_library_scope_index`) & nạp thực tế Đợt 1 (`~25` cuốn Pilot) vào PostgreSQL/pgvector.
  - Trích xuất nền `extracted.md` cho toàn bộ 199 sách Tier-1 (`openstax` + `otl`) đang chạy song song.
- **ROLLBACK:** Thuần nhánh `feat/library-foundation` + các migration Flyway `V7` & Alembic `0002` đều thuần additive (`ADD COLUMN IF NOT EXISTS`, `CREATE INDEX IF NOT EXISTS`).

## 2026-11-26 — Chuẩn hóa Hệ thống 8 Agent & Bộ Tool Calling đầy đủ trên Official `openai` SDK (DeepSeek)

- Repository / branch: SopiSkill · nhánh `feat/polyglot-phase9` (nối sau commit `be351ba`; giữ nguyên ranh giới **không dùng LLM Agent** cho FSRS/BKT, chấm `mc/blank/order/match`, XP, Streak, Hearts, Billing, Quota).
- **IMPLEMENTED:**
  - **Khóa thiết kế 8 Agent trong Master Plan (`plans/sopiskill_master_parity_plan.md`):** cập nhật `DEC-023` và bổ sung Mục `1.1 Bảng đầy đủ 8 Agent & Bộ Tool của từng Agent` (giữ `#6 Reel Script Agent` đúng lộ trình Phase 10).
  - **Mở rộng bộ JSON Schema Function Calling (`ai-engine/app/agents/tool_schemas.py` & `ai-engine/app/agents/providers.py`):**
    - **#1 Source Research Agent (`ai-engine/app/agents/source_research_agent.py`, `POST /internal/sources/research`):** 3 tools `search_sources`, `inspect_source`, `commit_sources` (trần `SOURCE_RESEARCH_MAX_TURNS=6`, trả `max_turns` khi vượt trần; chốt 1–3 nguồn uy tín; lớp lọc code tất định `is_reputable_source_url` chặn domain rác như Quora/Pinterest/Medium và chặn SSRF/IP nội bộ/userinfo).
    - **#2 Source Brief Agent (`ai-engine/app/rag/brief_builder.py`, `worker_ingest.py`):** 1-turn forced tool call `save_brief` (`build_source_brief_with_agent`) kèm kiểm soát cứng giới hạn schema và chỉ giữ các `anchor` có thật trong chunks (fallback tất định khi `mock`).
    - **#3 Interview & Planner Agent (`ai-engine/app/agents/planner_agent.py`, `worker_llm.py`):** vòng bounded `read_source_brief` + `save_proposal` (trần `PLANNER_MAX_TURNS=4`, lỗi `max_turns` khi vượt trần) nối trực tiếp vào `handle_llm_job(jobType="generate_proposal")`.
    - **#4 Lesson Generator Agent (`ai-engine/app/agents/lesson_generator.py`):** giữ `read_source` + `save_lesson` (`max_turns=6`) và bổ sung tool tùy chọn `generate_image` chỉ mở khi `LESSON_IMAGES_ENABLED=true` (từ chối `LESSON_IMAGES_DISABLED` khi tắt).
    - **#5 Validator / QA Agent (`ai-engine/app/agents/validator_qa.py`):** chạy code lint tất định trước, sau đó Tier-2 LLM dùng 2 native tools **`flag_question`** (đúng 6 mã chuẩn `figure_mismatch | unanswerable | ambiguous | weak_distractors | wrong_answer | other`) và **`approve_lesson`** rồi chuyển sang Refiner tối đa 2 lượt.
    - **#7 Short-Answer Grader (`short_grader.py`) & #8 AI Tutor "Sopi" (`tutor_agent.py` — 6 tools):** giữ nguyên đạt chuẩn 100%, không hồi quy.
- **TESTED (100% offline qua `httpx.MockTransport` trên `openai.AsyncOpenAI` thật, 0đ chi phí):**
  - `cd ai-engine && ../backend/.venv/bin/python -m pytest -v -k "not test_live_"` → **exit `0` (`49 passed, 3 deselected in 0.70s`)**:
    - `tests/test_eight_agents_sdk.py` (`6/6`): kiểm chứng bộ lọc domain/SSRF của Agent #1, luồng 3-turn `search_sources → inspect_source → commit_sources` lọc sạch URL rác/SSRF mà LLM lén chèn, `max_turns` + endpoint ký HMAC `POST /internal/sources/research`; Agent #2 `save_brief` 1 lượt loại bỏ anchor bịa đặt; Agent #3 `read_source_brief → save_proposal` + `worker_llm` trả `errorCode="max_turns"`; Agent #4 `generate_image` gated + Agent #5 `flag_question(wrong_answer)` → Refiner sửa → `approve_lesson`.
    - Toàn bộ 43 test trước đó (bao gồm `test_deepseek_tool_calling.py`, `test_lesson_generator_loop.py`, `test_phase5_tutor_six_tools.py`, `test_ai_api.py`) đều PASS.
  - `cd ai-engine && ../backend/.venv/bin/python -m bandit -r app -q` → **exit `0` (0 findings)**.
- **NOT TESTED:**
  - Gọi trực tiếp mạng ngoài tới `https://api.deepseek.com/v1` hoặc `export.arxiv.org` thật (0đ chi phí / `WEB_INGEST_ENABLED=false` mặc định).
  - 3 bài test live container (`test_live_pgvector_redis.py`) do Docker SopiSkill đang tạm dừng.
- **ROLLBACK:** Thuần `ai-engine/` + docs (không đổi DB schema hay hợp đồng public của `core-api`/`frontend`).

## 2026-11-25 — Nâng cấp Lesson Generator (`max_turns`), Refiner (6 mã `content_flags`) & Official `openai` SDK (`AsyncOpenAI`) Native Tool Calling cho DeepSeek

- Repository / branch: SopiSkill · nhánh `feat/polyglot-phase9` (chưa commit, vẫn giữ nguyên kiến trúc **Specialized Pipeline + Single Tool-Using Agent**, không thêm Router/Supervisor cho Sopi Tutor).
- **IMPLEMENTED:**
  - **Chuẩn hóa 6 mã lỗi `content_flags` (`ai-engine/app/agents/validator_qa.py`):** chuẩn hóa toàn bộ cảnh báo/lỗi kiểm định về đúng 6 mã chuẩn (`figure_mismatch`, `unanswerable`, `ambiguous`, `weak_distractors`, `wrong_answer`, `other`) kèm `rule` chi tiết (tích hợp `validate_teach_media_and_figure` cho `figure_mismatch`, kiểm tra `teach` quá ngắn/`blank` rỗng cho `unanswerable`, trùng đáp án MC/`short` thiếu tiêu chí cho `ambiguous`, lộ đáp án trong câu `blank`/thiếu distractor cho `weak_distractors`, lệch `answerIndex` cho `wrong_answer`).
  - **Bounded Lesson Generator Tool Loop & Refiner (`ai-engine/app/agents/lesson_generator.py`, `ai-engine/app/core/config.py`):**
    - Thêm cấu hình `LESSON_GEN_MAX_TURNS=6` và `LESSON_REFINE_MAX_ROUNDS=2`.
    - `generate_lesson_with_qa_loop`: chạy vòng gọi tool có trần `max_turns` với 2 tool **`read_source`** (đọc đoạn trích từ `sourceBrief.sections` theo `anchor`/`query`) và **`save_lesson`** (chốt bản nháp bài học; truyền lịch sử `tool_history` gồm `id`, `tool`, `arguments`, `result` giữa các lượt; nếu chạm trần `max_turns` mà chưa gọi `save_lesson` sẽ ném `MaxTurnsExceededError` → `errorCode="max_turns"`).
    - Vòng **`Writer → Validator QA → Refiner`** tối đa **2 lượt** (`apply_targeted_refinement` xử lý đích danh cả 6 mã `content_flags` + gọi `provider.refine_lesson` cho provider LLM thật).
  - **Official `openai` SDK (`AsyncOpenAI`) & Bộ JSON Schema Tools chuẩn cho DeepSeek (`ai-engine/app/agents/tool_schemas.py`, `ai-engine/app/agents/providers.py`, `ai-engine/app/agents/tutor_agent.py`, `ai-engine/requirements.txt`):**
    - Thêm dependency `openai>=1.55` (đã cài `openai==3.59.0` vào `backend/.venv`).
    - Định nghĩa đầy đủ OpenAI/DeepSeek Function Calling JSON Schemas trong `tool_schemas.py`:
      - **`TUTOR_TOOL_SCHEMAS` (đủ 6 tool Sopi Tutor):** `read_lesson`, `explain_deeper`, `read_source`, `flag_question` (enum đúng 6 mã `content_flags`), `revise_proposal`, `regenerate_unit`.
      - **`LESSON_GENERATOR_TOOL_SCHEMAS` (2 tool sinh bài):** `read_source`, `save_lesson`.
    - Nâng cấp `OpenAICompatibleProvider` chạy trên **`AsyncOpenAI`** chính thức với preset **`LLM_PROVIDER=deepseek`** (tự mặc định `base_url="https://api.deepseek.com/v1"`, `model="deepseek-chat"`, fail-fast nếu thiếu `LLM_API_KEY`):
      - `next_lesson_generator_turn(...)`: gọi native `tools=LESSON_GENERATOR_TOOL_SCHEMAS`, tự phát lại hội thoại `assistant.tool_calls` + `role="tool"` đúng `tool_call_id`.
      - `refine_lesson(...)`: gọi Refiner với `response_format={"type": "json_object"}` kèm 6 mã `content_flags` & `source_excerpts`.
      - `plan_tutor_tool_call(...)`: chọn tool native từ tập `req.allowedTools`, kiểm tra chặt trên server (`chosen in req.allowedTools` và `chosen in REGISTERED_TOOLS`), truyền `tool_args` vào handler và fallback an toàn khi model gọi tool ngoài quyền.
      - `stream_tutor_reply(...)`: dùng SDK streaming `client.chat.completions.create(..., stream=True)`.
  - **Tích hợp `ai-worker-llm` (`ai-engine/app/workers/worker_llm.py`):** nối trực tiếp `generate_lesson_with_qa_loop` vào `handle_llm_job` (giữ nguyên callback cuốn chiếu Lesson-1-First `/internal/jobs/{jobId}/lesson-ready` và trả `errorCode="max_turns"` khi vượt trần vòng gọi tool).
  - Cập nhật `DEC-023` trong `plans/sopiskill_master_parity_plan.md`.
- **TESTED (100% offline/mock qua `httpx.MockTransport`, 0đ chi phí):**
  - `cd ai-engine && ../backend/.venv/bin/python -m pytest -v -k "not test_live_"` → **exit `0` (`43 passed, 3 deselected in 0.66s`)**:
    - `tests/test_lesson_generator_loop.py` (`4/4`): kiểm chứng `read_source → save_lesson`, chạm trần `max_turns` → `errorCode="max_turns"`, sửa sạch 6 mã `content_flags` trong `<= 2` lượt Refiner, dừng cứng ở lượt `2`.
    - `tests/test_deepseek_tool_calling.py` (`4/4`): kiểm chứng `AsyncOpenAI` SDK thật qua `httpx.MockTransport` tới `https://api.deepseek.com/v1/chat/completions` (`model="deepseek-chat"`): preset mặc định & fail-fast thiếu key; Lesson Generator multi-turn `read_source → save_lesson` (đúng `assistant.tool_calls` + `role=tool` `tool_call_id`) → Tier-2 LLM QA → `refine_lesson`; Sopi Tutor native `regenerate_unit` + SSE streaming; từ chối tool trái phép ngoài `allowedTools` và fallback an toàn.
  - `cd ai-engine && ../backend/.venv/bin/python -m bandit -r app -q` → **exit `0` (0 findings)**.
- **NOT TESTED:**
  - Gọi trực tiếp tới `https://api.deepseek.com/v1` bằng API key thật (chưa chạy theo nguyên tắc 0đ chi phí khi chưa có yêu cầu smoke test thật).
  - 3 bài test live container (`test_live_pgvector_redis.py`) & rebuild container `ai-api` / `ai-worker-llm` (các container Docker SopiSkill đang được tạm dừng theo yêu cầu trước đó).
- **ROLLBACK:** Thuần `ai-engine/` (không thay đổi schema DB hay API public của `core-api`/`frontend`).

## 2026-11-25 — Phase 8 — Offline-First IndexedDB Cache (6 Stores), Raw-Answer Outbox & Smart Prefetch

- Repository / branch: SopiSkill · nhánh `feat/polyglot-phase8` (tách từ `feat/polyglot-phase7` `72c7340`, đã push `origin/feat/polyglot-phase7`); giữ nguyên `backend/` cũ và `docker-compose.yml` gốc.
- **IMPLEMENTED:**
  - **IndexedDB `sopiskill_offline_v1` — Đúng 6 Object Stores (`frontend/src/lib/offline/db.ts`):**
    - `cached_courses`, `cached_lessons` (chỉ lưu `public_blocks`, có lớp lọc phòng thủ `stripForbiddenKeys` đảm bảo **0 answer key trên trình duyệt** và tự xóa ngay qua `invalidateStaleCachedLesson` khi `contentVersion` trên server tăng), `cached_glossary`, `outbox_attempts` (khóa chặt theo `outbox.owner = user.id`), `cached_reel_clips`, `local_prefs`.
    - Cô lập tài khoản nghiêm ngặt: `clearOfflineDatabase()` xóa sạch cả 6 stores khi `logout`, và `ensureOfflineOwner(userId)` tự quét sạch nếu phát hiện đổi chủ sở hữu tài khoản A → B.
  - **FIFO Raw-Answer Outbox (`frontend/src/lib/offline/outbox.ts`):**
    - `enqueueOfflineAttempt` ghi câu trả lời thô vào `outbox_attempts` khi mất mạng hoặc lỗi kết nối; tuyệt đối không chấm điểm cục bộ.
    - `flushOutboxAttempts` xả FIFO lên `core-api` `POST /v1/lessons/{id}/attempts` đúng theo `owner === currentUserId`, áp dụng exponential backoff `min(5s * 2^(attempts-1), 300s)` cho lỗi mạng/5xx, drop sạch lỗi `4xx` không thể phục hồi (trừ `401`), và phát sự kiện `sopiskill:attempt-synced` để nâng cấp trực tiếp màn `/lesson/[id]/complete` lên điểm & XP thật.
  - **Smart Background Prefetch (`frontend/src/lib/offline/prefetch.ts` & `frontend/public/sw.js`):**
    - Tải trước `path` + `glossary` + **3 bài `ready` tiếp theo** trên Wi-Fi (**1 bài** khi bật `saveData` hoặc mạng chậm `slow-2g/2g/3g`), bỏ qua các unit/lesson đang `paywalled`.
    - Nâng cấp Service Worker `frontend/public/sw.js` cache App Shell/RSC/static chunk (tuyệt đối không cache `/v1/*` hay đáp án) giúp chuyển trang `/course/[id] → /lesson/[id] → /lesson/[id]/complete` mượt mà khi ngoại tuyến hoàn toàn.
  - **UI & Tích hợp (`OfflineProvider.tsx`, `OfflineBar.tsx`, `providers.tsx`, `AppFrame.tsx`, `CoursePage`, `LessonPage`, `CompletePage`, `VocabSheet`):**
    - Bật `networkMode: "always"` trên các query có fallback IndexedDB (`useAuth`, `CoursePage`, `LessonPage`, `VocabSheet`), hiển thị `OfflineBar` rõ ràng khi ngoại tuyến/đang đồng bộ, và trạng thái `Chờ đồng bộ ngoại tuyến` trên `/lesson/[lessonId]/complete` tự cập nhật sang kết quả thật ngay khi có mạng.
- **TESTED (100% offline/mock + live 8-container Docker polyglot stack, 0đ chi phí):**
  - `cd frontend && npm run lint && npm run typecheck && NEXT_PUBLIC_API_URL=http://127.0.0.1:8080 npm run build` → **exit `0`** (`0` warnings, `16/16` routes).
  - `docker compose -f deploy/docker-compose.yml up -d --build frontend` → **8/8 container UP & HEALTHY**.
  - `cd frontend && E2E_REUSE_SERVERS=1 E2E_BACKEND_PORT=8080 E2E_FRONTEND_PORT=3010 npm run test:e2e` → **exit `0` (`11 passed in 40.4s`, `axe-core` 0 violations)** — kịch bản #11 xác minh:
    - IndexedDB `sopiskill_offline_v1` có đủ 6 stores và **0 answer key** trong `cached_lessons`.
    - `context.setOffline(true)` → hiện `OfflineBar` → mở Bài 1 từ cache → tra `VocabSheet` từ `cached_glossary` → hoàn thành & nộp bài ngoại tuyến → `/lesson/[id]/complete` hiện `Chờ đồng bộ ngoại tuyến` (`outbox_attempts = 1`).
    - `context.setOffline(false)` → tự xả FIFO `outbox_attempts` (`0` còn lại), màn `/complete` tự chuyển sang `UnitBreakdown` & XP thật, trang chủ ghi nhận XP thật từ server.
    - Cô lập `outbox.owner` khi chuyển tài khoản A → B (kể cả khi có bản ghi ngoại lai của A còn sót): `ensureOfflineOwner` xóa sạch và User B có `0` outbox & `0 XP`.
- **NOT TESTED:**
  - Mô phỏng thực tế trên thiết bị di động ở chế độ `saveData=true` / mạng `2g` vật lý (logic `computePrefetchBudget()` đã được cài đặt chuẩn theo `navigator.connection`).
- **ROLLBACK:** Thuần Git + Docker (`frontend` only, không đổi schema DB hay `core-api`) — revert nhánh `feat/polyglot-phase8`.

## 2026-11-25 — Phase 7 — OAuth2 (Google/Apple), Rotating Refresh Sessions, Onboarding 4 Bước, i18n (`vi`/`en`) & Web Push

- Repository / branch: SopiSkill · nhánh `feat/polyglot-phase7` (tách từ `feat/polyglot-phase6` `264b7a4`, đã push `origin/feat/polyglot-phase6`); giữ nguyên `backend/` cũ và `docker-compose.yml` gốc.
- **IMPLEMENTED:**
  - **Flyway `core` V6 (`core-api/src/main/resources/db/migration/V6__oauth_sessions_onboarding_and_push.sql`):** mở rộng `core.users` (`avatar` `happy|graduate|curious|wink|excited`, `locale`, `app_language`, `lesson_language`, `onboarded_at`, `onboarding_profile JSONB`) và tạo 5 bảng mới: `core.user_sessions` (`ses_`), `core.auth_identities` (`aid_`), `core.notification_preferences`, `core.push_subscriptions` (`psh_`), `core.in_app_notifications` (`ntf_`).
  - **`core-api` Security, OAuth2 & Rotating Sessions (`SessionService`, `OAuthIdentityService`, `OAuthAndSessionController`, `AuthAndMeController`, `SecurityConfig`):**
    - Xác thực chữ ký mật mã RS256/ES256 của OIDC ID Token **Google & Apple** (`POST /v1/auth/exchange`, kiểm tra `iss`, `aud`, `exp`, `sub`, `email`, chặn `alg=none`/HS downgrade); khi trùng email tài khoản hiện hữu tuyệt đối không tự liên kết mà trả **`409 ACCOUNT_LINK_REQUIRED`** kèm `linkTicket` ký HMAC-SHA256 TTL 5 phút, yêu cầu xác minh quyền sở hữu (mật khẩu Argon2id hoặc phiên đã đăng nhập đúng chủ tài khoản) qua `POST /v1/auth/link/confirm`; thêm `GET/POST /v1/me/identities`.
    - Nâng cấp phiên sang **HttpOnly Access Cookie + Rotating HttpOnly Refresh Cookie (`Path=/v1/auth`, chỉ lưu SHA-256 hash)**: `POST /v1/auth/refresh` xoay vòng trong cùng `family_id` và **phát hiện reuse token đã xoay/đã thu hồi** để thu hồi tức thì toàn bộ `family_id` (`401 REFRESH_TOKEN_REUSE_DETECTED`); `POST /v1/auth/logout?all=true` thu hồi mọi thiết bị.
  - **`core-api` Onboarding, i18n & Notifications/Web Push (`NotificationService`, `OnboardingAndNotificationsController`, `CourseController`):**
    - `PUT /v1/me/onboarding` lưu đủ 4 nhóm (`roles, topics, learningStyles, goals`) và tự động đính kèm `onboardingProfile` vào payload sinh khóa học gửi sang `ai-engine`.
    - Mở rộng `GET /v1/auth/me` & `PATCH /v1/me` tách độc lập `appLanguage` (khung 12 ngôn ngữ) với `lessonLanguage` cùng `avatar` và `locale`.
    - `GET/PATCH /v1/me/notifications` (bắt buộc bước `15` phút `0..1425`, khung giờ yên lặng mặc định `22:00–08:00` xử lý qua đêm), `POST/DELETE /v1/push/register` (Web Push VAPID, xác thực endpoint HTTPS), trung tâm thông báo In-App (`/v1/me/notifications/inbox`), và bộ quét đủ **7 loại thông báo** (`course.ready`, `course.failed`, `league.settled`, `daily.reminder`, `streak.guard`, `weekly.recap`, `comeback.nudge` ngày `2, 4, 8, 15`).
  - **`frontend/` Phase 7:**
    - `I18nProvider.tsx` & `dictionaries.ts` (khung 12 ngôn ngữ, hoàn thiện 100% từ điển `vi` & `en`), đồng bộ tách biệt `appLanguage` và `lessonLanguage` qua `providers.tsx`, `AppFrame.tsx`, `/settings`, và `/new`.
    - Luồng 4 bước mới `frontend/src/app/onboarding/page.tsx` + banner trên `/`, nút Google/Apple + `LinkAccountSheet.tsx` trên `/login`, `AvatarSheet.tsx` trên `/settings`, Service Worker `frontend/public/sw.js` cho Web Push, và `NotificationCenter.tsx` trên thanh điều hướng.
- **TESTED (100% offline/mock + live 8-container Docker polyglot stack, 0đ chi phí):**
  - `cd core-api && ./mvnw -B test` → **exit `0` (`Tests run: 13, Failures: 0, Errors: 0`, `15.95s`)** trên live PostgreSQL 16 (Flyway `V6`) + Redis 7 + MinIO + `ai-api`:
    - `Phase7SecurityAndOnboardingTest` (`3/3`): chống chiếm tài khoản OAuth Google/Apple (token giả bị chặn `401`, trùng email trả `409 ACCOUNT_LINK_REQUIRED`, ticket giả/sai mật khẩu bị chặn `401`, đúng mật khẩu liên kết `200`); xoay vòng Refresh Token (`R1 → R2`, phát lại `R1` trả `401 REFRESH_TOKEN_REUSE_DETECTED` và vô hiệu hóa luôn `R2`, `logout?all=true` thu hồi mọi thiết bị); Onboarding 4 bước + tách độc lập `appLanguage`/`lessonLanguage` + kiểm tra bước 15 phút + Web Push HTTPS + chặn hoàn toàn thông báo trong quiet hours `22:00–08:00` và phát đúng ngoài quiet hours.
  - `cd frontend && npm run lint && npm run typecheck && NEXT_PUBLIC_API_URL=http://127.0.0.1:8080 npm run build` → **exit `0`** (`0` warnings, `16/16` routes gồm `/onboarding`).
  - `cd frontend && E2E_REUSE_SERVERS=1 E2E_BACKEND_PORT=8080 E2E_FRONTEND_PORT=3010 npm run test:e2e` → **exit `0` (`10 passed in 35.6s`, `axe-core` 0 violations)** — kịch bản #10 kiểm chứng luồng `/onboarding` 4 bước, đổi ngôn ngữ giao diện `vi ↔ en` độc lập với `lessonLanguage` trên `/new`, `AvatarSheet`, lưu lịch nhắc thông báo và mở `NotificationCenter`.
- **NOT TESTED:**
  - Luồng đăng nhập Google/Apple OAuth qua trang consent thực tế của Google/Apple và đẩy Web Push tới máy chủ FCM/APNs thật (yêu cầu OIDC Client ID & VAPID keys production; xác thực chữ ký RS256 OIDC, anti-takeover linking và đăng ký Push subscription đã được kiểm thử đầy đủ bằng JUnit).
- **ROLLBACK:** Thuần Git + Docker tách biệt — revert nhánh `feat/polyglot-phase7`; Flyway `V6` thuần additive (`ADD COLUMN IF NOT EXISTS`, `CREATE TABLE IF NOT EXISTS`).

## 2026-11-25 — Phase 6 — Gamification, Hearts (Timed + FSRS Refill), Milestones, `/complete` & Leagues

- Repository / branch: SopiSkill · nhánh `feat/polyglot-phase6` (tách từ `feat/polyglot-phase5` `6b1ac68`, đã push `origin/feat/polyglot-phase5`); giữ nguyên `backend/` cũ và `docker-compose.yml` gốc.
- **IMPLEMENTED:**
  - **Flyway `core` V5 (`core-api/src/main/resources/db/migration/V5__gamification_hearts_milestones_leagues.sql`):** mở rộng `core.users` (`timezone`, `goal_lessons` `1|2|3`, `best_streak_days`, `last_active_day`, `streak_freezes` `0..2`, `hearts` `0..5`, `hearts_refill_at`) và tạo 4 bảng `core.user_daily_activity`, `core.user_milestones`, `core.league_cohorts` (`lgc_`, 5 hạng `bronze → silver → gold → sapphire → ruby`), `core.league_memberships` (`lgm_`).
  - **`core-api/` Gamification & Leagues (`GamificationService`, `LeagueService`, `GamificationController`, `LessonController`, `LearnerController`, `AuthAndMeController`, `SopiProperties`):**
    - Chuẩn hóa XP cấu hình được (`XP_LESSON_BASE=80`, `XP_PERFECT_BONUS=20`, tổng tối đa `100 XP` / phiên bản bài học), chạy trọn vẹn trong **1 ACID `@Transactional`** có khóa dòng `SELECT ... FOR UPDATE` trên `core.users`.
    - Tính Streak theo đúng `timezone` người học (`ZoneId`), tự tặng `+1` `streak_freezes` mỗi bội số 7 ngày (tối đa `2`), và tự tiêu 1 freeze khi lỡ đúng 1 ngày (`today - 2`).
    - **Hearts gắn kết FSRS:** `HEARTS_MAX=5`, tự hồi theo thời gian (`HEARTS_REFILL_MINUTES=30`), hỗ trợ cờ `HEARTS_ENFORCEMENT_ENABLED` (trả `409 OUT_OF_HEARTS` khi `hearts=0`), và **cộng ngay `+1` tim** khi hoàn thành thẻ ôn tập đến hạn tại `POST /v1/reviews/{cardId}/grade`.
    - Tự động mở khóa **7 nhóm Milestones + 9 Ladder Milestones** (`16` huy hiệu) trong cùng giao dịch nộp bài; trả thêm `unitBreakdown` & `newlyEarnedMilestones` trong `POST /v1/lessons/{lessonId}/attempts`.
    - Cung cấp `GET /v1/home` (`WeekRecapCard`), `GET /v1/me/profile` (`WeekChart` 7 ngày, `accuracyPercent`, `milestones`), `PATCH /v1/me/preferences` (`timezone`, `goalLessons`), và `GET /v1/league` + `GET /v1/league/last` (cohort tối đa **30 học viên**, chốt hạng hàng tuần top 20% thăng hạng / bottom 20% xuống hạng trừ `bronze`, sau cờ mặc định `LEAGUES_ENABLED=false`).
  - **`frontend/` Phase 6:**
    - Màn mới **`frontend/src/app/lesson/[lessonId]/complete/page.tsx`** (Confetti tôn trọng `prefers-reduced-motion`, điểm/độ chính xác/`+XP`/chuỗi/tim, `UnitBreakdown`, huy hiệu vừa mở khóa, gợi ý qua `/review` hồi tim FSRS, và nút điều hướng về khóa học/trang chủ); `frontend/src/app/lesson/[lessonId]/page.tsx` chuyển hướng sang `/complete` ngay sau khi nộp bài.
    - Component mới `frontend/src/components/gamification/WeekChart.tsx` & `WeekRecapCard.tsx` tích hợp vào trang chủ `/` và trang hồ sơ `/profile` (kèm lưới 16 huy hiệu đã đạt / chưa đạt và độ chính xác).
    - Trang mới `frontend/src/app/league/page.tsx` hiển thị 5 hạng, bảng xếp hạng cohort + tuần trước, và trạng thái rõ ràng khi `LEAGUES_ENABLED=false`; cập nhật `/review` hiện thông báo `+1 tim` khi hồi tim từ FSRS.
- **TESTED (100% offline/mock + live 8-container Docker polyglot stack, 0đ chi phí):**
  - `cd core-api && ./mvnw -B test` → **exit `0` (`Tests run: 10, Failures: 0, Errors: 0`, `10.87s`)** trên live PostgreSQL 16 (Flyway `V5`) + Redis 7 + MinIO + `ai-api`:
    - `CoreApiIntegrationTest`: 20 luồng nộp bài đồng thời đúng **100 XP** (`80 base + 20 perfect`, 0 double-XP).
    - `Phase6GamificationTest` (3/3 tests): chuyển ngày theo múi giờ (`UTC` vs `Asia/Ho_Chi_Minh`), tích `+1` freeze ngày 7 & tự tiêu freeze khi lỡ 1 ngày, hồi tim theo thời gian, chặn `409 OUT_OF_HEARTS` → chấm FSRS `POST /v1/reviews/{cardId}/grade` hồi `+1` tim → nộp bài thành công nhận 100 XP + mở khóa 4 milestones + cập nhật `/v1/home` & `/v1/me/profile`, và kiểm chứng **31 học viên tách đúng 2 cohort (30 + 1)** + chốt tuần thăng 6 người lên hạng `silver`.
  - `cd ai-engine && PGVECTOR_TEST_URL=...@127.0.0.1:5439/sopiskill REDIS_TEST_URL=redis://127.0.0.1:6380/0 AI_API_LIVE_URL=http://127.0.0.1:8010 ../backend/.venv/bin/python -m pytest -v` → **exit `0` (`38 passed in 1.78s`)**; `bandit -r app -q` → **exit `0` (0 findings)**.
  - `cd frontend && npm run lint && npm run typecheck && NEXT_PUBLIC_API_URL=http://127.0.0.1:8080 npm run build` → **exit `0`** (0 warnings, `15/15` static + dynamic routes gồm `/lesson/[lessonId]/complete` và `/league`).
  - `cd frontend && E2E_REUSE_SERVERS=1 E2E_BACKEND_PORT=8080 E2E_FRONTEND_PORT=3010 npm run test:e2e` → **exit `0` (`9 passed in 33.7s`, `axe-core` 0 violations)** — kịch bản #9 kiểm chứng trọn vẹn luồng nộp bài → `/lesson/[lessonId]/complete` (`UnitBreakdown` + huy hiệu) → `/` (`WeekRecapCard` + `WeekChart` có cột sáng) → `/profile` (Streak ≥ 1 + `WeekChart` + huy hiệu đã đạt) → `/league` (`LEAGUES_ENABLED=false`).
- **NOT TESTED:**
  - Cron tự động chốt hạng hàng tuần chạy thật xuyên qua mốc Chủ nhật → Thứ Hai UTC (hàm `LeagueService.settleWeek` đã được kiểm thử đầy đủ bằng JUnit trên 31 học viên).
  - Giao diện `/league` khi bật `LEAGUES_ENABLED=true` trên trình duyệt (đã kiểm thử API `/v1/league` & `/v1/league/last` với `LEAGUES_ENABLED=true` trong JUnit `Phase6GamificationTest`, và giao diện trạng thái mặc định `LEAGUES_ENABLED=false` trong Playwright E2E).
- **ROLLBACK:** Thuần Git + Docker tách biệt — revert nhánh `feat/polyglot-phase6`; Flyway `V5` thuần additive (`ADD COLUMN IF NOT EXISTS`, `CREATE TABLE IF NOT EXISTS`).

## 2026-11-25 — Phase 5 — Agentic AI Tutor "Sopi" Đa Pod (6 Tools · 3 Thread Kinds · `PlanChat` · `ChangeCard` · `Last-Event-ID` · Redis Pub/Sub `/stop`)

- Repository / branch: SopiSkill · nhánh `feat/polyglot-phase5` (tách từ `feat/polyglot-phase4` `386f76c`, đã push `origin/feat/polyglot-phase4`); giữ nguyên `backend/` cũ và `docker-compose.yml` gốc.
- **IMPLEMENTED:**
  - **Flyway `core` V4 (`core-api/src/main/resources/db/migration/V4__tutor_threads_actions_and_entrypoints.sql`):** mở rộng `core.tutor_threads` (`kind` `'course'|'anchor'|'task'`, `anchor_key`, `sealed`, `lesson_id` nullable cho `PlanChat`), `core.tutor_messages` (`entry_point`, `context_label`), và tạo bảng `core.tutor_actions` (`act_`, vòng đời `pending | confirmed | declined | preparing | ready | failed | unavailable`).
  - **`core-api/` Multi-Pod SSE Gateway & Actions:**
    - `TutorRedisStreamService.java`: lưu tuần tự mọi SSE frame vào Redis Stream `tutor:stream:{messageId}` (TTL 10 phút) để nối lại bằng `Last-Event-ID` trên **bất kỳ pod nào**; phát & lắng nghe hủy tức thì xuyên pod qua Redis Pub/Sub `tutor:cancel:{messageId}` + cờ ngắn hạn `tutor:cancelled:{messageId}`.
    - `TutorController.java` & `GlobalTutorSessionsController.java`: thêm `GET /v1/tutor/sessions` (liên khóa học gom nhóm `thisWeek` / `earlier`), `POST /v1/courses/{id}/tutor/sessions`, `GET /v1/courses/{id}/tutor` (lọc `entryPoint`, `anchor`, cursor `before`), `GET /v1/courses/{id}/tutor/messages/{msgId}/stream` (resume `Last-Event-ID` hoặc phát `restarted` khi stream hết hạn), `POST /v1/courses/{id}/tutor/actions/{actionId}/{confirm|decline}` (khi `confirm`, tăng `content_version + 1` trên toàn unit và đẩy job `regenerate_unit` lên `queue:ai:llm`), và xử lý server-side cho `tool_effect` (`flag_question` → `core.content_flags`, `revise_proposal` → `core.course_proposals` v+1 + SSE `proposal_revised`, `regenerate_unit` → `core.tutor_actions` `pending` + SSE `confirm`).
    - `InternalCallbackController.java`: đồng bộ trạng thái `core.tutor_actions` sang `ready`/`failed` khi job `regenerate_unit` hoàn tất.
  - **`ai-engine/` 6/6 Sopi Tools (`tutor_agent.py`, `schemas/internal.py`):** kích hoạt đủ 6/6 tool: `read_lesson`, `explain_deeper`, `read_source` (tra `sourceBrief.sections` theo `section_anchor` + Hybrid RAG), `flag_question`, `revise_proposal`, và `regenerate_unit` (chỉ xuất `preview` chờ xác nhận, không bao giờ tự sửa bài).
  - **`frontend/` Phase 5:**
    - `ChangeCard.tsx`: hiển thị preview viết lại chương, xác nhận/từ chối và poll 5s khi `preparing` cho tới `ready`.
    - `PlanChat.tsx` + tích hợp trên `/new/proposal`: chat chỉnh đề cương trực tiếp, cập nhật `ProposalCard` sang `v+1` và thu gọn bản cũ vào `"Bản nháp trước"`.
    - `TutorPanel.tsx` & `GlobalSopiSheet.tsx` & `api.ts`: 6 bộ prompt chips theo `entryPoint`, badge tên tool tiếng Việt cho 6/6 tools, danh sách phiên liên khóa `Tuần này` / `Trước đó`, và tự động nối lại bằng `Last-Event-ID` (`resumeTutorStream`).
- **TESTED (100% offline/mock + live 8-container Docker polyglot stack + 2-replica `core-api`, 0đ chi phí):**
  - `cd ai-engine && PGVECTOR_TEST_URL=...@127.0.0.1:5439/sopiskill REDIS_TEST_URL=redis://127.0.0.1:6380/0 AI_API_LIVE_URL=http://127.0.0.1:8010 ../backend/.venv/bin/python -m pytest -v` → **exit `0` (`38 passed, 0 failed, 0 skipped` trong `1.53s`)** (thêm 5 test Phase 5 trong `test_phase5_tutor_six_tools.py`).
  - `cd ai-engine && ../backend/.venv/bin/python -m bandit -r app -q` → **exit `0` (0 findings, 0 `#nosec`)**.
  - `cd core-api && ./mvnw -B test` → **exit `0` (`Tests run: 7, Failures: 0, Errors: 0`, `12.68s`)** — gồm **`Phase5MultiPodTutorTest`** chạy **2 instance `core-api` độc lập song song** sau Redis 7:
    - Mở SSE trên Pod 1 → cắt TCP sau frame 1 → nối lại `Last-Event-ID` vào Pod 2 nhận trọn `delta` + `done` không rớt chữ.
    - Mở SSE chậm trên Pod 1 → bắn `POST /stop` vào Pod 2 → Redis Pub/Sub dừng Pod 1 tức thì (`cancelled` + DB `status='cancelled'`).
    - Xác minh `PlanChat` (`v1 → v2`), `flag_question` (`core.content_flags`), `ChangeCard` (`pending → declined` và `pending → confirm → preparing → ready` + `content_version` tăng 2), và `GET /v1/tutor/sessions`.
  - `cd frontend && npm run lint && npm run typecheck && NEXT_PUBLIC_API_URL=http://127.0.0.1:8080 npm run build` → **exit `0`** (0 warnings, `14/14` routes).
  - `cd frontend && E2E_REUSE_SERVERS=1 E2E_BACKEND_PORT=8080 E2E_FRONTEND_PORT=3010 npm run test:e2e` → **exit `0` (`8 passed in 29.6s`, `axe-core` 0 violations)** — kịch bản #8 kiểm chứng trọn vẹn `PlanChat` (`v1 → v2` + `"Bản nháp trước"`), `ChangeCard` confirm → `ai-worker-llm` chạy thật → `"Đã cập nhật"`, và phiên liên khóa `Tuần này` trên `GlobalSopiSheet`.
- **NOT TESTED:**
  - Chạy Sopi trên LLM provider trả phí (`MockProvider` mặc định 0đ chi phí).
  - Chaos xóa Pod thật trên cụm Kubernetes `kind` (theo kế hoạch sẽ chạy ở Phase 10B).
- **ROLLBACK:** Thuần Git + Docker tách biệt — revert nhánh `feat/polyglot-phase5`; Flyway `V4` thuần additive (`ADD COLUMN IF NOT EXISTS`, `CREATE TABLE IF NOT EXISTS core.tutor_actions`).

## 2026-11-25 — Phase 4 — Rich Lesson Content: KaTeX `.woff2`, 4 Loại Figure (7 SVG Layouts), Multi-Blank Word Bank & 5 Practice Formats

- Repository / branch: SopiSkill · nhánh `feat/polyglot-phase4` (tách từ `feat/polyglot-phase3` `4e309f4`); giữ nguyên `backend/` cũ và `docker-compose.yml` gốc.
- **IMPLEMENTED:**
  - **Flyway `core` V3 (`core-api/src/main/resources/db/migration/V3__short_answer_grades.sql`):** tạo bảng `core.short_answer_grades` (`sag_`) lưu kết quả chấm 3 mức (`got_it | almost | not_yet`), `key_points JSONB`, và cờ `disputed` cho quy trình phúc khảo câu trả lời ngắn.
  - **`core-api/` Phase 4:**
    - `PublicBlockProjector.java`: đàm phán năng lực qua header `X-Client-Blocks`; mở rộng `teach` giữ `kicker`, `takeaway`, `terms[]`, `cite`, và **loại trừ tương hỗ** `figure` (`formula`, `table` với `moss/clay/neutral`, `visual`, `diagram` 7 layouts: `flow | timeline | branch | cycle | stack | split | hub`) **HOẶC** `image`; nâng cấp `blank` sang **Multi-Blank Word Bank** (`parts`, `answers[1..4]` ẩn trên server, `bank[2..10]` trộn HMAC, tương thích ngược hoàn toàn với 1-blank); lọc sạch `mc.outcomes[]` & `answerIndex` ở `GET /v1/lessons/{id}`; bổ sung `speed` (`SpeedRound` 60s chấm server), `recap` (không chấm điểm), `computeCorrectIndices` khóa vị trí đúng khi thử lại mà không lộ đáp án còn lại, `selectedOutcomeFor` chỉ mở hệ quả cho lựa chọn người học vừa bấm, và `evaluateShortThreeLevel` (`got_it | almost | not_yet`).
    - `LessonController.java`: đọc `X-Client-Blocks`, trả `correctIndices`/`outcome`/`verdict`/`gradeId`/`keyPoints` tại `POST /v1/lessons/{id}/blocks/{idx}/grade` (ẩn `solution` trên multi-blank/speed sai để không lộ đáp án khi thử lại), và thêm endpoint `POST /v1/lessons/{id}/grades/{gradeId}/dispute` gọi `ai-api /internal/lessons/grade-short` cập nhật `core.short_answer_grades`.
  - **`ai-engine/` Phase 4:**
    - `ai-engine/app/agents/figure_validator.py`: kiểm định tất định 4 loại figure & 7 layout SVG (chặn node mồ côi, cạnh trỏ node không tồn tại, số lẻ ở `split`, nhãn >48 ký tự ở `cycle`, tone bảng ngoài `moss/clay/neutral`, và xung đột `figure` + `image`).
    - `ai-engine/app/agents/validation.py` & `providers.py` & `config.py`: thêm `lesson_images_enabled=False`; xác thực multi-blank + 1-blank, `speed`, `recap`, `mc.outcomes`/`display='steps'`; làm giàu `MockProvider.generate_lesson` (Bài 1 giữ 6 block tương thích ngược kèm KaTeX + `diagram:flow` + `{core_concept}` + `CitationChip` + `mc.outcomes`; Bài 2+ trình diễn đủ `TableFigure`, `MultiBlankWordBank`, `Scenario`, `Spot/Steps`, `SpeedRound`, `Explain Short`, `RecapView`).
  - **`frontend/` Phase 4:**
    - Tự host 20 font KaTeX `.woff2` tại `frontend/public/fonts/katex/` + `frontend/src/app/katex-selfhosted.css` (0 CDN bên ngoài).
    - Tạo bộ component giàu tương tác trong `frontend/src/components/lesson/`: `MathText.tsx` (KaTeX inline/display + inline `{termKey}` mở `VocabSheet` lọc sẵn), `FigureRenderer.tsx` (đủ 4 loại & 7 layout SVG), `CitationChip.tsx`, `MultiBlankWordBank.tsx` (khóa `correctIndices` khi thử lại), `ScenarioAndSteps.tsx`, `SpeedRound.tsx` (kéo/nút + bàn phím `←`/`→` chuẩn WCAG 2.1 AA), `RecapView.tsx`.
    - Tích hợp trọn vẹn vào `frontend/src/app/lesson/[lessonId]/page.tsx`, `VocabSheet.tsx`, `api.ts` (`X-Client-Blocks`, `disputeShortGrade`), và nâng độ tương phản `--ember` (`#6746d9`, `6.03:1`) trong `globals.css`.
- **TESTED (100% offline/mock + live 8-container Docker polyglot stack, 0đ chi phí):**
  - `cd ai-engine && PGVECTOR_TEST_URL=...@127.0.0.1:5439/sopiskill REDIS_TEST_URL=redis://127.0.0.1:6380/0 AI_API_LIVE_URL=http://127.0.0.1:8010 ../backend/.venv/bin/python -m pytest -v` → **exit `0` (`33 passed, 0 failed, 0 skipped` trong `1.61s`)** (thêm 13 test Phase 4 trong `test_phase4_rich_lesson.py` phủ 4 loại figure / 7 layout SVG + multi-blank + 1-blank).
  - `cd ai-engine && ../backend/.venv/bin/python -m bandit -r app -q` → **exit `0` (0 findings, 0 `#nosec`)**.
  - `cd core-api && ./mvnw -B test` → **exit `0` (`Tests run: 6, Failures: 0, Errors: 0`, `8.96s`)** trên live PostgreSQL 16 (Flyway `V3`) + Redis 7 + MinIO + `ai-api`, gồm `Phase4IntegrationTest` (mutual exclusion, `X-Client-Blocks`, 0 answer key leak trên wire, multi-blank `correctIndices` không lộ đáp án còn lại, 1-blank backward compat, scenario single-outcome, speed server grading, short 3-level `almost` + `/grades/{gradeId}/dispute`, recap non-gradable).
  - `cd frontend && npm run lint && npm run typecheck && NEXT_PUBLIC_API_URL=http://127.0.0.1:8080 npm run build` → **exit `0`** (0 warnings, `14/14` routes).
  - `cd frontend && E2E_REUSE_SERVERS=1 E2E_BACKEND_PORT=8080 E2E_FRONTEND_PORT=3010 npm run test:e2e` → **exit `0` (`7 passed in 22.8s`, `axe-core` 0 violations)** — kịch bản #7 xác minh trực tiếp KaTeX `.woff2`, SVG `FigureRenderer`, `{termKey}` → `VocabSheet`, `TableFigure` (`moss`/`clay`), `MultiBlankWordBank` khóa slot 0, `Scenario` outcome, `Steps`, `SpeedRound` bàn phím `←`/`→`, `Short`, `RecapView` và **0 byte đáp án** trong tất cả response `GET /v1/lessons/*`.
- **NOT TESTED:**
  - Sinh ảnh bài học qua nhà cung cấp ảnh trả phí (`LESSON_IMAGES_ENABLED=false` mặc định, 0đ chi phí).
  - Chấm dispute câu trả lời ngắn bằng LLM trả phí (đã kiểm đầy đủ hợp đồng `POST /v1/lessons/{id}/grades/{gradeId}/dispute` ↔ `ai-api` trên `MockProvider`).
- **ROLLBACK:** Thuần Git + Docker tách biệt — revert nhánh `feat/polyglot-phase4`; Flyway `V3` thuần additive (`CREATE TABLE IF NOT EXISTS core.short_answer_grades`).

## 2026-11-25 — Phase 3 — Source-to-Course Pipeline (Presigned PDF · Source Brief · TopicGuard · Chips · Lesson-1-First · 2-Tier Validator QA · Course Lifecycle)

- Repository / branch: SopiSkill · nhánh `feat/polyglot-phase3` (tách từ `feat/polyglot-phase2` `01ea8d1`); giữ nguyên `backend/` cũ và `docker-compose.yml` gốc theo quyết định người dùng.
- **IMPLEMENTED:**
  - **Flyway `core` V2 (`core-api/src/main/resources/db/migration/V2__source_brief_course_lifecycle_and_flags.sql`):** mở rộng `core.sources` (`brief`, `word_count`, `duration_minutes`, `suggested_topic`, `reject_reason`), `core.lessons` (`estimated_minutes`, `kind`, `format`), `core.units` (`kicker`, `blurb`, `tone`), và tạo bảng `core.content_flags` lưu cảnh báo kiểm định bài học.
  - **`ai-engine/` Phase 3:**
    - `ai-engine/app/rag/brief_builder.py`: xây dựng `source.brief` theo hard-schema (`what`, `claims[1..10]`, `notation[<=20]`, `assumes[<=10]`, `sections[<=40]{anchor,heading,gist}`) kèm `wordCount`, `durationMinutes`, `suggestedTopic`.
    - `ai-engine/app/agents/validator_qa.py`: bộ kiểm định 2 tầng (Tier 1 static lint + `contentFlags` bắt buộc; Tier 2 LLM QA pass opt-in qua `VALIDATOR_LLM_ENABLED=false` mặc định 0đ).
    - `ai-engine/app/agents/providers.py`: `MockProvider.generate_interview_questions` trả `kind` (`single|multi`) và `choices[2..6]` cho cả `vi` và `en`, bảo toàn câu mở đầu Q1 tương thích E2E cũ.
    - `ai-engine/app/workers/worker_llm.py` & `worker_ingest.py`: kích hoạt callback **Lesson-1-First** `POST /internal/jobs/{jobId}/lesson-ready` ngay sau từng bài kèm `estimatedMinutes` & `contentFlags`, và gửi `brief`/`wordCount`/`durationMinutes`/`suggestedTopic` trong `/internal/sources/{sourceId}/complete`.
  - **`core-api/` Phase 3:**
    - `S3PresignService.java`: ký AWS SigV4 thuần Java không thêm dependency cho luồng browser `PUT` trực tiếp tới MinIO (`POST /v1/sources/upload` ≤ 25 MB PDF → `POST /v1/sources/{id}/ingest`); bật `MINIO_API_CORS_ALLOW_ORIGIN="*"` trong `deploy/docker-compose.yml`.
    - `TopicGuard.java`: trả `422 TOPIC_REJECTED` có `reason` (`unsafe|too_vague|not_teachable|too_narrow`) + `suggestedRephrase`, chặn link YouTube/chủ đề không an toàn/quá mơ hồ/quá hẹp.
    - `CitationLinkResolver.java`: chuẩn hóa deep-link arXiv `/abs/` → `/html/#anchor`, Web `#anchor`, PDF upload → `null`.
    - `CourseController.java`, `LessonController.java`, `InternalCallbackController.java`, `SourcesAndResearchController.java`: hỗ trợ `sourceId` khi tạo khóa, `structuredQuestions` cho phỏng vấn, `GET /v1/courses/{id}/path` (`state: done|next|open|preparing|failed`, `hasPreparingLessons`), `DELETE /v1/courses/{id}` idempotent + dọn RAG, `POST /internal/jobs/{jobId}/lesson-ready` mở khóa khóa học ngay khi Bài 1 xong + ghi `core.content_flags`, `GET /v1/lessons/{id}?prefetch=1` (`Cache-Control: private, max-age=30`), và `POST /v1/lessons/{id}/retry`.
  - **`frontend/` Phase 3:**
    - Trang mới `frontend/src/app/new/source/page.tsx`: tải PDF ≤ 25 MB qua presigned MinIO PUT, poll 1.5s hiển thị `SourceCard` + `source.brief` đầy đủ và nút `"Tạo khóa học từ tài liệu này"`.
    - `frontend/src/app/new/page.tsx`: chặn sớm link YouTube trên client và trỏ banner tài liệu sang `/new/source`.
    - `frontend/src/app/new/interview/page.tsx`: hiển thị quick-select chips (`single`/`multi`) từ `structuredQuestions` song song ô nhập `#interview-answer`.
    - `frontend/src/app/new/generating/page.tsx`: chuyển sớm sang `/course/[courseId]` ngay khi `lessonsDone >= 1` (Lesson-1-First).
    - `frontend/src/app/course/[courseId]/page.tsx`: dùng `/v1/courses/{id}/path` poll 5s khi còn `preparing`, hiển thị `~X phút`, trạng thái `Đang chuẩn bị…`, nút `"Thử lại"` cho bài lỗi, và `"Xóa khóa học"` có bước xác nhận nội tuyến.
- **TESTED (100% offline/mock + live 8-container Docker polyglot stack, 0đ chi phí):**
  - `cd ai-engine && PGVECTOR_TEST_URL=...@127.0.0.1:5439/sopiskill REDIS_TEST_URL=redis://127.0.0.1:6380/0 AI_API_LIVE_URL=http://127.0.0.1:8010 ../backend/.venv/bin/python -m pytest -v` → **exit `0` (`20 passed, 0 failed, 0 skipped` trong `1.79s`)** (thêm 5 test Phase 3 trong `test_phase3_brief_qa_progressive.py`).
  - `cd ai-engine && ../backend/.venv/bin/python -m bandit -r app -q` → **exit `0` (0 findings, 0 `#nosec`)**.
  - `cd core-api && ./mvnw -B test` → **exit `0` (`Tests run: 4, Failures: 0, Errors: 0`, `10.69s`)** trên live PostgreSQL 16 + Redis 7 + MinIO + `ai-api`, gồm `Phase3IntegrationTest` (Flyway V2, TopicGuard 422 cả 4 lý do, CitationLinkResolver, presigned MinIO PUT 200, Source Brief callback, structured interview chips, Lesson-1-First mở khóa ngay khi Bài 2 còn `preparing` + `content_flags`, `?prefetch=1`, `POST /v1/lessons/{id}/retry`, `DELETE /v1/courses/{id}` idempotent).
  - `cd frontend && npm run lint && npm run typecheck && NEXT_PUBLIC_API_URL=http://127.0.0.1:8080 npm run build` → **exit `0`** (0 warnings, `14/14` static/dynamic routes gồm `/new/source`).
  - `cd frontend && E2E_REUSE_SERVERS=1 E2E_BACKEND_PORT=8080 E2E_FRONTEND_PORT=3010 npm run test:e2e` → **exit `0` (`6 passed in 17.9s`, `axe-core` 0 violations)** — bao gồm kịch bản #6 Phase 3: YouTube guard → upload PDF thật qua MinIO presigned PUT → Source Brief → interview single/multi chips → `/course/[courseId]` `~5 phút` → xóa khóa học.
- **NOT TESTED:**
  - Tier-2 LLM QA pass trên provider trả phí (`VALIDATOR_LLM_ENABLED=true` giữ mặc định `false`, 0đ chi phí).
  - Khôi phục tự động PDF scan bằng OCR thật (đã giữ fail-fast `OCR_NOT_CONFIGURED`).
- **ROLLBACK:** Thuần Git + Docker tách biệt — revert nhánh `feat/polyglot-phase3`; Flyway V2 thuần additive (`ADD COLUMN IF NOT EXISTS`, `CREATE TABLE IF NOT EXISTS`).

## 2026-11-25 — Phase 2 — `core-api/` (Spring Boot 3.4.5 · Java 21 LTS · Maven · Flyway `core`) & Cutover Parity Wave 4

- Repository / branch: SopiSkill · nhánh `feat/polyglot-phase2` (tách từ `feat/polyglot-phase1` `b256925`); giữ nguyên `backend/` cũ chưa xóa cho tới khi owner quyết định bước lưu trữ.
- **IMPLEMENTED:**
  - **Khung `core-api/` (`sopiskill-core-sb:local`, Java 21 LTS + Virtual Threads + Maven Wrapper `./mvnw`):**
    - `core-api/pom.xml`, `core-api/Dockerfile` (`maven:3.9.9-eclipse-temurin-21` → `eclipse-temurin:21-jre` + ZGC), `core-api/src/main/resources/application.yml` (`spring.threads.virtual.enabled=true`, `server.shutdown=graceful`, Actuator `/actuator/health/{liveness,readiness}`, Springdoc `/v3/api-docs`).
    - **Flyway Schema `core` (`V1__baseline_core_schema.sql`):** quản lý tách biệt `core.flyway_schema_history` với 24 bảng cốt lõi (`users`, `courses`, `course_interviews`, `course_proposals`, `generation_jobs`, `units`, `lessons`, `lesson_attempts` `UNIQUE(lesson_id, user_id, client_attempt_id)`, `xp_events`, `course_glossary_terms`, `sources`, `source_documents`, `course_sources`, `lesson_citations`, `source_research_runs`, `skills`, `lesson_skills`, `skill_mastery`, `review_cards`, `review_events`, `recommendation_events`, `tutor_threads`, `tutor_messages`, `tutor_tool_calls`, `tutor_usage_events`, `llm_usage_events`), tuyệt đối không chạm `rag.*`.
    - **Security & Rate-Limit (`com.sopiskill.core.security`):** Spring Security 6 stateless (`DispatcherType.ASYNC` cho `SseEmitter`), JWT HS256 trong `HttpOnly` cookie `access_token`, CSRF double-submit `csrf_token` / `X-CSRF-Token` constant-time, Argon2id (`BouncyCastle`), Redis Lua sliding-window rate-limiter trả `Retry-After`, và baseline security headers.
    - **Quiz Integrity & Learning Core (`PublicBlockProjector`, `LessonController`, `CourseController`, `GlossaryService`, `LearnerController`):** `PublicBlockProjector` lọc 100% answer key + trộn `order`/`match` tất định bằng `HMAC-SHA256(LESSON_SHUFFLE_SECRET, lessonId:version:blockIndex)`; chấm deterministic + per-block `/blocks/{index}/grade` + dispute sang `ai-api`; cập nhật `Attempt + XP + Streak + BKT/EWMA Mastery + FSRS Review` trong **1 `@Transactional`** có khóa dòng `SELECT ... FOR UPDATE` trên `core.users`; Proposal optimistic lock (`409 PROPOSAL_VERSION_CONFLICT`); auto Glossary từ `teach` blocks; `DELETE /v1/me` cascade `core.*` + `DELETE /internal/rag/users/{userId}`.
    - **Tutor SSE Gateway, Sources & Internal HMAC Callbacks (`TutorController`, `SourcesAndResearchController`, `AiEngineClient`, `InternalHmacSigner`, `InternalCallbackController`):** proxy SSE `core-api → ai-api` bằng Java 21 Virtual Threads (`HTTP_1_1` + Resilience4j CircuitBreaker + chỉ gửi `publicBlocks`), đẩy job async vào Redis Streams `queue:ai:llm` / `queue:ai:ingest`, xác thực HMAC-SHA256 chống replay cho `/internal/jobs/{jobId}/complete` và `/internal/sources/{sourceId}/complete`.
    - **Full 8-Container Polyglot Compose (`deploy/docker-compose.yml`):** nối `frontend (:3010)` → `core-api (:8080)` ↔ `ai-api (:8010)` + `ai-worker-llm` + `ai-worker-ingest` + `pgvector:pg16 (:5439)` + `redis:7 (:6380)` + `minio (:9010)`.
- **TESTED (100% offline/mock + live 8-container Docker polyglot stack, 0đ chi phí):**
  - `cd core-api && ./mvnw -B test` → **exit `0` (`Tests run: 2, Failures: 0, Errors: 0`, `7.95s`)** trên live PostgreSQL 16.16 (`pgvector:pg16`) + Redis 7 + `ai-api`:
    - `PublicBlockProjectorTest`: 0 answer key leak, HMAC shuffle tất định & khác thứ tự gốc, chấm `mc`/`blank`/`order`/`match`/`short` bỏ dấu.
    - `CoreApiIntegrationTest`: Flyway `core` V1, `/ready` 200, CSRF 403, live `core-api ↔ ai-api` interview & Tutor SSE (`event:delta` + `event:done`, 0 cảnh báo fallback), Proposal optimistic lock `409`, HMAC callback `401/200`, **20 luồng nộp bài đồng thời đúng 40 XP (0 double-XP)**, `DELETE /v1/me` 204.
  - **Live 8-Container Cutover Gate (`deploy/docker-compose.yml`):**
    - `docker compose -f deploy/docker-compose.yml ps` → **8/8 containers UP & HEALTHY** (`pgvector-db`, `redis`, `minio`, `ai-api`, `core-api` healthy; `ai-worker-llm`, `ai-worker-ingest`, `frontend` up).
    - `GET :8080/actuator/health/readiness` → `{"status":"UP"}`; `GET :8080/ready` → `200 ready`; `GET :8080/v3/api-docs` → OpenAPI 3.1 hợp lệ.
    - `cd frontend && E2E_REUSE_SERVERS=1 E2E_BACKEND_PORT=8080 E2E_FRONTEND_PORT=3010 npm run test:e2e` → **exit `0` (`5 passed in 15.1s`, `axe-core` 0 violations)** — **nguyên vẹn 100% bộ Playwright E2E không sửa Frontend**, chạy thật qua Redis Streams `queue:ai:llm` → `ai-worker-llm` → HMAC callback về `core-api`.
- **NOT TESTED:**
  - Real `OpenAICompatibleProvider` / real MinIO PDF upload end-to-end (giữ 0đ phí; presigned MinIO upload thuộc Phase 3).
  - So sánh diff OpenAPI chi tiết từng schema của Springdoc `/v3/api-docs` so với `contracts/public-api.yaml` (đã xác minh runtime 100% tương thích qua 5/5 Playwright E2E + `CoreApiIntegrationTest`).
- **ROLLBACK:** Thuần Git + Docker tách biệt — revert/xóa nhánh `feat/polyglot-phase2` và dừng `deploy/docker-compose.yml`; toàn bộ `backend/` và `docker-compose.yml` gốc + volumes cũ nguyên vẹn 100%.

## 2026-11-25 — Phase 1 — `ai-engine/` (Python 3.12 · `/internal/*` HMAC Replay · Redis Streams Workers · `pgvector` Schema `rag`)

- Repository / branch: SopiSkill · nhánh `feat/polyglot-phase1` (tách từ `feat/polyglot-phase0` `6265932`); giữ nguyên 100% `backend/` cũ và volume DB cũ theo `DEC-019`/`DEC-020`.
- **IMPLEMENTED:**
  - **Cấu trúc độc lập `ai-engine/` (`sopiskill-ai-py:local`, Python 3.12-slim):**
    - `ai-engine/app/core/internal_auth.py`: `InternalAuthMiddleware` kiểm tra `X-Internal-Service-Token` bằng `hmac.compare_digest` + chữ ký HMAC-SHA256 chống replay (`X-Internal-Timestamp` ±300s, `X-Internal-Signature` = `sha256=<hex>`) + `X-Correlation-Id`; cung cấp `sign_internal_headers()` cho callback về `core-api`.
    - `ai-engine/app/core/callback_client.py`: gửi callback có chữ ký HMAC-SHA256 + retry có trần & timeout về `POST {CORE_API_URL}/internal/jobs/{jobId}/complete` và `/internal/sources/{sourceId}/complete`.
    - `ai-engine/app/agents/`: kế thừa & tái cấu trúc `pedagogy.py` (phủ định Wave 2), `validation.py` (completeness lint + 1-blank), `providers.py` (`MockProvider` mặc định 0đ + `OpenAICompatibleProvider` fail-fast + bọc `<<<LEARNER_START>>>...<<<LEARNER_END>>>`), `short_grader.py` (exact + rubric bỏ dấu + bounded LLM dispute), `tutor_agent.py` (3 tools `read_lesson`, `explain_deeper`, `read_source` + registry khe cắm 6 tools Phase 5, chỉ nhận `publicBlocks`, từ chối 422 mọi answer key).
    - **Schema `rag` + `pgvector` (`ai-engine/alembic/versions/0001_init_rag_schema.py`):** quản lý tách biệt `rag.alembic_version` & `rag.document_chunks` (`embedding vector(256)` + HNSW cosine index `ix_rag_chunks_embedding_hnsw` + `tsv tsvector` GIN index `ix_rag_chunks_tsv_gin`), kết hợp Hybrid RAG Reciprocal Rank Fusion (`RRF`, `k=60`) khóa cứng theo `owner_id`/`course_id` trong `ai-engine/app/rag/repository.py`, `url_fetcher.py` (chống SSRF fail-closed), `extractor.py` (PDF/HTML/arXiv XML `defusedxml`/OCR fail-fast `OCR_NOT_CONFIGURED`), `storage.py` (MinIO/memory).
    - **`ai-api` (`ai-engine/app/main.py`, `app/api/internal.py`):** `GET /health`, `GET /ready`, `POST /internal/interview/{questions,evaluate}`, `POST /internal/lessons/grade-short`, `POST /internal/tutor/stream` (SSE), `POST /internal/rag/search`, `DELETE /internal/rag/{users,courses,sources}/{id}`.
    - **2 Redis Streams Workers (`ai-engine/app/workers/{streams,worker_llm,worker_ingest}.py`):** `XGROUP CREATE MKSTREAM`, `XREADGROUP`, `XAUTOCLAIM` thu hồi job treo, periodic heartbeat `worker:heartbeat:*`, bounded retries → `:dlq` trên `queue:ai:llm` và `queue:ai:ingest`.
    - **Đóng gói polyglot sạch (`ai-engine/Dockerfile`, `deploy/docker-compose.yml`):** `pgvector/pgvector:pg16` (`127.0.0.1:5439`, volume mới `sopiskill_pgvector_data`), `redis:7-alpine` (`127.0.0.1:6380`), `pgsty/minio:latest` (`127.0.0.1:9010-9011`), cùng 3 workloads `ai-api` (`127.0.0.1:8010`), `ai-worker-llm`, `ai-worker-ingest` dùng chung 1 image `sopiskill-ai-py:local`.
- **TESTED (100% offline/mock + live Docker `pgvector:pg16` + Redis 7, 0đ chi phí LLM/Cloud):**
  - `docker compose -f deploy/docker-compose.yml up -d --build && docker compose -f deploy/docker-compose.yml ps` → **6/6 containers UP & HEALTHY** (`pgvector-db`, `redis`, `minio`, `ai-api` healthy; `ai-worker-llm`, `ai-worker-ingest` up, tạo đủ consumer groups & heartbeats trên Redis 7).
  - `cd ai-engine && PGVECTOR_TEST_URL=...@127.0.0.1:5439/sopiskill REDIS_TEST_URL=redis://127.0.0.1:6380/0 AI_API_LIVE_URL=http://127.0.0.1:8010 ../backend/.venv/bin/python -m pytest -v` → **exit `0` (`15 passed, 0 failed, 0 skipped` trong `1.69s`)**, xác nhận:
    - Alembic roundtrip thật trên `pgvector:pg16` (`upgrade head → downgrade base → upgrade head`), `rag.alembic_version`, `ix_rag_chunks_tsv_gin`, `ix_rag_chunks_embedding_hnsw`, Hybrid RAG RRF (`mode=hybrid_rrf`), 0 cross-tenant leak, cascade `delete_by_user`.
    - Redis 7 `XREADGROUP` + `XAUTOCLAIM` thu hồi job từ consumer chết + heartbeat + DLQ routing.
    - `ai-api` live container `/ready` `200`, từ chối `401` khi thiếu/sai token, sai HMAC, sửa body hoặc timestamp hết hạn (>300s), trả `422` khi payload Tutor chứa answer key.
  - `cd ai-engine && ../backend/.venv/bin/python -m bandit -r app -q` → **exit `0` (0 findings, 0 `#nosec`)**.
- **NOT TESTED:**
  - Real `OpenAICompatibleProvider` / real semantic embedding API (đã kiểm contract + delimiter `<<<LEARNER_START>>>...<<<LEARNER_END>>>` qua `httpx.MockTransport`; chưa gọi API trả phí theo nguyên tắc 0đ).
  - Optional OCR engines (`vietocr`/`rapidocr` không cài trong base image; đã test fail-fast `OCR_NOT_CONFIGURED`).
  - Real `core-api` Spring Boot nhận callback trực tiếp (sẽ dựng và nối ở Phase 2).
- **ROLLBACK:** Thuần Git + Docker tách biệt — xóa/revert nhánh `feat/polyglot-phase1` và dừng `deploy/docker-compose.yml`; toàn bộ `backend/` và `docker-compose.yml` gốc + volumes cũ hoàn toàn nguyên vẹn.

## 2026-11-25 — Phase 0 — UI Baseline Lock (`/profile`, `GlobalSopiSheet`, Course Switcher), Frozen Contracts (`contracts/*.yaml`) & `DEC-019..DEC-029`

- Repository / branch: SopiSkill · `feat/p6.0-ci-pipeline` đã được commit cụm UI baseline (`169b6a3`), merge không ghi đè lịch sử (`a091ea7`) và push lên `origin/feat/p6.0-ci-pipeline`; toàn bộ công việc Phase 0 được tách nhánh sạch sang `feat/polyglot-phase0`.
- **IMPLEMENTED:**
  - **UI Baseline & A11y Hardening:**
    - Chuẩn hóa CRLF → LF cho `frontend/src/app/globals.css`, `frontend/src/app/lesson/[lessonId]/TutorPanel.tsx`, `frontend/src/app/new/interview/page.tsx`.
    - `frontend/src/app/course/[courseId]/page.tsx`: sửa `<h1>` lồng trong `<button>` sang `<h1><button><span>...</span></button></h1>` hợp lệ HTML5; bổ sung đóng menu bằng `Escape` (trả focus về trigger) và click-outside cho Course Switcher; gỡ `aria-label` dư thừa trên `.course-lesson-row` để khắc phục WCAG 2.5.3 `label-content-name-mismatch`.
    - `frontend/src/components/tutor/GlobalSopiSheet.tsx` & `frontend/src/components/layout/AppFrame.tsx`: sửa lỗi `useEffect` ghi đè lựa chọn chuyển khóa trong `GlobalSopiSheet`, reset `sopiCourseId` khi mở từ `TabBar`, chuẩn hóa `courseIsActive`.
    - `frontend/src/app/settings/page.tsx`: đổi `aria-label` của section sang `"Thông tin hiển thị"` tránh trùng nhãn với `<input id="settings-display-name">`.
    - `frontend/src/app/globals.css`: loại bỏ opacity fade trên `.course-switcher-menu` và dùng `var(--ink-2)` cho `.course-switcher-item .caption` đạt tương phản WCAG 2.1 AA (`>7:1`).
  - **Playwright + `axe-core` E2E (`frontend/e2e/core-flow.spec.ts`):** bổ sung kịch bản Phase 0 phủ `GlobalSopiSheet` (empty state + modal Tab focus trap + chuyển khóa giữa 2 khóa sẵn sàng), Course Switcher (`Escape` trả focus + điều hướng), `/profile` (desktop `1440×900` + mobile `390×844`, 0 horizontal overflow) kèm `axe-core` WCAG 2.1 AA.
  - **Frozen Contracts (`contracts/`):**
    - `backend/scripts/export_public_openapi.py` → xuất `contracts/public-api.yaml` từ FastAPI OpenAPI 3.1 sống (**44 paths, 84 schemas** phủ đủ 7 router kể cả `/research-runs`), bổ sung `AccessCookieAuth`, `BearerAuth`, `CsrfHeaderAuth`, `ErrorEnvelope`, `TutorSseEvent` và headers SSE (`X-Tutor-Thread-Id`, `X-Tutor-Message-Id`, `X-Accel-Buffering`).
    - `contracts/internal-ai.yaml`: đóng băng hợp đồng nội bộ `core-api (Spring Boot) ↔ ai-engine (Python)` (OpenAPI 3.1 + `x-redis-streams` cho `queue:ai:llm` & `queue:ai:ingest`, xác thực `X-Internal-Service-Token` constant-time + HMAC-SHA256 replay protection `X-Internal-Timestamp` / `X-Internal-Signature` ±300s + `X-Correlation-Id`, và bất biến `0` answer key trên `TutorStreamInternalRequest`).
    - `backend/tests/test_contracts_openapi.py`: test chống drift tự động cho cả `public-api.yaml` và `internal-ai.yaml`.
  - **Decision Log & Architecture Docs:** ghi nhận `DEC-019`..`DEC-029` vào `docs/specs/17-DECISION-LOG.md` kèm tài liệu `docs/spring-boot-python-k8s-architecture.md` và `plans/sopiskill_master_parity_plan.md`.
- **TESTED (100% offline/mock + live Docker Compose 7/7 containers, 0đ chi phí LLM/Cloud):**
  - `cd frontend && npm run lint && npm run typecheck && NEXT_PUBLIC_API_URL=http://127.0.0.1:8100 npm run build && npm run test:e2e` → exit `0` (`eslint` 0 warnings, `tsc --noEmit` 0 errors, `next build` 13/13 pages, **5 passed (16.4s)** trên Chromium thật + `axe-core` **0 violations**).
  - `cd backend && .venv/bin/python scripts/export_public_openapi.py` → exit `0` (`44 paths, 84 schemas`).
  - `cd backend && .venv/bin/python -m pytest -q` → exit `0` (**843 passed, 31 skipped, 0 failed** trong `34.69s`, bao gồm `test_contracts_openapi.py` và `test_p61_ci_contract.py`).
  - `cd backend && .venv/bin/python -m bandit -r app scripts/export_public_openapi.py -q` → exit `0` (0 findings).
  - **Live Docker Compose (`docker compose up -d --build`):** 7/7 containers UP & HEALTHY (`db`, `redis`, `minio` healthy; `backend`, `worker`, `beat`, `frontend` up); `GET http://127.0.0.1:8001/ready` → `200 OK` (`database=ok, redis=ok, config=ok`); `GET http://127.0.0.1:3000/profile` → `200 OK` + baseline security headers; `alembic current` = `0018_wave4_glossary (head)`.
  - **Live PostgreSQL 16 (`:5433`, scratch DB `ailp_phase0_race_test`):** `alembic upgrade head` → `downgrade -1` → `upgrade head` exit `0`; `pytest tests/*postgres_concurrency*.py -q` → exit `0` (**29 passed, 0 failed** trong `24.32s`); đã dọn sạch scratch DB `ailp_phase0_race_test` (volume chính nguyên vẹn).
  - **Legacy cleanup (`f74f745`):** dọn 255 file tracked cũ/không còn dùng + rác local/backup cũ theo xác nhận owner; `test_contracts_openapi.py` + `test_p61_ci_contract.py` tái kiểm **19 passed**.
  - `git diff --check` → exit `0`.
- **NOT TESTED:**
  - 2 optional OCR engine tests (`rapidocr`/`vietocr` không cài trong `.venv` mặc định — ngoài phạm vi Phase 0); screen reader thật (NVDA/VoiceOver).
- **ROLLBACK:** Thuần Git — giữ nguyên nhánh `feat/p6.0-ci-pipeline` (`a091ea7`); xóa/revert nhánh `feat/polyglot-phase0` để quay lại baseline trước Phase 0. Không có thay đổi DB hay volume.

## 2026-11-23 — Wave 4 — Product Gaps Ưu tiên (`P1-PROPOSAL-EDIT`, `P1-GLOSSARY`, Per-Block Grading + Short Dispute Rubric, `M1-ME-SURFACE`)

- Repository / branch: SopiSkill · `feat/p6.0-ci-pipeline` (không push `main`).
- **4.1 `P1-PROPOSAL-EDIT` (`GAP-08`, Decision D8):**
  - Backend: thêm `PATCH /v1/courses/{courseId}/proposal` (`routes.py`, `course_service.update_proposal`, `ProposalUpdateRequest` với `extra="forbid"`). Khóa row course (`_lock_course_row`), yêu cầu optimistic `expectedVersion` (`409 PROPOSAL_VERSION_CONFLICT` kèm `currentVersion`), chặn sửa khi đã approve/generating/ready (`409 PROPOSAL_LOCKED`), giữ nguyên `learnerProfile` do server suy ra, tái kiểm `validate_proposal` + `pedagogy.normalize_curriculum`/`validate_curriculum`, tạo bản ghi `CourseProposal` mới (`version + 1`).
  - Frontend: nâng cấp `frontend/src/app/new/proposal/page.tsx` thêm chế độ chỉnh sửa trực tiếp tên khóa, mục tiêu, outcomes, chương và danh sách bài học trước khi duyệt.
- **4.2 `P1-GLOSSARY` (`GAP-06`, `GAP-14`):**
  - Migration expand-only `backend/alembic/versions/0018_wave4_glossary.py` (nối `0017_p1_course_language`, 1 head duy nhất, `downgrade` sạch) tạo bảng `course_glossary_terms` (`UNIQUE(course_id, term_key)`).
  - Backend: `glossary_service.py` chỉ rút trích thuật ngữ từ `teach` blocks (tuyệt đối không đọc block câu hỏi để không lộ answer key), tự động upsert trong `worker/generation.py`, và cung cấp `GET /v1/courses/{courseId}/glossary?lessonId=...` (owner-scoped).
  - Frontend: component drawer accessible `frontend/src/components/course/VocabSheet.tsx` (tìm kiếm, lọc bài này / cả khóa học, `useModalPanel` focus trap, `tabIndex={0}` đạt WCAG 2.1 AA) gắn trên `/course/[courseId]` và `/lesson/[lessonId]`.
- **4.3 Per-Block Server-Side Grading & AI Short-Answer Rubric Grader (`GAP-11`, Decision D8):**
  - Backend: `POST /v1/lessons/{lessonId}/blocks/{blockIndex}/grade` (`lesson_content.grade_single_block`, `lesson_service.grade_lesson_block`, `BlockGradeRequest` từ chối `bool` + `extra="forbid"`). Chấm 100% phía server (`GET /v1/lessons/{id}` vẫn giữ 0 answer key); hỗ trợ rubric trùng khớp từ khóa chuẩn hóa dấu (`semantic_rubric`) và tùy chọn `dispute=true` gọi LLM rubric có giới hạn (bọc dữ liệu người học bằng `<<<LEARNER_START>>>...<<<LEARNER_END>>>` chống prompt injection, ghi nhận usage, fallback an toàn).
  - Frontend: thêm nút **"Kiểm tra câu này"** và **"Yêu cầu chấm lại"** (khi `short` chưa đạt) ngay trên từng bước câu hỏi của `/lesson/[lessonId]` mà không đổi quy trình nộp bài lấy XP idempotent (`POST /attempts`).
- **4.4 `M1-ME-SURFACE` & Account Settings (`GAP-03`, `GAP-21`):**
  - Backend (`backend/app/api/v1/me.py`, `user_service.py`):
    - `GET /v1/me/stats` trả thống kê học tập thực từ DB (XP, khóa học, bài hoàn thành, lượt làm bài, lịch ôn đến hạn).
    - `PATCH /v1/me` cập nhật `displayName` (CSRF + rate-limit).
    - `DELETE /v1/me` yêu cầu CSRF + xác nhận chữ `DELETE` + xác thực mật khẩu hiện tại, xóa sạch toàn bộ dữ liệu sở hữu theo đúng thứ tự FK trên 28 bảng trong 1 transaction và xóa cookie phiên/CSRF.
  - Frontend: trang mới `frontend/src/app/settings/page.tsx` + mục điều hướng `Cài đặt` trên `AppFrame.tsx`.
- **Kiểm chứng thực chạy (`2026-11-23`, 0 chi phí LLM thật):**
  - `cd backend && .venv/bin/python -m pytest -q` → **840 passed, 31 skipped, 0 failed** (+8 test mới trong `test_wave4_product.py`; `test_p61_ci_contract.py` PASS).
  - `cd backend && .venv/bin/python -m bandit -r app -q` → exit `0` (0 findings).
  - **Live PostgreSQL 16.15 (`:5433`):** `alembic heads` = `0018_wave4_glossary (head)` → `upgrade head` → `downgrade -1` → `upgrade head` PASS; smoke test live cả 4 trụ cột Wave 4 + full FK-cascade `DELETE /v1/me` trên PostgreSQL 16.15 **PASS**.
  - `cd frontend && npm run lint && npm run typecheck && NEXT_PUBLIC_API_URL=http://127.0.0.1:8100 npm run build && npm run test:e2e` → exit `0`, `12/12` pages (gồm `/settings`), **4 passed (10.3s)** trên Chromium thật + `axe-core` **0 violations** trên `VocabSheet`, `/settings`, `TutorPanel`, `OutlineSheet`.
- **NOT TESTED:**
  - Chạy `dispute=true` cho câu `short` với real LLM endpoint trực tiếp (đã kiểm chứng contract + delimiter + usage recording qua `httpx.MockTransport` trong `test_wave4_product.py`).

## 2026-11-23 — Judge Harness Fix + Wave 3 (Redis Rate-Limiter, `/ready`, Backup-Restore CLI, Controlled Activation Guardrails)

- Repository / branch: SopiSkill · `feat/p6.0-ci-pipeline` (không push `main`).
- **Fix nhanh `evals/judges.py` (`JUDGE_PROMPT_VERSION = "p2.2-judge-v2"`):**
  - Không bao giờ cắt ngang giữa bài học: chuyển định dạng proposal/lesson sang JSON gọn, nâng `MAX_JUDGE_CHARS = 32_000`, chọn tập **bài học nguyên vẹn** phân bố đều (đầu/cuối/giữa) khi vượt ngân sách và ghi chú rõ cho judge không coi bài lược bỏ có chủ đích là lỗi cắt cụt.
  - Sửa lỗi `openai_compatible_provider.py:request_json()` trước đây bị `_chat_json()` cắt lại về `llm_max_input_chars=12_000` — nay truyền đúng `max_input_chars` của caller và dùng `_COMPACT_RETRY_SUFFIX_JUDGE` riêng cho `kind="judge"`.
  - Nâng trần mặc định `llm_max_output_tokens_judge`: `3000 → 6000` (`config.py`, `docker-compose.yml`, `.env.example`) để model reasoning (`deepseek-flash`) không chạm trần trước khi xuất JSON.
- **Wave 3 — Hardening & Controlled Activation (Decision D7):**
  - **`M1-SEC-LIMITER` (`backend/app/core/limits.py`):** nâng cấp sang **Redis distributed sliding-window rate-limiter** dùng 1 Lua script nguyên tử (`ZREMRANGEBYSCORE` + `ZCARD` + `ZADD` + `PEXPIRE`) trả header `Retry-After`; hỗ trợ `RATE_LIMIT_BACKEND=auto|redis|memory`, `RATE_LIMIT_FAIL_CLOSED=false|true` (`503 RATE_LIMITER_UNAVAILABLE` khi Redis sập ở production, hoặc fallback in-memory kèm warning sạch không lộ URL/mật khẩu), và `TRUST_PROXY_HEADERS=false` mặc định (chặn giả mạo `X-Forwarded-For`).
  - **`OPS-005` Deep Readiness Probe & Baseline Security Headers (`backend/app/main.py`, `frontend/next.config.ts`):** thêm `GET /ready` kiểm tra `SELECT 1` DB + Redis `PING` (nếu cấu hình `REDIS_URL`) + `check_activation_readiness()`, trả `200 ready` / `503 not_ready` không lộ DSN/secret; thêm security headers (`X-Content-Type-Options`, `X-Frame-Options`, `Referrer-Policy`, `Permissions-Policy`, và HSTS khi `COOKIE_SECURE=true` / `ENV=production`).
  - **`D7` Controlled Activation Guardrails (`backend/app/core/activation.py`, `docker-compose.wave3.yml`):** giữ mặc định OFF trong `config.py` và `docker-compose.yml`; bổ sung validator `python -m app.core.activation` bắt buộc `TUTOR_MESSAGES_PER_DAY > 0`, `TUTOR_TOKENS_PER_DAY > 0`, Redis rate-limit, `JWT_SECRET`, `COOKIE_SECURE=true`, `ALLOW_DEMO_HEADER=false` ở `ENV=production`, đồng thời cảnh báo khi `RAG_ENABLED=true` trên `hashing` baseline; cung cấp `docker-compose.wave3.yml` override bật `TUTOR_ENABLED=true` (`30` lượt/ngày, `100.000` tokens/ngày) + `P50_ENABLED=true` + Redis rate-limit fail-closed.
  - **`OPS-007` PostgreSQL Backup & Restore Drill Tooling (`backend/scripts/pg_backup_restore.py`, `docs/runbooks/p62-operations-and-activation.md`):** CLI 3 lệnh `backup` (`pg_dump --format=custom` + `.sha256` + `.meta.json` không secret), `verify` (header `PGDMP` + SHA-256), `restore-drill` (chặn ghi đè DB không chứa từ khóa `drill`/`restore`/`scratch`/`test`, verify + `pg_restore` + query `alembic_version` & đếm bảng cốt lõi).
- **Kiểm chứng thực chạy (`2026-11-23`, 0 lời gọi API trả phí):**
  - **Offline unit/API/CI/E2E:**
    - `cd backend && .venv/bin/python -m pytest -q` → **832 passed, 31 skipped, 0 failed** (+19 test mới: 3 test judge trong `test_p22_eval.py`, 16 test Wave 3 trong `test_wave3_ops.py`; `test_p61_ci_contract.py` PASS).
    - `cd backend && .venv/bin/python -m bandit -r app -q` → exit `0` (0 findings).
    - `cd backend && .venv/bin/python -m app.core.activation` → exit `0`, `"ok": true`.
    - `cd frontend && npm run lint && npm run typecheck && NEXT_PUBLIC_API_URL=http://127.0.0.1:8100 npm run build && npm run test:e2e` → exit `0`, `11/11` pages, **3 passed (7.6s)** (`axe-core` 0 violations).
  - **Live Docker PostgreSQL 16.15 (`:5433`) + Live Redis 7 (`:6379`):**
    - **Alembic migration roundtrip thật:** `alembic heads` (`0017_p1_course_language (head)` duy nhất) → `upgrade head` → `downgrade -1` → `upgrade head` → `downgrade base` → `upgrade head` **PASS** trên PostgreSQL 16.15.
    - **PostgreSQL real concurrency/race tests (`11` files):** `POSTGRES_TEST_URL=...@127.0.0.1:5433/ailp_race_test SOURCE_STORAGE_BACKEND=memory pytest *postgres_concurrency*` → **29 passed, 0 failed (22.58s)**; đã dọn DB scratch `ailp_race_test`.
    - **Live Redis 7 distributed sliding-window Lua rate-limit:** 10 lần `POST /v1/auth/login` → `401`, lần 11 → **`429 RATE_LIMITED`** kèm `Retry-After: 60`; xác minh trực tiếp trên Redis 7: `1` key, `ZCARD=10`, `PTTL=60996ms`.
    - **Live `/health`, `/ready` & Wave 3 activation:** `GET /ready` trả **`200 ready`** (`checks: {database: "ok", redis: "ok", config: "ok"}` + baseline security headers); `GET /v1/courses/{id}/tutor/usage` xác nhận quota `messagesPerDay=30`, `tokensPerDay=100000`, `maxConcurrentStreams=2`; các route P5.0 (`mastery`, `learning-path`, `reviews/due`) trả `200`.
    - **Live PostgreSQL Backup → SHA-256 Verify → Isolated Restore Drill:** `pg_dump --format=custom` (`87,928` bytes, `sha256: 2b0d9a443dc8...`) → `pg_backup_restore.py verify` (`ok: true`, `PGDMP` + SHA-256 khớp) → `pg_restore` vào DB tách biệt `ailp_restore_drill` → `psql` xác nhận `alembic_head=0017_p1_course_language`, `table_count=28` (27 bảng + `alembic_version`), `users=2`, `courses=1`; đã dọn sạch `ailp_restore_drill` và `/tmp/sopiskill_live_backup`.
- **Docker Full-Stack 7-Container Live Verification (`docker compose -f docker-compose.yml -f docker-compose.wave3.yml up -d --build`):**
  - Đổi image `minio` trong `docker-compose.yml` từ `minio/minio:latest` (đã bị gỡ khỏi Docker Hub) sang `${MINIO_IMAGE:-pgsty/minio:latest}` (UBI9 drop-in build) kèm healthcheck `["CMD", "curl", "-fsS", "http://localhost:9000/minio/health/live"]`.
  - **7/7 containers UP & HEALTHY:** `db`, `redis`, `minio` (healthy), `backend`, `worker` (`celery inspect ping`: `1 node online`), `beat`, `frontend`.
  - `GET http://127.0.0.1:8001/ready` → `200 OK` (`database=ok`, `redis=ok`, `config=ok`, security headers); `GET http://127.0.0.1:3000/` → `200 OK` + security headers; `alembic current` = `0017_p1_course_language (head)`.
  - **Live MinIO S3 (`:9000`) + PostgreSQL 16 concurrency tests:** `test_p40_postgres_concurrency.py` + `test_p42_postgres_concurrency.py` với `SOURCE_STORAGE_BACKEND=s3` → **4 passed (4.36s)** (dọn DB scratch `ailp_minio_test`).
  - **Live Full-Stack E2E (`:8001` + Celery worker + Postgres + Redis + MinIO):** tạo khóa `language="en"` → 5 câu interview (`intermediate`) → `approve` → worker sinh `4/4` bài `ready` (`dispatched=True`) → `GET /v1/lessons/{id}` có `6` blocks & `0` answer key leak → Tutor SSE trả `event: done` & `tutor/usage` ghi `messages=1` trên trần `30/100000`.
- **Còn lại NOT TESTED (ngoài phạm vi máy local):**
  - Real-LLM re-eval lại 12 topics với `judges.py` v2 (chưa gọi vì tốn phí API — chờ owner duyệt).
  - Staging TLS termination + reverse-proxy CSP header thật và benchmark semantic embedding (`EMBEDDING_PROVIDER=openai_compatible`) trước khi mở `RAG_ENABLED`.

## 2026-11-22 — Wave 1 + Wave 2 — Repo Hygiene, Playwright E2E + Axe-core, P1-LEVEL-FIT, P1-LANG (0017), P1-CONTENT-TRUNC

- Repository / branch: SopiSkill · `feat/p6.0-ci-pipeline` (không push `main`).
- **Wave 1.1 (Repo Hygiene):** tách working tree dirty lịch sử thành 3 commit sạch (`baafe08` backend fixes, `d3d2787` frontend FR-1..5, `be5ec0c` specs & audits); giữ `.claude/` và `backend/ailp.db` ngoài commit.
- **Wave 1.2 (Docker Container Sync):** **SKIPPED / NOT TESTED** vì Docker daemon trên máy đang tắt (`docker compose ps` không kết nối được socket).
- **Wave 1.3 (Playwright E2E + Axe-core + CI):**
  - Thêm `backend/scripts/run_e2e_backend.py` (local FastAPI mock + throwaway SQLite, không phụ thuộc Docker), `frontend/playwright.config.ts`, `frontend/e2e/core-flow.spec.ts` (3 kịch bản: full English spine + answer-key network privacy + 6-block quiz; Tutor docked `1440×900` vs modal overlay `768×1024`/`390×844` + focus contract + `axe-core` WCAG 2.1 AA; account switch A→B session isolation), script `test:e2e` và job `frontend-e2e` trong `.github/workflows/ci.yml`.
- **Wave 2.1 (`P1-LEVEL-FIT`):**
  - `backend/app/services/pedagogy.py`: bổ sung từ điển tiếng Anh cho beginner/intermediate/advanced + style/depth có kiểm biên từ `_contains_any()`.
  - `backend/app/providers/openai_compatible_provider.py`: sửa lỗi thiếu `proposal.learnerProfile` trong `generate_lesson()` — truyền `currentLevel`, `depth`, `preferredStyles` và chỉ dẫn hiệu chỉnh theo mức độ vào prompt bài học.
- **Wave 2.2 (`P1-LANG`):**
  - Migration expand-only `backend/alembic/versions/0017_p1_course_language.py` (`courses.language VARCHAR(16) NOT NULL DEFAULT 'vi'`, single head, downgrade sạch).
  - Thêm `language: Literal["vi", "en"] = "vi"` vào `Course`, `CourseCreateRequest` (locale lạ → `422`), `CourseOut`/`CourseListItemOut`/`CourseDetailOut`, `LLMProvider` (`accepts_language` giữ tương thích ngược test stub), `MockProvider`, `OpenAICompatibleProvider` (prompt tách `vi`/`en`, gỡ chuỗi hardcode tiếng Việt khi `language="en"`), `tutor_context.py`, `evals/pipeline.py`, `evals/rubric.py` (kiểm rò dấu tiếng Việt ở khóa `en`), và selector chọn ngôn ngữ trên `frontend/src/app/new/page.tsx`.
- **Wave 2.3 (`P1-CONTENT-TRUNC` + `M2-P99`):**
  - Nâng nhẹ trần mặc định `llm_max_output_tokens_lesson`: `3000 → 4000` (`config.py`, `docker-compose.yml`).
  - `openai_compatible_provider.py`: mọi `finish_reason == "length"` đều raise `ProviderBudgetError(truncated=True)` kể cả khi thiếu `usage`; `_chat_json()` thực hiện tối đa 1 lần compact retry (gọn nội dung + escalation có giới hạn), tuyệt đối không lưu `ready` nếu vẫn bị cắt; nhắc rõ quy tắc 1 chỗ trống `blank` và độ chính xác định lượng (`p99`) trong `LESSON_SYSTEM`.
  - `providers/validation.py` + `evals/rubric.py`: thêm deterministic completeness lint (`check_text_completeness`, `check_lesson_completeness`) chặn code fence/inline backtick/ngoặc chưa đóng hoặc kết thúc lơ lửng (vd `diem = [7, 8,`).
- **Kiểm chứng thực chạy (`2026-11-22`, 100% offline/mock, 0 lời gọi API trả phí):**
  - `cd backend && .venv/bin/python -m pytest -q` → **813 passed, 31 skipped, 0 failed** (41 test mới trong `test_p1_language.py`, `test_p1_truncation.py`, `test_p1_level_fit.py`, cộng `test_p61_ci_contract.py` 16/16 pass).
  - `cd backend && .venv/bin/python -m bandit -r app -q` → exit `0` (0 findings).
  - `cd frontend && npm run lint && npm run typecheck && NEXT_PUBLIC_API_URL=http://127.0.0.1:8100 npm run build` → exit `0` (`11/11` pages).
  - `cd frontend && npm run test:e2e` → **3 passed (8.6s)**, exit `0` (Chromium thật + `axe-core` 0 violations trên `1440`/`768`/`390`).
- **Real-LLM Re-eval (`2026-11-23`, `deepseek-flash` @ `https://api.deepseek.com/v1`, commit `0ceea69`, 12 topics + `--judge --yes`):**
  - Report (gitignored): `backend/evals/reports/p22_openai_compatible_20261123_002444.json` — `121` requests, `94.098` prompt / `243.906` completion tokens (`costKnown=False`).
  - **Deterministic rubric:** **`11/12` topics PASS (`92%`)**, **`89/91` bài học** sinh thành công; **`0/89` bài cắt cụt (`truncatedLessons=0`)**; **`0/89` lỗi multi-blank**; **`6/6` topic `en` = `clean English`** (`0` dấu tiếng Việt); **`6/6` topic `vi`** hợp lệ. (1 topic fail: `en-beginner-excel` đạt `7/9` bài do 2 bài trả JSON lỗi cú pháp từ model).
  - **LLM-as-judge (`N=7/12` scored, `5` lượt `error` do `llm_max_output_tokens_judge=3000/4800` chạm trần reasoning tokens):**
    - Tổng trung bình: **`3.54 / 4`** (tăng **`+0.37`** so với baseline `3.17 / 4`).
    - `language_quality`: **`2.273 → 3.571 (+1.299)`** (đạt gate `≥ 3.0`).
    - `level_fit`: **`2.364 → 3.429 (+1.065)`** (đạt gate `≥ 3.0`).
    - `answer_consistency`: **`2.818 → 3.286 (+0.468)`** (đạt gate `≥ 3.0`).
    - `structural_logic`: **`3.545 → 4.000 (+0.455)`**.
  - **Phát hiện quan trọng ở harness `evals/judges.py`:** `judges.py` nối 6–9 bài rồi cắt `[:MAX_JUDGE_CHARS]` và `openai_compatible_provider.py` cắt tiếp ở `max_input_chars=12_000` ⇒ bản thân **input gửi judge bị cắt giữa Bài 4–6** (không phải bài học thực sự bị cắt cụt). Cần nâng `max_input_chars` cho judge (hoặc chấm theo từng unit) và nâng `llm_max_output_tokens_judge` cho reasoning model.
- **NOT TESTED:**
  - PostgreSQL migration/race tests (`31 skipped` do chạy SQLite cục bộ không có `POSTGRES_TEST_URL` và không cài optional OCR engines).
  - Docker container rebuild/live E2E (Docker daemon đang tắt).
  - Screen reader thật (NVDA/VoiceOver); human rubric chấm bởi người thật.

## 2026-11-04 — P1-QUIZ-BLANK — một blank block chỉ được có đúng một chỗ trống, một đáp án

- Repository / branch / HEAD: SopiSkill · `feat/p6.0-ci-pipeline` · `d747e78`. Không commit, không push.
- Git status trước/sau: 15 file modified + 8 path untracked **không bị chạm**. Phase này chỉ thêm
  2 file test/scaratch và sửa 2 file backend (xem dưới). `frontend/**` modified là từ phase trước,
  không thay đổi trong phase này.
- **Vấn đề:** 7/333 blank block trong 338 bài đã lưu có **2 chỗ trống nhưng chỉ 1 đáp án** ⇒ câu
  không thể trả lời trọn vẹn. Nguyên nhân: `_validate_block` không đếm số chỗ trống, và
  `_mask_answer_in_sentence` có thể tạo **chỗ trống thứ hai** khi câu đã có marker mà đáp án còn
  xuất hiện trong phần chữ.
- **Vì sao chọn "reject" thay vì hỗ trợ multi-blank:** hợp đồng hiện tại chỉ hỗ trợ một chỗ trống ở
  4 tầng độc lập — `BlankBlock.answer: str` (không có `blanks[]`), `grade_blank` so nguyên chuỗi,
  frontend render đúng **một** `<input>` và gửi một chuỗi, `public_block` chỉ gửi `sentence`.
  Hỗ trợ 2+ chỗ trống là thay đổi hợp đồng cỡ M, ngoài phạm vi phase này.
- Files changed (production):
  - `backend/app/providers/validation.py` — thêm `BLANK_SLOT_COUNT = 1` + `_count_blank_slots()`
    (đếm marker rõ `_{3,}` / `[...]` trước, chỉ đoán `…`/`...` khi không có marker rõ — vì `...`
    trong dữ liệu thật là cú pháp code); `_mask_answer_in_sentence` **không tạo thêm chỗ trống**
    khi câu đã có marker; blank branch yêu cầu đúng 1 chỗ trống.
  - `backend/app/worker/generation.py` — gọi `validate_lesson(content)` trước khi ghi lesson, buộc
    "nội dung sai schema không được lưu `ready`" ở ranh giới hệ thống (trước đây chỉ provider
    OpenAI tự validate; MockProvider và provider giả lập không).
- Files added (test): `backend/tests/test_quiz_blank.py` (14 test offline), thêm
  `test_invalid_blank_content_is_never_saved_ready` vào `backend/tests/test_job_reliability.py`.
- **Tái hiện trước khi sửa:** 14 test mới → 4 fail (`2 gap/1 answer` được chấp nhận, `[...]` ×2
  được chấp nhận, repair tạo `'____ là gì? Điền: ____'` 2 chỗ trống, 0-gap với đáp án ngoài câu
  được chấp nhận). Sau sửa: 14/14 pass.
- **Chống test rỗng:** tạm tắt `validate_lesson(content)` trong worker ⇒ test worker fail; bật lại
  ⇒ pass.
- **Lint dữ liệu thật (read-only, không sửa nội dung):** 346 bài, 341 blank / 7 sai số chỗ trống,
  335 short / **0** thiếu `acceptedAnswers`. 8 bài mới sinh sau fix (từ E2E trên container mới)
  **không** thêm blank sai nào ⇒ cùng 7 hàng cũ. 7 hàng này **không bị rewrite** (không đổi nghĩa
  câu hỏi).
- **Lint offline 12 topic eval:** 12 case → 48 bài → 48 blank, 0 sai, `validate_lesson` pass hết.
- Kiểm chứng chạy thật: `pytest` → **714 passed, 29 skipped** (baseline 699 + 15 test mới, 0
  regression); `npx tsc --noEmit` → 0 lỗi; `npm run build` → 11/11 route; `e2e_acceptance.py`
  trên container rebuild (mock, `TUTOR_ENABLED=false`) → **61/61 PASS**, gồm quiz 5/5 (`xpEarned=70`),
  replay `xpEarned=0`, progress 25 %, stale `contentVersion` → 409, tutor 503 `TUTOR_DISABLED`.
- NOT TESTED: browser UI (không có harness); provider thật; benchmark pass-rate sau khi siết
  validator trên nội dung **mới** (chỉ mock + dataset offline).
- BLOCKED: không có gì chặn phase này. Vấn đề Celery worker host cũ vẫn mở — ghi ở báo cáo riêng,
  **không kill process, không xóa dữ liệu**.
- Ghi chú lệch chuẩn: audit `07-gap-backlog.md` đề xuất severity `warning` trước rồi mới `error`;
  phase này làm `error` ngay theo chỉ đạo trực tiếp của người dùng. Nội dung cũ không bị ảnh hưởng
  (validator chỉ chạy khi sinh mới/regenerate).
- Báo cáo chi tiết: `docs/audits/p1-quiz-blank-2026-11-04/P1-QUIZ-BLANK-RESULT.md`.

## 2026-11-04 — FRONTEND FR-5 — Tutor dock cạnh bài học thay vì phủ lên (sửa một FACT sai)

- Repository / branch / HEAD: SopiSkill · `feat/p6.0-ci-pipeline` · `d747e78`. Không tạo
  commit (theo chỉ đạo của người dùng).
- Git status: `M frontend/src/app/globals.css`, `M frontend/src/app/lesson/[lessonId]/page.tsx`,
  `M frontend/src/app/lesson/[lessonId]/TutorPanel.tsx`, `M frontend/src/components/ui/useModalPanel.ts`,
  `A frontend/src/components/ui/useMediaQuery.ts`; docs: `visual-comparison.md`, `decisions.md`,
  `interaction-map.md`, `accessibility-review.md`, file này. Screenshot mới:
  `local-tutor-docked-{1440x900, dark-1440x900}.png`, `local-tutor-{768x1024, 390x844}.png`.
- Reference observed: `tutor-open-1440x900.png` (reference, 1440×900, light, cùng lesson h1
  "Python cho người mới là gì?"). Quét từng hàng pixel bằng `pngscan.mjs`/`rowscan.mjs`.
- NOT OBSERVED: trạng thái tutor-open của reference ở 768 và 390 — chỉ có ảnh 1440 nên
  reference hành xử thế nào ở hai bề rộng đó là **UNKNOWN**.
- Mục tiêu và phạm vi: hai tài liệu cũ của chính dự án ghi sai về tutor. `decisions.md` D-08
  viết "sheet rộng ~360–380 px, chấp nhận sai lệch nhỏ"; `visual-comparison.md` ghi delta là
  "chiều rộng". Đo lại thì cả hai đều sai: reference **dock** rail 400 px chứ không overlay,
  và đó là khác biệt mô hình tương tác, không phải khác biệt kích thước. Phase này sửa code
  theo đúng evidence đã đo.
- Files changed:
  - `globals.css` — thêm token `--dock-width: 400px`; khối `@media (min-width: 1024px)`:
    `.app-content` đệm phải 400 px khi `.lesson-page.is-docked`, `.lesson-bar` đặt
    `right: var(--dock-width)`, `.tutor-sheet.is-docked` rộng 400 px, `.tutor-backdrop.is-docked`
    `display: none`. **Giữ nguyên `--shadow-rail`** — đo lại thì bóng ngược sang trái khớp
    reference từng pixel, nên override `box-shadow: none` ban đầu là sai và đã bỏ.
  - `components/ui/useMediaQuery.ts` — **mới**. `useSyncExternalStore` + `matchMedia`,
    trả `false` khi SSR để markup và hydration khớp nhau.
  - `components/ui/useModalPanel.ts` — thêm tham số `modal = true`. Khi `false`: không bẫy
    Tab, không quét `inert`; vẫn giữ Escape và trả focus. Không fork hook.
  - `lesson/[lessonId]/TutorPanel.tsx` — prop `docked?: boolean` → `modal: !docked`,
    class `is-docked` cho backdrop và sheet, `aria-modal={docked ? undefined : "true"}`;
    `<aside role="dialog">` → `<div role="dialog">` (xem mục sửa lỗi a11y bên dưới),
    `sheetRef` đổi kiểu sang `HTMLDivElement`.
  - `lesson/[lessonId]/page.tsx` — `useMediaQuery("(min-width: 1024px)")` → `tutorDocked`
    → class `is-docked` trên `.lesson-page` và prop `docked` cho `TutorPanel`;
    `OutlineSheet` cũng đổi `<aside>` → `<div>`, `sheetRef` sang `HTMLDivElement`.
- IMPLEMENTED:
  - Dock ở ≥1024 px: trang giữ nền paper, không scrim, vẫn tương tác được; cột đọc 720 px
    dời sang trái và tái căn giữa vào 1040 px còn lại.
  - Overlay giữ nguyên ở <1024 px (không đủ chỗ cho cả cột 720 px lẫn rail 400 px).
  - Hai mô hình bàn phím: overlay modal (bẫy Tab + `inert` + `aria-modal`), dock phi modal
    (Escape + trả focus, không bẫy).
- TESTED (production build `next start` port 3001, `NEXT_PUBLIC_API_URL=http://localhost:8001`,
  Chrome CDP 1440×900, `npx tsc --noEmit` exit 0):
  - `docked: true`, `sheetDocked: true`, `aria-modal` **null**, `role: "dialog"`,
    backdrop `display: none`, `appPadR: "400px"`, `pageBg: rgb(241,236,253)`.
  - Hình học đóng → mở: cột `x 360 → 160`, track `x 345 → 145` (w 708 không đổi),
    CTA `x 860 → 660`, bar `0..1440 → 0..1040`, sheet `x 1040 w 400`.
  - Quét pixel `local-tutor-docked-1440x900.png` y=450: paper `241,236,253` đến x=1039,
    hairline `230,222,250` tại x=1040, rail `252,250,255` từ x=1041.
  - **Bóng rail khớp reference từng byte**: dải gradient từ x=993 (`240,235,252`) tới
    x=1039 (`223,215,241`) trùng khít ảnh reference, kể cả hàng đáy y=884.
  - Dark 1440×900: paper `18,14,32` → hairline `48,39,72` → rail `25,20,48`, bóng
    `17,14,31 → 13,10,24`; hình học y hệt light.
  - Overlay 768×1024: `docked: false`, `aria-modal: "true"`, backdrop phủ kín `768×1024`
    màu `rgba(36,28,59,0.42)`, sheet x=388 w=380.
  - Overlay 390×844: `docked: false`, `aria-modal: "true"`, sheet phủ kín x=0 w=390,
    `scrollWidth = innerWidth = 390` (không tràn ngang).
  - **Bàn phím (CDP `Input.dispatchKeyEvent`, không phải sự kiện tổng hợp):** từ
    `#tutor-input`, `Tab` → `BODY` → `btn btn-icon` ×2 → `lesson-bar-secondary`, mọi bước đều
    `inSheet: false`. Rail dock **không** bẫy Tab — đúng thiết kế phi modal.
  - **Mặt ngược lại, overlay 768×1024 vẫn bẫy:** 8 lần Tab liên tiếp từ `#tutor-input` luân
    phiên `#tutor-input ↔ .btn.btn-icon` (nút đóng), `inSheet: true` ở **cả 8** bước. Hai
    hợp đồng bàn phím bổ sung nhau và cùng được đo sau khi đổi `<aside>` → `<div>`.
  - **axe-core chạy lại sau khi đổi layout, 5 bề mặt** (`axe.run(document, {resultTypes:
    ['violations']})`, bản production):

    | Bề mặt | `tag` | `role` | `aria-modal` | violations |
    |---|---|---|---|---|
    | Rail dock 1440×900 light | `DIV` | `dialog` | null | `[]` |
    | Rail dock 1440×900 dark | `DIV` | `dialog` | null | `[]` |
    | Overlay 768×1024 | `DIV` | `dialog` | `true` | `[]` |
    | Overlay 390×844 | `DIV` | `dialog` | `true` | `[]` |
    | Outline sheet 1440×900 | `DIV` | `dialog` | `true` | `[]` |

  - Sau khi đổi `<aside>` → `<div>`, đo lại hình học dock: cột `x 160 w 720`, track
    `x 145 w 708`, CTA `x 660 w 220`, bar `0..1040`, sheet `x 1040 w 400`,
    `appPadR "400px"`, `pageBg rgb(241,236,253)`, focus `tutor-input` — **không đổi số nào**.
    Dark cũng vậy (paper `18,14,32`, hairline `48,39,72`, rail `25,20,48`).
  - Hàng đáy y=884 của ảnh reference và ảnh local trùng khít từng byte cho tới rail:
    `... 1038-1039 (2) 247,244,252 · 1040 (1) 230,222,250 · 1041-1439 rail`.
- Lỗi a11y phát hiện và đã sửa trong entry này:
  - `aria-allowed-role` — `"ARIA role dialog is not allowed for given element"` trên
    `<aside class="tutor-sheet …" role="dialog">`. `<aside>` mang role ngầm `complementary`,
    ARIA cấm ghi đè bằng `dialog`. Xuất hiện ở **cả 4** bề mặt (dock, 768, 390, outline).
  - Điều này **bác bỏ** tuyên bố "0 violations" trong entry FR-4b. Đã thêm đính chính ở entry
    đó và viết lại mục tương ứng trong `accessibility-review.md`.
  - Sửa: cả hai sheet dùng `<div>` — kiểu phần tử giữ nguyên qua breakpoint nên resize không
    remount panel; không có CSS nào bám vào tên thẻ `aside` (đã grep toàn `src/` và
    `globals.css`, không match).
- NOT TESTED: NVDA/VoiceOver chưa chạy; Playwright/E2E chưa có (mọi phép đo vẫn lái tay qua
  CDP).
- BLOCKED: không. Port 3000 bị container Docker `reverseengineer-frontend-1` giữ (proxy
  Docker nên `netstat` trên Windows không thấy LISTENING) — đó là lý do mọi lần
  `next start -p 3000` trả `EADDRINUSE` dù cổng "trông trống". Đo trên 3001 thay thế.
- API contract / security review: không đổi `lib/api.ts`, query key, cookie/CSRF, polling,
  `clientAttemptId`, hay chấm điểm phía server. Toàn bộ thay đổi nằm trong layout và hook UI.
- Visual comparison: **MATCHED** ở 1440×900 (light + dark) cho mô hình tương tác và hình học.
  <1024 px vẫn là overlay — lựa chọn có chủ đích, đã ghi trong `decisions.md` D-08.
- Regression results: `tsc --noEmit` sạch; route lesson/quiz không đổi hành vi; outline sheet
  vẫn modal (không truyền `docked`) và vẫn `aria-modal="true"` sau khi đổi thẻ; build
  production exit 0.
- Known limitations: reference chỉ có ảnh tutor-open ở 1440 nên ngưỡng 1024 px là **PROPOSAL**
  của SopiSkill, không phải số đo. Shadow khớp trên ảnh PNG nhưng độ phân giải màu 8-bit
  không chứng minh khớp tuyệt đối trên mọi điểm ảnh.
- Rollback: revert diff frontend là đủ; không có migration, không đụng backend.
- PHASE GATE: **PASS** cho phạm vi FR-5 kèm đính chính — code, hình học dock, 2 theme,
  3 viewport, Tab rời rail, và axe-core trên 5 bề mặt đều đã đo. Không còn khoảng trống
  nào trong phạm vi phase này. (Lỗi `aria-allowed-role` được phát hiện chính nhờ lần chạy
  axe bổ sung — đây là lý do gate trước đó để PARTIAL.)
- NEXT: (1) Playwright E2E phủ tạo → proposal → generating → lesson → quiz, kèm assertion
  Tab rời rail ở ≥1024 px và Tab bị giữ trong overlay ở <1024 px; (2) smoke test NVDA thật
  cho luồng lesson + quiz.

## 2026-11-04 — FRONTEND FR-4b — Hợp đồng modal cho hai sheet của lesson

- Repository / branch / HEAD: SopiSkill · `feat/p6.0-ci-pipeline` · `d747e78`. Không tạo
  commit (theo chỉ đạo của người dùng).
- Git status: thêm `frontend/src/components/ui/useModalPanel.ts` (mới) và sửa
  `lesson/[lessonId]/page.tsx`, `lesson/[lessonId]/TutorPanel.tsx`.
- Reference observed: không khảo sát mới. Đây là lỗi a11y nội tại của bản dựng hiện tại,
  không phải khoảng cách so với PolySkill.
- Mục tiêu: đóng khoảng trống "focus trap chưa đo" mà entry FR-4 để lại, cho **cả hai**
  overlay của lesson (tutor sheet và outline sheet) chứ không riêng tutor.
- Files changed:
  - `frontend/src/components/ui/useModalPanel.ts` — **mới**. Hook dùng chung: `Escape` đóng,
    Tab/Shift+Tab quấn trong panel, focus ban đầu theo selector, quét `inert` ngược chuỗi
    ancestor, trả focus về phần tử đã mở. `onClose` giữ trong ref để prop arrow inline không
    làm effect chạy lại mỗi lần cha render.
  - `lesson/[lessonId]/TutorPanel.tsx` — bỏ effect Escape-only; `<aside>` thành
    `role="dialog" aria-modal="true" aria-labelledby="tutor-heading"`; focus ban đầu vào
    `#tutor-input`; backdrop `tabIndex={-1}`.
  - `lesson/[lessonId]/page.tsx` — cùng thay đổi cho `OutlineSheet`; focus ban đầu vào
    `.outline-item.is-active` để người dùng bàn phím tiếp tục từ bước đang xem.
  - Docs: `accessibility-review.md` (hàng bảng + mục mới "Overlay sheet modal contract"),
    `component-mapping.md` (thêm hook vào inventory), file này.
- IMPLEMENTED:
  - `role="dialog"` + `aria-modal="true"` + `aria-labelledby` trên cả hai sheet.
  - Tab và Shift+Tab quấn trong tập focusable của panel (lọc theo phần tử đang render).
  - Quét `inert` dọc chuỗi ancestor của panel, bỏ qua `.tutor-backdrop` vì nó là target
    click-để-đóng; gỡ sạch khi đóng.
  - Trả focus về đúng phần tử đã mở sheet.
- TESTED (production build, `next start` port 3001, Chrome CDP):
  - Tutor sheet: `role=dialog`, `aria-modal=true`, `aria-labelledby=tutor-heading`, focus ban
    đầu `TEXTAREA#tutor-input`, Tab chỉ chạy giữa composer và nút đóng, `Escape` trả focus về
    `BUTTON|Hỏi trợ giảng`.
  - Outline sheet: focus ban đầu `.outline-item.is-active` với `aria-current="step"`; vòng Tab
    **7 phần tử** (bước 1→2→3→4→5→6→đóng→quấn về bước 1), `insideSheet: true` ở mọi bước,
    không thoát ra trang.
  - `inert` khi mở outline: 15 phần tử ngoài sheet, **14** có ancestor `inert`; phần tử còn
    lại là nút đóng của chính sheet. `document.querySelectorAll('[inert]').length = 11`.
  - Focus lập trình vào nút nền `Đóng bài học` khi sheet mở: **bị chặn**, `activeElement`
    vẫn ở `.outline-item.is-active`.
  - Sau `Escape`: `sheetPresent=false`, `inertLeft=0`, `restoredTo="Mục lục bài học"`,
    `isOutlineTrigger=true`; sau đó nút nền focus được trở lại.
  - axe-core (wcag2a/2aa/2.1a/2.1aa) ở ba trạng thái — trang nền, tutor mở, outline mở —
    **0 vi phạm** ở cả ba. **[ĐÍNH CHÍNH 2026-11-04: kết quả này SAI.]** Chạy lại sau khi
    dock (entry FR-5) phát hiện `aria-allowed-role` trên `<aside role="dialog">` ở **cả**
    hai sheet và cả ba viewport — tức là vi phạm đã tồn tại ngay từ entry này. Lần chạy cũ
    gần như chắc chắn không thực thi `axe.run` (script inject lỗi, kết quả rỗng bị đọc thành
    "0 vi phạm"); đó là suy đoán, vì lần chạy đó không ghi lại danh tính phần tử được quét.
    Đã sửa: cả hai sheet chuyển sang `<div role="dialog">`. Chi tiết ở entry FR-5.
  - `npx tsc --noEmit` → không lỗi; `npm run lint` → không vấn đề; build production xanh
    (route lesson 11.5 kB).
  - Ảnh nốt các khoảng trống còn lại của lưới chụp (cùng ngày, cùng phiên test): dark cho
    `/login`, `/new/interview`, `/new/proposal`, `/new/generating`; 390×844 cho
    `/new/interview` và `/new/proposal`; và trạng thái **đang sinh** thật của
    `/new/generating` (dark 1440 + light 390) trên khoá mới mint. Mỗi ảnh đã mở lại và xác
    nhận đúng màn. `/new/generating` chỉ chụp được trạng thái chưa kết thúc — route tự
    redirect sang `/course/{id}` ngay khi sinh xong.
- Nguyên nhân gốc đã tìm và sửa:
  1. **Escape-only, không trap.** Cả hai sheet đăng ký một handler `keydown` chỉ xử lý
     `Escape`. `Tab` đi thẳng ra thanh điều hướng phía sau, nên người dùng bàn phím rời khỏi
     sheet mà không hay.
  2. **`aria-modal` chưa từng được đặt.** Không có `role="dialog"`, nên trình đọc màn hình
     coi hai sheet là một khối `aside` trong luồng nội dung bình thường.
  3. **`aria-modal` một mình là không đủ.** Nó chỉ là gợi ý cho AT; DOM vẫn để nền truy cập
     được bằng focus lập trình. Phải thêm `inert` thật.
  4. **Bẫy `onClose` trong deps.** Mọi call site truyền arrow inline, nên đưa `onClose` vào
     dep array sẽ chạy lại effect mỗi lần cha render — với focus trap thì đó là kéo focus về
     giữa lúc đang gõ. Giải bằng `onCloseRef`.
- NOT TESTED:
  - Screen-reader thật (NVDA/VoiceOver) — **NOT MEASURED**. Đã đo ở mức DOM, chưa đo thứ tự
    announcement.
  - Playwright/E2E; mọi bước trên vẫn lái tay qua CDP.
  - Không thử sheet lồng nhau (hiện tại không có luồng nào mở hai sheet cùng lúc).
- BLOCKED / API GAP: không thêm. Register giữ **15** mục; thay đổi này thuần client, không
  chạm endpoint nào.
- API contract / security review: không đổi `lib/api.ts`, không đổi payload, không đổi
  query key. Network log trong phiên verify chỉ có call đọc lesson như trước.
- Visual comparison: **không đổi**. Không có thay đổi CSS; `inert` và `role` là thuộc tính
  hành vi, không ảnh hưởng hình học. Số đo 1440/768/390 của FR-4 vẫn đúng.
- Known limitations:
  - `inert` là thuộc tính HTML chuẩn nhưng Chrome/Safari hiện đại mới hỗ trợ đầy đủ; trên
    trình duyệt cũ hơn focus trap Tab vẫn hoạt động nhưng nền có thể vẫn được AT đọc.
  - Bộ chọn focusable là danh sách tĩnh; nếu sau này thêm `contenteditable` hoặc
    `details/summary` tương tác vào sheet thì phải bổ sung selector.
- Privacy: không có capture mới; phiên dùng tài khoản test `rea.verify@test.dev`.
- Rollback: thuần Git. Xoá hook và khôi phục hai effect Escape-only là trạng thái trước
  phase. Không migration, không đổi dữ liệu.
- PHASE GATE: **PASS** cho mục tiêu của phase — hợp đồng modal đã đo được đầy đủ trên cả hai
  sheet. Toàn dự án vẫn **PARTIAL** vì E2E tự động và screen-reader thật vẫn chưa có.
- NEXT: (1) Playwright E2E cho creation → proposal → generating → lesson → quiz, có assertion;
  (2) smoke test screen-reader trên luồng lesson + quiz. *(Hai mục ảnh dark `/login` `/new/*`
  và 390 cho `/new/interview` `/new/proposal` đã đóng trong entry này — xem TESTED.)*
- Báo cáo đầy đủ: `docs/frontend-reference/phase-reports/2026-11-04-overlay-modal-contract.md`.

## 2026-11-04 — FRONTEND FR-4 — Lesson player dạng bước + đóng build production

- Repository / branch / HEAD: SopiSkill · `feat/p6.0-ci-pipeline` · `d747e78`. Vẫn không
  tạo commit nào.
- Git status: bắt đầu 15 file modified + untracked (`docs/`, `frontend/src/components/`);
  kết thúc thêm `frontend/src/app/fonts.css` và `frontend/public/`.
- Reference observed: không khảo sát mới; dùng lại bằng chứng FR-1 (S08, S08 stepping).
- Mục tiêu: (1) lesson player chuyển sang **một block mỗi màn, có phân trang** đúng mô hình
  tương tác của reference; (2) `npm run build` phải xanh để frontend được xác nhận là
  artifact production thật.
- Files changed:
  - `frontend/src/app/lesson/[lessonId]/page.tsx`: player dạng bước, một block hiển thị,
    counter và progress bar cùng suy ra từ index của block đang xem (1/6 … 6/6 theo đúng
    `blocks[]`), outline sheet, trạng thái kết quả.
  - `frontend/src/app/globals.css`: dải chrome của lesson, hàng header 872 px với overhang
    −75 px, reset `.tutor-backdrop`, căn trái `.outline-item`.
  - `frontend/src/app/layout.tsx`: bỏ `next/font/google`, import `fonts.css`.
  - `frontend/src/app/fonts.css`: **mới** — 21 `@font-face` tự host + các biến `--font-*`.
  - `frontend/public/fonts/*.woff2`: **mới** — 21 file, 644 KB.
  - Docs: `component-mapping.md` (viết lại theo cây thật), `visual-comparison.md`,
    `evidence-register.md`, `accessibility-review.md`, `api-gap-register.md`,
    `screen-inventory.md`, `decisions.md` (D-12 thay thế), `phase-reports/2026-11-04-lesson-player-and-build.md`,
    file này.
- IMPLEMENTED:
  - **Step model.** Player hiển thị đúng một block tại một thời điểm; counter và progress bar
    đều lấy từ index của block đang hiển thị.
  - **Cả sáu renderer đã chạy live:** `teach`, `mc`, `blank`, `order`, `match`, `short`.
  - **Outline sheet** 380 px: liệt kê sáu block kèm type + prompt công khai, `aria-current="step"`,
    đóng bằng chọn item / `Escape` / click backdrop.
  - **Một lần submit ở cuối** — đúng contract: `grade_attempt` chấm cả bài một batch và
    `public_block()` không bao giờ trả đáp án.
  - **Font tự host** Manrope 700/800, Inter 400/500/600, JetBrains Mono 400/500, giữ nguyên
    `unicode-range` chia subset latin / latin-ext / vietnamese.
- TESTED (chạy trên `next start`, không phải `next dev` — lỗi build chỉ xuất hiện ở webpack path):
  - `cd frontend && npx tsc --noEmit` → exit 0.
  - `cd frontend && npm run lint` → exit 0 (`ESLint: No issues found`).
  - `cd frontend && NEXT_PUBLIC_API_URL=http://localhost:8001 npm run build` → exit 0, 11 route.
  - `npx next start -p 3001` + `GET /` → HTTP 200.
  - Font trong bundle đã build: 21 tham chiếu `/fonts/*.woff2` trong `f04118c76dbb7467.css`;
    `document.fonts` báo các face Manrope/Inter `loaded`; chuỗi 24 px Inter chứa `ặệỡử` đo
    khác `monospace` ⇒ subset tiếng Việt thực sự được áp dụng.
  - Lesson ở 1440 / 768 / 390, light: header 872@x285 / 720@x24 / 366@x12; bottom bar
    97 / 97 / 81 px; `scrollWidth == clientWidth` ở cả ba.
  - Lesson ở 1440 / 768 / 390, dark: shell `rgb(18,14,32)`, title `rgb(239,233,252)`,
    primary `rgb(155,123,255)`, bar `rgb(25,20,48)`.
  - Contrast cả sáu block, light: **0 lỗi WCAG**; thấp nhất 4.69:1 (CTA primary) với ngưỡng 4.5.
  - Outline sheet: mở (x=1060 w=380), 6 block, nhảy tới bước 4, đóng bằng `Escape` và backdrop.
  - Submit → trạng thái kết quả: một POST, response đã chấm được render; lượt đúng hết hiện
    dải `--moss-wash`.
- Nguyên nhân gốc đã tìm và sửa trong phase này:
  1. **`npm run build` — null dereference trong `next/font`.** `TypeError: Cannot read
     properties of null (reading '1')` tại `@next/font/dist/google/loader.js:122:78`
     (`/\.(woff|woff2|eot|ttf|otf)$/.exec(googleFontFileUrl)[1]`). Đã loại trừ bằng bisection:
     khả năng truy cập Google Fonts, UA, `fetch` vs `node:https`, các parser CSS, và bản thân
     loader (chạy standalone cho cả ba family → `['ok','ok','ok']`). Lỗi nằm trong webpack path.
     Sửa bằng tự host (D-12).
  2. **`NEXT_PUBLIC_API_URL` được inline lúc build.** Build production đầu tiên mặc định
     `http://localhost:8000` (`lib/api.ts:1`) nên mọi call API fail và app đẩy về `/login`.
     Build lại với biến đã export; `localhost:8001` hiện trong chunk phát hành.
  3. **Rule `button` toàn cục rò vào hai overlay.** `.tutor-backdrop` là `<button>` full
     viewport nên `border-radius: var(--radius-pill)` biến scrim thành ellipse tím; `.outline-item`
     thừa hưởng `justify-content: center` nên các index pill lệch cột. Đã reset cả hai;
     sau fix backdrop `border-radius: 0px`, mọi hàng outline thẳng tại x=1077.
  4. **Header lesson thiếu một control.** Hàng được thiết kế cho close + progress + counter
     (816 px), không còn chỗ cho nút outline. Đo theo reference (872 px tại x=285, vượt cột
     720 khoảng 75 px mỗi bên) và sửa bằng `width: calc(100% + 152px); margin-left: -75px`.
- NOT TESTED:
  - Playwright/E2E: vẫn chưa có; mọi luồng ở trên đều lái tay qua CDP.
  - Screen-reader (NVDA/VoiceOver) — **NOT MEASURED**.
  - Focus trap / `aria-modal` của tutor sheet — `Escape` chạy, trapping chưa đo. *(Đã đo và
    đóng ở entry FR-4b bên trên; dòng này giữ nguyên làm bản ghi lịch sử của phase.)*
  - Ảnh dark cho `/login`, `/new/interview`, `/new/proposal`, `/new/generating`. *(Đã chụp,
    đóng ở entry FR-4b; dòng này giữ nguyên làm bản ghi lịch sử của phase.)*
  - Ảnh 390×844 cho `/new/interview` và `/new/proposal`. *(Đã chụp, đóng ở entry FR-4b.)*
  - Pixel-diff tự động; mọi so sánh là số đo DOM + quan sát bằng mắt.
  - `pytest` backend — không chạy phiên này (backend không bị sửa).
- BLOCKED / API GAP: thêm 5 mục, register nay **15** (`api-gap-register.md`):
  GAP-11 feedback từng câu (bất khả thi nếu không có endpoint chấm từng block), GAP-12
  thời lượng/type tag/lock state/thứ tự unit của lesson, GAP-13 lưu offline, GAP-14 danh sách
  từ vựng + summary sheet, GAP-15 cấu trúc 7 bước (SopiSkill có 6 block; counter báo đúng số
  thật). Không thêm/đổi endpoint nào; không render dữ liệu giả.
- API contract / security review: `frontend/src/lib/api.ts` không đổi; giữ HttpOnly cookie +
  CSRF + `credentials: 'include'`; query key session-scoped, `clientAttemptId` và
  `contentVersion` giữ nguyên; quét `solution`/`answerKey`/`correctOption`/`answer_key` trong
  DOM trước submit → 0 hit, và outline sheet chỉ đọc `block.type` + prompt công khai nên
  không thể lộ đáp án. Không gọi API PolySkill; font tự host là stack OFL chung, không phải
  font của PolySkill.
- Visual comparison: lesson player `MATCHED (metrics + flow model)` — một block mỗi màn,
  chrome band cố định, header 872 px tại 1440, 0 overflow ngang tại 768 và 390, token dark
  khớp bộ đã đo. Các route khác giữ `MATCHED (metrics)` như cũ; `PARTIAL` / `NOT IMPLEMENTED`
  không đổi.
- Known limitations:
  - `NEXT_PUBLIC_API_URL` phải export **trước** `npm run build`; nó bị nướng vào bundle.
  - Chạy `npm run build` khi `next dev` đang phục vụ cùng thư mục sẽ làm hỏng `.next`.
  - `--ink-3` cố ý tối hơn reference để qua 4.5:1 (sai lệch có chủ đích, đã ghi).
  - Tutor sheet 380 px so với ~360–380 px của reference.
  - Không thể khớp cấu trúc 7 bước khi lesson chỉ có 6 block.
- Privacy: không có capture mới chứa dữ liệu cá nhân. Phiên verify dùng tài khoản test
  `rea.verify@test.dev`; không truy cập tài khoản owner. Redaction cũ giữ nguyên.
- Rollback: thuần Git. Việc tự host font là additive (`fonts.css` + `public/fonts/`); hoàn
  `layout.tsx` về `next/font/google` khôi phục hành vi cũ (kèm lỗi build). Không migration,
  không đổi backend, không mutate dữ liệu.
- PHASE GATE: **PASS** cho hai mục tiêu của phase — player dạng bước đã xác nhận với cả sáu
  loại block ở ba viewport trong cả hai theme, và build production xanh với font chứng minh
  được nạp từ bundle phát hành. Toàn dự án vẫn **PARTIAL** vì ba khoảng trống cũ (E2E tự động,
  screen-reader, focus trap của tutor) — phase này không tuyên bố đóng chúng.
- NEXT: (1) commit toàn bộ cây (đã tồn tại chưa commit qua hai phase); (2) Playwright E2E cho
  creation → proposal → generating → lesson → quiz, có assertion; (3) focus trap +
  `aria-modal` cho tutor sheet, đo bằng `activeElement` sau mỗi `Tab`; (4) ảnh dark cho
  `/login`, `/new/*` và 390×844 cho `/new/interview`, `/new/proposal`.
  *(Mục 3 và 4 đã đóng ở entry FR-4b bên trên.)*
- Báo cáo đầy đủ: `docs/frontend-reference/phase-reports/2026-11-04-lesson-player-and-build.md`.

## 2026-11-03 — FRONTEND FR-1 — Reconstruction from observed PolySkill UI

- Repository / branch / HEAD: SopiSkill · `feat/p6.0-ci-pipeline` · `d747e78ee8392a354db79805fe73b1477bc0c531`.
- Git status: bắt đầu sạch; kết thúc có 13 file modified + 4 mục untracked
  (`docs/SOPISKILL_FRONTEND_REA_MASTER_PLAN.md`, `docs/frontend-reconstruction-log.md`,
  `docs/frontend-reference/`, `frontend/src/components/`). Không tạo commit nào.
- Reference observed: S01, S02, S03, S04/S05 (transcript hoàn chỉnh), S06 (terminal), S07,
  S08, S09, S12–S14 một phần, S15, profile — tại 1440×900, 768×1024, 390×844.
  Bằng chứng: `docs/frontend-reference/evidence/` (52 file) và `screenshots/` (47 ảnh).
- NOT OBSERVED: interview đang diễn ra (khóa duy nhất đã trả lời xong), generation đang chạy
  (chụp sau khi xong), `blank`/`order`/`match`/`short` như UI reference (bài mở chỉ tới blank),
  proposal editing, source ingest UI, sign-up (reference chỉ có OAuth).
- Mục tiêu và phạm vi: tái thiết kế frontend SopiSkill theo hành vi/token đo được từ reference,
  giữ nguyên backend FastAPI, auth/CSRF, session cache và chấm điểm phía server.
- Nhật ký chi tiết (lệnh, evidence, giới hạn): `docs/frontend-reconstruction-log.md`.
- Hồ sơ thiết kế: `docs/frontend-reference/` — `README`, `reference-audit`, `screen-inventory`,
  `evidence-register`, `interaction-map`, `design-tokens`, `component-mapping`,
  `api-gap-register`, `visual-comparison`, `accessibility-review`, `decisions`,
  `implementation-checklist`, `phase-reports/`, `evidence/`, `screenshots/`.
- Scope & decisions:
  - Khảo sát PolySkill bằng REA 6.7.0 CLI + Chrome CDP 9222 trên profile đã đăng nhập của
    owner. Không dùng MCP server (chưa đăng ký); không cài engine native nào.
  - Chỉ điều hướng và đọc màn hình đã có; **không** tạo khóa học, không nộp quiz sai,
    không đổi dữ liệu tài khoản ⇒ không mutate bản ghi học tập của owner.
  - Token lấy từ hai nguồn FACT: CSS custom properties đang inject trên trang và bảng
    hằng số trong bundle `entry-a3803cab…js` (SHA-256 `e7f84aaf…`).
  - **Không copy** logo/mascot/asset/prompt/string của PolySkill. Palette, thang chữ,
    khoảng cách, radius, shadow, breakpoint là thuộc tính layout đo được nên được tái tạo;
    nhận diện (tên, mark, copy) là của SopiSkill.
  - Không thêm endpoint, không đổi contract backend, không gọi API PolySkill.
- Files changed:
  - Modified: `docs/development-progress.md`, `frontend/src/app/{globals.css, layout.tsx,
    providers.tsx, page.tsx, login/page.tsx}`, `frontend/src/app/new/{page, interview/page,
    proposal/page, generating/page}.tsx`, `frontend/src/app/course/[courseId]/page.tsx`,
    `frontend/src/app/lesson/[lessonId]/{page,TutorPanel}.tsx`.
  - Added: `frontend/src/components/{ui,layout}/`, toàn bộ `docs/frontend-reference/`,
    `docs/frontend-reconstruction-log.md`.
- IMPLEMENTED:
  - `frontend/src/app/globals.css` viết lại: token light/dark + `prefers-color-scheme`,
    thang chữ 20 biến thể, space 2–64, radius 6/10/16/22/28/999, shadow card/raised/glow/
    overlay/sheet, motion 120–420 ms, shell/side-nav/tab-bar, card/button/badge/field/
    progress/skeleton, lesson/quiz/tutor, responsive 1440/768/390.
  - `frontend/src/app/layout.tsx`: `next/font` Manrope 700/800 + Inter 400/500/600 +
    JetBrains Mono; gắn `Providers` và `AppFrame`.
  - `components/ui/`: `Button` (9 variant, 3 size), `Card` (7 variant), `Field`
    (`TextInput`/`TextArea` có label/hint/error bound), `Badge`, `Progress`
    (`ProgressBar` + `ProgressRing`), `Skeleton`, `Icon` (bộ icon stroke nội bộ).
  - `components/layout/`: `AppFrame` (side nav 264 + content 1040 + tab bar mobile +
    focus mode cho lesson), `TabBar`, `ThemeToggle`, `ThemeProvider` (`sopiskill.theme`).
  - `app/page.tsx` dashboard mới: lời chào theo giờ, resume hero ember + glow, course grid,
    empty/loading/error/retry.
  - `app/login/page.tsx`: panel canh giữa theo token; giữ `?next=` chống open redirect,
    `useSessionRefresh`, thông báo lỗi `role="alert"`.
  - `app/new/page.tsx`, `app/new/interview/page.tsx`, `app/new/proposal/page.tsx`,
    `app/new/generating/page.tsx`: transcript bubble + progress, plan card + stat strip,
    danh sách 4 giai đoạn có trạng thái; giữ resume sau reload và polling 2 s dừng ở terminal.
  - `app/course/[courseId]/page.tsx`: hero tiến độ, unit sections, lesson rows 74 px,
    mastery, sources, learning-path; giữ polling và xử lý 503 khi cờ P5.0 tắt.
  - `app/lesson/[lessonId]/page.tsx`: focus mode (không nav, cột 720 căn giữa, header 872),
    block teach/mc/blank/order/match/short, feedback dòng, `ResultSummary`.
  - `app/lesson/[lessonId]/TutorPanel.tsx`: sheet phải + backdrop, bubble user/assistant,
    tool badge, citation block, composer 50 px + gửi 48 px, đóng bằng `Escape`.
- TESTED (local, Windows):
  - `cd frontend && npx tsc --noEmit` → exit 0.
  - `cd frontend && npm run lint` → exit 0 (`--max-warnings=0`).
  - `cd frontend && npm run build` → ✓ Compiled successfully, 11 route.
  - Backend throwaway: `docker exec … CREATE DATABASE ailp_ui_check` rồi
    `DATABASE_URL=…ailp_ui_check python -m alembic upgrade head` → `0016_p52_exposure (head)`.
    **Database chính không bị migrate.**
  - Seed HTTP thật: register → `POST /v1/courses` → 5× `interview/answer` → `proposal` →
    `approve` → generation `ready` (4/4 bài) → `GET /lessons/{id}` trả 6 block
    `teach,mc,blank,order,match,short`.
  - Đo DOM/computed style local ở 1440/768/390 và so với reference: shell 264/1040, hero
    1040x155 `#7B5BE6` + glow, quiz option 68 px radius 16, selected `#EBE3FF`/`#7B5BE6`,
    CTA disabled `#CDC1EF`, lesson column 720 tại x=353, header 872 tại x=277.
  - Không overflow ngang ở 390 (`scrollWidth == 390`) cho home/course/lesson.
  - Quét DOM trước khi nộp: `['solution','answerKey','correctOption','answer_key']` → 0 hit.
  - Đổi tài khoản user1 → user2 trên local build: `leakedUser1=false`, `leakedCourse1=false`,
    `ownCourse=true`; user2 mở lesson của user1 → server trả thông điệp ownership, UI không
    lộ nội dung.
  - A11y lesson: 20 control hiển thị, `unnamed=0`, `tabReachable=20`, focus ring `#7b5be6`;
    đã bổ sung `id` cho input blank/short. Trước khi sửa, input blank/short chỉ có
    `aria-label` (vẫn đọc được) nhưng thiếu `id` để `label[for]` — nay đủ cả hai.
- NOT TESTED:
  - Playwright/E2E tự động (dự án không có Playwright; không thêm dependency).
  - `pytest` backend trong phiên này (không sửa backend).
  - Docker image build frontend/backend với UI mới.
  - Dark mode local mới chụp dashboard (`local-home-dark-1440x900.png`); các route còn lại
    chưa chụp ở dark. Token dark là FACT đo từ reference và khớp giá trị local.
    *(Nay đã phủ dark cho mọi route — xem entry FR-4 và FR-4b; dòng này giữ nguyên làm bản
    ghi lịch sử của phase.)*
- BLOCKED / API GAP (không tự phát minh endpoint): 10 mục trong
  `docs/frontend-reference/api-gap-register.md` — thời lượng bài, unit tone/paywall,
  milestone/league/weekly chart, quick-answer chips cho interview, `prefetch=1`,
  `terms[]` glossary, tên tool của tutor, proposal editing, source ingest theo reference,
  hình thức dark toggle. Không thêm/đổi endpoint nào; không gọi API PolySkill.
- API contract / security review: `frontend/src/lib/api.ts` không đổi (839 dòng); giữ
  HttpOnly cookie + CSRF + `credentials: 'include'`; query key vẫn session-scoped; giữ
  `clientAttemptId` và `contentVersion`; không render đáp án trước khi server trả `results`;
  ownership do server quyết định. `providers.tsx` chỉ thêm `ThemeProvider` và chuyển
  `AuthBar` sang `AppFrame` — không mất logic auth nào.
- Visual comparison: `MATCHED` cho khung shell, token, thang chữ, kích thước card/quiz,
  cột đọc lesson; `PARTIAL` cho tutor sheet (380 vs ~360) và cấu trúc proposal/interview
  (khác contract); `NOT OBSERVED` cho 5 màn đã liệt kê; không có `NOT MATCHED` nào được
  tuyên bố và **không có pixel-diff tự động** — so sánh ở mức số đo DOM.
- Regression results: 0 hồi quy trong phần đã chạy; `tsc`/`lint`/`build` pass; session
  isolation, ownership và quét answer-key đều pass trên môi trường throwaway.
- Known limitations:
  - `next/font/google` cần mạng ở lần build đầu (CI offline sẽ fail).
  - Tutor sheet 380 px rộng hơn reference (~360) — chấp nhận, ghi PARTIAL.
  - Interview/proposal khác cấu trúc reference do contract backend khác — ghi PARTIAL,
    không tuyên bố pixel-perfect.
  - `/new`, interview, proposal và generating mới chụp ở 1440; chưa có 390/768.
- Rollback: hoàn nguyên thuần Git — `git checkout -- frontend/src/app docs/development-progress.md`,
  `rm -rf frontend/src/components docs/frontend-reference`; không có migration hay thay đổi
  backend; DB throwaway `ailp_ui_check` drop độc lập.
- PHASE GATE: **PARTIAL** — code, build, typecheck, lint và các luồng đã lái đều đạt; chưa
  PASS vì thiếu E2E có assertion và chưa audit contrast/screen-reader.
- NEXT: (1) thêm Playwright E2E cho login → course → quiz → đổi tài khoản; (2) chạy contrast
  + screen-reader audit; (3) chụp `/new`, interview, proposal, generating ở 390/768.

### 2026-11-03 — FRONTEND FR-2 — Review pass: PII, hồ sơ thiếu, restyle `/review` + `/sources`

- Repository / branch / HEAD: giữ nguyên `feat/p6.0-ci-pipeline` · `d747e78`; vẫn không commit.
- Files changed: `docs/development-progress.md`, `docs/frontend-reference/` (thêm `README`,
  `evidence-register`, `api-gap-register`, `accessibility-review`, `decisions`,
  `phase-reports/`; sửa `implementation-checklist`, `evidence-register`), `frontend/src/app/review/page.tsx`,
  `frontend/src/app/sources/page.tsx`, `frontend/src/app/globals.css` (+3 rule).
- Reference observed: không khảo sát mới; chỉ dùng lại bằng chứng FR-1.
- NOT OBSERVED: như FR-1.
- Mục tiêu: đóng các khoảng trống tuân thủ MASTER_PLAN và làm hai route còn lại đồng bộ.
- IMPLEMENTED:
  - Redact tên chủ tài khoản khỏi 7 file JSON, 1 file Markdown và 4 ảnh PNG (thay bằng
    "Người học" / phủ màu nền). JSON được `json.load` lại để xác nhận hợp lệ.
  - Tạo 5 hồ sơ còn thiếu + `phase-reports/` theo template §11; sửa `development-progress.md`
    sang đúng 17 mục của template (gồm `PHASE GATE` và `Rollback`).
  - Restyle `/review` và `/sources` sang `Button`/`ButtonLink`/`Card`/`Badge`/`TextInput`/
    `Skeleton`; thêm `.source-item`, `.web-ingest`, `.source-create-btn`.
  - Sửa 2 lỗi thật trên `/sources`: input thiếu `type` nên không khớp selector CSS (viền mặc
    định trình duyệt), và `flex` đặt trực tiếp lên input trong `.field` (flex column) khiến
    `flex-basis` thành chiều cao 260 px.
- TESTED:
  - `npx tsc --noEmit` → exit 0; `npm run lint` → exit 0; `npm run build` → 0, 11 route.
  - Đo lại `/sources`: input cao 53 px, radius 16, viền `1px #E6DEFA`, font 17 px.
  - Chụp 768×1024: course, lesson, quiz, review, sources (và 1440 cho review/sources);
    `scrollWidth == clientWidth` ở tất cả.
- NOT TESTED: contrast/screen-reader; E2E tự động; `/new`–generating ở 390/768.
- BLOCKED / API GAP: không thay đổi so với FR-1 (10 mục).
- API contract / security review: hai trang được restyle nhưng logic mutation/query/polling/
  session-scope invalidate giữ nguyên từng dòng; không đổi `lib/api.ts`.
- Visual comparison: `/review` và `/sources` giờ dùng cùng token/primitive với phần còn lại;
  `/review` hiển thị trạng thái 503 (tính năng tắt) đúng như backend trả.
- Regression results: 0; gates xanh sau khi sửa.
- Known limitations: như FR-1, trừ hai mục đã đóng (restyle 2 route, ảnh 768 cho các màn học).
- Rollback: như FR-1; riêng redaction không thể hoàn tác từ repo (bản gốc chỉ tồn tại ngoài
  repo trong phiên) — điều này là chủ đích.
- PHASE GATE: **PARTIAL** — vẫn thiếu E2E có assertion và audit contrast/screen-reader.
- NEXT: (1) Playwright E2E; (2) contrast + screen-reader audit; (3) ảnh 390/768 cho
  `/new` → generating.

### 2026-11-03 — FRONTEND FR-3 — Accessibility closure, contrast audit và ma trận ảnh chụp

- Repository / branch / HEAD: SopiSkill · `feat/p6.0-ci-pipeline` · `d747e78`. Vẫn không tạo
  commit nào.
- Git status: 15 file modified + 4 mục untracked (như FR-2, thêm các file được liệt kê dưới).
- Reference observed: không khảo sát PolySkill mới. Toàn bộ số đo trong phase này là **local
  build** tại `localhost:3000`, Chrome CDP `127.0.0.1:9222`.
- NOT OBSERVED: như FR-1/FR-2.
- Mục tiêu và phạm vi: đóng ba mục NEXT của FR-2 — audit contrast thật, audit accessibility
  thật, và lấp ma trận ảnh chụp 768/390/dark. Không đổi logic nghiệp vụ, không đổi
  `lib/api.ts`, không đổi backend.
- Files changed:
  - `frontend/src/app/globals.css`: `--ink-3` light `#8a82a6 → #645c81`, dark
    `#8479a8 → #9f94c5` (cả block `[data-theme="dark"]` và block `prefers-color-scheme`);
    bỏ `opacity` ở `.hero-card .eyebrow` / `.hero-kicker` / `.hero-step`; `.profile-box h3`
    → `.profile-box h2`.
  - `frontend/src/components/layout/AppFrame.tsx`: nhánh `/login` bọc `children` trong
    `<main>`.
  - `frontend/src/app/new/page.tsx`: advice card `h3 → h2`.
  - `frontend/src/app/new/proposal/page.tsx`: plan name `h2 → h1`, `Hồ sơ học viên`
    `h3 → h2`; trạng thái thiếu `courseId` render `H1` + nút quay lại thay cho `<p>`.
  - `frontend/src/app/new/interview/page.tsx`: `flow-header-title` và nhãn "đã xong"
    thành `H1`; trạng thái thiếu `courseId` render `H1` + nút quay lại.
  - Docs: `docs/frontend-reference/accessibility-review.md` (viết lại theo số đo),
    `implementation-checklist.md` (thêm phase UI-7 + đính chính),
    `design-tokens.md` (bảng deviation), `decisions.md` (D-10 đóng lại),
    `phase-reports/2026-11-03-frontend-reconstruction.md`, `frontend-reconstruction-log.md`,
    file này.
- IMPLEMENTED (trạng thái a11y):
  - Mọi route có đúng một `<main>`; `/login` trước đây nằm ngoài landmark.
  - Mọi route bắt đầu bằng `H1`, không nhảy cấp; `/new/interview` và `/new/proposal` không
    còn khả năng render không có heading ở ba trạng thái khác nhau.
  - Chữ trên `.hero-card` (ember `#7b5be6`) hết bị làm mờ bằng `opacity`.
- TESTED (local, Windows, đã chạy thật):
  - `npx tsc --noEmit` → exit 0.
  - `npm run lint` → exit 0 (`--max-warnings=0`).
  - `npm run build` → exit 0, ✓ Compiled successfully, 11 route.
  - **axe-core** (`axe.run(document, {resultTypes:['violations']})`, inject từ
    `frontend/node_modules/axe-core/axe.min.js`) trên 9 route (`/`, `/login`, `/course/{id}`,
    `/lesson/{id}`, `/new`, `/new/interview`, `/new/proposal`, `/review`, `/sources`),
    chạy hai lần: light và `data-theme="dark"` → **0 violations cả 18 lượt**.
  - Hai lỗi thật do axe phát hiện và đã sửa trước khi xanh: `color-contrast` trên `/`
    (`.hero-kicker` 4.23:1, `.hero-step` 3.36:1 do `opacity` composite trên `--ember`) và
    `landmark-one-main` + `region` trên `/login`.
  - Probe tên control / thứ tự heading trên 7 route: 0 control không tên, 100 %
    tab-reachable, 0 `tabindex` âm, 0 `input` thiếu `type`, 0 `img` thiếu `alt`. Bảng chi
    tiết trong `accessibility-review.md`.
  - Overflow ngang: 9 route × 3 viewport (1440×900, 768×1024, 390×844) = **27 phép đo**,
    `scrollWidth == clientWidth` ở tất cả → 0/27 lỗi.
  - Zoom 200 % (viewport CSS 720×450, DPR 2) trên `/`, `/course`, `/lesson`, `/new`,
    `/review`, `/sources` → `overflowX = 0`, không có phần tử tràn.
  - Ảnh chụp local: 768×1024 cho **10/10 route**; 390×844 cho 9 route (thiếu
    interview/proposal); dark 1440×900 cho 6 route (/, /course, /lesson, /new, /review,
    /sources) cộng 2 ảnh trạng thái quiz (MC + match). Tổng 69 file trong
    `docs/frontend-reference/screenshots/`.
- NOT TESTED:
  - Playwright/E2E tự động — dự án vẫn không có Playwright, không thêm dependency.
  - `pytest` backend — backend không bị chạm trong phase này.
  - Screen-reader thật (NVDA/VoiceOver) — **NOT MEASURED**, chỉ có axe.
  - Focus trap / `aria-modal` của Tutor sheet — chỉ xác nhận `Escape` đóng được; trapping
    chưa đo.
  - Dark-mode capture cho `/login`, `/new/interview`, `/new/proposal`, `/new/generating`.
  - 390×844 cho `/new/interview` và `/new/proposal`.
- BLOCKED / API GAP: không đổi so với FR-1 (10 mục trong `api-gap-register.md`).
- API contract / security review: không sửa `frontend/src/lib/api.ts`; không đổi auth, CSRF,
  session-scoped query key, `clientAttemptId`, `contentVersion` hay thứ tự submit. Các thay
  đổi chỉ là CSS token và thẻ ngữ nghĩa (`h1`/`h2`/`main`).
- Visual comparison: `MATCHED` cho shell/token/thang chữ (không đổi từ FR-1); việc tăng độ
  đậm `--ink-3` làm chữ phụ đậm hơn reference một chút — đánh đổi có chủ đích để đạt 4.5:1,
  ghi nhận là deviation chứ không phải sai số.
- Regression results: 0 hồi quy. Ảnh chụp sau khi sửa được kiểm kích thước file để tránh
  hai ảnh trùng nhau do điều hướng chưa xong — lỗi này đã thực sự xảy ra một lần (một "trang
  quiz bước 4" thực chất vẫn là trang lesson) và được sửa bằng cách cuộn tới `#block-N`.
- Known limitations:
  - `next/font/google` vẫn cần mạng ở lần build đầu.
  - `--ink-3` light/dark đậm hơn reference (xem Visual comparison).
  - Script CDP dùng để audit nằm ngoài repo
    (`%TEMP%/opencode/ps-recon/*.mjs`) — không tái lập được chỉ từ repo; muốn chạy lại phải
    viết lại. axe-core thì có sẵn trong `node_modules`.
- Rollback: như FR-2. Riêng `--ink-3`/opacity/heading là thay đổi thuần CSS+JSX nên
  `git checkout -- frontend/src` hoàn tác được toàn bộ.
- PHASE GATE: **PARTIAL** — typecheck/lint/build xanh, axe 0 violation trên 9 route × 2 theme,
  overflow 0/27 và ma trận ảnh chụp đã đủ; chưa PASS vì vẫn không có E2E có assertion, không
  có screen-reader thật, và focus trap của Tutor sheet chưa được đo.
- NEXT: (1) Playwright E2E cho luồng tạo 5 câu → proposal → generating → lesson → quiz, có
  assertion; (2) focus trap + `aria-modal` cho Tutor sheet, đo bằng `activeElement` sau
  `Tab`; (3) dark capture cho `/login` + `/new/*` và 390 cho interview/proposal.

## 2026-11-02 — P6.1 CI pipeline, static security & dependency gates

- Base commit: `8afc688` (branch `feat/p5.2-adaptive-readiness`); branch
  `feat/p6.0-ci-pipeline` (chưa push)
- Scope & decisions:
  - **P6 trong plan không có mục "P6.0"**; mục đầu tiên và độc lập là **P6.1 CI pipeline**
    ⇒ dùng làm lát cắt đầu của P6, giữ đúng thứ tự plan.
  - **Không trộn việc:** không làm P6.2–P6.9 (security review, TLS, Redis rate limit,
    backup drill, observability, privacy, a11y, release checklist) trong commit này.
  - **`next lint` bị loại khỏi gate**: khi thiếu cấu hình ESLint nó mở wizard tương tác
    và treo CI. Thay bằng flat config + `eslint . --max-warnings=0`.
  - **Warning chặn merge** (không chỉ error), và 4 warning có sẵn đã được dọn thật.
  - **Nâng Next 15.1.6 → 15.5.28** vì baseline có advisory critical/high (RCE Image
    Optimization, RCE Windows-hosted, DoS Server Actions, cache poisoning, SSRF rewrites).
    Thêm `overrides.postcss ^8.5.32` cho advisory transitive. **Không** nâng Next 16
    (breaking major, ngoài phạm vi).
  - **Bandit: sửa code thay vì `# nosec` mù.** 3 `assert` (bị bỏ khi `python -O`) đổi thành
    raise tường minh; 5 chỗ `# nosec` còn lại đều là false positive có lý do ghi kèm
    (PRNG seed cho shuffle/backoff, đóng connection best-effort, mã lỗi hằng chuỗi).
- IMPLEMENTED:
  - `.github/workflows/ci.yml` — 5 job: `backend-tests`, `postgres-migrations`,
    `postgres-race`, `frontend`, `security`; `permissions.contents: read`, concurrency
    cancel, **không đọc `secrets.*`** (PR từ fork chạy được).
  - `backend/requirements-dev.txt` — pin `bandit==1.9.4`, `pip-audit==2.10.1`,
    `PyYAML==6.0.3`; không đụng `requirements.txt` runtime.
  - `backend/tests/test_p61_ci_contract.py` — 11 test đọc `ci.yml`/`package.json` chặn
    tái phát: mất job, mất `downgrade -1`, mất `POSTGRES_TEST_URL`, quay lại `next lint`,
    bỏ `--max-warnings=0`, hạ Next xuống bản dính advisory, thêm `secrets.*`.
  - `frontend/eslint.config.mjs` (flat config, `next/core-web-vitals` + `next/typescript`).
  - `frontend/package.json` — `lint` = `eslint . --max-warnings=0`, thêm `typecheck`,
    `eslint@^9.39.5`, `eslint-config-next@15.5.28`, `next@15.5.28`, `overrides.postcss`.
  - Dọn warning thật: bỏ import `CourseList` không dùng (`src/app/page.tsx`), bỏ tham số
    callback không dùng (`src/app/sources/page.tsx`).
  - Sửa `assert` → raise: `api/v1/tutor.py`, `providers/openai_compatible_provider.py` ×2.
  - `docs/specs/25-P61-CI-PIPELINE.md` (spec + baseline + lý do) và cập nhật
    `docs/specs/README.md`, master plan P6.1.
- TESTED (local, Windows):
  - `cd backend && python -m pytest -q` → **691 passed, 29 skipped** (trước 680/29;
    +11 test contract).
  - `cd backend && python -m bandit -r app` → **Low 0 / Medium 0 / High 0**, 5 `# nosec`
    có giải thích.
  - `cd backend && PYTHONUTF8=1 python -m pip_audit -r requirements.txt --progress-spinner off`
    → **No known vulnerabilities found**.
  - `cd frontend && npm ci && npm run lint && npm run typecheck && npm run build`
    → exit 0/0/0/0 (lint `--max-warnings=0` sạch).
  - `cd frontend && npm audit --omit=dev --audit-level=high` → **0 vulnerabilities**
    (baseline trước đó: 3 vulnerabilities, 1 critical + 2 high).
  - PostgreSQL throwaway `p60_migration_check` (đã drop): `alembic upgrade head` →
    `0016_p52_exposure (head)`; `downgrade -1` → `0015_p50_learner_profile`;
    `upgrade head` → `0016_p52_exposure (head)`, exit 0.
  - PostgreSQL throwaway `p60_race_check`: `pytest -k postgres_concurrency` →
    **29 passed, 680 deselected**.
  - `.github/workflows/ci.yml` parse bằng `yaml.safe_load` → 5 job hợp lệ.
  - Test contract được kiểm chứng **có hiệu lực**: tạm đổi `lint` về `next lint` ⇒ 1
    failed; khôi phục ⇒ 11 passed.
- NOT TESTED:
  - **GitHub Actions runner thật** — không push/PR trong phiên; chưa có run log ⇒ **không
    được báo "CI green"**. Người có quyền push cần xác nhận.
  - Docker image build backend/frontend với Next 15.5.28 (chỉ `npm run build` local).
  - Coverage threshold, CodeQL/Semgrep, SBOM/license, OpenAPI diff — đề xuất P6.2/P6.9.
  - `mypy`/`pyright` backend (chưa có type baseline; bật ngay sẽ đỏ hàng loạt).
- BLOCKED: không.
- Database: **không có migration mới**. Chỉ chạy migration hiện có trên DB throwaway.
- Security: CI không đọc secrets; token `contents: read`; static scan sửa lỗi thật;
  dependency Next/postcss được nâng tới bản đã vá; không thêm endpoint/field nào.
- Regressions: 0 — 680 test cũ vẫn pass; UI/API không đổi hành vi (chỉ bỏ import/tham số
  không dùng và đổi `assert` thành raise tương đương).
- Known limitations:
  - `minimatch < 11.0.1` (moderate, **dev-only** qua `@typescript-eslint`) còn lại; gate
    `--omit=dev --audit-level=high` nên không chặn; `npm audit fix --force` sẽ đổi major
    toolchain ⇒ không tự làm.
  - Backend chưa có lint/format gate (ruff/flake8) — chưa có baseline, đề xuất P6.2.
- **Fix pass sau fresh review (Critical + Important), cùng phase:**
  - **C1 (Critical) — hoán vị `order`/`match` suy ra được từ dữ liệu công khai.** Seed cũ
    `sha256("<lessonId>:<version>:<blockIndex>")` dùng toàn thành phần public (`lessonId`
    trong URL `lsn_<uuid>`), nên dựng lại đúng hoán vị ⇒ đọc được đáp án. Đã chứng minh
    bằng script chỉ dùng public data cho cả `order` và `match`. Sửa: seed =
    `HMAC-SHA256(khoá server, msg)`, khoá từ `LESSON_SHUFFLE_SECRET` (fallback
    `JWT_SECRET`); `ENV=production` + không có khoá ⇒ **RuntimeError**, không dùng khoá
    công khai. `docker-compose.yml` chia sẻ khoá cho `backend` và `worker` (grading và
    projection phải khớp). Test: `test_shuffle_seed_is_keyed_and_not_reproducible_from_public_data`,
    `test_shuffle_seed_changes_when_server_secret_changes`,
    `test_production_without_any_secret_refuses_to_shuffle` (RED trước fix).
    **Hệ quả phải biết:** xoay khoá làm attempt đang mở bị chấm sai; mọi replica (backend/
    worker/beat) phải cùng khoá.
  - **I1 — race test p50/p52 chỉ pass nhờ thứ tự module.** Chạy một mình trên DB rỗng ⇒
    `UndefinedTableError`; nay fixture tự `create_all`. Kiểm chứng: chạy riêng từng file
    trên DB rỗng ⇒ 4 passed; stash fix ⇒ 1 failed.
  - **I2 — job race không trỏ `DATABASE_URL` sang PostgreSQL** ⇒ `SessionLocal`/
    `record_standalone` vẫn chạy SQLite; nay set cả hai ở job level.
  - **I3 — gate có thể pass giả khi mọi test skip** (`pytest` exit 0). Thêm bước guard
    kiểm tra `POSTGRES_TEST_URL` là PostgreSQL; test contract chặn `|| true` và
    `continue-on-error: true`.
  - **I4 — bước "verify revisions" chỉ in history** ⇒ nay `downgrade base → upgrade head`
    và assert đúng một head.
  - **I5 — `@eslint/eslintrc` không khai báo**, chỉ resolve nhờ npm hoist ⇒ đã thêm
    `3.3.7`.
  - Minor cùng pass: job race cài `requirements-dev.txt`; `pip-audit` đặt `PYTHONUTF8=1`
    và quét cả `requirements-dev.txt`; commit `next-env.d.ts` như Next 15.5 sinh ra.
  - Bằng chứng sau fix: `pytest -q` → **698 passed, 29 skipped**; bandit **0/0/0**;
    `pip-audit` sạch cho cả hai file requirements; race `-k postgres_concurrency` với
    cả hai biến PostgreSQL → **29 passed**; `alembic downgrade base → upgrade head` OK,
    `heads` = 1; frontend lint/typecheck/build exit 0.
- **Pass 2 (2026-11-03) — chạy lại trên Linux, đúng OS của runner:**
  - **L1 (Critical) — job `backend-tests` sẽ ĐỎ ngay lần push đầu.** Mọi số trước đó đo
    trên Windows. Chạy lại trong `python:3.13-slim` chỉ cài `requirements-dev.txt`:
    `11 failed, 685 passed` với `ModuleNotFoundError: No module named 'PIL'`
    (`tests/scan_fixtures.py:37`). Nguyên nhân: `scan_fixtures` cần Pillow để render PDF
    scan giả; Pillow chỉ nằm trong `requirements-ocr.txt` (optional, CI cố ý không cài),
    còn máy dev Windows có sẵn từ lúc thử OCR nên 11 test P4.3 xanh giả.
    Sửa: khai báo `pillow>=10.0` trong `requirements-dev.txt` (vẫn KHÔNG cài engine OCR;
    các test fail-fast `OCR_NOT_CONFIGURED` giữ nguyên ý nghĩa).
  - Thêm 1 test contract (**16 test**) `test_test_only_third_party_imports_are_declared_in_requirements`
    quét AST `backend/tests/*.py` đối chiếu `requirements*.txt`; kiểm chứng **RED thật**
    (gỡ `pillow` ⇒ 1 failed/15 passed; khôi phục ⇒ 16 passed).
  - Sửa lỗi tài liệu trong `docs/specs/25-P61-CI-PIPELINE.md`: ký tự form-feed làm hỏng
    dòng `cd ../frontend` (thành `cd ..\x0crontend`) — copy lệnh trong doc sẽ fail.
- TESTED (Linux container = OS runner, không cài gì từ máy dev):
  - `python:3.13-slim` + `pip install -r requirements-dev.txt` → `pytest -q` =
    **697 passed, 31 skipped** (sau fix; trước fix 11 failed/685 passed).
  - `node:22-slim` + `npm ci` → `lint=0`, `typecheck=0`, `build=0`,
    `npm audit --omit=dev --audit-level=high` = **0 vulnerabilities**.
  - `bandit -r app` = 0 issue; `pip_audit` cả `requirements.txt` và `requirements-dev.txt`
    = No known vulnerabilities.
  - `pytest -k postgres_concurrency` với **cả** `POSTGRES_TEST_URL` + `DATABASE_URL` trỏ
    PostgreSQL 16 trong container Linux → **29 passed, 698 deselected**.
  - Migration walk trên PostgreSQL 16 throwaway (project `p61verify`, volume riêng):
    `upgrade head` → `0016_p52_exposure`; `downgrade -1` → `0015`; `upgrade head`;
    `downgrade base`; `upgrade head`; `heads` = **1**.
  - Docker images: `docker compose build backend worker frontend` → OK.
  - E2E Docker thật (mock provider): `backend/e2e_acceptance.py` → **61/61 PASS**
    (answer key không lộ, stale version 409, progress từ attempts, cross-user 404,
    CSRF 403, token giả 401, PDF provenance, RAG/Tutor/Research flag tắt trả mã rõ).
- TESTED (Windows, sau fix): `pytest -q` → **699 passed, 29 skipped**.
- TESTED (GitHub Actions runner thật — **lần đầu tiên**):
  - Branch `feat/p6.0-ci-pipeline` push lên `origin`; run
    https://github.com/XuanHuu2906/SopiSkill/actions/runs/41583115455
    `head_sha=5658b31`, attempt 1, **conclusion = success** (~1m43s).
  - Cả 5 job xanh, kiểm qua API: `Backend tests (Python 3.13)`,
    `Alembic migrations on empty PostgreSQL`, `PostgreSQL concurrency tests`,
    `Frontend lint, typecheck, build`, `Static security and dependency audit`.
  - Các bước quan trọng đều `success`: `Run pytest`; `Upgrade head on empty database`
    → `Downgrade one revision then upgrade again` → `Walk the full revision chain down to
    base and back up` → `Verify the revision graph is linear and single-headed`; `Guard
    against a vacuous (all-skipped) race run` (guard chạy trước) → `Run
    race/idempotency tests against PostgreSQL`; `Lint`/`Typecheck`/`Build`; `Bandit`/
    `pip-audit`/`npm audit`.
  - Giới hạn bằng chứng: log chi tiết của job cần auth (`GET .../jobs/{id}/logs` → 403
    với request ẩn danh), nên số test cụ thể trên runner **không** đọc trực tiếp được ở
    đây. Kết luận dựa trên: step `Run pytest` success (pytest exit ≠ 0 khi collection
    rỗng/lỗi) + guard chống skip chạy trước bước race. Không suy ra con số 697.
- NOT TESTED (vẫn còn):
  - Image scan (Trivy/Grype), xoay khoá shuffle khi có attempt mở, multi-replica cùng
    khoá shuffle.
  - `minimatch` (moderate, dev-only) vẫn còn; gate `--omit=dev --audit-level=high` nên
    không chặn.
- PHASE GATE: **GATE-PASS cho phần CI** — P6.1 IMPLEMENTED + TESTED local (Windows **và**
  Linux) **và** GitHub Actions runner thật xanh (5/5 job, run 41583115455). Các mục
  NOT TESTED ở trên là ngoài phạm vi P6.1 (thuộc P6.5/P6.9 image scan, vận hành khoá).
- NEXT: P6.2 API security review (JWT/CSRF/issuer/audience/secret rotation, login abuse
  limit, scope checks, uploads/SSRF, redacted logs, session cache isolation).

## 2026-11-02 — P5.2 Adaptive readiness + exposure logging (flag TẮT)

- Base commit: `44a2bc9` (`feat/p5.1-bkt-research`); branch `feat/p5.2-adaptive-readiness` (chưa push)
- Scope & decisions (người dùng đã chốt):
  - **Tách P5.2a (readiness, research-only) và P5.2b (exposure logging, runtime flag TẮT).**
    Plan §18 cũ ghi P5.2 "chỉ nghiên cứu"; phần runtime đã được duyệt riêng và ghi vào
    §26 Decision log — lý do: không có exposure thì OPE vĩnh viễn không hợp lệ.
  - **Không huấn luyện model nào** (không DKT/LSTM/bandit); không thêm dependency.
  - **Reward suy offline** bằng JOIN, không có cột `reward_*`, không UPDATE bảng audit.
  - **Propensity = 1.0** vì policy deterministic; công bố `opeSupported=false`.
  - **Token HMAC server-phát** thay vì client tự tính hash (client không có khoá ⇒ không
    bịa được arm/context). Server vẫn tính lại learning-path khi POST.
  - **`arm_id NOT NULL`** để UNIQUE chặn trùng trên PostgreSQL (NULL != NULL sẽ lọt).
- IMPLEMENTED:
  - `backend/app/models/models.py` + `models/__init__.py`: `RecommendationEvent` +
    `uq_recommendation_event_context` + 2 index composite.
  - `backend/alembic/versions/0016_p52_exposure.py`: expand-only, guard `_has_table`,
    downgrade chỉ drop bảng mới.
  - `backend/app/services/recommendation_token_service.py`: `mint`/`verify` HMAC-SHA256,
    TTL, `context_hash_from_path` (bỏ title/message để đổi wording không phá token).
  - `backend/app/services/recommendation_log_service.py`: `derive_arm`,
    `record_exposure` (idempotent + SAVEPOINT), `reward_for_events` (attempt đúng version
    → review qua `review_cards` → None).
  - `backend/app/api/v1/learner.py`: GET phát `recommendationToken` (null khi tắt);
    `POST /v1/courses/{id}/recommendation-events` (503 trước khi chạm bảng, CSRF, rate
    limit, ownership 404, verify + so context/version).
  - `backend/app/schemas/schemas.py`: `recommendationToken` (additive),
    `RecommendationEventRequest/Out`.
  - `backend/app/core/config.py`: `p52_exposure_enabled=false`, `p52_token_ttl_seconds=900`.
  - `backend/evals/p52_readiness.py`: metric SQL portable + verdict `READY/BLOCKED`.
  - `.env.example`, `docker-compose.yml` (backend/worker/beat).
  - Frontend: `recordRecommendation` + effect gọi 1 lần mỗi token (`useRef` chống
    StrictMode), fire-and-forget, không đổi UI.
  - Tests mới: `test_p52_migration_contract.py` (5), `test_p52_token.py` (12),
    `test_p52_exposure_service.py` (11), `test_p52_api.py` (12), `test_p52_readiness.py` (5),
    `test_p52_postgres_concurrency.py` (1, skip khi không có URL).
- TESTED (offline, SQLite in-memory):
  - `cd backend && python -m pytest -q` → **680 passed, 29 skipped** (trước 635/28).
  - `cd frontend && npx tsc --noEmit` → 0 lỗi; `npm run build` → OK.
  - `docker compose config` → exit 0.
- TESTED (PostgreSQL throwaway, đã drop):
  - `p52_migration_check`: `upgrade head` → `0016_p52_exposure` với
    `uq_recommendation_event_context`, `ix_recommendation_events_course`,
    `ix_recommendation_events_user`, 3 FK CASCADE; `downgrade -1` → `0015`, quan hệ biến
    mất, `users` còn nguyên; `upgrade head` lại OK.
  - `p52_race_check`: 6 `record_exposure` đồng thời cùng context ⇒ **đúng 1 row**,
    không task nào ném exception (SAVEPOINT giữ transaction).
- TESTED (readiness trên DB thật, chỉ SELECT):
  - `python -m evals.p52_readiness --database-url postgresql+asyncpg://ailp:***@127.0.0.1:5433/ailp`
    → `attempts=127 users=66 maxPerUser=3 usersGe10=0 sequencesGe5=0 coursesGe2Users=0`,
    `exposures=0 policies=0 arms=0 propensitySpread=None`;
    **DKT BLOCKED**, **BANDIT BLOCKED**, `opeSupported=False`. Khớp `psql`.
- NOT TESTED:
  - **Chất lượng bandit/OPE** — không thể: propensity=1.0, 0 exposure.
  - **DKT/LSTM** — dữ liệu dưới ngưỡng.
  - Browser E2E (Playwright) cho effect gọi record.
  - Multi-replica rate limit (in-memory theo process) — thuộc P6.4.
- BLOCKED: contextual bandit/deep tracing — cần `exposures ≥ 5000`, ≥2 policy, ≥3 arm,
  **và propensity có spread** (quyết định exploration) + privacy review.
- Database: `0016_p52_exposure` (expand-only). Backup trước trên DB thật:
  `docker compose exec db pg_dump -U ailp ailp > backup_pre_p52_YYYYmmdd_HHMMSS.sql`.
- Security: client không gửi được `userId`/`courseId`/`arm`/`propensity` (extra=forbid);
  token HMAC khoá server-side, TTL 900s, sai/lệch ⇒ `recorded=false` không ghi row;
  cross-user ⇒ 404; CSRF + rate limit; cờ TẮT ⇒ 503 **trước** khi chạm bảng; log chỉ
  id/hash/reason code.
- Regressions: 0 — 635 test cũ vẫn pass; `learning_path_service` logic không đổi; field
  `recommendationToken` chỉ additive.
- Known limitations:
  - Không đếm impression (một exposure mỗi context+arm).
  - Reward review dùng rating 1..4 làm proxy, chưa hiệu chuẩn với quiz score.
  - Chưa có job tổng hợp reward; `reward_for_events` gọi thủ công.
  - `P52` phụ thuộc `P50` (POST trả 503 nếu P50 tắt), không ngầm bật.
- Review toàn branch (fresh reviewer) đã tìm và sửa trong cùng phase (680 pytest):
  - **I1** UNIQUE thiếu `lesson_content_version`: sau khi lesson regenerate, POST bị
    dedupe vào row version cũ ⇒ reward của attempt version mới không bao giờ khớp. Nay
    UNIQUE gồm version; có test `test_exposure_after_version_bump_is_not_deduped`
    (RED→GREEN) và đã kiểm lại constraint trên PostgreSQL thật.
  - **I2** `hmac.compare_digest` so hai `str` của client ⇒ chữ ký non-ASCII ném
    `TypeError` → HTTP 500. Nay decode/encode hai phía về base64 ASCII trước khi so;
    test `test_verify_rejects_non_ascii_signature_without_crashing` (RED→GREEN).
  - **I3** `policyVersion` có trong token nhưng không được kiểm khi POST ⇒ token policy
    cũ ghi nhận dưới policy mới, sai attribution. Nay so cả `policyVersion`; test
    `test_post_stale_policy_version_is_rejected` (RED→GREEN).
  - **I4** Chưa có test chứng minh cờ TẮT không chạm bảng. Nay
    `test_flag_off_never_queries_the_table` gắn listener `before_cursor_execute` và
    assert 0 statement chạm `recommendation_events`.
  - **I5** Chưa có test token arm A không ghi được arm B. Nay
    `test_token_for_other_arm_cannot_record` (RED→GREEN).
  - Dọn design doc: bỏ tham chiếu `p52_bandit_eval.py`/`token_service.py` chưa ship.
- PHASE GATE: **GATE-PARTIAL** — P5.2a và P5.2b IMPLEMENTED + TESTED (offline + PG
  migration/race); bandit/DKT **BLOCKED** theo điều kiện của plan, không phải lỗi code.
- NEXT: P6 (production hardening) hoặc tích luỹ dữ liệu rồi chạy lại readiness.

## 2026-11-02 — P5.1 Bayesian Knowledge Tracing (research-only)

- Base commit: `e4f9017` (branch `feat/p5.0-learner-profile`); branch `feat/p5.1-bkt-research` (chưa push)
- Scope & decisions (người dùng đã chốt):
  - **Research-only offline**: không route, không feature flag runtime, không migration,
    không bảng prediction, không worker shadow. API mastery **giữ** `method="rule_based"`.
  - **Dữ liệu thật chưa đủ** ⇒ mục tiêu trung thực là dựng hạ tầng đo và công bố
    `INSUFFICIENT_DATA`, không phải tuyên bố BKT tốt hơn baseline.
  - **Mục tiêu so sánh là điểm mềm** `y = score_correct/score_total` cho **cả** BKT và
    baseline (tránh so lệch mục tiêu mềm vs nhị phân); Brier = `(p-y)^2`.
  - **Baseline as-of** theo từng mốc thời gian (trọng số `0.5^(age/30d)` trên event
    trước đó cùng chuỗi), **không** gọi `compute_mastery(now=...)` ⇒ không nhìn tương lai.
  - **Chỉ attempt khớp `contentVersion`** (`score_total>0`) được dùng, đồng bộ policy P1.1/P5.0.
  - **Extractor read-only**, không `create_all` (khác `rag_eval.py`): bảng skill luôn tồn tại
    nếu tạo bảng, sẽ che mất schema cũ. Phát hiện bảng bằng
    `run_sync(inspect)` vì `inspect(AsyncEngine)` không hợp lệ.
  - **Không thêm dependency**: BKT/AUC/ECE viết pure Python (`numpy`/`sklearn` không có
    trong `requirements.txt`).
- IMPLEMENTED:
  - `backend/app/services/bkt.py`: `BktParams`, `validate`, `observe` (Bayes mềm),
    `apply_learning`, `predict_correct`, `predict_sequence` (không leakage),
    `brier`, `fit_grid` (grid cố định, deterministic).
  - `backend/evals/mastery_dataset.py`: `Sequence`, `DatasetReport`, `redact_dsn`,
    `detect_tables`, `load_sequences` (fallback skill→lesson, DB rỗng an toàn),
    `summarize`.
  - `backend/evals/bkt_eval.py`: `split_by_user`, `split_by_time`, `evaluate`
    (Brier/log loss/AUC/ECE/drift/leakage), `simulate`, `decide_gate`, CLI
    `--dataset real|simulated`, `--save`, `--json`.
  - Tests: `test_p51_bkt.py` (11), `test_p51_dataset.py` (7), `test_p51_eval.py` (17).
  - Docs: `docs/specs/23-P51-BKT.md` (mới), `docs/specs/12-ADAPTIVE-LEARNING.md`,
    `docs/SOPISKILL_MASTER_IMPLEMENTATION_PLAN.md` mục 3 + 18.
- TESTED (offline, SQLite in-memory):
  - `cd backend && python -m pytest -q` → **635 passed, 28 skipped** (trước 600/28; +35).
  - `python -m pytest tests/test_p51_bkt.py tests/test_p51_dataset.py tests/test_p51_eval.py -q`
    → **35 passed** (không cần PostgreSQL/network).
  - `git diff --stat e4f9017 -- backend/app/models backend/alembic backend/app/api
    backend/app/core/config.py backend/app/services/learner_profile_service.py
    backend/app/services/learning_path_service.py backend/requirements.txt frontend`
    → **rỗng** (chứng minh không đổi runtime/schema/dependency).
- TESTED (PostgreSQL thật, chỉ SELECT — container `db`, DB `ailp`):
  - `python -m evals.bkt_eval --dataset real --database-url postgresql+asyncpg://ailp:***@127.0.0.1:5433/ailp`
    → `users=21 sequences=21 rawAttempts=127 versionedAttempts=37 skillGranularity=False`;
    `lengthHistogram={'1': 6, '2': 14, '3': 1}`; **`INSUFFICIENT_DATA`** với lý do
    `0 chuỗi ≥5 event` và `37 event < 300`.
  - Đối chiếu `psql` cùng DB: **37** event đúng version, **21** user — khớp extractor.
  - `... --granularity lesson --database-url sqlite+aiosqlite:///./tmp_bkt_check.db`
    → DB rỗng không crash, trả 0 và `INSUFFICIENT_DATA`.
  - `python -m evals.bkt_eval --dataset simulated --seed 20261102 --save`
    → `dataSource=simulated`, 800 event, `brier bkt≈0.0228` vs `baseline≈0.0526`,
    `auc≈0.868`, `ece≈0.026`, `leakage=0`, gate `PASS`; report
    `backend/evals/reports/bkt_simulated_<ts>.json`. **Chỉ chứng minh code đúng.**
  - `... --dataset simulated --force-correct` → gate **`NOT_MET`** (baseline Brier=0,
    ECE vượt ngưỡng, AUC không xác định) ⇒ harness không tự khen.
- NOT TESTED:
  - **BKT trên dữ liệu người học thật** — bất khả thi với 0 chuỗi ≥5 event.
  - **Calibration/fairness kết luận** — slice nhỏ, không đủ n; report chỉ mô tả.
  - Chưa chạy trên schema `0015` có bảng skill thật (DB dev vẫn `0012`); nhánh skill
    chỉ được test bằng SQLite in-memory trong `test_p51_dataset.py`.
- BLOCKED: deploy BKT (gate #18) — cần ≥30 chuỗi ≥5 event và ≥300 event đúng version;
  cần quyết định sản phẩm về việc hiển thị "dự đoán" cho người học.
- Database: **N/A** — không migration, không ghi dữ liệu.
- Security: extractor chỉ SELECT; DSN in ra đã che mật khẩu; không log nội dung bài học;
  không có endpoint/route mới; không mở đường đọc chéo user (script chạy cục bộ, không serve).
- Regressions: 0 — 600 test cũ vẫn pass; không file runtime bị sửa.
- Review toàn branch (fresh reviewer) đã tìm và sửa trong cùng phase (635 pytest):
  - **C1** gate không thực thi `min_sequences` đúng nghĩa: dùng `max(10, min//3)` và chỉ
    kiểm tổng event ⇒ 30 chuỗi train dài + 10 chuỗi test 1-event vẫn có thể PASS. Nay gate
    đếm **chuỗi đủ dài riêng từng phía** (`nQualifyingTrain/Test`) + tổng ≥ `min_sequences`.
  - **C2** `driftBrier` chia theo vị trí list (thứ tự user/key), không theo thời gian, và
    `split_by_time` là dead code. Nay `chronological_drift` sắp theo timestamp trước khi chia.
  - **C3** baseline hard-code half-life 30d trong khi runtime dùng
    `MASTERY_RECENCY_HALF_LIFE_DAYS`; nay đọc setting, ghi vào report, có `--baseline-half-life-days`.
  - **C4** quảng cáo fairness slice và "báo cả hai split" nhưng chưa có code; nay thêm
    `slices` (short/long, chỉ mô tả) và ghi rõ CLI mới chạy split theo user.
  - **C5** test chống leakage quá yếu (chỉ so index 0); nay đột biến từng vị trí k và assert
    toàn bộ prefix `< k` không đổi.
  - **C6** test "mismatched model" không assert gate; nay assert `NOT_MET`.
  - **C7** `LEFT JOIN lesson_skills` nhân đôi event khi một bài gắn nhiều skill (data
    inflation) — nay `MIN(s.key)` + `GROUP BY a.id`, có test đếm event.
  - **C8** `redact_dsn` có thể lộ mật khẩu percent-encoded; nay dựng lại netloc từ thành
    phần đã parse, có test `p%40ss`.
  - **C9** tài liệu gọi simulation PASS là "chứng minh code đúng" ⇒ hạ xuống "chứng minh tự
    nhất quán của đường ống", nhấn mạnh chiều `--force-correct` mới là bằng chứng không tự khen.
- Known limitations:
  - Mục tiêu mềm (`k/5`) khác BKT nhị phân cổ điển, chọn để so cùng đại lượng với mastery.
  - 1 skill/bài (kế thừa P2.1) ⇒ chuỗi skill thực chất là chuỗi bài.
  - `skills.key` chỉ ổn định trong một course ⇒ không gộp chuỗi xuyên course.
  - `question`-level (`results`) chưa map skill nên chưa dùng trong gate.
  - Baseline trong harness là bản tái lập `compute_mastery`; nếu đổi baseline runtime
    phải cập nhật song song, nếu không so sánh sẽ sai.
- PHASE GATE: **GATE-PARTIAL** — code + test + số liệu thật đầy đủ, nhưng gate deploy
  là **BLOCKED** vì dữ liệu chưa đủ (đúng điều kiện của plan, không phải lỗi triển khai).
- NEXT: tích luỹ dữ liệu attempt (đặc biệt user có ≥5 bài cùng skill) rồi chạy lại
  `evals.bkt_eval --dataset real`; hoặc chuyển P6 (production hardening).

## 2026-11-02 — P5.0 Learner Profile, Mastery Baseline & FSRS

- Base commit: `2150b0d` (`feat/p4.3-ocr`); branch `feat/p5.0-learner-profile` (chưa push)
- Scope & decisions (người dùng đã chốt):
  - **Snapshot bền vững + thư viện `fsrs`** (không tự viết lại thuật toán), pin
    `FSRS_SCHEDULER_VERSION = "py-fsrs-6.3.2"` vào từng card/event.
  - **Review card tạo ngay ở attempt đầu tiên** (kể cả <80%) ⇒ rating `Again/Hard`
    là luồng thật (ôn bài yếu), không phải code chết.
  - **1 card/(user, lesson)**, recall theo **chủ đề bài + skill** — không lộ answer key quiz.
  - **Mastery = accuracy có trọng số thời gian** (half-life 30 ngày), ngưỡng đạt `0.7`.
    Đây là **heuristic**, KHÔNG phải xác suất đã hiệu chuẩn; API trả `method="rule_based"`.
  - **`contentVersion` đổi ⇒ không reset mastery**: mastery chỉ tính attempt đúng version
    hiện hành nên tự rơi về 0 cho tới khi có attempt mới; dữ liệu cũ giữ nguyên.
  - **Prerequisite chưa đạt ⇒ CHẶN bài mới** + trả `blockedBy` kèm lý do, và fallback
    `reviewLessonId` = bài đã học có mastery thấp nhất (tránh dead-end).
  - **Skill map theo VỊ TRÍ** `(unit.order_index, lesson.order_index)`, không theo title —
    generation ghi đè `lesson.title` bằng `content.title` của provider.
  - **`learning_steps=()`** ⇒ card vào thẳng `State.Review`, lịch theo ngày
    (đo thật với `fsrs` 6.3.2: Again 1d / Hard 1d / Good 2d / Easy 8d),
    `enable_fuzzing=False` để tái lập.
- IMPLEMENTED:
  - `backend/requirements.txt`: `fsrs>=6.3,<7` (pure Python, chỉ kéo `typing-extensions`;
    optimizer extras KHÔNG cài).
  - `backend/app/core/config.py`: `p50_enabled`, `p50_backfill_enabled`,
    `mastery_pass_threshold`, `mastery_recency_half_life_days`, `fsrs_desired_retention`.
  - `backend/app/models/models.py` + `models/__init__.py`: `Skill`, `LessonSkill`,
    `SkillMastery`, `ReviewCard`, `ReviewEvent`.
  - `backend/alembic/versions/0015_p50_learner_profile.py` (expand-only, downgrade đối xứng).
  - `backend/app/services/learner_profile_service.py`: `backfill_course_skills`,
    `skills_for_course`, `skill_for_lesson`, `compute_mastery`, `refresh_skill_mastery`,
    `course_mastery`, `backfill_all_skills`, `_as_utc`.
  - `backend/app/services/spaced_repetition_service.py`: `scheduler`, `new_card`, `review`,
    `initial_rating`, `ensure_card_for_attempt`, `grade_card`, `due_cards`, `_card_id`.
  - `backend/app/services/learning_path_service.py`: `build_learning_path`, `position_key`,
    reason codes `NEXT_IN_SEQUENCE`/`PREREQUISITES_MET`/`PREREQUISITE_NOT_MET`/
    `FALLBACK_REVIEW_WEAKEST`.
  - `backend/app/services/lesson_service.py`: `submit_attempt` trả 3-tuple, cập nhật mastery
    + tạo card trong **cùng transaction** khi `P50_ENABLED`.
  - `backend/app/api/v1/learner.py` + `main.py`: 4 endpoint, 503 `P50_NOT_ENABLED` khi tắt.
  - `backend/app/worker/generation.py`: backfill skill sau generation (lỗi không làm job fail).
  - `backend/app/worker/reconcile.py` + `celery_app.py`: task `reconcile_skills` trên beat,
    chỉ chạy khi `P50_BACKFILL_ENABLED`.
  - Frontend: `lib/api.ts` (5 hàm + types), khối "Học tiếp"/"Ôn tập"/"Mức nắm kỹ năng" ở
    `/course/[courseId]`, trang mới `/review` (hàng đợi, reveal, 4 mức rating, một
    `clientReviewId` mỗi lần chấm), thông báo "Đã thêm vào lịch ôn tập" ở lesson.
  - `backend/e2e_acceptance.py`: check `8e`/`8f`/`8g` (503 khi tắt; mastery rule-based;
    learning-path có lý do; review grade idempotent).
  - Docs: `docs/specs/22-P50-LEARNER-PROFILE.md`, plan
    `docs/superpowers/plans/2026-11-02-p50-learner-profile.md`, `database-design.md`,
    `migration-runbook.md`, `.env.example`, `docker-compose.yml` (3 service).
- TESTED (offline, SQLite in-memory):
  - `cd backend && python -m pytest -q` → **597 passed, 25 skipped** (trước 540/25; +57).
    Mới: `test_p50_config.py` (2), `test_p50_migration_contract.py` (5), `test_p50_skills.py` (6),
    `test_p50_mastery.py` (11), `test_p50_fsrs.py` (16), `test_p50_learning_path.py` (5),
    `test_p50_api.py` (9), `test_p50_generation_hook.py` (3).
  - Phủ: FSRS interval chính xác cho 4 rating; ép UTC cho datetime naive; card tạo ở attempt
    đầu (kể cả `score_total=0`); idempotency theo `clientReviewId`; cross-user ⇒ 404;
    mastery deterministic + không tăng khi nộp lại cùng version; version mới ⇒ không còn
    attempt hợp lệ (row cũ giữ nguyên); backfill theo vị trí khi title khác; slug trùng ⇒
    hậu tố deterministic; backfill không xoá mastery; prerequisite chưa đạt ⇒ chặn + fallback;
    cờ tắt ⇒ 503; CSRF 403; rating ngoài 1..4 ⇒ 422.
  - `cd frontend && npx tsc --noEmit` → 0 lỗi; `npm run build` → OK (11 route, thêm `/review`).
  - `docker compose config` → OK (biến P50 có ở backend/worker/beat).
- TESTED (PostgreSQL throwaway `p50_migration_check`, đã `DROP DATABASE`):
  - `alembic upgrade head` → `0015_p50_learner_profile (head)`; `skills` có
    `uq_skill_course_key` + FK CASCADE; `review_cards` có `uq_review_card_user_lesson`,
    `ix_review_cards_user_due`, FK `lesson_attempts ON DELETE SET NULL`;
    `review_events` có `uq_review_event_client_id` + 2 index composite.
  - `downgrade -1` → `0014_p43_ocr`; 5 bảng biến mất, `users`/`lessons` **còn 1/1**;
    `upgrade head` lại thành công, row legacy đọc được.
- TESTED (PostgreSQL throwaway `p50_race_check`, đã drop):
  - `POSTGRES_TEST_URL=…/p50_race_check python -m pytest tests/test_p50_postgres_concurrency.py -q`
    → **3 passed** (tạo card đồng thời, grade đồng thời, cross-user grade).
  - Full suite sau khi thêm file này: **600 passed, 28 skipped** (25 skip cũ + 3 skip khi
    không có `POSTGRES_TEST_URL`).
- NOT TESTED:
  - **E2E Docker full stack** với `P50_ENABLED=true` — chưa chạy `e2e_acceptance.py` trong
    phiên này (stack chỉ bật container `db`); các check `8e/8f/8g` mới chỉ được review tĩnh.
  - ~~Race PostgreSQL cho review grade/`ensure_card_for_attempt`~~ — **đã chạy** (xem mục
    TESTED PostgreSQL bên dưới); vẫn chưa chạy E2E Docker có worker thật.
  - **Chất lượng sư phạm thật** của mastery/ngưỡng 0.7: chưa có dữ liệu học thật để hiệu
    chuẩn; các ngưỡng là PROPOSAL.
  - Browser E2E (Playwright) cho `/review`.
  - `fsrs` optimizer / cá nhân hoá tham số (cố ý không dùng).
- BLOCKED: không blocked code. Cần quyết định vận hành: có bật `P50_ENABLED=true` ở production
  ngay không (thay đổi UX + ghi dữ liệu mới), và có chạy `P50_BACKFILL_ENABLED` một lần cho
  course cũ hay để course mới tự sinh skill.
- Database: `0015_p50_learner_profile` (expand-only). Backup trước trên DB thật:
  `docker compose exec db pg_dump -U ailp ailp > backup_pre_p50_YYYYmmdd_HHMMSS.sql`.
- Security: ownership ở SQL (course/card ⇒ 404); mastery tính từ attempt đã lưu, không nhận
  score từ client; rating client chỉ là input FSRS, không ảnh hưởng XP/điểm; CSRF + rate limit
  120/60s cho grade; `stability/difficulty` **không** trả ra API người học; log chỉ id + interval.
- Regressions: 0 — 540 test cũ vẫn pass; `submit_attempt` chỉ đổi tuple khi `P50_ENABLED`,
  contract HTTP thêm field additive `reviewCardCreated` (mặc định false).
- Known limitations:
  - Mastery không phân biệt độ khó câu hỏi, không hiệu chuẩn xác suất, chưa tính
    `duration_ms`.
  - `review_cards` 1 card/lesson: không ôn theo từng block/câu sai.
  - Chưa có notify/push/email nhắc ôn; due date hiển thị theo giờ máy người dùng.
  - `fsrs` chạy in-process; chưa có job dọn card/event cũ.
- Review toàn branch (fresh reviewer) đã tìm và sửa trong cùng phase (600 pytest):
  - **C1** `ensure_card_for_attempt` rollback toàn session khi race ⇒ mất attempt: đổi sang
    SAVEPOINT (`db.begin_nested()`), lỗi P5.0 không còn phá transaction attempt.
  - **C2** slug trùng làm mất skill đầu + map sai lesson: `_dedupe_keys` trả list song song
    theo vị trí, map skill↔lesson theo **index** (không tra title).
  - **I1** đổi `contentVersion` không reset mastery: giờ khi không còn attempt đúng version
    hiện hành, snapshot mastery được ghi `mastery_score=0, attempts=0` (attempt cũ giữ nguyên).
  - **I2** `reviewDueCount` bị chặn bởi `limit`: thêm `COUNT(*)` không phụ thuộc page size.
  - **I3** grade đồng thời mất review: `SELECT ... FOR UPDATE` trên `review_cards`.
  - **I4** test race PostgreSQL P1.1 bị hỏng do `submit_attempt` đổi thành 3-tuple: đã sửa.
  - **I5** test "lesson không skill" chưa thực sự bật cờ: đã bật cờ và assert card `skill_id=None`.
  - **I6** thiếu `skillTitle` trong due reviews: đã thêm (schema + service).
  - **I7** `fsrs>=6.3,<7` có thể lệch với `scheduler_version`: **pin `fsrs==6.3.2`**.
  - **I8** backfill sau generation đọc proposal mới nhất thay vì version job đã pin: truyền
    `proposal_version=job.proposal_version`.
  - Thêm `tests/test_p50_postgres_concurrency.py` và chạy thật trên PostgreSQL throwaway
    (`p50_race_check`, đã drop): 6 task tạo card đồng thời ⇒ **đúng 1 card**, mọi task không
    ném exception (SAVEPOINT giữ attempt), attempt còn 1 row; 4 grade đồng thời khác
    `clientReviewId` ⇒ 5 event, không lost update; cross-user ⇒ `CardNotFoundError`.
- PHASE GATE: **GATE-PARTIAL** — code + offline tests + migration PostgreSQL thật đầy đủ; E2E
  Docker và race PostgreSQL (bao gồm race grade mới) còn NOT TESTED (ghi rõ, không tuyên bố PASS).
- NEXT: chạy E2E Docker với `P50_ENABLED=true` (cần approve), hoặc P6 (production hardening)
  nếu ưu tiên release.

## 2026-11-01 — P4.3 OCR cho PDF scan (opt-in, engine pretrained)

- Base commit: `e3cb783` (`feat/p4.3-ocr`, working tree)
- New commit/branch: branch `feat/p4.3-ocr` — **NOT COMMITTED**
- Scope & decisions:
  - **Mặc định TẮT** (`OCR_ENABLED=false`): hành vi P4.0/P4.2 giữ nguyên; PDF scan vẫn `no_text`.
    Bật cờ mà engine chưa cài/`OCR_MODEL_VERSION` trống ⇒ upload **422 `OCR_NOT_CONFIGURED`**,
    không ghi file, không âm thầm quay về text-only.
  - **Pretrained only**: `rapidocr` (ONNX PP-OCR, CNN det + CNN rec, chạy cục bộ). Không
    train/fine-tune, không gửi tài liệu ra API ngoài. So sánh v6-small/v6-medium (kết quả giống
    nhau), PP-OCRv4/v5 (không hỗ trợ `vi`).
  - **Chỉ OCR trang THIẾU text**; trang native không bị đọc lại ⇒ tài liệu hỗn hợp có
    `textSource=mixed`, chunk native giữ `ocrConfidence=NULL` (không bịa điểm tin cậy).
  - **Provenance**: chunk OCR mang `textSource=ocr`, `ocrConfidence` (điểm engine, **không** phải
    xác suất đúng đã hiệu chuẩn) và `ocrBbox=[x0,y0,x1,y1]` chuẩn hoá theo trang; offset vẫn cắt
    đúng substring text trang.
  - **Bật OCR đổi `pipelineVersion`** (`p4.0-v1+ocr-rapidocr-<ver>`, web: `p4.2-v1+…`) ⇒ document
    cũ (`no_text`) không bị ghi đè, citation cũ giữ đúng dữ liệu đã sinh ra nó.
  - **Fail-closed**: trần `OCR_MAX_PAGES` kiểm TRƯỚC khi chạy engine; `OCR_TIMEOUT`/`OCR_FAILED`
    retryable → `failed`; OCR không đọc được chữ → `no_text` + `OCR_NO_TEXT`.
- IMPLEMENTED:
  - `backend/app/services/ocr.py` (mới): `OcrLine{text,confidence,bbox}`, `OcrPage`, `OcrError`,
    `engine_available`, `configured`, `ocr_pdf_pages` (render pypdfium2 → engine ONNX), cache
    engine có lock, `reset_engine`.
  - `backend/app/services/ingest.py`: `LineSpan`, `ExtractedPage.text_source/line_spans`,
    `ChunkDraft.text_source/ocr_confidence/ocr_bbox`, `pages_without_text`, `build_ocr_pages`,
    `apply_ocr`/`apply_ocr_pages`, `extract_document`, `pipeline_version_for`/`ocr_pipeline_version`,
    `_annotate_provenance`, `finish_ready`/`finish_no_text(code=…)`.
  - `backend/app/worker/ingest.py`: PDF upload và arXiv/PDF fetched dùng chung `extract_document`.
  - `backend/app/services/web_ingest.py`: `pipeline_version_for` cho web/arXiv.
  - `backend/app/services/retrieval_service.py`: `RetrievedChunk.text_source/ocr_confidence`.
  - `backend/app/services/citation_service.py`: citation/pointer có `textSource`, `ocrConfidence`.
  - `backend/app/models/models.py`, `alembic/versions/0014_p43_ocr.py` (expand-only): document
    `text_source|ocr_pages|ocr_engine|ocr_version`; chunk `text_source|ocr_confidence|ocr_bbox`.
  - `backend/app/core/config.py`: 8 cấu hình `OCR_*` + `ocr_configured`.
  - `backend/app/schemas/schemas.py`, `backend/app/api/v1/sources.py`: `textSource/ocrPages/
    ocrEngine/ocrVersion` trong document; `ocrEnabled/ocrConfigured/ocrEngine/ocrVersion/
    ocrMaxPages/ocrDpi` trong ingest-config; `textSource/ocrConfidence/ocrBbox` trong search.
  - `frontend/src/lib/api.ts`, `frontend/src/app/sources/page.tsx`: badge OCR/mixed, notice khi
    OCR tắt, thông điệp trung thực khi `OCR_NO_TEXT`.
  - `backend/requirements-ocr.txt` (mới), `backend/Dockerfile` (`ARG INSTALL_OCR=false`),
    `.env.example`, `docker-compose.yml`, `docs/specs/21-P43-OCR.md` (mới), `docs/specs/
    11-SOURCES-AND-RAG.md`, `docs/SOPISKILL_MASTER_IMPLEMENTATION_PLAN.md`.
  - `backend/evals/ocr_eval.py` (mới): CER/WER/confidence/latency trên corpus synthetic EN+VI.
  - `backend/tests/scan_fixtures.py`, `backend/tests/test_p43_ocr.py` (O01–O15 + web/upload
    pipeline), `backend/tests/test_p43_migration_contract.py`.
- TESTED (đã chạy trong phiên này):
  - `cd backend && python -m pytest -q` → **534 passed, 25 skipped, 16 warnings** (exit 0). Suite
    gồm 16 test P4.3 + 7 test migration contract; test O15 chạy **engine rapidocr thật** trên PDF
    scan tự sinh.
  - `python -m evals.ocr_eval --lang vi` → 8 case: **CER avg 0.0470** (EN 0.000 / **VI 0.0939**),
    **WER avg 0.2068**, mean confidence 0.9913, detectedPageRate 1.000, **~2770 ms/trang @200 DPI**.
    Model **rơi dấu tiếng Việt** ("Cấu trúc" → "Cu trúc"); thử v6-medium/v4/v5 không cải thiện.
  - `python -m evals.ocr_eval --lang en --language vi` → CER 0.0939, WER 0.4137 (xác nhận lỗi do
    model/ngôn ngữ, không do tham số eval).
  - Migration trên **PostgreSQL tạm** `p43_mig_check` (container `reverseengineer-db-1`, port 5433):
    `alembic upgrade head` → `current` = `0014_p43_ocr` → `downgrade -1` (6 cột biến mất, bảng còn)
    → `upgrade head` → `0014_p43_ocr`. DB tạm đã `DROP DATABASE` sau kiểm tra; **không đụng DB
    chính**.
  - `docker compose config` OK; `docker compose build backend` OK (image mặc định **không** có OCR
    deps ⇒ fail-fast giữ nguyên).
  - `cd frontend && npx tsc --noEmit` OK; `npm run build` OK (10 route).
  - `git diff --check` sạch.
- NOT TESTED:
  - OCR trên **corpus scan thật** (mờ/nghiêng/bảng/công thức/chữ viết tay). Corpus hiện tại là
    synthetic dựng bằng font hệ thống ⇒ không suy rộng CER.
  - Layout-aware parser cho bảng/công thức (chưa làm; chỉ dòng text).
  - E2E Docker full stack với `OCR_ENABLED=true` (image chưa cài `requirements-ocr.txt`).
  - `e2e_acceptance.py` chưa chạy lại trong phiên này (stack Docker không được bật).
- BLOCKED: không. **Quyết định cần người dùng**: có chấp nhận chất lượng tiếng Việt hiện tại
  (mất dấu) cho bật OCR production hay không, và có cho phép cài OCR deps vào image production.
- Database: `0014_p43_ocr` (expand-only, downgrade chỉ drop 6 cột mới). Không backfill document cũ
  (`text_source=NULL` ⇒ tầng đọc coi là `native`).
- Security: không tin client (magic/size/page); text OCR là **untrusted** (vẫn qua `wrap_untrusted`
  khi vào prompt); engine chạy cục bộ, không request outbound; log không chứa nội dung tài liệu;
  cross-user vẫn 404 (O10); config API không lộ credential.
- Regressions: 0 — 518 test cũ vẫn pass, P4.0/P4.2 giữ nguyên hành vi khi OCR tắt.
- Known limitations: xem `docs/specs/21-P43-OCR.md` mục 5.
- PHASE GATE: **PASS (opt-in)** — kèm giới hạn tiếng Việt + corpus synthetic đã công bố.
- NEXT: quyết định bật OCR production (cần corpus thật + chấp nhận sai dấu), hoặc chuyển P5.0/P6.

## 2026-11-01 — P4.2 Web/arXiv Sources (offline + SSRF guard đầy đủ)

- Base commit: `bc78efe` (`main`, working tree)
- New commit/branch: **NOT COMMITTED** (working tree)
- Scope & decisions:
  - **Outbound mặc định TẮT**: `WEB_INGEST_ENABLED=false` + `WEB_INGEST_ALLOWED_HOSTS` rỗng ⇒
    fail-closed; không có request nào ra ngoài cho tới khi người vận hành bật **và** khai host.
  - **Chống SSRF hai lớp**: (a) resolve DNS trước và yêu cầu MỌI IP `is_global` (chặn private,
    loopback, link-local, metadata, CGNAT, multicast, IPv4-mapped); (b) `PinnedNetworkBackend`
    resolve lại **ngay trong `connect_tcp`** và chỉ mở socket tới IP đã kiểm ⇒ chặn DNS
    rebinding. Mỗi hop redirect chạy lại toàn bộ cổng.
  - **Quyền sử dụng bắt buộc**: `userConfirmedRights=true` (schema 422 nếu thiếu/sai) và lưu
    `source_documents.rights_confirmed_at`. Fetch thành công **không** nâng `verification_status`.
  - **arXiv chỉ nhận ID**; host dựng từ config **và** phải nằm trong allowlist; Atom parse bằng
    `defusedxml`; PDF phải có magic `%PDF-`.
  - **Không đổi stack**: `httpx` + network backend của httpcore; HTML parser là stdlib
    `html.parser`; **không** render HTML nguồn ra browser.
- IMPLEMENTED:
  - `backend/app/core/config.py`: 15 cấu hình `WEB_*`/`ARXIV_*` + `web_allowed_hosts`,
    `web_ingest_active`.
  - `backend/app/services/url_fetcher.py`: `parse_http_url`, `host_allowed`, `ip_is_public`,
    `resolve_host_ips`, `check_ips_public`, `validate_url`, `validate_url_resolved`,
    `PinnedNetworkBackend`, `build_pinned_transport`, robots parser/cache (`_parse_robots`,
    `robots_allows`, `ensure_robots_allowed`), `fetch_resource` (redirect thủ công, trần
    byte/redirect/time, MIME sniffing, mã lỗi ổn định), `WebFetchError`.
  - `backend/app/services/html_extract.py`: `sanitize_extract` (bỏ script/style/iframe/nav/footer/
    form; breadcrumb heading → `section_anchor`; trần ký tự), `HtmlSection`, `section_for_offset`.
  - `backend/app/services/arxiv_service.py`: `normalize_arxiv_id` (new/old style + `vN`),
    `split_version`, `parse_atom` (defusedxml), `fetch_metadata`/`fetch_pdf`,
    `_ensure_hosts_allowed`.
  - `backend/app/services/web_ingest.py`: `register_web_document` (idempotent theo
    `(source, content_hash, web_pipeline_version)`, lưu blob private storage, audit rights, điền
    metadata `Source` chỉ khi trống), `parse_web_extraction`, `chunk_web_extraction` (không
    overlap, offset tuyệt đối, phủ kín text).
  - `backend/app/models/models.py`: `SourceDocumentOrigin`; `source_documents.origin|origin_url|
    origin_meta|rights_confirmed_at`; index `(source_id, origin_url)`.
  - `backend/alembic/versions/0013_p42_web_ingest.py`: expand-only (4 cột + enum + index);
    downgrade chỉ xóa phần thêm.
  - `backend/app/worker/ingest.py`: `_ingest_fetched` — web chunk theo section, arXiv dùng pipeline
    PDF P4.0; dùng chung `finish_ready` + `embed_after_ingest` ⇒ RAG P4.1 chạy không cần sửa.
  - `backend/app/api/v1/sources.py`: `POST /v1/sources/{id}/web-document` (CSRF, rate limit
    5/60s, ownership, rights bắt buộc, map mã lỗi → HTTP 4xx/5xx); ingest-config trả trạng thái
    web/arXiv.
  - `backend/app/schemas/schemas.py`: `WebDocumentRequest` (model_validator: đúng một locator +
    rights), `SourceDocumentOut.origin|originUrl|rightsConfirmed`, ingest-config `web*/arxiv*`,
    `TutorCitationOut.sourceUrl`, `RagChunkOut.sourceUrl`.
  - `backend/app/services/retrieval_service.py` + `citation_service.py`: `RetrievedChunk.source_url`
    lấy từ `SourceDocument.origin_url`; citation trả `sourceUrl` (None với PDF upload).
  - Frontend `frontend/src/lib/api.ts` + `/sources`: form ingest URL/arXiv với checkbox quyền sử
    dụng bắt buộc; badge origin + link nguồn thật; ingest-config mới.
  - `backend/requirements.txt`: `defusedxml>=0.7`.
  - Docs: `docs/specs/11-SOURCES-AND-RAG.md` §7 (viết lại), `database-design.md`,
    `migration-runbook.md` (mục P4.2), master plan (P4.2 DONE + 3 decision log), `.env.example`,
    `docker-compose.yml` (backend/worker/beat).
- TESTED (offline, SQLite):
  - `cd backend && python -m pytest -q` → **507 passed, 24 skipped** (426 → 507, +81).
    Mới: `tests/test_p42_web_ingest.py` (74), `tests/test_p42_migration_contract.py` (7).
  - Phủ: allowlist exact/subdomain (không khớp `evil-example.com`); 12 dạng IP bị chặn; một IP xấu
    chặn cả host; DNS rebinding bị chặn ở `connect_tcp` trước khi mở socket; redirect sang host lạ
    (403) / IP nội bộ (403) / quá trần; MIME lạ; HTML giả nhị phân; vượt byte qua `content-length`
    và qua stream; 429 retryable; robots deny + robots 5xx ⇒ từ chối; robots longest-match; HTML
    độc hại (script/style/nav/footer bị bỏ, text còn); chunk không overlap và phủ kín text;
    rights thiếu ⇒ 422 **và không tạo document**; CSRF thiếu ⇒ 403; cờ tắt ⇒ 503; host ngoài
    allowlist ⇒ 403; cross-user ⇒ 404 (ingest + xóa); public source ⇒ 404; idempotent fetch trả
    cùng document; arXiv ID valid/invalid/old-style/entity-expansion/not-found/PDF-magic; arXiv
    host ngoài allowlist ⇒ 503; citation mang `sourceUrl`; PDF upload không có `sourceUrl`.
- TESTED (PostgreSQL throwaway `p42_migration_check`, đã drop):
  - `alembic upgrade head` → `0013_p42_web_ingest (head)`; `\d source_documents` có 4 cột + enum 3
    value + `ix_source_documents_origin_url btree (source_id, origin_url)`.
  - `alembic downgrade -1` → `0012_p41_rag`: 4 cột + enum + index biến mất, bảng giữ nguyên;
    insert legacy-row ở 0012 rồi `upgrade head` lại ⇒ row cũ `origin='upload'`, `origin_url=NULL`,
    `rights_confirmed_at=NULL` (không bịa dữ liệu).
- TESTED (PostgreSQL throwaway `p42_race_check`, đã drop):
  - `POSTGRES_TEST_URL=…/p42_race_check python -m pytest tests/test_p42_postgres_concurrency.py -q`
    → **1 passed**: 10 lần fetch đồng thời cùng nội dung ⇒ **đúng 1 document** (UNIQUE
    `source_id,content_hash,pipeline_version`), `origin=web` + rights audit; worker ingest ra chunk
    `ready` khớp offset text; ingest lại không nhân bản chunk.
- TESTED (frontend): `npx tsc --noEmit` → 0 lỗi; `npm run build` → OK (`/sources` 5.51 kB).
- TESTED (compose): `docker compose config` → OK (biến `WEB_*` có ở backend/worker/beat).
- TESTED (mạng THẬT, `python scripts/p42_real_e2e.py`, SQLite throwaway, 2026-11-01):
  - **33/33 checks passed.** `example.com` ingest → `ready`, `origin=web`, `chunkCount=1`,
    `rightsConfirmed=true`, `originUrl` đúng, fetch lại idempotent (cùng document id).
  - **arXiv thật `1706.03762`** (Attention Is All You Need): metadata từ trang `/abs` (robots
    cho phép `Allow: /abs`), PDF 2.2 MB, **15 trang, 45 chunk**, `origin=arxiv`,
    `originUrl=https://arxiv.org/abs/1706.03762`, `publisher=arXiv`; `verificationStatus`
    vẫn `unverified` (fetch thành công không đồng nghĩa đã xác thực).
  - Retrieval thật trên chunk arXiv trả 5 item, **mọi item có `sourceUrl`**;
    `verify_answer_citations` trả 2 citation với `sourceUrl` thật và
    `evidenceSupported=false`.
  - Cross-user ingest/xóa ⇒ 404; SSRF chặn thật: `http://169.254.169.254` ⇒ 422
    `WEB_HTTPS_REQUIRED`, `https://169.254.169.254` ⇒ 403 `WEB_HOST_NOT_ALLOWED`,
    `http://127.0.0.1:8000` ⇒ 422, `https://evil.invalid` ⇒ 403.
  - Phát hiện trong lúc chạy: robots của `export.arxiv.org` là `Disallow: /` ⇒ **Atom API mặc
    định bị chặn**. Đã đổi mặc định sang trang `/abs` (Highwire `citation_*`), Atom chỉ bật khi
    đặt `ARXIV_METADATA_SOURCE=atom`. Ghi lại để không ai tưởng API là mặc định.
- NOT TESTED:
  - E2E Docker đầy đủ (backend/worker/frontend) cho P4.2 — container đang stopped (đã chạy
    pytest offline + PostgreSQL race + E2E mạng thật in-process thay thế).
  - robots.txt wildcard `*`/`$`, `Crawl-delay` (chỉ hỗ trợ path-prefix).
  - Trang render bằng JavaScript (SPA): chỉ trích HTML server trả về; không có text ⇒
    `WEB_NO_EXTRACTABLE_TEXT`.
  - Trang render bằng JavaScript (SPA): chỉ trích HTML server trả về; không có text ⇒
    `WEB_NO_EXTRACTABLE_TEXT`.
  - Malware scanning file tải về; citation precision/groundedness ngoài phạm vi (P4.1 eval mở rộng).
- BLOCKED: không blocked code. Cần quyết định vận hành nếu bật ở production: allowlist thật
  (site nào được phép), chính sách robots/licensing, và host ổn định nếu muốn đưa fetch mạng thật
  vào CI (test suite hiện hoàn toàn offline).
- Database: `0013_p42_web_ingest` (expand-only). Backup trước trên DB thật:
  `docker compose exec db pg_dump -U ailp ailp > backup_pre_p42_YYYYmmdd_HHMMSS.sql`.
- Security: outbound fail-closed (allowlist rỗng = deny); IP global-only ở cả validate/connect;
  redirect validate lại từng hop; TLS SNI giữ hostname gốc; `trust_env=False` (không dùng proxy
  env); arXiv host phải nằm trong allowlist; XML parse an toàn; rights audit server-side;
  ownership 404 cross-user; public source không ingest/xóa được; log chỉ id/host/mã lỗi (không URL
  đầy đủ, không nội dung); CSRF + rate limit 5/60s; trần byte/time/redirect.
- Regressions: 0. pytest 426 → **507 passed**; frontend build OK.
- Known limitations:
  - robots.txt chỉ hiểu luật path-prefix; chưa hỗ trợ wildcard `*`/`$` hay `Crawl-delay`.
  - Chưa cache nội dung theo TTL (fetch lại vẫn gọi mạng; chỉ idempotent ở DB).
  - HTML extract là heuristic (không readability scoring); trang nhiều chrome vẫn có thể lẫn text.
  - `origin_meta` lưu metadata HTTP/arXiv — KHÔNG phải bằng chứng nội dung đúng.
- PHASE GATE: **PASS (offline + guard)** — acceptance SSRF/ownership/citation source thực đạt
  bằng test đã chạy; hạng mục "fetch mạng thật" để **NOT TESTED**, không tuyên bố PASS.
- NEXT: P4.3 (OCR, cần corpus scan thật) hoặc P5.0 (Learner Profile/FSRS) tuỳ ưu tiên; trước P4.3
  cần mẫu PDF scan có phép để đánh giá CER/WER.

## 2026-10-31 — P4.1 Hybrid RAG + verified citations (offline baseline)

- Base commit: `9f5b5bf` (`main`, working tree — tiếp nối P4.0 chưa commit)
- New commit/branch: **NOT COMMITTED** (working tree)
- Quyết định (người dùng phê duyệt): **phương án A — offline-first**
  - Embedding mặc định `hashing` (deterministic, không network, không tải model). Đây là baseline
    lexical/subword, **KHÔNG** phải semantic embedding của Transformer.
  - Adapter `openai_compatible` thêm nhưng **mặc định TẮT**; thiếu base URL/key/model/dimension ⇒
    `EMBEDDING_NOT_CONFIGURED`, **không fallback** sang hashing.
  - **Không đổi Docker image**, **không pgvector** ở phase này; vector lưu JSON + cosine exact có trần.
  - Đổi sang pgvector khi benchmark chứng minh cần — xem số đo bên dưới.
- IMPLEMENTED:
  - `backend/app/services/embedding_service.py`: `EmbeddingSpec(provider, model, dimension, version)`,
    `HashingEmbeddingProvider`, `OpenAICompatibleEmbeddingProvider`, `active_spec`,
    `get_embedding_provider` (fail-fast), `hashing_embed` (token + char n-gram + fold dấu, signed hash,
    L2), `cosine_similarity`, `chunks_missing_embedding`/`embed_chunks` (upsert idempotent),
    `embedding_coverage`.
  - `backend/app/services/retrieval_service.py`: scope SQL (course + owner/public + document ready),
    lexical (`to_tsvector('simple')`/`ts_rank_cd` trên PostgreSQL; token-overlap trên SQLite), vector
    cosine đúng spec, `rrf_fuse`, `RetrievedChunk`/`RetrievalResult`, `build_context_section_with_ids`
    (allowlist khớp đúng đoạn đưa vào prompt), `insufficient_evidence`.
  - `backend/app/services/rag_service.py`: `rag_active`, `retrieve_for_question`,
    `build_system_with_rag`, `verify_answer` (verified/unverified/rejected), `embed_after_ingest`,
    `coverage_notice`, `build_tool_read_source_section`, `lesson_query`.
  - `backend/app/services/citation_service.py`: `extract_citation_ids`, `verify_answer_citations`
    (chỉ id trong allowlist của request ⇒ `locator_verified`, `evidenceSupported` luôn False),
    `unverified_source_pointers`.
  - `backend/app/services/tutor_tools.py`: `read_source` **bật thật** qua `execute_async` +
    `SourceReader` callback; `ReadSourceArgs.query`; args summary không ghi câu hỏi người học.
  - `backend/app/api/v1/tutor.py`: retrieval trước khi build prompt; frame SSE `citations`;
    lưu citation vào message; `_make_source_reader` mở session riêng, scope theo course/user.
  - `backend/app/api/v1/sources.py`: `POST /v1/courses/{id}/sources/search` (CSRF, rate limit,
    `sourceIds` chỉ thu hẹp trong nguồn đã liên kết); ingest-config trả trạng thái embedding/RAG thật.
  - `backend/app/worker/ingest.py`: embed ngay sau ingest (best-effort) + `backfill_embeddings` +
    task `reconcile_embeddings` trên beat.
  - `backend/alembic/versions/0012_p41_rag.py`: `source_chunk_embeddings` (UNIQUE spec, FK CASCADE,
    index), `tutor_messages.citations` (jsonb nullable), index `source_chunks(text_hash)`,
    GIN `to_tsvector('simple', text)` (chỉ PostgreSQL).
  - Frontend: `TutorPanel` hiển thị citation đã verify + nguồn đã truy xuất nhưng **chưa dẫn**
    (style khác, `evidenceSupported=false`); `/sources` hiển thị trạng thái RAG/embedding thật.
  - `backend/evals/rag_dataset.py` (4 tài liệu VI+EN, 16 query có ground truth page; 2 abstain),
    `backend/evals/rag_eval.py`, `backend/evals/rag_benchmark.py`.
  - `docs/specs/20-P41-HYBRID-RAG.md` (quyết định + giới hạn), cập nhật `11-SOURCES-AND-RAG.md`,
    `database-design.md`, `migration-runbook.md`, master plan.
- TESTED (offline, SQLite):
  - `python -m pytest -q` → **426 passed, 24 skipped**. Mới: `test_p41_rag.py` (23),
    `test_p41_tutor_rag.py` (8), `test_p41_migration_contract.py` (9),
    `test_p41_postgres_concurrency.py` (4, skip khi không có URL).
  - Phủ: embedding deterministic/L2/fold dấu; đổi version ⇒ vector cũ không được tái dùng; prompt không còn nói "chưa có nguồn" khi RAG cấp ngữ cảnh thật; provider
    thật thiếu config fail-fast (không fallback); lexical VI có dấu; vector khớp câu không dấu; RRF xếp
    chunk trúng cả hai ranker lên đầu; cross-user/unlinked/non-ready bị loại; query yếu ⇒
    `insufficientEvidence`; citation bịa bị loại; `evidenceSupported=False`; allowlist khớp đúng prompt
    (test hồi quy); SSE frame `citations`; `read_source` ok / no-evidence / unavailable khi RAG tắt;
    thread detail có citation sau reload; API search CSRF/503/scope.
  - `npm run build` → OK; `npx tsc --noEmit` → 0 lỗi.
- TESTED (PostgreSQL throwaway `p41_race_check`, đã drop):
  - `POSTGRES_TEST_URL=…/p41_race_check python -m pytest tests/test_p41_postgres_concurrency.py -q`
    → **4 passed**: FTS `simple` khớp tiếng Việt có dấu; ownership filter ở SQL (link nguồn A vào
    course B vẫn không lộ); 8 worker upsert đồng thời ⇒ đúng 1 row/chunk; vector stale
    (`text_hash` cũ) bị loại.
- TESTED (migration PostgreSQL throwaway `p41_migration_check`, đã drop):
  - `upgrade 0011` → seed user+source → `upgrade head` → `0012_p41_rag (head)`;
    `source_chunk_embeddings` 11 cột, UNIQUE spec, 2 FK CASCADE; GIN `ix_source_chunks_fts_simple`;
    `tutor_messages.citations` jsonb nullable.
  - `downgrade 0011` → GIN index + bảng embeddings + cột biến mất, `users`/`sources` còn **1/1**;
    `upgrade head` lại thành công.
- TESTED (Docker full stack, mock provider, worker Celery thật):
  - Flag mặc định (RAG/Tutor tắt): `E2E_BASE=http://127.0.0.1:8001 python backend/e2e_acceptance.py`
    → **60/60 PASS** (thêm 11p kiểm 503 `RAG_NOT_ENABLED`).
  - Bật `RAG_ENABLED=true TUTOR_ENABLED=true TUTOR_TOOLS_ENABLED=true` → **72/72 PASS**
    (11p provenance đầy đủ, 11q abstain, 12x tutor + tool + stop + quota).
  - Kiểm thủ công qua HTTP thật: upload PDF 2 trang → `ready`, link course, hỏi tutor ⇒ nhận frame
    `citations` với `pageNumber=1`, `sectionAnchor="Chapter 1: Loops"`, `textHash`,
    `validationStatus=locator_verified`, `evidenceSupported=false`; search API trả 2 chunk.
  - Worker log: `embed ready source_id=… chunks=2`; DB dev `20 chunks / 20 embeddings`, một spec duy
    nhất `hashing/hashing-ngram-v1/d256/v1` (không trộn vector).
- TESTED (eval + benchmark: `python -m evals.rag_eval`, `python -m evals.rag_benchmark`):
  - Retrieval: **Recall@6 = 1.000, MRR = 0.964, abstention = 1.000, p50 ≈ 5 ms, p95 ≈ 8 ms**
    (16 query: 7 EN, 9 VI). Theo ngôn ngữ: EN recall 1.0/MRR 1.0; VI recall 1.0/MRR 0.9375.
  - Benchmark scale (SQLite exact scan): 500 chunk → p95 **84 ms**; 2000 → **368 ms**; 8000 →
    **460 ms** (vector ~15.6 MB). Ngân sách 150 ms ⇒ **cần pgvector/ANN khi corpus vượt khoảng
    700 chunk**, không sớm hơn.
- NOT TESTED:
  - **Semantic quality** của embedding thật (chưa cấu hình provider; chưa có key/chi phí được duyệt).
  - **Groundedness / citation precision** (cần LLM judge hoặc nhãn người); hiện chỉ có retrieval
    metrics + structural citation validity.
  - Dataset eval **16 query < 30** theo acceptance plan ⇒ chưa đủ quy mô; ghi BLOCKED ở plan.
  - Corpus lớn thật (>2000 chunk) trên PostgreSQL; HNSW/reranker (chưa triển khai, chưa benchmark).
  - Mở đúng trang PDF trong UI (chỉ hiển thị số trang + section anchor).
  - Multi-turn retrieval follow-up (query hiện tại = câu hỏi + block digest).
  - OCR/PDF scan (P4.3), web/arXiv (P4.2).
- BLOCKED: **không** blocked code. Bị chặn bởi quyết định/chi phí: chọn embedding model thật + key +
  ngân sách; mở rộng eval ≥30 query có nhãn người; quyết định UI mở PDF.
- Security: mọi truy vấn retrieval scope owner/course ở SQL (test cả PostgreSQL với dữ liệu xấu);
  citation chỉ từ allowlist của request; `evidenceSupported` luôn False; prompt tài liệu nằm trong
  delimiter untrusted; log không chứa nội dung/câu hỏi; API search có CSRF + rate limit; embedding key
  chỉ server-side, không trả ra response.
- Regressions: 0. pytest 385 → **426 passed** (+41); E2E 60 → **72/72** khi bật RAG/Tutor.
- Known limitations:
  - `hashing` có collision và không hiểu ngữ nghĩa; ngưỡng `RAG_MIN_LEXICAL_SCORE` /
    `RAG_VECTOR_ONLY_MIN_SIMILARITY` hiệu chỉnh trên 16 query — **phải hiệu chỉnh lại** khi đổi
    corpus/model.
  - `groundingAvailable` vẫn `false`: P4.1 chỉ mở retrieval trong tutor, không đổi grounding của
    lesson generation.
  - Exact vector scan có trần; >~700 chunk cần pgvector (số đo ở trên).
- PHASE GATE: **GATE-PARTIAL** — code + test chạy thật đầy đủ cho baseline offline, nhưng acceptance
  đầy đủ (≥30 query, groundedness) chưa đạt. Không tuyên bố chất lượng semantic.
- NEXT: P4.2 (web/arXiv có SSRF guard) **hoặc** P5.0 (Learner Profile/FSRS) nếu ưu tiên mastery;
  trước P4.2 cần quyết định corpus/eval scale và (nếu dùng model thật) key + ngân sách.

## 2026-10-31 — P4.0 PDF text ingestion + source provenance

- Base commit: `9f5b5bf` (branch `main`, working tree)
- New commit/branch: **NOT COMMITTED** (working tree)
- Scope & decisions:
  - **Storage thật: MinIO (S3-compatible)** theo yêu cầu, không fallback ghi đĩa. Object key do server
    sinh ngẫu nhiên `sources/<source_id>/<uuid4>`; bucket private; upload/đọc chỉ qua service sau auth.
    `SOURCE_STORAGE_BACKEND` rỗng ⇒ upload trả `503 STORAGE_NOT_CONFIGURED`. Backend `memory` chỉ
    dành cho pytest/dev và bị từ chối khi `ENV=production`.
  - **Không tin client**: kiểm tra magic `%PDF-`, trần byte (stream 1 MB/chunk, vượt ⇒ 413 trước khi
    parse), trần số trang, PDF mã hoá/corrupt/không trang ⇒ mã lỗi ổn định. MIME ghi vào storage là
    `application/pdf` sau khi xác minh, không lấy Content-Type client.
  - **Chỉ trích text, không OCR.** PDF scan ⇒ `status=no_text` + `errorCode=NO_EXTRACTABLE_TEXT`
    (không bịa nội dung, không báo `ready`).
  - **Chunking theo trang, không overlap**, giữ `page_number`, `char_start/char_end` trong text của
    TRANG (không phải byte PDF), `section_anchor` (heading gần nhất) và `text_hash`. Chunk quá ngắn
    được gộp vào chunk trước **cùng trang**; block quá dài cắt theo dòng/câu.
  - **Idempotent** theo `UNIQUE(source_id, content_hash, pipeline_version)`; ingest lại thay chunk
    theo `document_id` trong một transaction. Upload trùng bytes trả document cũ, không chạy lại job.
  - **Worker P1.2-style**: claim nguyên tử + lease/heartbeat + bounded attempts; Celery task
    `app.worker.ingest.run_ingest_task`; reconciler `reconcile_ingest` trên beat (outbox + lease hết hạn).
  - **Trung thực trạng thái**: có chunk chỉ đổi citation `unavailable → unverified` và làm
    `evidence` criterion của evaluator có dữ liệu; **không** tạo `locator_verified`/`evidence_supported`,
    không làm bài học `source_grounded`, `groundingAvailable` vẫn `false` cho tới P4.1.
  - **Ownership**: upload/xoá chỉ trên nguồn **private của chính user** (`get_owned_source`); nguồn
    public dùng chung và nguồn người khác ⇒ 404. Xoá nguồn dọn document/chunk/course link/lesson
    citation + object storage (best-effort).
  - **Log không chứa nội dung**: chỉ `document_id`, `source_id`, bytes, pages, chunks, error code.
- IMPLEMENTED:
  - `backend/app/models/models.py` + `models/__init__.py`: `SourceDocumentStatus` (queued/extracting/
    ready/no_text/failed), `SourceDocument`, `SourceChunk` (unique/index/FK cascade).
  - `backend/alembic/versions/0011_p40_source_ingest.py`: 2 bảng + enum + index, expand-only,
    downgrade đối xứng (đã chạy thật trên PostgreSQL throwaway).
  - `backend/app/services/storage.py`: interface `put/get/delete/delete_prefix`, `S3Storage` (minio SDK),
    `InMemoryStorage` cho test, `sanitize_filename`, `build_object_key`.
  - `backend/app/services/ingest.py`: `check_limits`, `extract_pages`, `chunk_pages`,
    `register_document`, `claim_document`/`renew_lease`, `finish_ready`/`finish_no_text`/
    `fail_document`, `get_owned_document`, `source_has_content`, `delete_source_documents`,
    `wrap_untrusted` + delimiter `<<<NGUON_BAT_DAU>>>`.
  - `backend/app/worker/ingest.py`: task + `dispatch_document` (broker hoặc inline blocking) +
    `recover_stuck_documents`; `celery_app.include` + beat schedule.
  - `backend/app/api/v1/sources.py`: `GET /v1/sources/ingest-config`,
    `POST /v1/sources/{id}/document` (202, multipart, CSRF, rate limit),
    `GET /v1/sources/{id}/documents`, `GET /v1/sources/{id}/documents/{docId}`,
    `DELETE /v1/sources/{id}/documents/{docId}`, `DELETE /v1/sources/{id}`;
    `list_course_sources` trả `contentIngested` thật.
  - `backend/app/schemas/schemas.py`: `SourceDocumentOut`, `SourceDocumentListOut`, `SourceIngestConfigOut`.
  - `backend/app/services/source_service.py`: `get_owned_source` (private + owner).
  - `backend/app/core/config.py`: `SOURCE_*` (ingest limits, chunking, pipeline version, lease, storage)
    + `source_storage_configured` (từ chối `memory` ở production).
  - `docker-compose.yml`: service `minio` (+ healthcheck wget, volume `miniodata`), tham số `SOURCE_*`
    cho backend/worker/beat, endpoint nội bộ `minio:9000`.
  - `backend/requirements.txt`: `pypdf`, `python-multipart`, `minio`.
  - Frontend: `src/app/sources/page.tsx` (tạo nguồn, upload PDF, poll trạng thái, xoá document/nguồn,
    lỗi theo mã), `src/lib/api.ts` (types + `uploadSourceDocument` multipart + config), link từ trang chủ.
  - `backend/e2e_acceptance.py`: +5 check P4.0 (config không lộ secret, upload→ready, upload trùng,
    provenance/preview, MIME sai bị từ chối, scan→no_text, `contentIngested` trung thực).
- TESTED (offline, SQLite):
  - `python -m pytest -q` → **385 passed, 20 skipped** (34.5s). Mới: `test_p40_ingest.py` (28),
    `test_p40_chunker.py` (2), `test_p40_honesty.py` (2), `test_p40_migration_contract.py` (9),
    `test_p40_postgres_concurrency.py` (3, skip khi không có URL).
  - `test_p40_ingest.py` phủ: happy path provenance, offset khớp đúng substring trang, không overlap,
    contentHash ghi nhận + vẫn `unverified`, idempotent upload/re-ingest, nhiều document khác nội dung,
    `no_text`, MIME sai/rỗng/corrupt/oversize/too-many-pages, CSRF, source không tồn tại,
    owner A/B isolation (upload/read/delete), document thuộc nguồn khác, xoá document/source + storage,
    nguồn public không upload được, prompt-injection ở lại khối untrusted, preview ≤200 ký tự,
    `contentIngested` thật, config không lộ secret/endpoint/bucket, storage chưa cấu hình ⇒ 503,
    lỗi storage tạm thời ⇒ `queued` + retry chạy lại được, upload lại sau `failed` còn lượt ⇒ retry,
    upload lại khi đã cạn lượt ⇒ vẫn `failed` (không tự "chữa" trạng thái).
  - `npm run build` → OK (10 routes, thêm `/sources`); `npx tsc --noEmit` → 0 lỗi.
- TESTED (PostgreSQL throwaway `p40_race_check`, đã drop):
  - `POSTGRES_TEST_URL=…/p40_race_check python -m pytest tests/test_p40_postgres_concurrency.py -q`
    → **3 passed**: 8 upload đồng thời cùng bytes ⇒ 1 document; 6 worker claim đồng thời ⇒ 1 thắng,
    `attempts_count=1`, status `extracting`; cross-user lookup ⇒ `SOURCE_DOCUMENT_NOT_FOUND`.
- TESTED (migration PostgreSQL throwaway `p40_migration_check`, đã drop):
  - `alembic upgrade 0010_p31_tutor_tools` → seed user + source → `upgrade head` → exit 0;
    `alembic_version=0011_p40_source_ingest`, `source_documents` 21 cột, user/source cũ còn nguyên,
    metadata source cũ đọc đúng.
  - `alembic downgrade 0010_p31_tutor_tools` → exit 0; 2 bảng P4.0 + enum biến mất, `sources`/`users`
    vẫn còn; `upgrade head` lại thành công.
- TESTED (Docker full stack + MinIO thật + Celery worker):
  - MinIO container `healthy` (healthcheck `wget .../minio/health/live`); backend roundtrip
    `put/get/delete` qua `S3Storage` OK; bucket `sopiskill-sources` tự tạo.
  - `E2E_BASE=http://127.0.0.1:8001 python backend/e2e_acceptance.py` → **59/59 PASS** (mock provider,
    worker Celery thật): upload text PDF → `ready` (2 trang, 2 chunk), upload trùng không nhân bản,
    document detail có provenance/preview, MIME sai 422, scan → `no_text`, `contentIngested=true`
    nhưng citation vẫn `unverified`/`unavailable` và `groundingAvailable=false`.
  - Worker log: `ingest ready document_id=… pages=2 chunks=2`, `ingest no_text`, 0 Traceback.
- NOT TESTED:
  - Chất lượng/độ phủ trích text trên PDF thật phức tạp (bảng, cột, công thức, font CJK/ToUnicode
    lỗi) — chỉ test PDF fixture do script sinh.
  - Malware scan/quarantine thật (không triển khai); zip-bomb/PDF-bomb ngoài trần byte/page.
  - S3/MinIO production: HTTPS/TLS, bucket policy, lifecycle, credential rotation; retention/deletion
    theo chính sách pháp lý.
  - Real provider + nguồn đã ingest: chưa nối RAG (P4.1) nên chưa có câu trả lời grounded.
  - UI `/sources` mới build + typecheck, **chưa** có E2E browser (Playwright) — kiểm qua HTTP API.
  - **Lưu ý môi trường:** `docker pull minio/minio:latest` bị registry từ chối trong lần chạy này; đã
    kiểm chứng bằng image MinIO có sẵn trên máy và tag lại `minio/minio:latest`. Trên máy khác cần
    `docker compose pull minio` thành công trước khi `up`.
- BLOCKED: không cho P4.0. (Registry MinIO ở môi trường hiện tại từ chối pull — đã dùng image sẵn có;
  không ảnh hưởng code, nhưng máy mới cần pull được.) P4.1 (embedding/pgvector/retrieval/certified
  citations) chưa bắt đầu.
- Database: **có migration** `0011_p40_source_ingest` (expand-only, upgrade/downgrade đã chạy thật).
- Security: upload chỉ nguồn private của chính user; object key ngẫu nhiên, không lộ trong API; magic
  byte + size + page limits; không shell/network trong parser; log không chứa text; CSRF + rate limit;
  scan không bị đánh dấu `ready`; citation không tự "verified" chỉ vì có chunk.
- Regressions: 0. pytest 380 → **385 passed** (thêm 44 test P4.0); E2E 47 → **59/59**; build/tsc OK;
  generation/quiz/XP/progress/tutor flow không đổi (mock regression xanh).
- Known limitations:
  - `locator_verified`/`evidence_supported` **chưa từng** được tạo ra — cần P4.1.
  - `groundingAvailable` vẫn `false` dù đã ingest; `excerpt_provider` cố ý chưa nối.
  - Parser pypdf bỏ qua text trong vector/ảnh; PDF scan trả `no_text` (OCR là P4.3).
  - Chưa có UI mở PDF tới đúng trang (citation UI thật thuộc P4.1).
- PHASE GATE: **PASS cho P4.0 (PDF text ingestion + provenance)** — mọi mục con có bằng chứng chạy
  thật; các giới hạn ở trên được ghi rõ, không suy diễn thành năng lực đã có.
- NEXT: **P4.1** — embedding model/dimension gate, pgvector, lexical + vector retrieval có filter
  owner, RRF, citation validator, `read_source` mở, eval Recall@k/citation precision.

## 2026-10-31 — P3.1 (lát B) Tutor tool allowlist + audit

- Base commit: `b92c414` (branch `main`, working tree)
- New commit/branch: **NOT COMMITTED** (working tree)
- Scope & decisions:
  - **Server-side deterministic tools, không native `tool_calls`.** Model trả JSON `{tool, args}`
    qua hook `plan_tutor_tool`; server parse → validate → execute. Mock, adapter OpenAI-compatible
    và provider tương lai dùng chung một contract, và **server là bên duy nhất thực thi** — model
    không bao giờ tự chạy tool.
  - **Allowlist là hằng số, không cấu hình runtime.** `read_lesson`, `explain_deeper` khả dụng;
    `read_source` được allowlist nhưng trả `TUTOR_TOOL_NOT_AVAILABLE` tới khi P4.1 có chunk
    ownership/provenance. Từ chối thật thay vì bịa trích dẫn.
  - **Tool chỉ đọc public blocks.** Executor nhận `prepared.blocks` (đã qua `public_blocks`) nên
    không có `answerIndex`/`answer`/`acceptedAnswers`/`pairs`; test kiểm cả prompt gửi provider.
  - **Bounded loop, không runaway.** `TUTOR_TOOL_MAX_CALLS=2`, planner timeout 3s, dừng sau kết quả
    đầu tiên. Planner lỗi/không hỗ trợ/trả rác ⇒ coi như không dùng tool, lượt hỏi vẫn trả lời.
  - **Kết quả tool là dữ liệu không tin cậy** (delimiter `<<<TOOL_BAT_DAU>>>`) — chống prompt
    injection từ nội dung bài; kết quả cắt theo `TUTOR_TOOL_MAX_RESULT_CHARS`.
  - **Audit metadata-only.** Bảng `tutor_tool_calls` lưu name/ok/duration/summary(server dựng)/
    error_code. Không lưu nội dung tool, args thô của model hay prompt.
  - **Mặc định TẮT** (`TUTOR_TOOLS_ENABLED=false`) để hành vi P3.1 lát A không đổi.
- IMPLEMENTED:
  - `backend/app/services/tutor_tools.py` (mới): allowlist `TOOLS`, Pydantic args `extra=forbid`,
    `parse_tool_request`, `validate_request` (biên block), `execute` (read-only), `audit_summary`,
    `TOOL_PLANNER_SYSTEM`, mã lỗi `TUTOR_TOOL_NOT_ALLOWED` / `TUTOR_TOOL_INVALID_ARGS` /
    `TUTOR_TOOL_NOT_AVAILABLE` / `TUTOR_TOOL_FAILED`.
  - `backend/app/services/tutor_context.py`: `build_tool_results_section` (dữ liệu không tin cậy).
  - `backend/app/services/tutor_service.py`: `record_tool_call`, `list_tool_calls`.
  - `backend/app/models/models.py` + `app/models/__init__.py`: `TutorToolCall` (+ index/FK cascade).
  - `backend/alembic/versions/0010_p31_tutor_tools.py` (mới): bảng `tutor_tool_calls` + 4 index,
    expand-only, downgrade đối xứng.
  - `backend/app/providers/base.py`: hook `plan_tutor_tool` (mặc định raise `ProviderConfigError`).
  - `backend/app/providers/mock_provider.py`: planner deterministic theo keyword (không phải AI).
  - `backend/app/providers/openai_compatible_provider.py`: `plan_tutor_tool` qua `request_json`;
    lỗi provider ⇒ `{tool: None}` để lượt hỏi vẫn trả lời.
  - `backend/app/api/v1/tutor.py`: `_plan_tools` (bounded loop), `_persist_tool_audit` (ghi trước
    frame đầu), frame SSE `tool`, đưa kết quả tool vào system prompt sau dấu phân cách.
  - `backend/app/core/config.py` + `.env.example` + `docker-compose.yml` (3 service):
    `TUTOR_TOOLS_ENABLED`, `TUTOR_TOOL_MAX_CALLS`, `TUTOR_TOOL_TIMEOUT_SECONDS`,
    `TUTOR_TOOL_MAX_RESULT_CHARS`.
  - Frontend: `lib/api.ts` thêm event `tool` + field types; `TutorPanel.tsx` khung
    "Công cụ trợ giảng đã dùng" (aria-label, ok/bị từ chối + mã), reset mỗi lượt; CSS
    `.tutor-tool-notes`.
  - `backend/e2e_acceptance.py`: +2 check `12k` (tool frame + turn done, hoặc flag tắt không frame),
    `12l` (stream không lộ answer key) + helper `public_answer_is_leaked_text`.
- TESTED (offline, SQLite in-memory):
  - `cd backend && python -m pytest -q` → **344 passed, 17 skipped** (31.72s; trước 322/16).
    Mới: `tests/test_p31_tutor_tools.py` (**17 test**),
    `tests/test_p31_tutor_tools_migration_contract.py` (**5 test**).
  - Tool ngoài allowlist bị chặn trước execute và vẫn audit `TUTOR_TOOL_NOT_ALLOWED`; frame không
    chứa args của tool bị chặn; lượt hỏi vẫn `done`.
  - Args sai schema (`extra`, thiếu `blockIndex`, âm) và `blockIndex` ngoài biên ⇒
    `TUTOR_TOOL_INVALID_ARGS`; planner trả rác/`args` không phải dict ⇒ không tool nào chạy.
  - Planner raise `ProviderError` hoặc provider không hỗ trợ tool ⇒ không có frame `tool`, lượt hỏi
    vẫn trả lời đầy đủ.
  - `read_source` ⇒ `TUTOR_TOOL_NOT_AVAILABLE` (không bịa nguồn).
  - Prompt gửi provider chứa kết quả `read_lesson` nhưng **không** chứa `answerIndex`/
    `acceptedAnswers`/`pairs`/`"answer"`.
  - Tool call không tạo message hay usage event thừa; audit không có cột/không chứa nội dung bài.
  - `cd frontend && npx tsc --noEmit` → 0 lỗi; `npm run build` → OK (9 routes).
- TESTED (PostgreSQL throwaway `p31b_migration_check`):
  - `alembic upgrade head` → `0010_p31_tutor_tools (head)`, 19 bảng; `tutor_tool_calls` 10 cột,
    FK `users`/`courses`/`tutor_messages` (`ON DELETE CASCADE`), 4 index.
  - `alembic downgrade 0009_p31_tutor_controls` → 18 bảng, bảng audit biến mất;
    `tutor_messages.content/status` giữ nguyên; `upgrade head` lại OK.
- TESTED (PostgreSQL race, throwaway `p31b_race_check`):
  - `POSTGRES_TEST_URL=…/p31b_race_check python -m pytest tests/test_p31_tutor_postgres_concurrency.py -q`
    → **5 passed** (thêm: 6 audit ghi song song đều được lưu, đúng `message_id`).
- TESTED (Docker full stack + E2E, mock provider):
  - Backup trước upgrade: `backup_pre_p31b_20261031_142709.sql` (trong container db).
  - `docker compose up -d --build backend worker beat` → DB dev `ailp` ở `0010_p31_tutor_tools`;
    health 200.
  - `TUTOR_ENABLED=true TUTOR_TOOLS_ENABLED=true` → **63/63 PASS** (`12k` tool=explain_deeper
    status=ok; `12l` không lộ answer key trong 15 435 byte stream).
  - `TUTOR_ENABLED=true` (tools off) → **62/62 PASS** (`12k` xác nhận không có frame `tool`).
  - Mặc định (tutor off) → **52/52 PASS**.
  - Audit thật trong dev DB: 1 row `explain_deeper|true||64` (summary 64 ký tự, không nội dung bài).
- NOT TESTED:
  - **Chất lượng tool với model thật**: mock planner là rule keyword; chưa chạy provider thật
    (không có quyền/ngân sách) ⇒ khả năng model chọn đúng tool là **UNKNOWN**.
  - Native tool-calling: **không triển khai** (quyết định DEC-P31-B1) nên không có gì để test.
  - Browser E2E (Playwright) cho khung tool notes.
  - `read_source` (chờ P4.1).
- BLOCKED: none cho lát B. `read_source` bị chặn có chủ ý bởi P4.1.
- Database: **có migration** `0010_p31_tutor_tools` (expand-only; upgrade/downgrade/legacy-row đã
  kiểm chứng trên DB throwaway; DB dev đã backup + upgrade).
- Security: allowlist cố định + validate trước execute; biên block theo public projection; tool
  không truy cập mạng/DB/ghi dữ liệu; kết quả tool là dữ liệu không tin cậy; audit không chứa
  nội dung; frame `tool` không chứa raw args; flag mặc định tắt.
- Regressions: 0. pytest 322 → **344 passed / 17 skipped**; E2E 63/63 (tutor+tools), 62/62 (tutor),
  52/52 (off); tsc 0 lỗi; build OK.
- Known limitations:
  - Planner là một lời gọi LLM phụ ⇒ với provider thật, mỗi lượt có thể tốn thêm 1 request. Token
    của planner nằm trong cùng `UsageCollector` nên được tính vào `TUTOR_TOKENS_PER_DAY` (chưa kiểm
    với provider thật, vì mock không báo usage).
  - Dừng sau 1 tool call: chưa hỗ trợ chuỗi nhiều tool (cố ý, tránh vòng lặp).
  - Summary audit chỉ mô tả vị trí/loại, không phải bản ghi tái lập được.
- PHASE GATE: **P3.1 = PASS cho phạm vi đã định nghĩa** (lát A + lát B, mock planner).
  Chất lượng tool với model thật và `read_source` vẫn **NOT TESTED / BLOCKED by P4.1**.
- NEXT: **P4.0** PDF ingestion (mở đường cho `read_source` + citation thật).

## 2026-10-31 — P3.1 (lát A) Tutor controls: stop, allowance, stale recovery, replay semantics

- Base commit: `117e784` (branch `main`, working tree)
- New commit/branch: **NOT COMMITTED** (working tree)
- Phạm vi: **lát A** của P3.1. Lát B (tool allowlist `read_lesson`/`explain_deeper` + audit
  `tool_calls`) **chưa làm** — cần mở rộng provider contract, ghi rõ NOT IMPLEMENTED.
- Scope & decisions:
  - **Stop là best-effort có kiểm soát, không phải "cancel là xong".** Endpoint chỉ ghi cờ
    `cancel_requested_at`; task stream còn sống mới ghi trạng thái cuối + nội dung đã nhận. Stop trên
    message đã xong trả trạng thái thật (`completed`), không giả vờ đã dừng. Response luôn có
    `providerStopGuaranteed=false` vì **không thể hoàn chi phí/token provider đã sinh**.
  - **Kiểm cờ theo thời gian, không chỉ khi queue rỗng.** Đây là lỗi dễ mắc: nếu chỉ kiểm trong nhánh
    `asyncio.TimeoutError`, provider trả token liên tục thì vòng lặp không bao giờ vào nhánh đó ⇒ stop
    vô hiệu. Test `test_running_stream_detects_cancel_flag_in_frame_stream` chứng minh stop hoạt động
    với provider "endless".
  - **Allowance đếm từ DB, không RAM.** Lượt = số user message trong 24h; token = tổng
    `prompt_tokens + completion_tokens` của `tutor_usage_events`. Provider không báo token ⇒ token = 0
    và API trả `tokensKnown=false`: trần token **không** bảo vệ được chi phí trong trường hợp đó.
  - **Replay: chốt explicit restart.** Giữ `id = streamId:seq` nhưng **không** hỗ trợ `Last-Event-ID`
    (không có event log bền vững). Mất mạng ⇒ tải lịch sử; `replaySupported=false` giữ nguyên.
  - **Stale recovery thay vì treo `running` vĩnh viễn.** Server restart làm stream chết nhưng row vẫn
    `running` ⇒ user bị 409 mãi. Reap thành `failed/TUTOR_STALE` khi bắt đầu lượt mới hoặc gọi usage.
- IMPLEMENTED:
  - `backend/app/models/models.py`: `TutorMessage.cancel_requested_at` (nullable),
    `Index("ix_tutor_messages_status")`, model mới `TutorUsageEvent` (metadata-only).
  - `backend/alembic/versions/0009_p31_tutor_controls.py` (mới): cột nullable + 1 index + bảng usage
    (+2 index), expand-only, downgrade đối xứng.
  - `backend/app/services/tutor_service.py`: `quota_state`, `_used_today`, token quota,
    `count_running_streams`, `_check_concurrency`, `reap_stale_messages`, `request_cancel`,
    `is_cancel_requested`, `record_usage`; `_error` nhận `quota` có cấu trúc; mã lỗi mới
    `TUTOR_TOKEN_LIMIT_REACHED`, `TUTOR_CONCURRENCY_LIMIT`, `TUTOR_STALE`, `TUTOR_STOP_NOT_FOUND`.
  - `backend/app/api/v1/tutor.py`: `POST .../messages/{messageId}/stop`, `GET .../tutor/usage`,
    poll cờ stop theo thời gian, frame SSE `cancelled`, usage trong frame `done`
    (`promptTokens/completionTokens/known`), đợi producer đóng trước khi báo `done` để không mất usage,
    persist `tutor_usage_events` bằng task tách rời sau stream.
  - `backend/app/core/config.py` + `.env.example` + `docker-compose.yml` (3 service):
    `TUTOR_TOKENS_PER_DAY`, `TUTOR_MAX_CONCURRENT_STREAMS`, `TUTOR_STALE_STREAM_SECONDS`,
    `TUTOR_CANCEL_POLL_SECONDS`.
  - `backend/app/schemas/schemas.py`: `TutorUsageOut`, `TutorQuota*`, `TutorStopOut`.
  - Frontend: `lib/api.ts` (`fetchTutorUsage`, `stopTutorMessage`, `onMessageId`, event `cancelled`,
    type usage trong `done`), `TutorPanel.tsx` (Dừng gọi server trước rồi abort, hiển thị
    remaining/limits + `tokensKnown`, disable gửi khi hết quota, `aria` giữ nguyên),
    `globals.css` (`.tutor-quota`).
  - `backend/e2e_acceptance.py`: +3 check `12h` (usage có cấu trúc), `12i` (stop message đã xong trả
    trạng thái thật), `12j` (stop message lạ 404).
- TESTED (offline, SQLite in-memory):
  - `cd backend && python -m pytest -q` → **322 passed, 16 skipped** (27.47s; trước 306/12).
    Mới: `tests/test_p31_tutor_controls.py` (**11 test**), `tests/test_p31_tutor_migration_contract.py`
    (**5 test**).
  - Stop giữa stream với provider phát token liên tục ⇒ frame `cancelled`, producer bị hủy
    (`produced < 9999`), DB `cancelled` + `error_code=TUTOR_CANCELLED`, phần đã nhận giữ nguyên.
  - Stop idempotent (2 lần gọi không lỗi), stop message lạ 404, cross-user 404, thiếu CSRF 403,
    stop message đã completed trả `completed` + không đổi nội dung.
  - Quota lượt/token chặn **trước** khi tạo message (0 message, không gọi provider); 429 kèm
    `detail.quota.used/remaining`; concurrency limit chặn stream thứ hai; stale reap mở khóa user.
  - `cd frontend && npx tsc --noEmit` → 0 lỗi; `npm run build` → OK (9 routes, lesson 5.8 kB).
- TESTED (PostgreSQL throwaway `p31_tutor_migration_check`):
  - `alembic upgrade head` → exit 0 → `0009_p31_tutor_controls (head)`, 18 bảng;
    `tutor_usage_events` 11 cột, FK users/courses/tutor_messages, index `(user_id, created_at)`;
    `cancel_requested_at` nullable; `ix_tutor_messages_status` tồn tại.
  - `alembic downgrade 0008_p30_tutor_core` → exit 0 → 17 bảng, bảng usage + cột + index biến mất;
    `alembic upgrade head` lại OK.
  - Seed legacy ở 0008 (lesson `content_version=3`, thread + message `completed`) → upgrade head →
    lesson giữ nguyên, message giữ `status=completed`/`content='cũ'`/`cancel_requested_at` NULL
    ⇒ **không mất dữ liệu**.
- TESTED (PostgreSQL race, throwaway `p31_tutor_race_check`):
  - `POSTGRES_TEST_URL=…/p31_tutor_race_check python -m pytest tests/test_p31_tutor_postgres_concurrency.py -q`
    → **4 passed**: 8 stop song song idempotent; stop sau terminal không ghi đè; 5 usage event song
    song cộng đúng 75 token; stale reap sau khi mark running.
- TESTED (Docker full stack + E2E, mock provider):
  - Backup trước khi upgrade: `backup_pre_p31_20261031_140156.sql` (trong container db).
  - `docker compose up -d --build backend worker beat` → backend tự `alembic upgrade head`; DB dev
    `ailp` ở `0009_p31_tutor_controls`; health 200.
  - Flag **TẮT**: `E2E_BASE=http://127.0.0.1:8001 python backend/e2e_acceptance.py` → **52/52 PASS**.
  - Flag **BẬT** (`TUTOR_ENABLED=true docker compose up -d backend`) → **61/61 PASS** (12h usage,
    12i stop completed, 12j stop 404 đều pass).
  - Trả mặc định (`docker compose up -d backend`) → E2E lại **52/52**.
- NOT TESTED:
  - **Real provider stop**: dừng vòng đọc SSE của server đã test, nhưng chưa kiểm với provider thật
    (không có quyền/ngân sách) ⇒ hành vi tính phí/độ trễ dừng upstream là **UNKNOWN**.
  - `tokensKnown=true` với usage thật từ provider: trần token mới test bằng seed event + record_usage
    trực tiếp, chưa test end-to-end qua adapter OpenAI-compatible thật.
  - Browser E2E cho nút Dừng mới (Playwright): build+typecheck OK, chưa chạy trình duyệt.
  - Tool allowlist/audit `tool_calls` (P3.1 lát B) — **NOT IMPLEMENTED**.
- BLOCKED: none cho lát A. Lát B (tools) cần chốt schema tool-call (server-side deterministic vs
  native tool API) trước khi code.
- Database: **có migration** `0009_p31_tutor_controls` (expand-only; upgrade/downgrade/legacy-row đã
  kiểm chứng trên DB throwaway; DB dev đã backup + upgrade).
- Security: stop owner-scoped 404 + CSRF; quota chặn trước provider; usage event không chứa nội dung;
  log không chứa prompt/key; stale reap không tự đánh dấu `completed`; `cancelled` không xóa nội dung.
- Regressions: 0. pytest 306 → **322 passed / 16 skipped**; E2E 52/52 (off) và 61/61 (on); build OK.
- Known limitations:
  - Stop không dừng được request đã gửi tới provider (chỉ dừng đọc stream) ⇒ token đã sinh vẫn tính phí.
  - Trần token vô hiệu nếu provider không báo usage (`tokensKnown=false`).
  - Rate limit vẫn in-memory per-process, chưa phân tán (P6).
  - Không có `Last-Event-ID`/resume byte-by-byte (quyết định tường minh).
- PHASE GATE: **P3.1 lát A = PASS** (cancel/allowance/stale/replay-semantics/UI quota có bằng chứng);
  **lát B (tools) = NOT STARTED**, không được coi P3.1 là hoàn tất trọn vẹn.
- NEXT: **P3.1 lát B** (tool allowlist + audit) hoặc **P4.0** PDF ingestion.

## 2026-10-31 — P3.0 AI Tutor Core (SSE + lesson grounding)
- Base commit: `50e47c9` (branch `main`, working tree)
- New commit/branch: **NOT COMMITTED** (working tree)
- Scope & decisions:
  - **Tutor ground trên PUBLIC blocks, không phải `lessons.content`**: system prompt chỉ chứa bản
    public (đã loại `answerIndex`/`answer`/`acceptedAnswers`/`pairs`) ⇒ tutor không thể vô tình đọc
    đáp án quiz đang làm. Đây là quyết định bảo mật, không chỉ là chi tiết hiển thị.
  - **Client chỉ gửi VỊ TRÍ** (`lessonId` + `blockIndex`); server resolve lại course → lesson →
    block và kiểm biên. Request có `systemPrompt`/`lessonContent`/`sources`/`ownerId` bị **422**
    (`extra=forbid`), không âm thầm bỏ qua.
  - **Idempotency ở tầng DB, không phải RAM**: `UNIQUE(course_id, clientMessageId, role)` +
    `SELECT … FOR UPDATE` per-user. Retry khi đã xong ⇒ **replay** nội dung đã lưu và **không** gọi
    provider; retry khi đang chạy ⇒ `409 MESSAGE_IN_PROGRESS` (không multiplex stream ở P3.0).
  - **Không hứa resume**: chưa có event log bền vững nên `replaySupported=false` trong response và
    UI nói rõ "tải lại lịch sử" thay vì giả vờ khôi phục từng byte. `id` frame = `streamId:seq`
    (đơn điệu), để P3.1 có thể thêm `Last-Event-ID` nếu thật sự lưu log.
  - **Trạng thái trung thực**: `pending → running → completed | failed | cancelled`. Client ngắt
    stream ⇒ server ghi `cancelled` + giữ phần đã nhận, không đánh dấu `completed`, không treo
    `running`; mọi lỗi provider thành SSE `error` có mã (không lộ exception).
  - **Không bịa citation**: P3.0 chưa ingest nguồn nên prompt dặn rõ chưa có đoạn nguồn kiểm chứng;
    tên nguồn đã liên kết chỉ để định hướng, cấm trích URL/số trang.
  - **Mặc định TẮT** (`TUTOR_ENABLED=false`) để bảo toàn hành vi cũ; flag tắt ⇒
    `503 TUTOR_DISABLED`.
- IMPLEMENTED:
  - `backend/app/models/models.py`: `TutorMessageRole`, `TutorMessageStatus`, `TutorThread`,
    `TutorMessage` (denormalized `course_id` + `position` để UNIQUE/ordering ổn định).
  - `backend/alembic/versions/0008_p30_tutor_core.py` (mới): 2 bảng + 2 enum + 4 index +
    UNIQUE(course_id, client_message_id, role); expand-only, downgrade đối xứng.
  - `backend/app/services/tutor_service.py` (mới): resolve lesson theo owner+course, kiểm
    blockIndex, lock per-user, idempotent prepare, history bounded, finalize/cancel.
  - `backend/app/services/tutor_context.py` (mới): system prompt từ public blocks + block hiện tại
    + đoạn giảng lân cận (có trần ký tự) + danh sách **tên** nguồn; history builder.
  - `backend/app/services/sse.py` (mới): frame/headers chuẩn (data 1 dòng, no-store,
    `X-Accel-Buffering: no`), `seq_id`.
  - `backend/app/api/v1/tutor.py` (mới): POST stream + GET threads/thread detail; CSRF, rate limit
    (30/phút + 6/10s), quota ngày, header `X-Tutor-Thread-Id`/`X-Tutor-Message-Id`.
  - `backend/app/providers/base.py`: `stream_tutor_reply` (mặc định từ chối ⇒ không giả streaming).
  - `backend/app/providers/mock_provider.py`: stream deterministic, ghi rõ là MOCK.
  - `backend/app/providers/openai_compatible_provider.py`: stream SSE thật (`stream=true`,
    `include_usage`), timeout/429/5xx/4xx → taxonomy, usage ghi cả khi stream bị ngắt.
  - `backend/app/schemas/schemas.py`: `TutorContextRef`, `TutorMessageRequest` (extra=forbid),
    `TutorMessageOut`, `TutorThread*Out`; `LessonOut.courseId` (nullable, backward-compatible).
  - `backend/app/core/config.py` + `.env.example` + `docker-compose.yml`: 8 cấu hình tutor.
  - Frontend: `lib/api.ts` (`streamTutorMessage` parser SSE thật, `AbortSignal`),
    `lesson/[lessonId]/TutorPanel.tsx` (stream, stop, thread switch, `role=log`/`aria-live`,
    Ctrl+Enter, hiển thị lỗi có mã), lesson page chọn block hiện tại; CSS mới.
  - `backend/e2e_acceptance.py`: +6 check (12, 12b–12g) chạy cả hai chế độ flag.
- TESTED (offline, SQLite in-memory):
  - `cd backend && python -m pytest -q` → **306 passed, 12 skipped** (22.84s; trước 270/10).
    Mới: `tests/test_p30_tutor.py` (**21 test**: SSE full turn + reload, seq đơn điệu, event id,
    accumulate history trong cùng thread, duplicate replay không gọi service lần 2, 409 khi đang
    chạy, cross-user 404, lesson khác course 404, blockIndex ngoài biên 422, chặn `systemPrompt`,
    CSRF 403/401, flag tắt 503, quota ngày 429, provider timeout ⇒ SSE error + persist failed,
    provider không hỗ trợ streaming ⇒ error sạch, prompt injection chỉ là user data, thread khác
    lesson 422, public blocks không có answer key, hủy generator ⇒ `cancelled` giữ phần đã nhận), `tests/test_p30_tutor_stream_provider.py`
    (**11 test**: yield chỉ text mới, usage/finish_reason, keep-alive/empty delta, chunk hỏng,
    4 mã HTTP, timeout, truncate input, log không lộ key/prompt),
    `tests/test_p30_tutor_migration_contract.py` (**4 test**).
  - `cd frontend && npx tsc --noEmit` → 0 lỗi; `npm run build` → OK (9 routes, lesson 5.2 kB).
- TESTED (PostgreSQL throwaway `p30_tutor_migration_check`):
  - `alembic upgrade head` → exit 0 → `0008_p30_tutor_core (head)`, 17 bảng; `tutor_messages` có
    `position`/`course_id` NOT NULL, `context_ref jsonb`, UNIQUE + index đúng.
  - `alembic downgrade 0007_p22_eval_cost` → exit 0 → 15 bảng, 2 bảng + 2 enum tutor biến mất.
  - Seed user/course/unit/lesson ở 0007 (`content_version=3`) → upgrade head → ORM đọc
    `content_version=3`, `status=ready`, `grounding=general_ai_knowledge`, `tutor_threads=0`
    ⇒ **không mất dữ liệu**.
- TESTED (PostgreSQL race, throwaway `p30_tutor_race_check`):
  - `POSTGRES_TEST_URL=…/p30_tutor_race_check python -m pytest tests/test_p30_tutor_postgres_concurrency.py -q`
    → **2 passed**: 6 lần prepare đồng thời cùng `clientMessageId` ⇒ **1 cặp** user+assistant,
    **1 thread**; cross-user thread lookup ⇒ 404.
- TESTED (Docker full stack + E2E, mock provider):
  - Backup trước khi rebuild: `docker exec db pg_dump` → `backup_pre_p30_tutor_20261031_202153.sql`.
  - Backend tự chạy `alembic upgrade head` → DB dev `ailp` ở `0008_p30_tutor_core`; health 200.
  - Flag **TẮT**: `E2E_BASE=http://127.0.0.1:8001 python backend/e2e_acceptance.py` → **52/52 PASS**
    (12 = 503 `TUTOR_DISABLED`).
  - Flag **BẬT** (`TUTOR_ENABLED=true docker compose up -d backend`) → **58/58 PASS**: stream
    delta→done (329 ký tự, seq đúng), history đúng thứ tự, retry `replayed=true` cùng messageId,
    blockIndex ngoài biên 422, chèn `systemPrompt` 422, user B 404 thread/list, thiếu CSRF 403.
  - Trả về mặc định (`docker compose up -d backend`, `TUTOR_ENABLED=false`) → E2E lại **52/52**.
- NOT TESTED:
  - **Real provider streaming** (OpenAI-compatible thật, tốn phí): parser đã test bằng
    `httpx.MockTransport`, nhưng chưa gọi endpoint thật ⇒ chất lượng/latency/token thật của tutor
    là **NOT TESTED**, không được coi là đã kiểm chứng.
  - Chất lượng sư phạm câu trả lời: mock trả template; chưa có người chấm.
  - Resume `Last-Event-ID`, stop server-side, tool allowlist, allowance đầy đủ (P3.1).
  - Browser E2E (Playwright) cho UI stream/stop: build + typecheck OK nhưng chưa chạy trình duyệt.
- BLOCKED: none cho P3.0. Real streaming cần phê duyệt ngân sách/dữ liệu gửi ra ngoài.
- Database: **có migration** `0008_p30_tutor_core` (expand-only; upgrade/downgrade/legacy-row đã
  kiểm chứng trên DB throwaway; DB dev đã backup + upgrade).
- Security: ownership 404; contextRef resolve server-side + kiểm biên; answer key không vào prompt;
  `extra=forbid` chặn client chèn prompt/nội dung; CSRF + burst rate limit; log không chứa prompt,
  key hay nội dung học viên; SSE `no-store`; lỗi provider chỉ lộ mã.
- Regressions: 0. pytest 270 → **306 passed / 12 skipped**; E2E 52/52 (off) và 58/58 (on); build OK.
- Known limitations:
  - Chưa có endpoint stop server-side: dừng ở client ⇒ server ghi `cancelled`, nhưng provider có
    thể đã tính phí phần đã sinh (không hoàn tiền).
  - `TUTOR_MESSAGES_PER_DAY` là trần đơn giản, chưa phải allowance token/quota phân tán.
  - Thread listing chưa phân trang UI (API có limit/offset).
- PHASE GATE: **PASS cho P3.0 (Tutor Core, mock streaming)** — T-012/T-013 có bằng chứng; real
  provider streaming ghi rõ **NOT TESTED**, không tuyên bố PASS.
- NEXT: **P3.1** (tool read-only allowlist, stop/cancel server-side, quota/allowance đầy đủ) hoặc
  **P4.0** PDF ingestion nếu ưu tiên nguồn tài liệu.

## 2026-10-31 — P2.2 AI Evaluation, Safety, Quality & Cost Control
- Base commit: `0f2fd31886338620cc3967e4f5685bf4a54a32ec` (branch `main`, working tree)
- New commit/branch: **NOT COMMITTED** (working tree)
- Scope & decisions:
  - **Tách 3 tầng đánh giá, không trộn**: (1) rubric **deterministic** (schema/lint/DAG/quiz/
    độ dài/trùng lặp/ngôn ngữ) là **cổng pass/fail duy nhất**; (2) `HUMAN_RUBRIC` 9 tiêu chí 0–4
    cho **người chấm**; (3) **LLM-as-judge** chỉ là tín hiệu tham khảo có metadata, không là
    ground truth. Không claim "AI chính xác" từ JSON hợp lệ.
  - **Cost trung thực**: `cost_estimate_usd = NULL` khi chưa cấu hình giá model ⇒ nghĩa là
    *chưa biết*, **không phải 0/miễn phí**. API trả kèm `costKnown` để client/report phân biệt.
  - **Usage là metadata, không phải nội dung**: bảng `llm_usage_events` không lưu prompt, câu trả
    lời người học hay nội dung sinh ra; chỉ provider/model/kind/token/latency/finish_reason/cost.
  - **Budget chặn trước khi đốt thêm tiền**: vượt `GENERATION_MAX_TOKENS_PER_JOB` hoặc
    `GENERATION_MAX_COST_USD_PER_JOB` ⇒ job `failed` `BUDGET_EXCEEDED`, **fatal** (retry chỉ tốn
    thêm). Mock (không báo usage) không bị chặn oan.
  - **Đo cả chi phí ngoài job**: interview/proposal xảy ra trong request, không thuộc job — vẫn
    ghi usage bằng session riêng (best-effort) vì chi phí đã phát sinh kể cả khi request rollback.
  - **Proposal/lesson cũng có bounded schema repair** (trước P2.2 chỉ interview): giảm việc cả
    job fail vì một block sai trong khi `LLM_MAX_SCHEMA_RETRIES` vẫn chặn số request.
  - Dataset 12 topic cố định (vi/en, beginner→advanced, có `ambiguous`) với kỳ vọng **thuộc tính
    cấu trúc**, không so khớp chuỗi tự do; ngưỡng rubric/regression là **PROPOSAL**.
- IMPLEMENTED:
  - `backend/app/providers/usage.py` (mới): `UsageRecord`/`UsageCollector` (ContextVar, cô lập
    theo task), `parse_pricing`/`resolve_price`/`estimate_cost_usd`, `Stopwatch`.
  - `backend/app/services/llm_usage_service.py` (mới): `flush_usage` (event + cộng dồn job),
    `record_standalone` (session riêng, best-effort), `enforce_job_budget`, `JobBudgetExceeded`.
  - `backend/app/providers/openai_compatible_provider.py`: ghi usage mỗi lời gọi, `kind="judge"`,
    `request_json()` cho evaluator, bounded schema repair cho proposal/lesson.
  - `backend/app/providers/base.py`: hook `request_json` mặc định từ chối (không giả điểm judge).
  - `backend/app/models/models.py`: `LlmUsageEvent` + 4 cột usage trên `GenerationJob`.
  - `backend/alembic/versions/0007_p22_eval_cost.py` (mới): bảng + 2 index + 4 cột (expand-only).
  - `backend/app/worker/generation.py`: `collect_usage()` quanh generation, flush sau mỗi bài,
    flush cả khi lỗi (rollback nội dung trước, ghi usage sau), enforce budget.
  - `backend/app/services/course_service.py`: ghi usage interview/proposal qua session riêng.
  - `backend/app/services/job_service.py`: `BUDGET_EXCEEDED` là lỗi fatal.
  - `backend/app/schemas/schemas.py` + `api/v1/routes.py`: `GenerationOut` có
    `llmCalls/promptTokens/completionTokens/costEstimateUsd/costKnown`.
  - `backend/evals/`: `dataset.py` (12 topic), `rubric.py` (deterministic + `HUMAN_RUBRIC` +
    `THRESHOLDS`), `judges.py` (LLM-as-judge có metadata + `not_run`), `pipeline.py`,
    `regression.py` (ngưỡng, `comparable=False` khi khác provider/prompt/dataset), `runner.py` (CLI
    `--provider/--all/--topics/--judge/--yes/--compare`).
  - `backend/app/core/config.py`, `.env.example`, `docker-compose.yml`: `LLM_PRICING_JSON`,
    `LLM_MAX_OUTPUT_TOKENS_JUDGE`, `GENERATION_MAX_TOKENS_PER_JOB`,
    `GENERATION_MAX_COST_USD_PER_JOB` cho cả backend/worker/beat.
  - Frontend `new/generating`: hiển thị số lời gọi/token và cảnh báo "chưa cấu hình giá model".
  - `backend/e2e_acceptance.py`: +1 check (5e usage/cost metadata) → **51 check**.
- TESTED (offline, SQLite):
  - `cd backend && python -m pytest -q` → **270 passed, 10 skipped** (22.1s; trước 232/10).
    Mới: `tests/test_p22_eval.py` (**18 test**: dataset ≥10/đa dạng/5 đáp án/id lạ, rubric pass
    clean course, fail thiếu quiz/thiếu bài/teach quá ngắn/cảnh báo trùng câu hỏi, thresholds hợp
    lệ, judge mock ⇒ `not_run` không điểm giả, judge parse 0–4 bỏ giá trị ngoài range/khoá lạ,
    pipeline mock deterministic + label `mock`, summary, regression identical/major drop/judge
    drop/incomparable) và `tests/test_p22_cost_budget.py` (**18 test**: pricing parse/resolve
    wildcard/giá âm, cost NULL≠0, adapter ghi usage đúng kind/token/reasoning/finish_reason,
    collector cô lập, budget token/cost, `BUDGET_EXCEEDED` fatal, flush ghi event + cộng dồn job,
    pricing thiếu ⇒ NULL, flush không nhân bản, migration 0007 chain/expand-only, metadata columns,
    `GenerationOut` usage fields, worker ghi usage thật + job dừng khi vượt budget, request path
    ghi usage dù provider lỗi).
  - `python -m evals.runner --provider mock --all` → **12/12 topic pass**, 0 request, cost
    `None` (mock không tốn tiền, không có usage).
  - `cd frontend && npx tsc --noEmit` → 0 lỗi; `npm run build` → OK (9 routes).
- TESTED (PostgreSQL throwaway `p22_migration_check`):
  - `alembic upgrade head` → `0007_p22_eval_cost (head)`; `\d llm_usage_events` có đủ cột + 2
    index + FK job/user; `generation_jobs.llm_calls` NOT NULL default 0.
  - `alembic downgrade 0006_p2sr_source_research` → bảng và 4 cột bị drop (đếm = 0).
  - Seed legacy ở 0006 (user/course/job `ready`) → upgrade head → `llm_calls=0`, các cột token/
    cost NULL ⇒ **không mất dữ liệu**.
- TESTED (Docker full stack, mock): `docker compose up -d --build backend worker` +
  `E2E_BASE=http://127.0.0.1:8001 python backend/e2e_acceptance.py` → **51/51 PASS**, backend tự
  upgrade DB dev `ailp` lên 0007 (backup `backup_pre_p22_20261031_192458.sql`, 14 COPY).
- TESTED (real provider — Deploy.com `deepseek-ai/deepseek-v4.1-flash-1017`, người dùng đã duyệt):
  - `python -m evals.runner --provider openai --all --judge --yes` → **12/12 topic pass**
    (deterministic), 149 request (không tính judge), **103.984 prompt / 339.926 completion** tokens;
    thời gian 105–223s/topic. `costEstimateUsd=null` vì `.env` không cấu hình `LLM_PRICING_JSON`
    ⇒ báo cáo ghi đúng "chưa biết giá".
  - Judge: **11/12 scored**, trung bình **3.17/4**; `en-beginner-excel` **`status=error`**
    (`PROVIDER_BUDGET_EXCEEDED` do output bị cắt ở trần judge) — **không** sinh điểm giả.
    So sánh mock↔real: `comparable=false`, `passed=true` (không kết luận regression chéo provider).
  - Real Docker E2E (`LLM_PROVIDER=openai`, `E2E_GENERATION_TIMEOUT=1800`,
    `LLM_PRICING_JSON` set): **51/51 PASS**; DB ghi job thật
    `llm_calls=10, prompt=7551, completion=23146, cost≈$0.027498`; tổng `llm_usage_events`
    lesson 23 / proposal 1 / interview 1, cost ≈ $0.0638 trong phiên test.
  - Trường hợp biên gặp và xử lý: một job `PROVIDER_SCHEMA_INVALID` "mc có option trùng" ở unit_2
    (retry thủ công trong E2E chạy lại thành công); output cắt `finish_reason=length` được escalate
    budget provider như thiết kế. Đã trả `LLM_PROVIDER` về `mock` và bỏ `LLM_PRICING_JSON` sau test.
- NOT TESTED:
  - **Điểm rubric của người chấm** cho 12 topic (không có người chấm thật trong phiên này); judge
    không thay thế.
  - Độ chính xác **factual** của nội dung: rubric deterministic không kiểm tra đúng/sai chuyên môn.
  - Cost tuyệt đối chỉ đúng khi `LLM_PRICING_JSON` khớp bảng giá thực của provider.
  - Regression giữa 2 prompt version thật (chưa có baseline prompt khác).
- BLOCKED: none cho hạ tầng P2.2. Chấm chất lượng bằng người là việc cần người thật.
- Database: **có migration** `0007_p22_eval_cost` (expand-only; upgrade/downgrade/legacy-row đã
  kiểm chứng trên DB throwaway; DB dev đã backup + upgrade).
- Security: usage chỉ chứa metadata, không prompt/PII/key; `LLM_PRICING_JSON` và `LLM_API_KEY` chỉ
  ở env server; judge là evaluator, không nằm trên đường đi của người học; budget chặn job thay vì
  để tiêu vô hạn; API không lộ chi tiết provider.
- Regressions: 0. pytest 232 → **270 passed**; E2E 50 → **51/51**; build OK.
- Known limitations:
  - Judge có thể bị cắt output với course 9 bài; hiện ghi `status=error` (trung thực) chứ không
    tự chia nhỏ. Có thể nâng `LLM_MAX_OUTPUT_TOKENS_JUDGE` hoặc chấm theo batch sau.
  - `minTeachRatio`/`lessonQuizAlignment`/ngôn ngữ là **warning** (không chặn) vì mock hợp lệ có
    1 teach + 5 quiz; ngưỡng cần hiệu chỉnh bằng dữ liệu thật.
  - Chưa có dashboard chi phí tổng hợp theo user/thời gian (bảng event đã sẵn sàng truy vấn).
- PHASE GATE: **PASS cho P2.2** (rubric deterministic + dataset + cost/budget + regression + real
  eval 12/12 có bằng chứng; human rubric ghi rõ NOT TESTED/BLOCKED).
- NEXT: **P3.0 AI Tutor Core** (SSE + lesson grounding, nền P3.0b đã có) — hoặc P4.0 PDF ingestion
  nếu ưu tiên nguồn tài liệu.

## 2026-10-31 — P2.SR Source Research Agent Foundation
- Base commit: `5e5f9cd496a22e6c1b10b535efd1fdeece43c6c9` (branch `main`, working tree có P2.1 + P3.0b chưa commit)
- New commit/branch: **NOT COMMITTED** (working tree)
- Scope & decisions:
  - **Agent độc lập, không phải sub-agent IDE.** Package `backend/app/agents/source_research/` tách khỏi
    `course_service`; Course Orchestrator vẫn giữ điều phối.
  - **Không LLM trong agent phase này.** Topic analysis + ranking đều deterministic ⇒ test offline,
    không chi phí API, giải thích được từng quyết định.
  - **Agent không chạm DB.** Persistence do `services/source_research_service.py` thực hiện với
    identity/ownership server-side; agent chỉ nhận `saver` (không dùng để ghi kết quả thật).
  - **Chỉ 2 mức kiểm chứng thuộc agent** (`discovered`, `metadata_verified`). Validator ở
    `ResearchResult` **từ chối** `content_available`/`evidence_verified` ⇒ bảo đảm ở tầng dữ liệu,
    không chỉ là quy ước. Mock luôn bị ép `discovered`.
  - **Policy theo lĩnh vực**, không dùng một trust score: programming ưu tiên official docs/spec,
    medicine ưu tiên clinical guideline/systematic review/government health, general ưu tiên
    curriculum/university/textbook.
  - **Không nhân bản adapter discovery:** dùng lại `app/services/source_discovery.py` qua bridge.
  - **Mặc định TẮT** (`SOURCE_RESEARCH_ENABLED=false`, `SOURCE_RESEARCH_AUTO_LINK=false`) để bảo toàn
    regression; flag tắt ⇒ endpoint trả `503 SOURCE_RESEARCH_DISABLED`, worker không chạy agent.
- IMPLEMENTED:
  - `backend/app/agents/source_research/`: `agent.py` (workflow bounded), `schemas.py` (input/output
    contract + validator), `policies.py`, `ranking.py` (dedupe + scoring + verification), `topic.py`,
    `tools.py` (allowlist + budget + timeout + input validation), `adapters/{base,mock}.py`.
  - `backend/app/services/source_research_service.py` (mới): resolve adapter, fingerprint sha256,
    idempotent run, stale-run recovery, `link_verified_sources`, worker hook.
  - `backend/app/api/v1/research.py` (mới): 4 endpoint + CSRF + rate limit + ownership 404.
  - `backend/app/models/models.py`: `SourceResearchStatus` + `SourceResearchRun`; export trong
    `app/models/__init__.py`.
  - `backend/alembic/versions/0006_p2sr_source_research.py` (mới): bảng + enum + 3 index +
    UNIQUE(course_id, request_fingerprint); expand-only.
  - `backend/app/core/config.py`: 7 cấu hình P2.SR; `.env.example`; `docker-compose.yml` (cả 3 service).
  - `backend/app/worker/generation.py`: gọi `maybe_auto_link_for_generation` (flag-guarded, lỗi không
    làm job failed).
  - `backend/app/schemas/schemas.py`: `ResearchRequestIn` (không có courseId/ownerId), `ResearchSourceOut`,
    `ResearchRunOut`, `ResearchRunListOut`.
  - `backend/e2e_acceptance.py`: +5 check (S1–S5) chạy cả hai chế độ flag.
  - `docs/source-research-agent.md` (mới), cập nhật `architecture.md`, `database-design.md`,
    `SOPISKILL_MASTER_IMPLEMENTATION_PLAN.md`.
- TESTED (offline, SQLite):
  - `cd backend && python -m pytest -q` → **232 passed, 10 skipped** (19.72s; trước 190/9).
    Mới: `tests/test_source_research_agent.py` (**21 test**: topic analysis ví dụ "Python for AI",
    medicine policy, domain fallback, input bounds, canonical-URL dedupe, ranking official-vs-blog,
    medicine guideline-vs-blog, mock determinism + no-socket, empty catalog ⇒ insufficient, max
    sources, maxSources=20 clamp, tool budget, adapter timeout, config failure, invalid tool input,
    curated-only tool, saver), `tests/test_p2sr_integration.py` (**16 test**: persist run, idempotent
    retry, cross-user 404 (list/get/accept), flag off 503, CSRF 403, adapter failure ⇒ failed row,
    accept mock ⇒ 409, accept curated ⇒ link + DB vẫn `unverified` + re-accept không nhân bản,
    provider `web`/lạ ⇒ 503 có mã, body cấm override `courseId`/`ownerId` + bounds 422, flag off
    generation không tạo run, auto-link curated khi bật (lesson vẫn `general_ai_knowledge`), failed
    run retry không nhân bản row, toàn bộ agent vượt timeout ⇒ failed run (không treo)),
    `tests/test_p2sr_migration_contract.py` (**5 test**).
  - `cd frontend && npm run build` → OK (9 routes, không đổi UI nên bundle tương đương).
- TESTED (PostgreSQL throwaway `p2sr_migration_check`):
  - `alembic upgrade head` → exit 0 → `0006_p2sr_source_research (head)`, 14 bảng, enum
    `source_research_status`, index/UNIQUE đúng.
  - `alembic downgrade 0005_p30_source_registry` → exit 0 → bảng P2.SR và enum bị drop, 13 bảng còn lại.
  - Seed user/course/unit/lesson ở revision 0005 (`content_version=3`) → upgrade head → ORM đọc được
    `grounding=general_ai_knowledge`, `content_version=3`, course `ready` ⇒ **không mất dữ liệu**.
- TESTED (PostgreSQL race, throwaway `p2sr_race_check`):
  - `POSTGRES_TEST_URL=…/p2sr_race_check python -m pytest tests/test_p2sr_postgres_concurrency.py -q`
    → **1 passed**: 6 request đồng thời cùng fingerprint ⇒ **1 research run** (1 created, 5 reused).
- TESTED (Docker full stack + E2E, mock provider):
  - Backup trước khi rebuild: `docker exec db pg_dump` → `backup_pre_p2sr_20261031_173653.sql` (13 COPY).
  - Backend container tự chạy `alembic upgrade head` → DB dev `ailp` ở `0006_p2sr_source_research`.
  - `E2E_BASE=http://127.0.0.1:8001 python backend/e2e_acceptance.py` **flag TẮT** → **50/50 PASS**
    (S1 = 503 `SOURCE_RESEARCH_DISABLED`, S4/S5 cross-user 404 + CSRF 403).
  - Chạy lại với `SOURCE_RESEARCH_ENABLED=true SOURCE_RESEARCH_PROVIDER=mock` → **52/52 PASS**
    (S1 run completed 3 nguồn deterministic, S2 reused=true, S3 accept mock ⇒ 409).
  - Trả môi trường về mặc định (`docker compose up -d` không set env) → E2E lại **50/50 PASS**.
- NOT TESTED:
  - Nguồn thật (Crossref/OpenAlex/arXiv/web): **chưa triển khai**, không có network call nào được chạy.
  - Kiểm chứng nội dung nguồn / citation thật: **không thể** vì chưa ingest (P4).
  - LLM trong agent: không dùng; chất lượng topic analysis trên chủ đề lạ chỉ được test bằng rule.
  - UI research run: **NOT IMPLEMENTED** (chỉ API).
- BLOCKED: none cho P2.SR. P4 bị chặn bởi ingestion pipeline (chưa có).
- Database: **có migration** `0006_p2sr_source_research` (expand-only; upgrade/downgrade/legacy-row đã
  kiểm chứng trên DB throwaway; DB dev đã upgrade; backup trước khi thao tác).
- Security: ownership server-side (404); agent không truy cập DB/network/FS; adapter `web` từ chối;
  mock không bao giờ auto-link; `accept` từ chối run mock; goals/level người học **không** gửi ra
  adapter; CSRF + rate limit; log chỉ id/adapter/status/số nguồn.
- Regressions: 0. pytest 190 → **232 passed**; E2E 47 → **50/50** (flag off) và **52/52** (flag on);
  build OK; quiz/XP/progress/interview/proposal không đổi.
- Known limitations:
  - `metadata_verified` = kiểm tra **cấu trúc** metadata, không phải "nguồn đáng tin".
  - Relevance là so khớp từ khoá bề mặt; topic analysis rule-based.
  - `SOURCE_RESEARCH_PROVIDER=web` lỗi cấu hình có chủ đích.
  - Chưa có UI; chưa có eval chất lượng chọn nguồn.
- PHASE GATE: **PASS cho P2.SR** (AC01–AC13 có bằng chứng; AC13 = `docs/source-research-agent.md` §11).
- NEXT: P4.0 PDF ingestion + provenance (storage/extract/chunk/idempotent worker) trước khi bất kỳ
  `source_grounded`/`locator_verified` nào được bật.

## 2026-10-31 — P3.0b Source Registry, Evidence Contract & Source-First Integration
> Ghi chú đánh số: `docs/SOPISKILL_MASTER_IMPLEMENTATION_PLAN.md` dùng **P3.0–P3.1 cho AI Tutor**.
> Việc này là nhánh **P3.0b (Source-First foundation)** chèn trước P4 vì nó không phụ thuộc Tutor
> và là điều kiện để citation P4 có chỗ bám. Revision id giữ tên `0005_p30_source_registry`.
- Base commit: `5e5f9cd496a22e6c1b10b535efd1fdeece43c6c9` (branch `main`, working tree có P2.1 chưa commit)
- New commit/branch: **NOT COMMITTED** (working tree)
- Scope & decisions:
  - **Source-First nhưng trung thực về giới hạn:** P3.0 chỉ thêm *metadata* nguồn + contract citation.
    Chưa ingest PDF/web, chưa chunk, chưa embedding/vector ⇒ **không** có grounding thật.
  - **Bốn cấp kiểm chứng tách biệt** (metadata / locator / evidence supports claim / corroborated)
    được mã hoá thành 2 enum riêng, không gộp thành một "trust score".
  - **Model không được cấp `sourceId`** ⇒ citation chỉ do server sinh từ registry; không thể bịa.
  - **Evaluator deterministic metadata-only** (không đọc nội dung). Thiếu dữ liệu ⇒ `unknown` và
    loại khỏi mẫu số; coverage < 0.5 ⇒ `insufficient_metadata`, `weightedScore=None`.
  - `lessons.grounding` server_default `general_ai_knowledge` ⇒ bài học cũ đọc được, hiểu đúng là
    chưa kiểm chứng. Course có nguồn nhưng chưa ingest **vẫn** là `general_ai_knowledge`.
  - Discovery: interface adapter + `curated` (catalog env) + `mock` (deterministic, no network);
    adapter `web` từ chối 503 thay vì âm thầm gọi mạng.
- IMPLEMENTED:
  - `backend/app/models/models.py`: `SourceType`, `SourceVisibility`, `SourceVerificationStatus`,
    `CitationValidationStatus`, `LessonGrounding` + model `Source`, `CourseSource`,
    `LessonCitation`, cột `Lesson.grounding`.
  - `backend/alembic/versions/0005_p30_source_registry.py` (mới): 3 bảng + 1 cột + enum + index,
    `upgrade`/`downgrade` đối xứng, idempotent theo inspector.
  - `backend/app/services/source_service.py` (mới): create idempotent (dedupe_key sha256), ownership
    (public hoặc owner), link/unlink course, load cho worker scoped theo `course.user_id`.
  - `backend/app/services/source_evaluation.py` (mới): 6 tiêu chí có trọng số, công thức chuẩn hoá
    theo trọng số **có dữ liệu**, license hạn chế chặn `metadata_verified`.
  - `backend/app/services/citation_service.py` (mới): `validate_citation_locator` (source_changed /
    unavailable / unverified / rejected — **không bao giờ** evidence_supported), replace/list.
  - `backend/app/services/source_discovery.py` (mới): `curated`, `mock`, `web` placeholder;
    `get_discovery_adapter` fail rõ ràng.
  - `backend/app/services/source_context.py` (mới): build context, quyết định grounding (chỉ khi có
    excerpt thật), câu thông báo.
  - `backend/app/api/v1/sources.py` (mới): POST/GET sources, discover (khai báo trước route động),
    evaluation, POST/GET `/v1/courses/{id}/sources`.
  - `backend/app/schemas/schemas.py`: source/citation/discovery schemas; `LessonOut` +
    `grounding`/`citations`/`evidenceNotice` (backward-compatible default).
  - `backend/app/worker/generation.py`: source resolution theo course; `generate_lesson(..., source_context)`;
    ghi `grounding` + `replace_lesson_citations`; snapshot evaluation vào `course_sources`.
  - `backend/app/providers/*`: `generate_lesson` nhận `source_context` (mock + openai-compatible);
    prompt `p3.0-v1` cấm model tự tạo URL/số trang/sourceId; delimiter chống prompt injection.
  - `backend/app/core/config.py`: `source_discovery_adapter`, `source_curated_catalog`,
    `source_context_enabled`, `source_context_max_chars`.
  - Frontend: `lib/api.ts` (SourceOut/Citation + nhãn trạng thái + `isVerifiedStatus`), course page
    hiển thị danh sách nguồn + publisher/URL/version/ngày cập nhật + badge trạng thái, lesson page
    hiển thị citation + notice "chưa xác minh"; CSS mới (`.notice-box`, `.badge-muted`, `.source-list`,
    `.evidence-quote`).
  - `backend/e2e_acceptance.py`: +10 check P3.0 (11, 11b–11h, B5, B6).
- TESTED (offline):
  - `cd backend && python -m pytest -q` → **190 passed, 9 skipped** (42.27s; các lần chạy trước 44.86s và 97.41s khi máy bận). Mới: `tests/test_p30_source_first.py` (**26 test**): metadata round-trip, duplicate
    idempotent, public reuse, invalid input (6 case), CSRF, private cross-user 404, link chéo bị chặn,
    many-sources-per-course, discovery deterministic + no-socket monkeypatch, network adapter 503,
    evaluation unknown/insufficient/license, citation contract (unavailable/source_changed/rejected/
    không tự evidence_supported), lessons có/không nguồn, FK citation, source-context helpers.
  - `npx tsc --noEmit` → 0 lỗi; `npm run build` → OK (9 routes).
  - `tests/test_p30_migration_contract.py` (**4 test**): revision chain nối 0004, upgrade+downgrade
    callable, upgrade không drop cột/bảng cũ, metadata có đủ 3 bảng + `lessons.grounding` + constraints.
  - E2E (`E2E_BASE=http://127.0.0.1:8001 python backend/e2e_acceptance.py`, Docker full stack, mock)
    → **47/47 PASS**, gồm: tạo nguồn unverified, dedupe, evaluation metadata-only, link course, lesson
    có nguồn nhưng grounding=`general_ai_knowledge` + 1 citation `unverified`, answer key không lộ,
    user B bị 404 ở source/course-sources/lesson, CSRF 403.
- TESTED (migration, PostgreSQL throwaway `p30_migration_check`):
  - `alembic upgrade head` → exit 0 → 13 bảng + enum `lesson_grounding` + `lessons.grounding`
    NOT NULL default `'general_ai_knowledge'`.
  - `alembic downgrade 0004_p12_job_reliability` → exit 0 → còn 10 bảng, cột/enum P3.0 bị drop,
    enum course/job/lesson giữ nguyên.
  - Seed lesson "legacy" ở 0004 → upgrade head → ORM đọc `grounding=general_ai_knowledge`, version
    giữ nguyên ⇒ **AC08 đạt**.
  - DB dev thật (`ailp`) đã upgrade lên `0005_p30_source_registry` qua entrypoint container; backend
    health 200, E2E 47/47.
- TESTED (PostgreSQL race/idempotency, throwaway DB `p30_race_check` — đã drop sau test):
  - `POSTGRES_TEST_URL=…/p30_race_check python -m pytest tests/test_p30_postgres_concurrency.py -q`
    → **3 passed**: 8 request đồng thời tạo cùng nguồn ⇒ **1 row** (1 created, 7 reused); 6 request
    đồng thời link cùng course↔source ⇒ **1 row**; cross-user đọc nguồn private ⇒ `SourceAccessError`.
  - Regression suite PostgreSQL cũ vẫn xanh: `test_p11_postgres_concurrency.py` → 2 passed;
    `test_p12_postgres_concurrency.py` → 4 passed.
- NOT TESTED:
  - Grounding thật / locator verification / evidence-supported: **không thể** vì chưa ingest nội dung.
  - PDF ingestion, chunking, embedding, pgvector retrieval, web/arXiv fetch (P4).
  - Real-provider lesson generation **có** source_context (chỉ mock được test; không gọi API thật
    để tránh chi phí ngoài phạm vi).
  - (đã bổ sung) Concurrency race test trên PostgreSQL thật — xem mục TESTED (PostgreSQL) bên dưới.
- BLOCKED: none cho P3.0. P4 bị chặn bởi việc chưa có ingestion pipeline + storage adapter.
- Database: **có migration** `0005_p30_source_registry` (expand-only, rollback đã kiểm chứng).
- Security: ownership server-side (404, không 403 → không xác nhận tồn tại); model không nhận
  sourceId; nguồn mới luôn unverified; discovery không network; log chỉ id/type/visibility; không
  lưu secret/PII trong source; license hạn chế chặn metadata_verified.
- Regressions: 0. pytest 160 → **190 passed, 9 skipped**; E2E 37 → **47/47**; build/tsc OK; quiz/XP/progress/interview không đổi.
- Known limitations:
  - `evidence_supported`/`corroborated` **chưa từng** được tạo ra — đúng thiết kế cho P3.0.
  - `consistency` luôn `unknown`; `relevance` chỉ keyword bề mặt.
  - Chưa có UI tạo nguồn / duyệt nguồn / discover (API sẵn sàng; UI hiển thị là chính).
  - `content_hash`/`version` lưu nhưng chưa dùng để phát hiện nguồn đổi (chờ ingestion P4).
- PHASE GATE: **PASS cho P3.0 (phạm vi Source Registry + contract)** — AC01–AC11 có bằng chứng;
  AC12 (tài liệu chuyển sang RAG) ở `docs/source-first-architecture.md` §8.
- NEXT: P4.0 PDF ingestion + provenance (storage, extraction, chunking, idempotent worker) trước khi
  bật bất kỳ grounding thật nào.

## 2026-10-31 — P2.1 AI Course Generator + Pedagogy DAG
- Base commit: `5e5f9cd496a22e6c1b10b535efd1fdeece43c6c9` (branch `main`, working tree)
- New commit/branch: **NOT COMMITTED** (working tree)
- Scope & decisions:
  - **Hồ sơ người học do SERVER suy ra** (`services/pedagogy.extract_learner_profile`, rule-based, deterministic) từ chính 5 câu trả lời; **không** tin field model tự khai và **không** suy diễn thuộc tính nhạy cảm (tuổi/giới/sức khỏe/quốc tịch/tôn giáo).
  - **Curriculum = DAG prerequisite**: mỗi bài đúng 1 skill (id, tiêu đề, Bloom level, outcome); chuẩn hoá bỏ self-loop/cạnh trùng/cạnh ngược thứ tự bài; **chu trình thật ⇒ 502 `PROPOSAL_SCHEMA_INVALID`** (không tự sửa lặng lẽ). Kiểm chứng bằng Kahn topological sort.
  - Dữ liệu curriculum nằm trong `course_proposals.payload` (JSON) ⇒ **không cần migration**, proposal cũ (thiếu field) vẫn đọc được; `pedagogy.fill_skills` lấp skill thiếu để không có bài "mồ côi".
  - Generation vẫn phân cấp proposal → unit → lesson và dùng **proposal snapshot** của P1.2 (`job.proposal_version`); worker chuẩn hoá lại curriculum để proposal legacy cũng có skill/outcome.
  - **Answer key giữ nguyên contract P1.1**: LLM tạo đáp án nhưng chỉ tồn tại trong `lessons.content` (private); API vẫn trả `public_blocks`; chấm vẫn deterministic.
- IMPLEMENTED:
  - `backend/app/schemas/schemas.py`: `LearnerProfile`, `CurriculumSkill` (+`BLOOM_LEVEL`), `ProposalPayload.learnerProfile/skills/prerequisites` (optional, backward-compatible).
  - `backend/app/services/pedagogy.py` (mới): `extract_learner_profile` (level/time/style/depth + warnings), `lesson_order`, `fill_skills`, `normalize_curriculum`, `validate_curriculum` (DAG), `curriculum_summary` (topological order + Bloom cao nhất).
  - `backend/app/providers/validation.py`: `validate_proposal` gọi normalize+validate curriculum; `validate_lesson` thêm lint câu hỏi trùng và đoạn giảng lặp nguyên văn.
  - `backend/app/providers/openai_compatible_provider.py`: prompt `p2.1-v1` (interview 5 khía cạnh + cấm thông tin nhạy cảm; proposal có skills/prerequisites/Bloom; lesson có skill+prerequisite context); `_structured()` retry **bounded** khi sai schema kèm mô tả lỗi.
  - `backend/app/providers/mock_provider.py`: proposal deterministic có 4 skill + chuỗi prerequisite tuyến tính.
  - `backend/app/services/course_service.py`: server gắn `learnerProfile`, chuẩn hoá/validate curriculum trước khi lưu; map lỗi curriculum → 502.
  - `backend/app/worker/generation.py`: chuẩn hoá curriculum từ snapshot; `job.stage` theo unit (`unit_k/N`) để quan sát tiến độ phân cấp.
  - Frontend `new/proposal`: card **Hồ sơ học viên** (level/độ sâu/thời gian/ phong cách/mục tiêu/warning) + card **Lộ trình kỹ năng** (Bloom badge, "Cần học trước"); CSS `.profile-box`, `.curriculum-list`, `.muted`.
  - `backend/e2e_acceptance.py`: +2 check (3b learner profile, 3c DAG phủ đủ bài) → **37/37**; `E2E_GENERATION_TIMEOUT` để chạy cùng script với provider thật.
  - `backend/evals/real_provider_eval.py` (mới, opt-in `--yes`): eval 3 topic thật, đo schema/curriculum/lesson + latency/token; report JSON gitignored.
- TESTED (offline):
  - `python -m pytest -q` → **160 passed, 6 skipped** (25.8s). Mới: `tests/test_p21_pedagogy.py` (24 test: profile, DAG cycle/prune, lesson lint, API proposal, eval 10 topic mock) + 12 test trong `test_llm_provider.py` (prompt version/nội dung, profile trong prompt, skill context, cycle từ LLM bị từ chối, budget theo loại call, escalation bounded, schema repair bounded).
  - `npm run build` → OK (9 routes); `npx tsc --noEmit` → 0 lỗi.
  - `E2E_BASE=http://127.0.0.1:8001 python backend/e2e_acceptance.py` (mock, Docker full stack) → **37/37 PASS**.
- TESTED (real provider — Deploy.com `deepseek-ai/deepseek-v4.1-flash-1017`, được người dùng duyệt ngân sách):
  - `python -m evals.real_provider_eval --topics 3 --yes` → **3/3 topic pass** (31 request; 18.365 prompt / 63.163 completion tokens; 138–154s/topic): `vi-beginner-tech` 9/9 bài, `vi-advanced-social` 8/8 bài (10 edge), `en-advanced-eng` 8/8 bài. Trường hợp biên gặp và đã xử lý: output JSON bị cắt (`finish_reason=length`) và model trả thiếu câu hỏi (schema repair).
  - **Real E2E qua Docker + Celery worker** (`LLM_PROVIDER=openai`, `E2E_GENERATION_TIMEOUT=1200`): **37/37 PASS** — 9 bài thật, `contentVersion=2` sau retry, quiz 3/3 (XP 50), attempt idempotent, cross-user 404, stale version 409. Worker log: `llm call ok ... finish_reason=stop` ×10, `Task ... succeeded` 134s và 141s, 0 Traceback.
  - Đã **trả môi trường về `LLM_PROVIDER=mock`** sau test; E2E mock lại 37/37.
- NOT TESTED:
  - Chất lượng **sư phạm/factual** của nội dung (script chỉ đo schema/curriculum/lint deterministic; rubric người chấm thuộc P2.2).
  - Eval real quy mô lớn (10+ topic thật) và benchmark prompt version khác; chi phí tiền tệ chính xác (provider không trả giá).
  - Streaming, OCR/RAG, Tutor (ngoài phạm vi P2.1).
- BLOCKED: none.
- Database: **không migration** (curriculum nằm trong JSON payload), revision vẫn `0004_p12_job_reliability`.
- Security: profile không chứa thuộc tính nhạy cảm (có test); answer key vẫn server-only (E2E 7b `leaked=[]`); API không lộ chi tiết provider; log chỉ metadata (`finish_reason`/token), không prompt/key; API key chỉ ở `.env` và env container (không commit, không log); schema repair và escalation **bounded** để không đốt tiền.
- Regressions: 0. pytest 119 → 160; E2E 35 → 37.
- Known limitations:
  - `extract_learner_profile` là **rule-based tiếng Việt/Anh** (từ khóa); câu trả lời quá ngắn có thể thiếu time/level → warning, không bịa.
  - Curriculum là snapshot JSON: chưa có bảng skill riêng nên chưa truy vấn "skill → mastery" (P5.0 sẽ cần).
  - Provider reasoning tính `reasoning_tokens` vào `completion_tokens` ⇒ budget check phải dựa trên `finish_reason`; provider không trả `finish_reason` bị coi là truncated (an toàn hơn, có thể retry 1 lần).
- PHASE GATE: **PASS** — 6/6 acceptance P2.1 có bằng chứng (offline mock + real provider + real Docker E2E); sai chu trình DAG bị chặn; answer key không lộ; budget/lint bounded.
- NEXT: **P2.2 AI Evaluation, Safety, Quality & Cost Control** — cần rubric người chấm + ngân sách eval ≥10 topic thật.

## 2026-10-30 — P2.0 LLM Provider Infrastructure (Provider-Neutral)
- Base commit: `464e5e19d978e0afee58960a73f44451c43fbdcf` (branch `main`)
- New commit/branch: NOT COMMITTED (working tree)
- Scope & decisions:
  - **Fail-fast thay vì fallback**: provider lạ/thiếu key/model/base URL ⇒ `ProviderConfigError` ⇒ API 503 `PROVIDER_NOT_CONFIGURED`. Mock chỉ khi `LLM_PROVIDER=mock`.
  - Provider thật đã được người dùng duyệt cho smoke test: **Deploy.com** (`https://api-cdn.deploy.com/api/v1`) + model `deepseek-ai/deepseek-v4.1-flash-1017`. Key **chỉ** trong `.env` (gitignored), không commit, không log.
  - `LLM_PROVIDER` đã được đưa về `mock` sau smoke test để `docker compose up` không tự phát sinh chi phí.
  - Semantic lint **repair** case đáp án blank bị lộ trong câu (thay bằng `____`) thay vì fail — tránh đốt thêm request mà nội dung vẫn dùng được.
- IMPLEMENTED:
  - `backend/app/providers/base.py`: error taxonomy đầy đủ (`ProviderConfigError`, `ProviderAuthError`, `ProviderTimeoutError`, `ProviderRateLimitError`, `ProviderTransientError`, `ProviderBudgetError`, `SchemaInvalidError`) với `code` + `retryable`.
  - `backend/app/providers/validation.py` (mới): semantic rules interview (đúng 5, không trùng), proposal (unit/bài không trùng, có outcome), lesson (≥1 teach + ≥1 quiz, `answerIndex` bounds, option trùng, blank mask, order/match trùng khóa).
  - `backend/app/providers/openai_compatible_provider.py` (mới): adapter `/chat/completions`, timeout, retry backoff+jitter (tôn trọng `retry-after`), bounded retries, budget token, cắt input theo `LLM_MAX_INPUT_CHARS`, log metadata redacted (`provider/model/prompt_version/tokens` — không key/prompt).
  - `backend/app/providers/__init__.py`: registry `mock | openai | openai_compatible`, `provider_name()`, fail-fast.
  - `backend/app/core/config.py`: `llm_api_key/llm_base_url/llm_model/llm_timeout_seconds/llm_max_retries/llm_max_output_tokens/llm_max_input_chars` + `llm_api_key_resolved`.
  - `backend/app/api/v1/routes.py`: `_provider()` → 503 cấu hình; `course_service._generate_proposal` map `ProviderError` → 503 (không lộ chi tiết).
  - `backend/app/services/job_service.py`: `classify_error` dùng taxonomy provider (`retryable`) thay vì đoán theo kiểu exception.
  - `backend/app/worker/generation.py`: `asyncio.TimeoutError` → `ProviderTimeoutError` để retry đúng.
  - `docker-compose.yml`: truyền `LLM_API_KEY/BASE_URL/MODEL` cho backend/worker/beat.
  - `.env.example`: block cấu hình provider mới. `docs/llm-provider.md` (mới): bật/tắt, taxonomy, validation, riêng tư, rollback.
- TESTED:
  - `python -m pytest -q` → **119 passed, 6 skipped** (13.72s). Mới: `tests/test_llm_provider.py` (28 test mocked HTTP) + `tests/test_provider_config_api.py` (4 test fail-fast API) + 3 test taxonomy trong `test_job_reliability.py`.
  - Mocked HTTP coverage: valid output, JSON hỏng, non-object JSON, sai số câu hỏi, câu trùng, proposal trùng bài, `answerIndex` OOB, thiếu teach, blank lộ đáp án (repair), blank không marker, 429+retry-after (retry rồi thành công + hết retry), 5xx bounded, timeout, connection error, 401 không retry, 400 không lộ body, budget vượt trần token, content rỗng, fail-fast key/model/base URL, provider lạ không phải mock, log không chứa key/prompt, input truncation.
  - `npm run build` không đổi (backend-only phase).
  - `E2E_BASE=… python backend/e2e_acceptance.py` → **35/35 PASS** (mock vẫn là mặc định).
  - **REAL PROVIDER SMOKE TEST (được duyệt, 3 request):** Deploy.com + `deepseek-ai/deepseek-v4.1-flash-1017`
    - interview: 5 câu, schema OK, 4.79s, 150 prompt / 196 completion tokens
    - proposal: 3 unit / 12 bài / 7 outcome, 13.89s, 422 / 1879 tokens
    - lesson: 5 block (`teach`, `mc`, `blank`, `short`), 12.05s, 384 / 1319 tokens
    - Tất cả HTTP 200; log chỉ chứa metadata. Phát hiện + sửa 1 lỗi thật: LLM trả block `blank` có đáp án nằm sẵn trong câu → server mask thành `____` (có unit test).
- NOT TESTED: streaming responses; provider thứ hai (Anthropic) — không triển khai; cost estimate chính xác (provider không trả giá); P2.1 hierarchical generation bằng LLM thật.
- BLOCKED: **P2.0.3 real E2E tự động trong CI** — cần biến môi trường/ngân sách riêng; không đưa key vào CI. P2.1 real e2e cần duyệt thêm budget cho 10 topic eval.
- Database: không đổi schema (revision vẫn `0004_p12_job_reliability`).
- Security: key server-only (`.env`, gitignored, `LLM_PROVIDER=mock` mặc định); API 503 không lộ env; log redacted; input bị cắt; output vượt budget → `ProviderBudgetError`; không có nhánh fallback ngầm.
- Regressions: 0. pytest 84 → 119; E2E 35/35; build OK.
- Known limitations:
  - `LLM_MAX_OUTPUT_TOKENS` cao (1879 token cho proposal) → cần hạ xuống hoặc thêm `max_completion_tokens` theo provider nếu muốn tiết kiệm.
  - `response_format=json_object` là phần mở rộng; provider không hỗ trợ sẽ trả 400 → `SchemaInvalidError`.
  - Chưa lưu `cost_estimate` vào DB job (chỉ log token); P2.2 sẽ làm metrics/cost.
- PHASE GATE: **PARTIAL** — infrastructure + mocked tests + 1 real smoke test đạt; **BLOCKED** phần tự động hoá real-provider trong CI và P2.1 real eval.
- NEXT: P2.1 AI Course Generator + Pedagogy DAG (cần duyệt budget cho 10-topic eval trước khi chạy real).

## 2026-10-30 — P1.3 Frontend UX, Navigation & Session Isolation
- Base commit: `464e5e19d978e0afee58960a73f44451c43fbdcf` (branch `main`)
- New commit/branch: NOT COMMITTED (working tree)
- Scope & decisions:
  - **Session isolation** không chỉ ở server: client gắn `user.id` + `sessionEpoch` vào mọi query key (`useSessionQueryKey`) và `removeQueries()` khi login/logout. Không có `localStorage` user id nào còn sót.
  - Route guard là **UX** (`useRequireAuth` → `/login?next=…`); ownership vẫn do backend enforce (404).
  - Endpoint mới `GET /v1/courses` — không nhận `userId` từ client, luôn scope theo identity đã xác thực.
  - Interview reload: server không trả nội dung câu trả lời cũ (tránh lộ trên máy khác); UI hiển thị "✓ đã trả lời" cho các câu đã xong và tự nhảy tới câu kế tiếp; đủ 5 câu → chuyển thẳng proposal.
- IMPLEMENTED:
  - `backend/app/services/course_service.py::list_courses`: phân trang `limit/offset`, order theo `updated_at desc`, progress từ attempts (dùng lại `_completed_lesson_ids`), `resumeLessonId/resumeLessonTitle/lastCompletedLessonTitle`.
  - `backend/app/api/v1/routes.py`: `GET /v1/courses` (`limit` 1..50, `offset` ≥0), `CourseListOut`/`CourseListItemOut`.
  - `frontend/src/app/providers.tsx` (viết lại): `SessionProvider` (epoch), `useSessionQueryKey`, `useRequireAuth`, `useSessionRefresh`, `useRedirectAfterLogin` (chặn open redirect), `useLogout` clear cache; retry policy không retry 4xx.
  - `frontend/src/app/page.tsx`: dashboard "Khóa học của tôi" (5 gần nhất, tiến độ %, link "Học tiếp", empty/loading/error+retry).
  - `frontend/src/app/login/page.tsx`: guard-safe (`Suspense` cho `useSearchParams`), hỗ trợ `?next=`, label `htmlFor`, `role="alert"`, nút toggle `type="button"`.
  - `frontend/src/app/new/**`: route guard, session-scoped keys, interview reload logic, proposal hiển thị trạng thái `approved` và disable nút, generating phân biệt trạng thái/lỗi retryable.
  - `frontend/src/app/course/[courseId]`, `lesson/[lessonId]`: route guard, session-scoped key, invalidate `["session"]` sau khi nộp quiz.
  - `frontend/src/app/globals.css`: `.sr-only`, `.course-list`, `:focus-visible`, `prefers-reduced-motion`.
  - `frontend/src/lib/api.ts`: `fetchCourses`, type `CourseList/CourseListItem`.
  - `backend/e2e_acceptance.py`: +5 check (10, 10b, 10c, B3, B4) → **35/35**.
- TESTED:
  - `python -m pytest -q` → **84 passed, 6 skipped** (9.03s). Thêm `tests/test_courses_list.py` (6 test: scoped, pagination, param range 422, resume chuyển bài, 401, không có tham số userId).
  - `npm run build` → OK (9 routes). `npx tsc --noEmit` → không lỗi. Frontend container rebuild; `/`, `/login`, `/new`, `/course/crs_x`, `/lesson/lsn_x`, `/new/interview?courseId=crs_x` → 200.
  - `E2E_BASE=http://127.0.0.1:8001 python backend/e2e_acceptance.py` → **35/35 PASS** (10 dashboard scoped; 10b progress+resume; 10c pagination; B3 B không thấy course A; B4 B bị 404 ở generation/proposal/interview).
- NOT TESTED: browser automation thật (Playwright) cho cache isolation/login-switch; screen reader; kiểm thử mạng chập chờn trên UI; `next lint` (chưa có ESLint config, không tự tạo).
- BLOCKED: none.
- Database: không đổi schema (chỉ thêm endpoint & query), revision vẫn `0004_p12_job_reliability`.
- Security: `GET /v1/courses` bỏ qua mọi tham số `userId` (test chứng minh); guard chỉ là UX, dữ liệu vẫn 404 ở server; open-redirect chặn `//` và URL ngoài; 401 không bị retry vô hạn; không log token/cookie.
- Regressions: 0. pytest 78 → 84; E2E 30 → 35; build OK.
- Known limitations:
  - Cache isolation dựa trên TanStack Query key + `removeQueries`; nếu service worker/cache CDN được thêm sau này cần rà lại.
  - `sessionEpoch` reset khi full reload (by design — cache cũng mất theo).
  - Interview chưa cho phép sửa câu trả lời đã gửi (server không giữ bản nháp); nằm ngoài contract hiện tại.
  - Dashboard mới hiển thị 5 khóa gần nhất ở trang chủ; chưa có trang danh sách đầy đủ.
- PHASE GATE: **PASS** (A→logout→B không lộ cache; list chỉ của B; reload giữ tiến độ; build pass; E2E 35/35).
- NEXT: P2.0 LLM Provider Infrastructure (provider-neutral, mock vẫn mặc định). **ĐÃ HOÀN THÀNH** — xem entry phía trên.

## 2026-10-30 — P1.2 Reliable Generation Jobs & Safe Retries
- Base commit: `464e5e19d978e0afee58960a73f44451c43fbdcf` (branch `main`)
- New commit/branch: NOT COMMITTED (working tree)
- Scope & decisions:
  - State machine: `queued → running → ready`, và `running → queued` (transient, bounded) hoặc `→ failed` (fatal/hết lượt). Approve/retry giữ `queued` rồi dispatch.
  - **Outbox**: `dispatched_at IS NULL` = "DB đã commit nhưng broker chưa nhận". Reconciler (Celery beat, 30s) gửi lại; không bao giờ bỏ job kẹt `queued`.
  - **Không phải exactly-once**: claim nguyên tử đảm bảo *một worker chạy một lần tại một thời điểm*; redelivery là no-op.
  - `attempts_count` = số lần worker claim (bắt đầu 0, chặn bởi `max_attempts`=3). Không dùng để đếm retry của người dùng.
  - Inline fallback chỉ cho dev/test; compose đặt `GENERATION_ALLOW_INLINE_FALLBACK=false` cho backend/worker/beat.
- IMPLEMENTED:
  - `backend/app/services/job_service.py` (mới): `claim_job` (`UPDATE ... WHERE queued OR lease hết hạn RETURNING`), `renew_lease`, `is_superseded`, `finish_ready`, `fail_or_requeue`, `classify_error`, `retry_countdown` (backoff 2/4/8… chặn 60s), `dispatch_job` (broker + outbox ack + `dispatch_attempts`), `recover_stuck_jobs`, `_fail_exhausted`.
  - `backend/app/worker/generation.py` (viết lại): claim trước khi làm gì, heartbeat mỗi lesson, `asyncio.wait_for(provider.generate_lesson, timeout)`, chặn `SUPERSEDED`/`LEASE_LOST`, giữ `course_id` scalar sau rollback (fix MissingGreenlet), retry có backoff qua `fail_or_requeue`.
  - `backend/app/worker/reconcile.py` (mới) + `celery_app.beat_schedule`: reconciler định kỳ.
  - `backend/app/worker/celery_app.py`: `acks_late`, `prefetch=1`, time limits, `visibility_timeout`.
  - `backend/app/services/course_service.py`: `_lock_course_row` (`SELECT … FOR UPDATE` + `populate_existing`) trước khi kiểm tra state; `_active_job` chặn tạo 2 job; pin `proposal_version`; 409 `JOB_ALREADY_ACTIVE`.
  - `backend/app/api/v1/routes.py`: dispatch qua `job_service` (không raise khi broker lỗi); `GenerationOut` thêm `attempts`, `dispatched`, `lastErrorCode`.
  - `backend/alembic/versions/0004_p12_job_reliability.py` (mới, expand-only): 7 cột + index `(status, created_at)`.
  - `docker-compose.yml`: thêm service `beat`; `GENERATION_ALLOW_INLINE_FALLBACK=false` cho backend/worker/beat.
  - Frontend `new/generating`: `useMutation` retry (chống spam), label trạng thái tiếng Việt, hiển thị "đang chờ worker" khi `dispatched=false`, phân biệt lỗi retryable, dừng poll ở terminal state.
  - `.env.example`: 6 biến reliability. `e2e_acceptance.py`: +3 check (5b, 5c, 5d) → **30/30**.
- TESTED:
  - `python -m pytest -q` → **78 passed, 6 skipped** (10.04s). 6 skip = 2 file race PostgreSQL khi thiếu `POSTGRES_TEST_URL`.
  - `POSTGRES_TEST_URL=… pytest tests/test_p11_postgres_concurrency.py tests/test_p12_postgres_concurrency.py -q` → **6 passed** (3.21s): 10 worker claim đồng thời ⇒ đúng 1 thắng; 10 approve đồng thời ⇒ đúng 1 job; lease hết hạn ⇒ 1 worker claim lại; reconciler idempotent.
  - `npm run build` → OK. Frontend rebuild + `/`, `/login`, `/new/generating` → 200.
  - `E2E_BASE=http://127.0.0.1:8001 python backend/e2e_acceptance.py` → **30/30 PASS** (5b `dispatched=true attempts=1`; 5c retry tạo job mới; 5d retry không phá bài đã học).
  - **Failure injection trên Docker stack thật:**
    - *Redis down:* `docker compose stop redis` → approve vẫn **202**, job `queued` với `dispatched=false`, `attempts=0` (không báo thành công giả). `docker compose start redis` → beat phát reconciler sau ≤30s, log `reconciler recovered jobs count=1`, job → **ready** (`dispatch_attempts=2`).
    - *Worker chết:* force `lease_expires_at = now()-10min` trên job đang `running` → reconciler requeue, worker mới claim (`attempts_count=2`), sinh đủ **4 lessons**, không trùng.
    - *Duplicate delivery:* chạy task 2 lần cùng job → 4 lessons (không nhân đôi), job ready.
    - *Provider timeout / schema invalid:* unit test với provider giả → `PROVIDER_TIMEOUT` ⇒ requeue; `PROVIDER_SCHEMA_INVALID` ⇒ failed ngay; bài cũ giữ nguyên.
  - Alembic DB tạm: `0003 → 0004` (7 cột + index đúng), `downgrade -1` về `0003` (còn 10 cột), `upgrade head` lại OK, autogenerate ⇒ `pass`.
  - DB chính `ailp`: `0004_p12_job_reliability (head)`; 37 users / 28 courses / 64 lessons / 17 attempts / 18 jobs / 32 units (đã tăng do các lần chạy E2E/failure-injection — dữ liệu seed cũ 24 users vẫn còn).
- NOT TESTED: Celery broker failover nhiều node; real LLM provider cost/latency; load test nhiều job song song; `next lint` (Next 15 yêu cầu khởi tạo ESLint interactively — chưa cấu hình, không tự ý tạo config).
- BLOCKED: none.
- Database: revision `0004_p12_job_reliability`. Backup trước migration: `backup_pre_p12_20261030_234631.sql` (10 COPY, 130 KB, đã gitignore). Không xoá volume, không drop bảng.
- Security: ownership giữ nguyên (404 cross-user); lỗi provider được rút gọn ≤200 ký tự, không log prompt/key; không có endpoint nào cho client tự set `status` job; `JOB_ALREADY_ACTIVE` chặn double-approve cả ở DB lock.
- Regressions: 0. E2E 27 → 30 check, pytest 57 → 78.
- Known limitations:
  - Exactly-once vẫn không tuyệt đối (worker crash *sau* khi ghi lesson nhưng *trước* commit cuối → lần claim sau upsert lại theo `order_index`, nên không nhân bản; nhưng `lessons_done` có thể nhảy).
  - `_fail_exhausted` dùng chung `CourseStatus.failed` — chưa tách mã lỗi cấp course.
  - Reconciler là single beat instance; nhiều instance sẽ dispatch trùng (vô hại vì claim nguyên tử, nhưng tốn broker message).
  - Chưa có metric Prometheus/OTel (để P6).
- PHASE GATE: **PASS** (claim race + outbox recovery + bounded retry + no-false-success đều có bằng chứng chạy thật trên Docker; không mất dữ liệu).
- NEXT: P1.3 Frontend UX, Navigation & Session Isolation. **ĐÃ HOÀN THÀNH** — xem entry phía trên.

## 2026-10-30 — P1.1 Quiz Integrity, Progress, XP & Content Versioning
- Base commit: `464e5e19d978e0afee58960a73f44451c43fbdcf` (branch `main`)
- New commit/branch: NOT COMMITTED (working tree)
- Scope & decisions:
  - **PROPOSAL (policy mới)**: lesson `completed` khi có attempt đạt **≥80%** trên `contentVersion` hiện hành (`lesson_content.COMPLETION_THRESHOLD_PERCENT = 80`). Không đồng nhất `LessonStatus.ready` với "đã học".
  - **PROPOSAL (XP)**: XP tính theo `(user, lesson, contentVersion)` với mức thưởng tối đa; nộp lại/retry chỉ nhận phần chênh lệch, tổng không vượt mức tối đa ⇒ không farm XP. Sinh lại nội dung (version mới) cho phép nhận XP cho version mới.
  - **PROPOSAL (post-submit)**: `GET lesson` không bao giờ trả đáp án; response nộp bài có `results[i].solution` (đáp án) để UI hiển thị sau khi nộp.
- IMPLEMENTED:
  - `backend/app/services/lesson_content.py` (mới): public projection (loại `answerIndex`/`answer`/`acceptedAnswers`/`pairs`), shuffle ổn định theo `sha256(lessonId:contentVersion:blockId)` cho order/match + id public, grading deterministic dùng id public, `solution_for`, `is_completed`.
  - `backend/app/services/grading_service.py`: **xoá** — thay bằng `lesson_content` (một nguồn chấm duy nhất, không còn hai logic lệch nhau).
  - `backend/app/services/lesson_service.py`: ownership bằng JOIN `courses.user_id`; validate duplicate index + index ngoài bounds (422); `SELECT users.xp ... FOR UPDATE` để tuần tự hoá XP; idempotency theo `(lesson,user,clientAttemptId)` + bắt `IntegrityError` khi race; ghi `attempt.xp_awarded`; XP không vượt mức tối đa cho version.
  - `backend/app/api/v1/routes.py`: GET lesson trả `public_blocks`; attempt trả `xpEarned = attempt.xp_awarded` (không tính lại từ score); course detail nhận `user_id`.
  - `backend/app/services/course_service.py`: `_completed_lesson_ids()` tính progress từ attempts của version hiện hành; `get_course_detail` trả `progress` + `lessons[].completed`; `approve_course` set `proposal.approved_at`.
  - `backend/app/models/models.py`: `LessonAttempt.xp_awarded`, `XpEvent.content_version`, index `ix_xp_events_lesson_version`.
  - `backend/alembic/versions/0003_p11_quiz_integrity.py` (mới, expand-only): 2 cột + 1 index, idempotent theo inspector; downgrade drop đúng phần thêm.
  - `backend/app/schemas/schemas.py`: `LessonSummaryOut.completed`, `AttemptResultOut.solution`, `AttemptAnswer` `extra=forbid` + từ chối `answer` kiểu bool (chặn coerce `true`→`1`).
  - `backend/app/worker/generation.py`: chỉ tăng `content_version` khi title/nội dung **thực sự** đổi (so sánh qua chữ ký JSON để tuple/list không gây bump giả); `except Exception`.
  - Frontend `frontend/src/app/lesson/[lessonId]/page.tsx`: viết lại cho public blocks (order/match dùng id), `clientAttemptId` ổn định theo fingerprint nội dung (retry mạng không tạo attempt mới), `useMutation` + invalidate `["course"]`/`["me"]`, loading/error/retry, aria-label cho nút điều hướng.
  - Frontend `frontend/src/app/course/[courseId]/page.tsx`: hiển thị tiến độ %, badge "✓ đã học", loading/error/retry.
  - `backend/e2e_acceptance.py`: dựng đáp án từ **private content trong DB** (`E2E_PG_DSN`, không đọc public payload) + 6 check mới (7b, 8c, 8d, 9b, 9c, 9d) → **27/27**.
- TESTED:
  - `python -m pytest -q` (backend) → **57 passed, 2 skipped** (6.48s). 2 skip = test race PostgreSQL khi thiếu `POSTGRES_TEST_URL`.
  - `POSTGRES_TEST_URL=...p11_race_check python -m pytest tests/test_p11_postgres_concurrency.py -q` → **2 passed** (1.07s): 20 request đồng thời cùng `clientAttemptId` ⇒ 1 attempt, XP = 70 đúng 1 lần; 20 request với id khác nhau ⇒ 20 attempt nhưng XP vẫn 70.
  - `npm run build` → OK, 9 routes. Frontend container rebuild + `GET /lesson/...`, `/course/...`, `/login` → 200.
  - `E2E_BASE=http://127.0.0.1:8001 python backend/e2e_acceptance.py` (Docker stack, code mới) → **27/27 PASS**: gồm `7b GET lesson không lộ answer key`, `8c nộp lại không farm XP`, `8d client gửi correct=true → 422`, `9b progress từ attempt 25%`, `9c lesson được đánh dấu`, `9d stale version → 409`.
  - Alembic trên DB tạm `g0_fresh_verify`: `0002 → 0003` (2 cột + index đúng), `downgrade -1` về `0002` (cột biến mất), `upgrade head` lại OK; `alembic revision --autogenerate` ⇒ `pass` (không drift).
- NOT TESTED: LLM thật (không có key); browser automation (Playwright) cho UI; load test.
- BLOCKED: none.
- Database: revision `0003_p11_quiz_integrity` đã áp dụng trên DB chính `ailp`. Backup trước migration: `backup_pre_p11_20261030_231407.sql` (10 COPY, 107 KB). Sau migration: 24 users / 32 lessons / 6 attempts **giữ nguyên**. Downgrade path: drop 1 index + 2 cột (rows cũ `xp_awarded=0`, `content_version=NULL`); không backfill vì không tái dựng được XP lịch sử chính xác.
- Security: answer key không rời server trước khi nộp (test cả 5 loại block); client không thể gửi `correct`/field lạ (422) hay bool; ownership vẫn 404 ở course + lesson; XP dưới row lock; `solution` chỉ có trong response POST attempts.
- Regressions: E2E cũ vẫn pass (21 → 27 check, 0 fail); pytest 40 → 57 (+17); build OK.
- Known limitations:
  - `GET /v1/courses/{id}` giờ chạy thêm 1 query attempts (nhỏ, có index `(lesson_id,user_id)` sẵn có); có thể gộp aggregate sau.
  - Progress threshold 80% là PROPOSAL chưa được người dùng duyệt riêng — đổi qua hằng số `COMPLETION_THRESHOLD_PERCENT`.
  - `xp_events.content_version` NULL cho rows lịch sử (trước 0003) ⇒ các attempt cũ không được tính vào "XP đã cộng theo version" (chỉ ảnh hưởng nếu user nộp lại bài cũ sau khi có version tăng; hành vi an toàn: cộng thêm tối đa 1 lần).
  - Chưa có endpoint danh sách attempts (chỉ dùng nội bộ).
- PHASE GATE: **PASS** (6/6 acceptance criteria có bằng chứng chạy thật; race test trên PostgreSQL pass; không mất dữ liệu).
- NEXT: P1.2 Reliable Generation Jobs & Safe Retries.

## 2026-10-30 — G0 Audit, Quality Gate & Migration Consistency
- Base commit: `464e5e19d978e0afee58960a73f44451c43fbdcf` (branch `main`, HEAD == baseline, không có commit mới)
- New commit/branch: NOT COMMITTED (working tree)
- Scope & decisions: re-audit baseline, chạy lại toàn bộ test/build/E2E, kiểm tra revision Alembic trên **DB tạm**, rà code course/lesson/worker/provider để chốt backlog P1.1/P1.2. Không sửa `0001_initial.py` / `0002_auth_columns.py`.
- IMPLEMENTED:
  - `backend/alembic/env.py`: import `app.models` để `Base.metadata` có bảng thật. **Trước fix:** `alembic revision --autogenerate` trên DB vừa upgrade head sinh migration **drop toàn bộ 9 bảng** vì metadata rỗng (đã kiểm chứng bằng file autogen rồi xoá). **Sau fix:** autogenerate sinh `upgrade(): pass` (no drift). Không đổi revision nào.
- TESTED (môi trường: Windows, Python 3.13.7, Docker Compose stack đang chạy, PostgreSQL 16):
  - `python -m pytest -q` (backend) → **40 passed, 8 warnings, 3.01s** (exit 0). Cảnh báo: httpx per-request cookies deprecated; `HTTP_422_UNPROCESSABLE_ENTITY` deprecated alias.
  - `npm run build` (frontend) → **thành công**, 9 routes (`/`, `/login`, `/new*`, `/course/[courseId]`, `/lesson/[lessonId]`).
  - `E2E_BASE=http://127.0.0.1:8001 python backend/e2e_acceptance.py` → **21/21 PASS** (auth, CSRF 403, unauth 401, cross-user 404, generate 4 lessons, quiz 5/5, reload, token giả 401).
  - Docker: `docker compose ps` → 5/5 service chạy; `/health` → `{"status":"ok","env":"development","provider":"mock"}`.
  - Alembic trên **DB tạm `g0_revision_verify`** (tạo mới trong container `db`, port host 5433; **không đụng `ailp`**):
    - `alembic upgrade head` → `0002_auth_columns (head)`; 9 bảng + `alembic_version`; `users` = 10 cột, `email`/`password_hash` nullable.
    - `alembic downgrade -1` → `0001_initial`; `users` còn 8 cột (mất đúng 2 cột auth) và chỉ còn `users_external_id_key`.
    - `alembic downgrade base` → chỉ còn `alembic_version`, 0 enum type còn lại (downgrade xoá enum sạch).
    - `alembic upgrade head` lần 2 → `0002_auth_columns (head)` (forward recovery OK). DB tạm đã DROP sau kiểm tra.
  - DB chính `ailp` sau audit: `alembic_version = 0002_auth_columns`; 24 users / 20 courses / 32 lessons / 6 attempts — **không thay đổi dữ liệu**.
- NOT TESTED: backup/restore drill (P6); real LLM (không có key, ngoài scope G0); browser-based UI test.
- BLOCKED: none.
- Database: không tạo revision mới. Phát hiện lệch **không phá dữ liệu** trên DB fresh: 0001 tạo `users_email_key` (unique trên `email`) và 0002 tạo thêm `uq_users_email` → **2 unique constraint trùng chức năng** trên DB tạo mới hoàn toàn; DB chính chỉ có `uq_users_email` (vì 0001 được stamp, không chạy). Đề xuất forward-only (revision mới drop constraint thừa) khi thực sự cần — chưa làm trong G0 vì không ảnh hưởng correctness.
- Security: audit xác nhận GET lesson hiện trả **raw answer key** (`mc.answerIndex`, `blank.answer`, `short.acceptedAnswers`, thứ tự `order.items`, `match.pairs`) → chuyển thành gate bắt buộc của P1.1. Ownership course/lesson enforce ở server (cross-user 404 đã test).
- Regressions: không có (40/40, build OK, 21/21).
- Known limitations (chuyển P1.1/P1.2):
  - P1.1: progress luôn `0` và có nhánh chết `if lesson.status.value == "ready": pass` (`course_service.get_course_detail`); XP cộng mỗi attempt mới (farm được) và response tính lại `xpEarned` từ score thay vì giá trị đã ghi; idempotency attempt là check-then-insert (race → có thể IntegrityError/XP 2 lần); `CourseProposal.approved_at` không bao giờ được set khi approve; order/match dùng chính thứ tự mảng làm đáp án.
  - P1.2: không có atomic claim (`job.status in (ready,)` only, không khoá `queued`); `dispatch_generation` chạy sau `commit` và không bắt lỗi `send_task` → job kẹt `queued`; `_use_celery` chọn lúc import; `except (SchemaInvalidError, Exception)`; không retry/backoff/heartbeat; `attempts_count` chỉ tăng ở `retry_course`.
- PHASE GATE: **PASS** (baseline tái lập được; schema/revision kiểm chứng trên DB tạm; không tác động dữ liệu chính; nguy cơ migration được ghi nhận là known limitation, không cần rollback).
- NEXT: P1.1 Quiz Integrity + Progress + XP + Content Version.

## 2026-10-30 (buổi 3) — P0.5.1 Auth & Migration Stabilization

### Sửa lỗi + hardening
| Thành phần | Trạng thái | Bằng chứng |
|---|---|---|
| Hằng số HTTP sai `HTTP_422_UNAUTHORIZED` → `HTTP_422_UNPROCESSABLE_ENTITY` | IMPLEMENTED + TESTED | user_service.py; test_invalid_email_returns_422_not_401 (422 + không có WWW-Authenticate header) |
| **Bug rate limit dead-code:** `bucket.append(now)` nằm trong nhánh `if` sau `raise` → request hợp lệ không bao giờ được ghi bucket → rate limit không bao giờ block | IMPLEMENTED + TESTED | limits.py fix; test_login_rate_limited: 10× 401 rồi lần 11 → 429; test_register_rate_limited tương tự |
| Rate limit cho /auth/login (10/phút), /auth/register (10/phút), /auth/logout (30/phút) | IMPLEMENTED + TESTED | auth.py; 2 test trên |
| Rate-limit buckets clear giữa tests (fixture) | IMPLEMENTED + TESTED | conftest.py client fixture; test_rate_limit_buckets_reset_between_tests → 401 (không 429) |
| Auth resolution: deleted user + token hợp lệ → 401 USER_NOT_FOUND (không crash) | TESTED | test_valid_token_with_deleted_user_returns_401 |
| User scope trong session: /me trả đúng user đăng nhập, không leak giữa users | TESTED | test_me_after_login_same_user_no_crossuser_leak |

### Kiểm chứng migration/rollback (không đụng dữ liệu chính)
| Kiểm chứng | Kết quả |
|---|---|
| SQLite: upgrade head → downgrade base → upgrade head → current | 0002_auth_columns (head) — pass |
| PostgreSQL **temp DB riêng** `alembic_verify_tmp` (trong container db, KHÔNG phải DB chính): upgrade head → \d users có email+password_hash+uq_users_email → downgrade base → chỉ còn alembic_version | pass; temp DB đã DROP sau verify |
| DB chính `ailp`: 20 users giữ nguyên, không volume bị xóa | XÁC MINH sau verify |

### Regression P0.5.1 (Docker stack, code mới)
1. `pytest -q` → **40/40 passed** (33 cũ + 7 mới).
2. `npm run build` → ✓ Compiled successfully, 9 static pages.
3. `docker compose up -d --build backend worker` → started; `/health` → ok.
4. `e2e_acceptance.py` → **21/21 PASS**.

### Ràng buộc đã tôn trọng
- Migration 0001/0002 đã deploy **không bị sửa hash/content** — chỉ verify.
- Không xóa volume `reverseengineer_pgdata`, không mất dữ liệu (backup vẫn còn từ P0.5).
- Không tích hợp LLM thật / Tutor / RAG.

### Giới hạn còn lại
- Rate limit vẫn in-memory per-process (restart mất bucket) — distributed Redis để sau.
- `HTTP_422_UNPROCESSABLE_ENTITY` là deprecated alias trong Starlette mới (vẫn hoạt động); cân nhắc đổi sang `HTTP_422_UNPROCESSABLE_CONTENT` khi bump dependency.
- WEAK_PASSWORD của service layer hiện không thể trigger qua HTTP (Pydantic schema chặn trước với cùng điều kiện) — được test trực tiếp ở service level.

---

## 2026-10-30 (buổi 2) — P0.5 Authentication + Alembic Migration

### Backend — Auth (JWT HttpOnly cookie + Argon2id + CSRF)
| Thành phần | Trạng thái | Bằng chứng |
|---|---|---|
| POST /v1/auth/register, /login, /logout, GET /me | IMPLEMENTED + TESTED | E2E steps 0, 0b, 0d pass; pytest test_auth.py 13/13 |
| Argon2id password hashing (không plaintext) | IMPLEMENTED + TESTED | test_register_login_me_flow assert `$argon2id$` prefix |
| JWT HS256 + iss/aud/exp validation, secret server-side only | IMPLEMENTED + TESTED | test_expired_token_rejected, test_wrong_issuer_or_audience_rejected, test_tampered_token_rejected |
| get_current_user dependency (user ID từ token, không từ client header) | IMPLEMENTED + TESTED | test_fake_x_user_id_header_does_not_authenticate → 401 |
| X-User-Id demo header chỉ khi ALLOW_DEMO_HEADER=true + ENV=development | IMPLEMENTED + TESTED | compose default false; pytest chạy với false |
| CSRF double-submit cho mutating requests | IMPLEMENTED + TESTED | test_csrf_missing_on_mutation_403; E2E step 0d → 403 |
| Cross-user access → 404 | IMPLEMENTED + TESTED | test_cross_user_access_denied; E2E B/B2 → 404 |
| Ownership + luồng học sau login/reload | IMPLEMENTED + TESTED | test_login_reload_and_continue; E2E step 9 pass |

### Backend — Alembic
| Thành phần | Trạng thái | Bằng chứng |
|---|---|---|
| Alembic setup (env.py sync driver, alembic.ini) | IMPLEMENTED + TESTED | `alembic upgrade head` SQLite: 9 bảng tạo thành công |
| Migration 0001_initial (full schema, viết tay khớp models) | IMPLEMENTED + TESTED | upgrade head + downgrade base sạch (SQLite) |
| Migration 0002_auth_columns (idempotent, batch mode cho SQLite) | IMPLEMENTED + TESTED | cycle upgrade→downgrade→upgrade pass; chạy thật trên PostgreSQL DB cũ |
| Backend container chạy `alembic upgrade head` trước start | IMPLEMENTED + TESTED | Dockerfile CMD; logs không lỗi DuplicateTable sau rebuild |
| create_all chỉ còn cho SQLite (dev/test) | IMPLEMENTED + TESTED | pytest 33/33 vẫn pass |
| Migration DB cũ không mất dữ liệu | IMPLEMENTED + TESTED | backup `backup_pre_migration_20261030_221411.sql`; stamp 0001 + upgrade → 16 users + 16 courses giữ nguyên; runbook `docs/migration-runbook.md` |

### Frontend
| Thành phần | Trạng thái | Bằng chứng |
|---|---|---|
| /login page (đăng nhập + đăng ký, toggle mode) | IMPLEMENTED + TESTED | `npm run build` pass; HTTP 200 trên Docker |
| Session bằng HttpOnly cookie (KHÔNG lưu token localStorage) | IMPLEMENTED + TESTED | api.ts `credentials: "include"`; không còn getUserId() |
| CSRF header tự gửi từ csrf_token cookie | IMPLEMENTED + TESTED | api.ts getCsrfToken(); E2E 21/21 pass |
| useAuth + AuthBar (hiển thị user + XP + logout) | IMPLEMENTED | providers.tsx |
| Trang chủ yêu cầu đăng nhập trước khi tạo course | IMPLEMENTED | page.tsx render /login link khi chưa auth |

### Kiểm chứng chạy thật (2026-10-30, Docker Compose full stack)
1. `pytest -q` → **33/33 passed** (20 cũ viết lại cho auth + 13 auth mới).
2. `npm run build` → **thành công** (9 routes, có /login).
3. `docker compose up --build -d` → 5/5 containers Up (db healthy, redis healthy).
4. `python e2e_acceptance.py` → **21/21 PASS** (đã cập nhật: đăng ký/đăng nhập, CSRF, unauth 401, token giả 401, cross-user 404, generation + quiz + reload).
5. Worker: `Task ... succeeded in 0.54s`, 0 Traceback.
6. DB xác minh: users có `password_hash` (argon2id), attempts + xp_events được ghi; dữ liệu cũ 16 users/16 courses giữ nguyên sau migration.

### Các lỗi đã gặp và sửa trong P0.5
1. Alembic CLI autogenerate không chạy được với URL async + greenlet → viết migration tay từ `Base.metadata` (render qua autogenerate API).
2. Migration 0002 duplicate column trên DB mới → chuyển sang idempotent check bằng SQLAlchemy inspector.
3. SQLite không hỗ trợ ALTER ADD/DROP CONSTRAINT → `batch_alter_table` (copy-and-move) khi dialect là sqlite.
4. httpx cookie per-request deprecated warnings — không ảnh hưởng kết quả.
5. Image cũ không chứa 0002 (build trước khi tạo file) → rebuild backend rồi upgrade.

### Chưa làm / giới hạn (cập nhật)
| Thành phần | Trạng thái |
|---|---|
| AI Tutor (SSE, tool registry, allowance) | NOT IMPLEMENTED — thiết kế trong architecture.md |
| RAG Engine (pgvector, citations) | NOT IMPLEMENTED — schema预留 trong database-design.md |
| Gamification nâng cao (streak/hearts/goal/levels) | NOT IMPLEMENTED — chỉ XP cơ bản |
| Refresh token / token rotation | NOT IMPLEMENTED — access token TTL 7 ngày, đủ cho slice hiện tại |
| Adapter LLM thật (OpenAI/Anthropic/...) | NOT IMPLEMENTED — interface sẵn sàng, key qua env |
| Rate limit distributed (Redis) | NOT IMPLEMENTED — in-memory per-process, identity theo user id |
| HTTPS/deploy production | NOT IMPLEMENTED — local only (COOKIE_SECURE cần bật khi có HTTPS) |

### Khẳng định đúng mức
- Mock provider **KHÔNG phải AI thật** — nội dung sinh theo template deterministic.
- Token hết hạn sẽ bị từ chối (TESTED); chưa có refresh flow — user đăng nhập lại khi hết hạn.
- Chưa kiểm chứng security ở mức pen-test — chỉ các test case tự viết.

---

## 2026-10-30 — Slice 0 + Slice 1 hoàn thành

### Backend (FastAPI + SQLAlchemy async + Celery)
| Thành phần | Trạng thái | Bằng chứng |
|---|---|---|
| API: courses/interview/proposal/approve/generation/retry | IMPLEMENTED + TESTED | E2E 16/16 pass qua HTTP thật |
| API: lessons/attempts (grading server-side) | IMPLEMENTED + TESTED | Quiz 5/5 đúng; duplicate attempt idempotent |
| MockProvider (interview questions, proposal, lessons) | IMPLEMENTED + TESTED | Deterministic; schema validate Pydantic |
| Grading deterministic (mc/blank/order/match/short) | IMPLEMENTED + TESTED | Unit tests 9 case |
| Celery worker generation task | IMPLEMENTED + TESTED | Worker log: `Task ... succeeded in 0.11s`; 0 Traceback |
| Idempotency: course + attempt | IMPLEMENTED + TESTED | `test_duplicate_course_creation_idempotent`, `8b. Attempt idempotent` |
| Ownership check (course/lesson) | IMPLEMENTED + TESTED | User khác truy cập → 404 |
| Rate limit in-memory per-process | IMPLEMENTED + TESTED | 429 khi vượt ngưỡng (unit) |
| XP cơ bản | IMPLEMENTED + TESTED | xpEarned=70 cho 5/5 đúng (50 + 20 bonus) |
| Generation retry (upsert không trùng lesson) | IMPLEMENTED + TESTED | retry → 4 lessons unique |

### Frontend (Next.js 15 + TanStack Query)
| Thành phần | Trạng thái | Bằng chứng |
|---|---|---|
| Pages: /, /new, /new/interview, /new/proposal, /new/generating, /course/[id], /lesson/[id] | IMPLEMENTED | `npm run build` thành công, 8 routes |
| Poll generation 2s tự dừng khi ready/failed | IMPLEMENTED | refetchInterval logic |
| Quiz player 5 loại block | IMPLEMENTED | render + nộp + hiển thị kết quả/đáp án |
| Lưu userId localStorage (persistent identity) | IMPLEMENTED | reload giữ user |

### Kiểm chứng chạy thật (2026-10-30)
1. **Unit + integration tests:** `pytest tests` → **20/20 passed** (backend, SQLite in-memory).
2. **E2E local uvicorn:** `e2e_acceptance.py` → **16/16 PASS** (SQLite + inline fallback).
3. **E2E Docker Compose full stack:** `e2e_acceptance.py` → **16/16 PASS** (PostgreSQL + Redis + Celery worker thật; xác minh qua `docker compose logs worker` và query trực tiếp trong `db` container — courses/lessons/attempts/users/xp đều tồn tại trong PostgreSQL).
4. **Frontend build:** `npm run build` → thành công, serve tại :3000 (HTTP 200).
5. **Retry flow:** approve → ready → retry → job mới chạy → lessons upsert không trùng (4 unique).
6. **Cross-ownership:** user B truy cập course/lesson của user A → 404 (course + lesson).

### Các lỗi đã gặp và sửa trong quá trình
1. UUID parse lỗi vì id có prefix `crs_`/`lsn_` → thêm `parse_prefixed_uuid`.
2. SQLite in-memory mất bảng giữa các connection → `StaticPool`.
3. `asyncio.run()` trong running loop (FastAPI request) → `asyncio.create_task` fallback.
4. Pydantic union blocks không phân biệt theo `type` → `Annotated[..., Field(discriminator="type")]`.
5. SQLAlchemy relationships thiếu (`Course.units`, `Unit.lessons`) cho `selectinload`.
6. **asyncpg cross-loop:** Celery task dùng engine module-level → `RuntimeError: ... attached to a different loop` / `InterfaceError: another operation is in progress` → worker tạo engine riêng mỗi task, dispose sau. (Lỗi này đã xác minh: trước fix worker fail, sau fix `succeeded`.)
7. Celery CLI không nhận `:get_celery_app` function → tạo module `app.worker.celery_app.py`.
8. Windows host: `localhost:8001` trỏ IPv6 `[::1]` timeout 8s/conn → dùng `127.0.0.1`. (Môi trường, không phải bug app.)

### Chưa làm / giới hạn
| Thành phần | Trạng thái |
|---|---|
| AI Tutor (SSE, tool registry, allowance) | NOT IMPLEMENTED — thiết kế trong architecture.md |
| RAG Engine (pgvector, citations) | NOT IMPLEMENTED — schema预留 trong database-design.md |
| Gamification nâng cao (streak/hearts/goal/levels) | NOT IMPLEMENTED — chỉ XP cơ bản |
| Auth JWT/OAuth | NOT IMPLEMENTED — demo user qua header `X-User-Id` |
| Adapter LLM thật (OpenAI/Anthropic/...) | NOT IMPLEMENTED — interface sẵn sàng, key qua env |
| Alembic migration | NOT IMPLEMENTED — dùng `create_all` (đủ cho slice này; migration cần khi schema ổn định) |
| Content versioning nâng cao (regenerate giữ attempts) | NOT IMPLEMENTED — contentVersion đã có trong schema |
| Rate limit distributed (Redis) | NOT IMPLEMENTED — in-memory per-process |
| HTTPS/deploy production | NOT IMPLEMENTED — local only |

### Khẳng định đúng mức
- Mock provider **KHÔNG phải AI thật** — nội dung sinh theo template deterministic. Nhãn "AI" chỉ đúng khi bật adapter thật.
- Không kiểm chứng giả thuyết RAG hay thuật toán backend của hệ thống được phân tích — chỉ tham khảo hình thái nghiệp vụ (interview 5 câu, proposal, poll generation, batch attempts) từ 2 báo cáo REA.
