# SopiSkill — Neuro-Symbolic AI Learning Platform

[![CI](https://github.com/XuanHuu2906/SopiSkill/actions/workflows/ci.yml/badge.svg)](https://github.com/XuanHuu2906/SopiSkill/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21%20LTS-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot 3.4](https://img.shields.io/badge/Spring%20Boot-3.4-6DB33F?logo=springboot&logoColor=white)
![FastAPI](https://img.shields.io/badge/Python-FastAPI-009688?logo=fastapi&logoColor=white)
![Next.js 15](https://img.shields.io/badge/Next.js-15-000000?logo=nextdotjs&logoColor=white)

Nền tảng học tập cá nhân hóa ứng dụng AI: biến chủ đề bất kỳ hoặc tài liệu cá nhân (`.pdf`, `.docx`, `.epub`, `.md`, `.txt`) thành khóa học vi mô có cấu trúc (**Phỏng vấn → Đề cương → Sinh bài học → Reel giảng bài → Ôn tập Active Recall & Sopi Tutor Socratic**).

> SopiSkill là dự án độc lập. Mọi phân tích sản phẩm tham khảo chỉ dùng để đối chiếu hành vi người dùng; không sao chép mã nguồn, tài sản hay prompt độc quyền.

---

## Tính năng nổi bật

- **Tạo khóa học từ chủ đề hoặc tài liệu riêng (Multi-Format & Section-Scoped):**
  - Tải lên trực tiếp **PDF, Word (`.docx`), EPUB, Markdown (`.md`), văn bản (`.txt`)** (tối đa `25 MB`, trích xuất an toàn với `defusedxml` & chống zip-bomb).
  - Tự động tóm tắt cấu trúc tài liệu (`sourceBrief.sections`) và cho phép **tick chọn đúng các chương/mục muốn học** để Interview, Planner và Lesson Generator bám sát phạm vi đã chọn.
- **Kho tri thức mở (Open Library Knowledge Foundation):**
  - Hỗ trợ Hybrid RAG (`pgvector` HNSW + BM25 RRF) kèm cầu nối truy vấn song ngữ **Việt ↔ Anh** và cô lập tuyệt đối giữa thư viện công cộng (`system:public_library`) với nguồn riêng tư của từng user.
  - Đã kiểm chứng nạp **491 giáo trình/tài liệu mở** (`545.425` chunks sạch, `3.202` hình minh họa WebP trên MinIO) với kiểm định citation locator tất định.
- **Neuro-Symbolic Adaptive ITS & Dual-Process Grading (Phase 11 + 11F):**
  - **Bayesian Mastery × FSRS-6 DSR × Soft-Evidence Beta:** Theo dõi độ thành thạo theo từng khái niệm (Q-Matrix 2–3 khái niệm/bài), chuyển giao tri thức xuyên khóa học (`rag.learner_concept_vectors`), 100% Active Recall tại `/review` và Open Learner Model (OLM) 3 màn hình.
  - **2-Try Graduated Hint (`0 Answer Key Leak`):** Đáp án luôn khóa trên server; lần sai 1 chỉ gợi ý chẩn đoán + số ý cốt lõi đạt được, lần sai 2+ mới mở đáp án và bảng kiểm `keyPointChecks`.
  - **Dual-Process `System-1 Jev` + `System-2 LLM`:** Chấm câu tự luận theo thác tin cậy (Confidence-Gated Cascade), chặn bẫy phủ định & prompt injection, QA kiểm lỗi quiz song song, và tiền phân loại Sopi Tutor `<400ms` (khóa cứng Socratic khi phát hiện câu đáp án).
- **Hệ thống 8 AI Agents & Sopi Socratic Tutor (SSE):**
  - 8 Agent chuyên biệt (Source Research, Source Brief, Interview & Planner, Lesson Generator, 2-Tier Validator/QA, Reel Script, Short-Answer Grader, Sopi Tutor 6 tools).
  - Sopi Tutor streaming SSE hỗ trợ `Last-Event-ID` reconnect đa pod và `/stop` tức thì qua Redis Pub/Sub.
- **Multimodal GenUI & 2-Phase Narrated Reel Engine:**
  - Hiển thị công thức KaTeX, khối code tô màu cú pháp, 6 loại hình vẽ/đồ thị hàm số tương tác (`FunctionPlotSvg` zero-`eval` với thanh trượt tham số) và hình gốc xác thực từ MinIO.
  - **Reel Player** phát 11 loại scene kèm giọng đọc TTS đồng bộ phụ đề karaoke theo từng từ và bộ nhớ đệm ngoại tuyến (IndexedDB + Service Worker).

---

## Kiến trúc Polyglot

| Thành phần | Công nghệ & Vai trò |
|---|---|
| **`frontend/`** | Next.js 15, TypeScript, TanStack Query, KaTeX, IndexedDB Offline + Service Worker (PWA). |
| **`core-api/`** | Spring Boot 3.4 (Java, Virtual Threads), REST API `/v1/*`, JWT HttpOnly + CSRF + Argon2id, Rate Limiting, Gamification, Bayesian Mastery & FSRS-6, Flyway (`V1..V11` trên schema `core`). |
| **`ai-engine/`** | Python FastAPI (`ai-api` nội bộ ký HMAC) + Redis Streams workers (`ai-worker-llm`, `ai-worker-ingest`), 8 Agents, Hybrid RAG `pgvector`, System-1 Jev, Reel Compiler & TTS, Alembic (`0001..0004` trên schema `rag`). |
| **Hạ tầng dữ liệu** | PostgreSQL 16 (`pgvector/pgvector:pg16`), Redis 7 (Streams + Pub/Sub + Rate Limit), MinIO S3 (tài liệu nguồn, hình minh họa WebP, audio Reel). |
| **Triển khai K8s** | Helm Chart production-grade (`deploy/k8s/sopiskill/`) với HPA, KEDA `ScaledObject` theo Redis Streams, Split Nginx Ingress (tắt buffering riêng cho SSE), Migration Hook & Maintenance CronJob. |

> Mặc định tất cả provider chạy ở chế độ **`mock` (`0đ` chi phí)**: `LLM_PROVIDER=mock`, `SYSTEM_ONE_PROVIDER=mock`, `TTS_PROVIDER=mock`, `EMBEDDING_PROVIDER=hashing`. Khi có API key, chuyển sang `deepseek` / `openai_compatible` / `jev` / `local` qua biến môi trường trong `.env`.

---

## Chạy nhanh bằng Docker Compose (Polyglot Stack)

```bash
cp .env.example .env
# Sinh secret cho JWT và xác thực nội bộ trong .env nếu cần
docker compose -f deploy/docker-compose.yml up -d --build --wait
```

| Dịch vụ | Địa chỉ local mặc định |
|---|---|
| Frontend (Next.js) | `http://127.0.0.1:3010` |
| Core API (Spring Boot) | `http://127.0.0.1:8080` (`/ready`) |
| AI Engine API (nội bộ) | `http://127.0.0.1:8010` (`/ready`) |
| PostgreSQL 16 + pgvector | `127.0.0.1:5439` |
| Redis 7 | `127.0.0.1:6380` |
| MinIO S3 / Console | `127.0.0.1:9010` / `http://127.0.0.1:9011` |

> **Lưu ý Windows/WSL2:** Ưu tiên dùng `127.0.0.1` thay cho `localhost` để tránh độ trễ phân giải IPv6 `[::1]`.

---

## Kiểm thử & Đánh giá

### 1. AI Engine (Python `pytest` + `bandit`)
```bash
cd ai-engine
../backend/.venv/bin/python -m pytest -v -k "not test_live_"
../backend/.venv/bin/python -m bandit -r app scripts -q
```

### 2. Core API (Spring Boot Maven)
```bash
cd core-api
# Unit tests không cần DB
./mvnw -B test -Dtest="*BriefScopingTest,*ProjectorTest,*SchedulerTest,*MasteryServiceTest" -q

# Full integration suite (yêu cầu PostgreSQL 5439 + Redis 6380 đang chạy)
./mvnw -B test
```

### 3. Frontend (Lint, Typecheck, Build & Playwright E2E)
```bash
cd frontend
npm ci
npm run lint          # eslint . --max-warnings=0
npm run typecheck     # tsc --noEmit
NEXT_PUBLIC_API_URL=http://127.0.0.1:8080 npm run build

# E2E trên stack Docker đang chạy (kèm axe-core WCAG 2.1 AA)
E2E_REUSE_SERVERS=1 E2E_BACKEND_PORT=8080 E2E_FRONTEND_PORT=3010 npm run test:e2e
```

### 4. Bộ thực nghiệm đánh giá học thuật (`0đ` offline / tùy chọn `--live`)
```bash
cd ai-engine
../backend/.venv/bin/python tests/eval/eval_adaptive_its.py --write-report
../backend/.venv/bin/python tests/eval/eval_system1_jev.py
../backend/.venv/bin/python tests/eval/eval_library_course_quality.py
```

---

## API chính (`/v1`)

| Method | Endpoint | Mô tả |
|---|---|---|
| `POST` | `/v1/auth/register`, `/v1/auth/login`, `/v1/auth/logout` | Xác thực HttpOnly JWT + CSRF |
| `POST` | `/v1/sources/upload` | Cấp presigned URL tải lên `.pdf`, `.docx`, `.epub`, `.md`, `.txt` (`<= 25 MB`) |
| `POST` | `/v1/sources/{sourceId}/ingest` | Kích hoạt trích xuất, lập chỉ mục RAG & sinh `sourceBrief` |
| `GET` | `/v1/sources/discover` | Tìm giáo trình/nguồn công cộng xếp hạng sư phạm |
| `GET` | `/v1/library/figures/{sourceId}/{figureId}` | Proxy hình minh họa WebP từ MinIO (kiểm quyền sở hữu/public) |
| `POST` | `/v1/courses` | Tạo khóa học từ chủ đề hoặc `sourceId` + tùy chọn `selectedSectionAnchors` |
| `POST` | `/v1/courses/{id}/interview/answer` | Trả lời phỏng vấn chẩn đoán đầu vào |
| `GET` / `POST` | `/v1/courses/{id}/proposal`, `/approve`, `/generation` | Xem/duyệt đề cương và theo dõi tiến độ sinh bài học |
| `GET` | `/v1/lessons/{id}` & `/reel/audio/{clipId}` | Lấy `publicBlocks` (`0` answer keys), `citations`, `attributions` và Reel |
| `POST` | `/v1/lessons/{id}/check`, `/attempts` | Kiểm tra từng câu (2-Try Hint) & nộp bài chấm server-side |
| `POST` | `/v1/courses/{id}/tutor/stream`, `/stop` | Sopi Socratic Tutor SSE (hỗ trợ `Last-Event-ID` & hủy đa pod) |
| `GET` / `POST` | `/v1/reviews/due`, `/v1/reviews/{cardId}/submit` | Ôn tập Active Recall chuẩn FSRS-6 DSR |
| `GET` | `/v1/me/knowledge-map` | Bản đồ tri thức (OLM) & Sổ lỗi sai |

Chi tiết đầy đủ: [`contracts/public-api.yaml`](contracts/public-api.yaml) và [`contracts/internal-ai.yaml`](contracts/internal-ai.yaml).

---

## Tài liệu kỹ thuật

- [`docs/development-progress.md`](docs/development-progress.md) — Nhật ký tiến độ & bằng chứng kiểm thử đầy đủ từng phase
- [`docs/spring-boot-python-k8s-architecture.md`](docs/spring-boot-python-k8s-architecture.md) — Kiến trúc Polyglot & Kubernetes Helm/KEDA
- [`docs/open-library-knowledge-foundation-plan.md`](docs/open-library-knowledge-foundation-plan.md) — Thiết kế kho tri thức mở & Hybrid RAG
- [`docs/multimodal-formulas-code-figures-plan.md`](docs/multimodal-formulas-code-figures-plan.md) — Multimodal LaTeX, Code, Interactive Plot & MinIO Figures
- [`docs/phase11-ablation-benchmark-report.md`](docs/phase11-ablation-benchmark-report.md) — Báo cáo thực nghiệm Neuro-Symbolic ITS (`M0..M4`)
- [`docs/phase11f-system1-jev-eval-report.md`](docs/phase11f-system1-jev-eval-report.md) — Báo cáo thực nghiệm Dual-Process System-1 Jev (`G0..G3`)
- [`docs/llm-provider.md`](docs/llm-provider.md) — Cấu hình LLM provider & fallback
