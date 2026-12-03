const API_URL = process.env.NEXT_PUBLIC_API_URL ?? "http://localhost:8000";
export const API_BASE = API_URL;

export class ApiError extends Error {
  code: string;
  status: number;
  details?: Record<string, unknown>;

  constructor(status: number, code: string, message: string, details?: Record<string, unknown>) {
    super(message);
    this.status = status;
    this.code = code;
    this.details = details;
  }
}

function getCsrfToken(): string {
  if (typeof document === "undefined") return "";
  const match = document.cookie.match(/(?:^|;\s*)csrf_token=([^;]*)/);
  return match ? decodeURIComponent(match[1]) : "";
}

export async function api<T>(
  path: string,
  options: { method?: string; body?: unknown; headers?: Record<string, string> } = {}
): Promise<T> {
  const method = options.method ?? "GET";
  const headers: Record<string, string> = { ...(options.headers ?? {}) };
  if (options.body !== undefined) headers["Content-Type"] = "application/json";
  if (method !== "GET" && method !== "HEAD") {
    headers["X-CSRF-Token"] = getCsrfToken();
  }

  const res = await fetch(`${API_URL}${path}`, {
    method,
    headers,
    body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
    credentials: "include",
    cache: "no-store",
  });

  if (!res.ok) {
    // 401 ở bất kỳ call nào nghĩa là phiên đã hết — các trang có guard UX sẽ
    // điều hướng sang /login; không cache/giữ dữ liệu cũ của user trước đó.
    let code = "HTTP_ERROR";
    let message = res.statusText;
    let details: Record<string, unknown> | undefined;
    try {
      const data = await res.json();
      if (typeof data.detail === "string") {
        message = data.detail;
      } else if (data.detail?.code) {
        code = data.detail.code;
        message = data.detail.message ?? message;
        if (typeof data.detail === "object") {
          details = data.detail as Record<string, unknown>;
        }
      }
    } catch {
      // ignore json parse errors
    }
    throw new ApiError(res.status, code, message, details);
  }
  if (res.status === 204) return undefined as T;
  return res.json() as Promise<T>;
}

export function newClientId(prefix: string): string {
  return `${prefix}-${crypto.randomUUID().replace(/-/g, "").slice(0, 20)}`;
}

// ---------- Auth ----------

export interface AuthUser {
  id: string;
  email: string | null;
  displayName: string;
  xp: number;
  avatar?: "happy" | "graduate" | "curious" | "wink" | "excited";
  locale?: string;
  appLanguage?: string;
  lessonLanguage?: string;
  onboardedAt?: string | null;
  onboardingProfile?: {
    roles: string[];
    topics: string[];
    learningStyles: string[];
    goals: string[];
  } | null;
}

export async function fetchMe(): Promise<AuthUser | null> {
  try {
    return await api<AuthUser>("/v1/auth/me");
  } catch (err) {
    if (err instanceof ApiError && (err.status === 401 || err.status === 503)) {
      return null;
    }
    throw err;
  }
}

export async function loginRequest(
  email: string,
  password: string
): Promise<AuthUser> {
  return api<AuthUser>("/v1/auth/login", {
    method: "POST",
    body: { email, password },
  });
}

export async function registerRequest(
  email: string,
  password: string
): Promise<AuthUser> {
  return api<AuthUser>("/v1/auth/register", {
    method: "POST",
    body: { email, password },
  });
}

export type CourseLanguage = "vi" | "en";

export interface CourseListItem {
  id: string;
  topic: string;
  status: string;
  language?: CourseLanguage;
  createdAt: string | null;
  updatedAt: string | null;
  progress: { completed: number; total: number; percent: number };
  resumeLessonId: string | null;
  resumeLessonTitle: string | null;
  lastCompletedLessonTitle: string | null;
}
export interface CourseList {
  items: CourseListItem[];
  total: number;
  limit: number;
  offset: number;
  hasMore: boolean;
}

export function fetchCourses(limit = 20, offset = 0): Promise<CourseList> {
  return api<CourseList>(`/v1/courses?limit=${limit}&offset=${offset}`);
}

// ---------- Source Registry (P3.0) ----------

export interface SourceBriefSection {
  anchor: string;
  heading: string;
  gist: string;
}

export interface SourceBrief {
  what: string;
  claims: string[];
  notation: string[];
  assumes: string[];
  sections: SourceBriefSection[];
}

export interface SourceOut {
  id: string;
  sourceType: string;
  title: string;
  canonicalUrl: string | null;
  author: string | null;
  publisher: string | null;
  publicationDate: string | null;
  sourceUpdatedAt: string | null;
  retrievedAt: string | null;
  language: string | null;
  version: string | null;
  visibility: string;
  licenseInfo: string | null;
  contentHash: string | null;
  verificationStatus: string;
  ownerId: string | null;
  createdAt: string | null;
  brief?: SourceBrief | null;
  wordCount?: number | null;
  durationMinutes?: number | null;
  suggestedTopic?: string | null;
  rejectReason?: string | null;
}

export interface CourseSourceList {
  items: { courseId: string; source: SourceOut; evaluation: unknown; linkedAt: string | null }[];
  total: number;
  groundingAvailable: boolean;
  contentIngested: boolean;
  notice: string | null;
}

export interface Citation {
  citationId: string;
  sourceId: string;
  sourceVersion: string | null;
  chunkId: string | null;
  pageNumber: number | null;
  sectionAnchor: string | null;
  evidenceText: string | null;
  validationStatus: string;
  sourceTitle: string | null;
  sourceUrl: string | null;
  sourceVerificationStatus: string | null;
}

export function fetchCourseSources(courseId: string): Promise<CourseSourceList> {
  return api<CourseSourceList>(`/v1/courses/${courseId}/sources`);
}

const VERIFICATION_LABEL: Record<string, string> = {
  unverified: "Chưa xác minh",
  pending_review: "Chờ review",
  metadata_verified: "Metadata đã kiểm tra",
  locator_verified: "Vị trí trích dẫn đã kiểm tra",
  evidence_supported: "Có bằng chứng hỗ trợ",
  corroborated: "Được nguồn khác xác nhận",
  rejected: "Bị từ chối",
};

const VALIDATION_LABEL: Record<string, string> = {
  unverified: "Chưa kiểm chứng",
  locator_verified: "Đã kiểm tra vị trí",
  evidence_supported: "Có bằng chứng",
  unavailable: "Không có nội dung để kiểm tra",
  source_changed: "Nguồn đã đổi phiên bản",
  rejected: "Không hợp lệ",
};

export function verificationLabel(status: string): string {
  return VERIFICATION_LABEL[status] ?? status;
}

export function citationStatusLabel(status: string): string {
  return VALIDATION_LABEL[status] ?? status;
}

/** Nhãn "đã xác minh" chỉ đúng khi nguồn đã qua kiểm tra metadata/vị trí. */
export function isVerifiedStatus(status: string): boolean {
  return ["metadata_verified", "locator_verified", "evidence_supported", "corroborated"].includes(
    status
  );
}

export async function logoutRequest(all = false): Promise<void> {
  const qs = all ? "?all=true" : "";
  await api<void>(`/v1/auth/logout${qs}`, { method: "POST" });
}

// ---------- AI Tutor (P3.0) ----------

export interface TutorCitation {
  chunkId: string;
  sourceId: string;
  documentId?: string | null;
  pageNumber?: number | null;
  charStart?: number | null;
  charEnd?: number | null;
  sectionAnchor?: string | null;
  textHash?: string | null;
  sourceTitle?: string | null;
  sourceVersion?: string | null;
  evidenceText?: string | null;
  validationStatus: string;
  /** P4.1 LUÔN false: locator_verified chỉ xác minh vị trí, không xác minh claim. */
  evidenceSupported: boolean;
}

export interface TutorMessage {
  id: string;
  role: "user" | "assistant";
  status: string;
  content: string;
  contextRef: Record<string, unknown> | null;
  errorCode: string | null;
  finishReason: string | null;
  citations: TutorCitation[];
  visuals?: Record<string, unknown>[];
  capabilities?: string[];
  createdAt: string | null;
}

export interface TutorThread {
  id: string;
  courseId: string;
  lessonId: string | null;
  kind?: "course" | "anchor" | "task";
  anchorKey?: string | null;
  title: string;
  messageCount: number;
  createdAt: string | null;
  updatedAt: string | null;
  messages: TutorMessage[];
  actions?: TutorAction[];
  replaySupported: boolean;
  notice: string | null;
}

export interface TutorThreadSummary {
  id: string;
  courseId: string;
  lessonId: string;
  title: string;
  messageCount: number;
  createdAt: string | null;
  updatedAt: string | null;
}

export interface TutorThreadList {
  items: TutorThreadSummary[];
  total: number;
}

export function fetchTutorThreads(courseId: string): Promise<TutorThreadList> {
  return api<TutorThreadList>(`/v1/courses/${courseId}/tutor/threads`);
}

export function fetchTutorThread(
  courseId: string,
  threadId: string
): Promise<TutorThread> {
  return api<TutorThread>(
    `/v1/courses/${courseId}/tutor/threads/${threadId}`
  );
}

export type TutorEntryPoint =
  | "tab"
  | "wrong_answer"
  | "teach_block"
  | "term"
  | "path_harder"
  | "proposal";

export interface TutorAction {
  actionId: string;
  id?: string;
  messageId?: string;
  toolName: string;
  status: "pending" | "confirmed" | "declined" | "preparing" | "ready" | "failed" | "unavailable";
  payload?: { unitId?: string; unitTitle?: string };
  preview?: { unitTitle?: string; direction?: string; summary?: string; changes?: string[] };
  jobId?: string | null;
}

export interface GlobalTutorSession {
  id: string;
  courseId: string;
  lessonId: string | null;
  courseTopic: string;
  kind: "course" | "anchor" | "task";
  anchorKey: string | null;
  title: string;
  sealed: boolean;
  messageCount: number;
  createdAt: string | null;
  updatedAt: string | null;
}

export interface GlobalTutorSessionList {
  items: GlobalTutorSession[];
  thisWeek: GlobalTutorSession[];
  earlier: GlobalTutorSession[];
  total: number;
}

export function fetchGlobalTutorSessions(limit = 30): Promise<GlobalTutorSessionList> {
  return api<GlobalTutorSessionList>(`/v1/tutor/sessions?limit=${limit}`);
}

export function fetchTutorAction(courseId: string, actionId: string): Promise<TutorAction> {
  return api<TutorAction>(`/v1/courses/${courseId}/tutor/actions/${actionId}`);
}

export function confirmTutorAction(courseId: string, actionId: string): Promise<TutorAction> {
  return api<TutorAction>(`/v1/courses/${courseId}/tutor/actions/${actionId}/confirm`, {
    method: "POST",
  });
}

export function declineTutorAction(courseId: string, actionId: string): Promise<TutorAction> {
  return api<TutorAction>(`/v1/courses/${courseId}/tutor/actions/${actionId}/decline`, {
    method: "POST",
  });
}

export interface TutorStreamEvent {
  id?: string;
  event:
    | "delta"
    | "done"
    | "error"
    | "heartbeat"
    | "cancelled"
    | "tool"
    | "visual"
    | "citations"
    | "confirm"
    | "proposal_revised"
    | "restarted";
  data: {
    streamId?: string;
    messageId?: string;
    threadId?: string;
    seq?: number;
    text?: string;
    code?: string;
    message?: string;
    retryable?: boolean;
    finishReason?: string;
    replayed?: boolean;
    reason?: string;
    partial?: boolean;
    name?: string;
    capability?: string;
    status?: string;
    summary?: string;
    durationMs?: number;
    visualIndex?: number;
    figure?: Record<string, unknown>;
    // Phase 5 confirm / proposal_revised / restarted payloads
    actionId?: string;
    toolName?: string;
    payload?: Record<string, unknown>;
    preview?: { unitTitle?: string; direction?: string; summary?: string; changes?: string[] };
    version?: number;
    approved?: boolean;
    content?: string;
    // Frame `citations` (P4.1): chỉ chứa id đã verify server-side.
    citations?: TutorCitation[];
    unverified?: Array<{
      chunkId: string;
      sourceId: string;
      sourceTitle?: string | null;
      pageNumber?: number | null;
      sectionAnchor?: string | null;
      validationStatus: string;
    }>;
    insufficientEvidence?: boolean;
    usage?: {
      promptTokens: number | null;
      completionTokens: number | null;
      known: boolean;
    } | null;
  };
}

export interface TutorUsage {
  courseId: string;
  windowSeconds: number;
  used: { messages: number; tokens: number };
  limits: { messagesPerDay: number; tokensPerDay: number; maxConcurrentStreams: number };
  remaining: { messages: number | null; tokens: number | null };
  runningStreams: number;
  tokensKnown: boolean;
}

export interface TutorStopResult {
  messageId: string;
  status: string;
  providerStopGuaranteed: boolean;
  notice: string | null;
}

export function fetchTutorUsage(courseId: string): Promise<TutorUsage> {
  return api<TutorUsage>(`/v1/courses/${courseId}/tutor/usage`);
}

/**
 * Yêu cầu server dừng một câu trả lời đang stream (P3.1).
 *
 * Đây là dừng **best-effort**: server ngừng vòng stream của chính nó ở lần kiểm
 * tra kế tiếp, nhưng KHÔNG hoàn chi phí/token provider đã sinh. Client vẫn nên
 * abort `fetch` để giải phóng kết nối.
 */
export async function stopTutorMessage(
  courseId: string,
  messageId: string
): Promise<TutorStopResult> {
  const res = await fetch(
    `${API_URL}/v1/courses/${courseId}/tutor/messages/${messageId}/stop`,
    {
      method: "POST",
      headers: { "X-CSRF-Token": getCsrfToken() },
      credentials: "include",
      cache: "no-store",
    }
  );
  if (!res.ok) {
    let code = "HTTP_ERROR";
    let message = res.statusText;
    try {
      const data = await res.json();
      if (data.detail?.code) {
        code = data.detail.code;
        message = data.detail.message ?? message;
      }
    } catch {
      // ignore
    }
    throw new TutorStreamError(res.status, code, message);
  }
  return (await res.json()) as TutorStopResult;
}

export class TutorStreamError extends Error {
  code: string;
  status: number;

  constructor(status: number, code: string, message: string) {
    super(message);
    this.code = code;
    this.status = status;
  }
}

/**
 * Mở một lượt hỏi tutor và đọc SSE thật của SopiSkill.
 *
 * - Không dùng EventSource: cần POST + CSRF header + cookie session.
 * - `signal` để client hủy stream (server ghi `cancelled`, KHÔNG cam kết dừng
 *   tính phí phía provider).
 * - `onThreadId` nhận thread id từ response header trước delta đầu tiên.
 * - Parse đúng chuẩn frame (`id:`, `event:`, `data:`) và xử lý data nhiều dòng.
 */
async function consumeSseBody(
  body: ReadableStream<Uint8Array>,
  handlers: {
    onEventId?: (eventId: string) => void;
    onEvent: (event: TutorStreamEvent) => void;
  }
): Promise<void> {
  const reader = body.getReader();
  const decoder = new TextDecoder("utf-8");
  let buffer = "";

  while (true) {
    const { value, done } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });

    let boundary = buffer.indexOf("\n\n");
    while (boundary !== -1) {
      const rawFrame = buffer.slice(0, boundary);
      buffer = buffer.slice(boundary + 2);
      boundary = buffer.indexOf("\n\n");

      let eventName = "message";
      let eventId: string | undefined;
      const dataLines: string[] = [];
      for (const line of rawFrame.split("\n")) {
        if (line.startsWith("id:")) eventId = line.slice(3).trim();
        else if (line.startsWith("event:")) eventName = line.slice(6).trim();
        else if (line.startsWith("data:")) dataLines.push(line.slice(5).trimStart());
      }
      if (eventId) handlers.onEventId?.(eventId);
      if (dataLines.length === 0) continue;
      let parsed: unknown;
      try {
        parsed = JSON.parse(dataLines.join("\n"));
      } catch {
        continue; // frame hỏng: bỏ qua, không làm crash UI
      }
      handlers.onEvent({
        id: eventId,
        event: eventName as TutorStreamEvent["event"],
        data: parsed as TutorStreamEvent["data"],
      });
    }
  }
}

export async function streamTutorMessage(
  courseId: string,
  body: {
    clientMessageId: string;
    threadId: string | null;
    text: string;
    contextRef?: { lessonId: string; blockIndex: number } | null;
    entryPoint?: TutorEntryPoint;
    contextLabel?: string;
    threadKind?: "course" | "anchor" | "task";
    anchorKey?: string;
  },
  handlers: {
    signal?: AbortSignal;
    onThreadId?: (threadId: string) => void;
    onMessageId?: (messageId: string) => void;
    onEventId?: (eventId: string) => void;
    onEvent: (event: TutorStreamEvent) => void;
  }
): Promise<void> {
  const res = await fetch(`${API_URL}/v1/courses/${courseId}/tutor/messages`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      Accept: "text/event-stream",
      "X-CSRF-Token": getCsrfToken(),
    },
    body: JSON.stringify(body),
    credentials: "include",
    cache: "no-store",
    signal: handlers.signal,
  });

  if (!res.ok) {
    let code = "HTTP_ERROR";
    let message = res.statusText;
    try {
      const data = await res.json();
      if (typeof data.detail === "string") {
        message = data.detail;
      } else if (data.detail?.code) {
        code = data.detail.code;
        message = data.detail.message ?? message;
      }
    } catch {
      // ignore
    }
    throw new TutorStreamError(res.status, code, message);
  }

  const threadId = res.headers.get("x-tutor-thread-id");
  if (threadId) handlers.onThreadId?.(threadId);
  const messageId = res.headers.get("x-tutor-message-id");
  if (messageId) handlers.onMessageId?.(messageId);
  if (!res.body) throw new TutorStreamError(500, "NO_STREAM", "Server không trả stream.");

  await consumeSseBody(res.body, handlers);
}

export async function resumeTutorStream(
  courseId: string,
  messageId: string,
  lastEventId: string,
  handlers: {
    signal?: AbortSignal;
    onEventId?: (eventId: string) => void;
    onEvent: (event: TutorStreamEvent) => void;
  }
): Promise<void> {
  const res = await fetch(
    `${API_URL}/v1/courses/${courseId}/tutor/messages/${messageId}/stream?lastEventId=${encodeURIComponent(lastEventId)}`,
    {
      method: "GET",
      headers: {
        Accept: "text/event-stream",
        "Last-Event-ID": lastEventId,
      },
      credentials: "include",
      cache: "no-store",
      signal: handlers.signal,
    }
  );
  if (!res.ok || !res.body) {
    throw new TutorStreamError(res.status, "RESUME_FAILED", "Không thể nối lại luồng Sopi.");
  }
  await consumeSseBody(res.body, handlers);
}

// ---------- Source Ingestion (P4.0) ----------

export interface SourceDocument {
  id: string;
  sourceId: string;
  status: "queued" | "extracting" | "ready" | "no_text" | "failed";
  /** P4.2 — nguồn gốc nội dung: PDF upload, fetch URL, hay arXiv. */
  origin?: "upload" | "web" | "arxiv";
  /** URL thật của tài liệu web/arXiv; null với PDF upload. */
  originUrl?: string | null;
  mime: string;
  byteSize: number;
  pageCount: number | null;
  pipelineVersion: string;
  originalFilename: string | null;
  chunkCount: number;
  preview: string | null;
  error: { code?: string; message?: string } | null;
  attempts: number;
  /** P4.2 — đã xác nhận quyền sử dụng nguồn hay chưa (audit). */
  rightsConfirmed?: boolean;
  /** P4.3 — text đến từ đâu: text layer PDF, OCR, hay cả hai. null = document cũ. */
  textSource?: "native" | "ocr" | "mixed" | null;
  /** Số trang phải OCR (máy đọc ảnh). Chỉ để truy vết, không phải độ tin cậy. */
  ocrPages?: number;
  ocrEngine?: string | null;
  ocrVersion?: string | null;
  ingestedAt: string | null;
  createdAt: string | null;
}

export interface SourceDocumentList {
  sourceId: string;
  items: SourceDocument[];
  total: number;
  contentIngested: boolean;
  notice: string | null;
}

export interface SourceIngestConfig {
  ingestEnabled: boolean;
  storageConfigured: boolean;
  maxPdfBytes: number;
  maxPdfPages: number;
  supportedFormats?: string[];
  pipelineVersion: string;
  /** P4.1 — nếu false, tìm kiếm tài liệu KHÔNG chạy (không được giả vờ có RAG). */
  embeddingEnabled: boolean;
  embeddingConfigured: boolean;
  embeddingProvider: string;
  embeddingModel: string;
  embeddingDimension: number;
  ragEnabled: boolean;
  /** P4.2 — URL ingest có bật + allowlist có host. False ⇒ ẩn form URL. */
  webEnabled?: boolean;
  webAllowedHostCount?: number;
  webMaxFetchBytes?: number;
  webRespectRobots?: boolean;
  arxivEnabled?: boolean;
  /** P4.3 — OCR cho PDF scan. false ⇒ scan vẫn "không có lớp text". */
  ocrEnabled?: boolean;
  ocrConfigured?: boolean;
  ocrEngine?: string;
  ocrVersion?: string;
  ocrMaxPages?: number;
  ocrDpi?: number;
}

export interface RagChunk {
  chunkId: string;
  sourceId: string;
  documentId: string;
  pageNumber: number;
  charStart: number;
  charEnd: number;
  sectionAnchor: string | null;
  textHash: string;
  sourceTitle: string;
  sourceVersion: string | null;
  snippet: string;
  lexicalRank: number | null;
  vectorRank: number | null;
  similarity: number | null;
  rrfScore: number;
}

export interface RagSearchResult {
  query: string;
  embeddingSpec: string;
  items: RagChunk[];
  total: number;
  insufficientEvidence: boolean;
  notice: string | null;
}

export function searchCourseSources(
  courseId: string,
  query: string,
  sourceIds: string[] = []
): Promise<RagSearchResult> {
  return api<RagSearchResult>(`/v1/courses/${courseId}/sources/search`, {
    method: "POST",
    body: { query, sourceIds },
  });
}

export interface SourceList {
  items: SourceOut[];
  total: number;
  limit: number;
  offset: number;
  hasMore: boolean;
}

const DOCUMENT_STATUS_LABEL: Record<string, string> = {
  queued: "Đang chờ xử lý",
  extracting: "Đang trích xuất",
  ready: "Sẵn sàng",
  no_text: "Không có lớp text",
  failed: "Thất bại",
};

export function documentStatusLabel(status: string): string {
  return DOCUMENT_STATUS_LABEL[status] ?? status;
}

export function fetchSources(limit = 50, offset = 0): Promise<SourceList> {
  return api<SourceList>(`/v1/sources?limit=${limit}&offset=${offset}`);
}

export function createPrivateSource(body: {
  title: string;
  author?: string;
  publisher?: string;
  language?: string;
  version?: string;
}): Promise<SourceOut> {
  return api<SourceOut>("/v1/sources", {
    method: "POST",
    body: { sourceType: "user_document", visibility: "private", ...body },
  });
}

export function deleteSource(sourceId: string): Promise<void> {
  return api<void>(`/v1/sources/${sourceId}`, { method: "DELETE" });
}

export function fetchSourceDocuments(sourceId: string): Promise<SourceDocumentList> {
  return api<SourceDocumentList>(`/v1/sources/${sourceId}/documents`);
}

export function fetchSourceIngestConfig(): Promise<SourceIngestConfig> {
  return api<SourceIngestConfig>("/v1/sources/ingest-config");
}

/**
 * Ingest nội dung từ URL hoặc arXiv (P4.2).
 *
 * `userConfirmedRights` BẮT BUỘC — server trả 422 nếu thiếu. Đây là xác nhận có
 * quyền sử dụng nguồn, không phải checkbox trang trí.
 */
export function ingestWebDocument(
  sourceId: string,
  body: { url?: string; arxivId?: string; userConfirmedRights: boolean }
): Promise<SourceDocument> {
  return api<SourceDocument>(`/v1/sources/${sourceId}/web-document`, {
    method: "POST",
    body,
  });
}

export function deleteSourceDocument(sourceId: string, documentId: string): Promise<void> {
  return api<void>(`/v1/sources/${sourceId}/documents/${documentId}`, { method: "DELETE" });
}

function getCsrfTokenForUpload(): string {
  if (typeof document === "undefined") return "";
  const match = document.cookie.match(/(?:^|;\s*)csrf_token=([^;]*)/);
  return match ? decodeURIComponent(match[1]) : "";
}

/**
 * Upload PDF qua multipart. Không dùng `api()` vì body là FormData: browser tự
 * đặt Content-Type kèm boundary, ta chỉ thêm CSRF header.
 */
export async function uploadSourceDocument(
  sourceId: string,
  file: File
): Promise<SourceDocument> {
  const form = new FormData();
  form.append("file", file);
  const res = await fetch(`${API_URL}/v1/sources/${sourceId}/document`, {
    method: "POST",
    headers: { "X-CSRF-Token": getCsrfTokenForUpload() },
    body: form,
    credentials: "include",
    cache: "no-store",
  });
  if (!res.ok) {
    let code = "HTTP_ERROR";
    let message = res.statusText;
    try {
      const data = await res.json();
      if (typeof data.detail === "string") message = data.detail;
      else if (data.detail?.code) {
        code = data.detail.code;
        message = data.detail.message ?? message;
      }
    } catch {
      // ignore non-JSON error body
    }
    throw new ApiError(res.status, code, message);
  }
  return (await res.json()) as SourceDocument;
}

// ---------- Learner profile / mastery / spaced repetition (P5.0) ----------

export interface SkillMastery {
  skillId: string;
  skillKey?: string;
  title: string;
  bloomLevel: string;
  masteryScore: number;
  proficiencyScore?: number;
  retrievability?: number;
  effectiveMastery?: number;
  confidence?: number;
  stability?: number;
  difficulty?: number;
  olmState?: "unseen" | "struggling" | "rusty" | "mastered" | string;
  openMistakesCount?: number;
  transferSimilarity?: number | null;
  transferredFromCourseTitle?: string | null;
  method: string;
  attempts: number;
  correct: number;
  total: number;
  lastAttemptAt: string | null;
  passThreshold: number;
}

export interface CourseMastery {
  items: SkillMastery[];
  coursePercent: number;
  reviewDueCount: number;
}

export interface LearningPathReason {
  code: string;
  message: string;
}

export interface LearningPath {
  nextLesson: { lessonId: string; title: string; reason: LearningPathReason } | null;
  reviewLessonId: string | null;
  reviewDueCount: number;
  blockedBy: {
    skillId?: string;
    skillKey?: string;
    title: string;
    currentMastery?: number;
    requiredMastery?: number;
    softWarning?: boolean;
    lessonId?: string;
    prerequisites?: { skillId: string; title: string; masteryScore: number; met: boolean }[];
    reason?: LearningPathReason;
  }[];
  prerequisitesDag: {
    nodes: { id: string; skillKey?: string; title: string; bloomLevel: string; effectiveMastery?: number }[];
    edges: { fromSkillKey: string; fromTitle: string; toSkillKey: string; toTitle: string; minMastery: number }[] | string[][];
  };
  // P5.2b — token server ký để báo exposure. null khi cờ tắt hoặc không có arm.
  recommendationToken?: string | null;
}

export interface RecommendationEventResult {
  recorded: boolean;
  duplicate: boolean;
  exposureId: string | null;
  reason: string | null;
}

export interface DueReview {
  cardId: string;
  courseId?: string;
  lessonId: string;
  courseTopic?: string | null;
  lessonTitle: string;
  conceptTitle?: string | null;
  cardKind?: string;
  dueAt: string;
  state: number;
  retrievability?: number;
  overdueDays: number;
  openMistakesCount?: number;
  promptEpochDay?: number;
  promptBlockIndex?: number;
  misconceptionNote?: string | null;
  promptBlock?: Record<string, unknown> | null;
}

export interface DueReviewList {
  items: DueReview[];
  total: number;
}

export interface ReviewGradeResult {
  card: {
    cardId: string;
    lessonId: string;
    state: number;
    stability?: number;
    difficulty?: number;
    reps?: number;
    lapses?: number;
    scheduledDays?: number;
    dueAt: string;
    lastReviewAt: string | null;
  };
  eventId: string;
  duplicate: boolean;
  hearts?: number;
  heartsMax?: number;
  heartsRefilled?: boolean | number;
  heartsRefillAt?: string | null;
}

export interface KeyPointCheck {
  index: number;
  text: string;
  probability: number;
  passed: boolean;
}

export interface KeyPointSummary {
  passedCount: number;
  totalCount: number;
}

export interface ReviewSubmitResult extends ReviewGradeResult {
  correct?: boolean;
  inferredRating?: number;
  mistakeResolved?: boolean;
  solution?: Record<string, unknown> | null;
  misconceptionCode?: string | null;
  diagnosticHint?: string | null;
  calibratedScore?: number;
  sensorConfidence?: number;
  keyPointSummary?: KeyPointSummary;
  keyPointChecks?: KeyPointCheck[];
}

export interface KnowledgeMapConcept {
  skillId: string;
  skillKey: string;
  title: string;
  bloomLevel: string;
  courseId: string;
  courseTitle: string;
  proficiencyScore: number;
  retrievability: number;
  effectiveMastery: number;
  confidence: number;
  stability: number;
  olmState: "unseen" | "struggling" | "rusty" | "mastered" | string;
  attempts: number;
  openMistakesCount: number;
  transferSimilarity: number | null;
}

export interface LearnerMistakeItem {
  id: string;
  courseId: string;
  courseTitle: string;
  lessonId: string;
  lessonTitle: string;
  conceptTitle: string | null;
  blockIndex: number;
  blockType: string;
  misconceptionCode: string | null;
  misconceptionNote: string | null;
  errorCount: number;
  consecutiveCorrect: number;
  status: "open" | "resolved" | string;
  lastSeenAt: string | null;
}

export interface KnowledgeMapOut {
  summary: {
    totalConcepts: number;
    masteredCount: number;
    rustyCount: number;
    strugglingCount: number;
    unseenCount: number;
    openMistakesCount: number;
  };
  concepts: KnowledgeMapConcept[];
  mistakes: LearnerMistakeItem[];
}

export function fetchCourseMastery(courseId: string): Promise<CourseMastery> {
  return api<CourseMastery>(`/v1/courses/${courseId}/mastery`);
}

export function fetchLearningPath(courseId: string): Promise<LearningPath> {
  return api<LearningPath>(`/v1/courses/${courseId}/learning-path`);
}

/**
 * Báo exposure cho gợi ý vừa hiển thị. Server tự verify token + tính lại arm;
 * client không gửi arm/propensity. Lỗi bị nuốt ở caller (hành vi ẩn, không UI).
 */
export function recordRecommendation(
  courseId: string,
  recommendationToken: string
): Promise<RecommendationEventResult> {
  return api<RecommendationEventResult>(
    `/v1/courses/${courseId}/recommendation-events`,
    { method: "POST", body: { recommendationToken } }
  );
}

export function fetchDueReviews(
  courseId?: string,
  limit = 20
): Promise<DueReviewList> {
  const params = new URLSearchParams({ limit: String(limit) });
  if (courseId) params.set("courseId", courseId);
  return api<DueReviewList>(`/v1/reviews/due?${params.toString()}`);
}

export function gradeReview(
  cardId: string,
  body: { rating: number; clientReviewId: string; durationMs?: number }
): Promise<ReviewGradeResult> {
  return api<ReviewGradeResult>(`/v1/reviews/${cardId}/grade`, {
    method: "POST",
    body,
  });
}

export function submitActiveRecallReview(
  cardId: string,
  body: {
    answer: unknown;
    clientReviewId: string;
    durationMs?: number;
    hintUsed?: boolean;
    blockIndex?: number;
    epochDay?: number;
  }
): Promise<ReviewSubmitResult> {
  return api<ReviewSubmitResult>(`/v1/reviews/${cardId}/submit`, {
    method: "POST",
    body,
  });
}

export function fetchKnowledgeMap(): Promise<KnowledgeMapOut> {
  return api<KnowledgeMapOut>("/v1/me/knowledge-map");
}

export function generateRemedialLesson(
  courseId: string,
  unitId: string
): Promise<{ lessonId: string; jobId: string; title: string; status: string; reused?: boolean }> {
  return api<{ lessonId: string; jobId: string; title: string; status: string; reused?: boolean }>(
    `/v1/courses/${courseId}/units/${unitId}/remedial`,
    { method: "POST" }
  );
}

export function reviewStateLabel(state: number): string {
  switch (state) {
    case 1:
      return "Đang học";
    case 2:
      return "Ôn tập";
    case 3:
      return "Học lại";
    default:
      return "Không rõ";
  }
}

// ---------- Wave 4: Proposal Edit, Glossary, Per-block Grading, Me Surface ----------

export interface ProposalUpdatePayload {
  expectedVersion: number;
  name: string;
  objective: string;
  units: { title: string; blurb: string; lessonTitles: string[] }[];
  outcomes: string[];
}

export function updateProposal<T = unknown>(
  courseId: string,
  body: ProposalUpdatePayload
): Promise<T> {
  return api<T>(`/v1/courses/${courseId}/proposal`, {
    method: "PATCH",
    body,
  });
}

export interface GlossaryTerm {
  id: string;
  termKey: string;
  term: string;
  definition: string;
  example: string | null;
  lessonId: string | null;
  lessonTitle: string | null;
}

export interface CourseGlossary {
  courseId: string;
  total: number;
  items: GlossaryTerm[];
}

export function fetchCourseGlossary(
  courseId: string,
  lessonId?: string
): Promise<CourseGlossary> {
  const query = lessonId ? `?lessonId=${encodeURIComponent(lessonId)}` : "";
  return api<CourseGlossary>(`/v1/courses/${courseId}/glossary${query}`);
}

export interface BlockGradeResult {
  blockIndex: number;
  type: string;
  correct: boolean;
  grader:
    | "deterministic"
    | "exact"
    | "jev_system1"
    | "jev_llm_cascade"
    | "llm_dispute"
    | "semantic_rubric"
    | "llm_rubric"
    | "fallback";
  feedback: string;
  solution: Record<string, unknown> | null;
  disputeAllowed: boolean;
  attemptNumber?: number;
  retryAllowed?: boolean;
  solutionRevealed?: boolean;
  suggestSopiWrongAnswer?: boolean;
  misconceptionCode?: string | null;
  diagnosticHint?: string | null;
  verdict?: "got_it" | "almost" | "not_yet";
  gradeId?: string;
  keyPoints?: string[];
  keyPointSummary?: KeyPointSummary;
  keyPointChecks?: KeyPointCheck[];
  calibratedScore?: number;
  sensorConfidence?: number;
  correctIndices?: number[];
  outcome?: string;
  disputed?: boolean;
}

export function gradeLessonBlock(
  lessonId: string,
  blockIndex: number,
  body: {
    contentVersion: number;
    answer: unknown;
    durationMs?: number;
    dispute?: boolean;
    disputeReason?: string;
  }
): Promise<BlockGradeResult> {
  return api<BlockGradeResult>(`/v1/lessons/${lessonId}/blocks/${blockIndex}/grade`, {
    method: "POST",
    body,
  });
}

export function disputeShortGrade(
  lessonId: string,
  gradeId: string,
  reason?: string
): Promise<BlockGradeResult> {
  return api<BlockGradeResult>(`/v1/lessons/${lessonId}/grades/${gradeId}/dispute`, {
    method: "POST",
    body: reason ? { reason } : {},
  });
}

export interface MeStats {
  userId: string;
  email: string | null;
  displayName: string;
  xp: number;
  streakDays: number;
  bestStreakDays?: number;
  streakFreezes?: number;
  hearts?: number;
  heartsMax?: number;
  heartsRefillAt?: string | null;
  timezone?: string;
  goalLessons?: number;
  lastActiveDate: string | null;
  coursesTotal: number;
  coursesReady: number;
  lessonsCompleted: number;
  lessonsTotal: number;
  attemptsTotal: number;
  reviewsDue: number;
  createdAt: string | null;
}

export function fetchMeStats(): Promise<MeStats> {
  return api<MeStats>("/v1/me/stats");
}

export function updateMe(
  input:
    | string
    | {
        displayName?: string;
        avatar?: string;
        appLanguage?: string;
        lessonLanguage?: string;
        locale?: string;
      }
): Promise<AuthUser> {
  const body = typeof input === "string" ? { displayName: input } : input;
  return api<AuthUser>("/v1/me", {
    method: "PATCH",
    body,
  });
}

export function deleteMe(body: { confirmText: string; password?: string }): Promise<void> {
  return api<void>("/v1/me", {
    method: "DELETE",
    body,
  });
}

// ---------- Phase 3: Presigned PDF Ingest, Course Path, Lifecycle ----------

export interface PresignUploadResult {
  sourceId: string;
  documentId: string;
  storageKey: string;
  uploadUrl: string;
  method: "PUT";
  expiresInSeconds: number;
}

export interface TriggerIngestResult {
  sourceId: string;
  documentId: string;
  status: string;
}

export function presignSourceUpload(body: {
  filename: string;
  contentType: string;
  byteSize: number;
  title?: string;
}): Promise<PresignUploadResult> {
  return api<PresignUploadResult>("/v1/sources/upload", {
    method: "POST",
    body,
  });
}

export async function putPresignedFile(uploadUrl: string, file: File): Promise<void> {
  const res = await fetch(uploadUrl, {
    method: "PUT",
    body: file,
  });
  if (!res.ok) {
    throw new ApiError(res.status, "STORAGE_UPLOAD_FAILED", `Tải tệp lên kho lưu trữ thất bại (${res.status}).`);
  }
}

export function triggerSourceIngest(
  sourceId: string,
  body?: { documentId?: string; rawText?: string; ocrEnabled?: boolean }
): Promise<TriggerIngestResult> {
  return api<TriggerIngestResult>(`/v1/sources/${sourceId}/ingest`, {
    method: "POST",
    body: body ?? {},
  });
}

export function fetchSource(sourceId: string): Promise<SourceOut> {
  return api<SourceOut>(`/v1/sources/${sourceId}`);
}

export interface CoursePathLesson {
  id: string;
  orderIndex: number;
  title: string;
  status: string;
  state: "done" | "next" | "open" | "preparing" | "failed";
  contentVersion: number;
  estimatedMinutes?: number;
  kind?: string;
  format?: string;
  completed: boolean;
}

export interface CoursePathUnit {
  id: string;
  orderIndex: number;
  kicker?: string | null;
  title: string;
  blurb: string;
  tone?: string | null;
  lessons: CoursePathLesson[];
}

export interface CoursePathOut {
  id: string;
  topic: string;
  status: string;
  language?: CourseLanguage;
  units: CoursePathUnit[];
  progress: { completed: number; total: number; percent: number };
  hasPreparingLessons?: boolean;
}

export function fetchCoursePath(courseId: string): Promise<CoursePathOut> {
  return api<CoursePathOut>(`/v1/courses/${courseId}/path`);
}

export function deleteCourse(courseId: string): Promise<void> {
  return api<void>(`/v1/courses/${courseId}`, { method: "DELETE" });
}

export function retryLesson(lessonId: string): Promise<{ lessonId: string; jobId: string; status: string }> {
  return api<{ lessonId: string; jobId: string; status: string }>(`/v1/lessons/${lessonId}/retry`, {
    method: "POST",
  });
}

export function prefetchLesson(lessonId: string): Promise<unknown> {
  return api<unknown>(`/v1/lessons/${lessonId}?prefetch=1`);
}

// ---------- Phase 6: Gamification, Hearts, Milestones, Home, Profile & Leagues ----------

export interface WeekDayStat {
  date: string;
  dayOfWeek: number; // 1=Mon .. 7=Sun
  isToday: boolean;
  lessonsCompleted: number;
  xpEarned: number;
  attemptsCount: number;
}

export interface MilestoneItem {
  id?: string;
  code: string;
  category: string;
  title: string;
  description: string;
  ladder: boolean;
  earned?: boolean;
  earnedAt?: string | null;
}

export interface UnitBreakdownItem {
  type: string;
  label: string;
  correct: number;
  total: number;
  accuracyPercent: number;
}

export interface WeekRecapOut {
  days: WeekDayStat[];
  lessonsThisWeek: number;
  xpThisWeek: number;
  activeDaysThisWeek: number;
  todayLessons: number;
  goalLessons: number;
  goalReachedToday: boolean;
}

export interface HomeOut {
  userId: string;
  displayName: string;
  timezone: string;
  xp: number;
  streakDays: number;
  bestStreakDays: number;
  streakFreezes: number;
  hearts: number;
  heartsMax: number;
  heartsRefillAt: string | null;
  heartsEnforcementEnabled: boolean;
  leaguesEnabled: boolean;
  reviewsDue: number;
  weekRecap: WeekRecapOut;
}

export interface MeProfileOut {
  userId: string;
  email: string | null;
  displayName: string;
  createdAt: string | null;
  timezone: string;
  goalLessons: number;
  xp: number;
  streakDays: number;
  bestStreakDays: number;
  streakFreezes: number;
  hearts: number;
  heartsMax: number;
  heartsRefillAt: string | null;
  coursesTotal: number;
  coursesReady: number;
  lessonsCompleted: number;
  lessonsTotal: number;
  reviewsDue: number;
  accuracyPercent: number;
  weekChart: WeekDayStat[];
  milestones: MilestoneItem[];
  milestonesEarned: number;
  milestonesTotal: number;
  leaguesEnabled: boolean;
}

export interface LeagueStanding {
  membershipId: string;
  userId: string;
  displayName: string;
  weeklyXp: number;
  rank: number;
  outcome: "promoted" | "stayed" | "demoted" | null;
  zone: "promotion" | "stay" | "demotion";
  isMe: boolean;
}

export interface LeagueCohortOut {
  cohortId: string;
  tier: "bronze" | "silver" | "gold" | "sapphire" | "ruby";
  weekStart: string;
  settled: boolean;
  settledAt: string | null;
  tiers: string[];
  cohortMaxSize: number;
  memberCount: number;
  promotionZone: number;
  demotionZone: number;
  myRank: number | null;
  myWeeklyXp: number;
  myOutcome: "promoted" | "stayed" | "demoted" | null;
  standings: LeagueStanding[];
}

export interface LastLeagueOut {
  hasPrevious: boolean;
  cohort: LeagueCohortOut | null;
}

export function fetchHome(): Promise<HomeOut> {
  return api<HomeOut>("/v1/home");
}

export function fetchMeProfile(): Promise<MeProfileOut> {
  return api<MeProfileOut>("/v1/me/profile");
}

export function updateMePreferences(body: {
  timezone?: string;
  goalLessons?: number;
}): Promise<{ timezone: string; goalLessons: number }> {
  return api<{ timezone: string; goalLessons: number }>("/v1/me/preferences", {
    method: "PATCH",
    body,
  });
}

export function fetchLeague(): Promise<LeagueCohortOut> {
  return api<LeagueCohortOut>("/v1/league");
}

export function fetchLastLeague(): Promise<LastLeagueOut> {
  return api<LastLeagueOut>("/v1/league/last");
}

// ---------- Phase 7: OAuth2, Refresh Sessions, Onboarding, i18n, Notifications & Web Push ----------

export interface AuthIdentityItem {
  id: string;
  provider: "google" | "apple";
  email: string | null;
  emailVerified: boolean;
  createdAt: string | null;
}

export interface NotificationPreferencesOut {
  dailyReminderEnabled: boolean;
  dailyReminderMinutes: number;
  streakGuardEnabled: boolean;
  weeklyRecapEnabled: boolean;
  comebackNudgeEnabled: boolean;
  courseReadyEnabled: boolean;
  leagueSettledEnabled: boolean;
  quietStartMinutes: number;
  quietEndMinutes: number;
  webPushEnabled: boolean;
  pushSubscriptionCount: number;
  vapidPublicKey: string;
}

export interface InAppNotificationItem {
  id: string;
  kind: string;
  title: string;
  body: string;
  actionUrl: string | null;
  readAt: string | null;
  read: boolean;
  createdAt: string | null;
}

export interface NotificationInboxOut {
  items: InAppNotificationItem[];
  unreadCount: number;
}

export function refreshSessionRequest(): Promise<{ sessionId: string; userId: string }> {
  return api<{ sessionId: string; userId: string }>("/v1/auth/refresh", { method: "POST" });
}

export function exchangeOAuthToken(
  provider: "google" | "apple",
  idToken: string
): Promise<AuthUser> {
  return api<AuthUser>("/v1/auth/exchange", {
    method: "POST",
    body: { provider, idToken },
  });
}

export function confirmAccountLink(
  linkTicket: string,
  password?: string
): Promise<AuthUser & { linkedProvider: string }> {
  return api<AuthUser & { linkedProvider: string }>("/v1/auth/link/confirm", {
    method: "POST",
    body: { linkTicket, password },
  });
}

export function fetchMyIdentities(): Promise<{ items: AuthIdentityItem[]; total: number }> {
  return api<{ items: AuthIdentityItem[]; total: number }>("/v1/me/identities");
}

export function saveOnboarding(body: {
  roles: string[];
  topics: string[];
  learningStyles: string[];
  goals: string[];
  avatar?: string;
  appLanguage?: string;
  lessonLanguage?: string;
}): Promise<{ onboarded: boolean }> {
  return api<{ onboarded: boolean }>("/v1/me/onboarding", {
    method: "PUT",
    body,
  });
}

export function fetchNotificationPreferences(): Promise<NotificationPreferencesOut> {
  return api<NotificationPreferencesOut>("/v1/me/notifications");
}

export function updateNotificationPreferences(
  patch: Partial<NotificationPreferencesOut>
): Promise<NotificationPreferencesOut> {
  return api<NotificationPreferencesOut>("/v1/me/notifications", {
    method: "PATCH",
    body: patch,
  });
}

export function fetchNotificationInbox(limit = 20): Promise<NotificationInboxOut> {
  return api<NotificationInboxOut>(`/v1/me/notifications/inbox?limit=${limit}`);
}

export function markNotificationRead(id: string): Promise<{ read: boolean }> {
  return api<{ read: boolean }>(`/v1/me/notifications/inbox/${id}/read`, { method: "POST" });
}

export function markAllNotificationsRead(): Promise<{ readAll: boolean }> {
  return api<{ readAll: boolean }>("/v1/me/notifications/inbox/read-all", { method: "POST" });
}

export function registerWebPush(body: {
  endpoint: string;
  p256dh: string;
  auth: string;
}): Promise<{ subscriptionId: string; registered: boolean }> {
  return api<{ subscriptionId: string; registered: boolean }>("/v1/push/register", {
    method: "POST",
    body,
  });
}

export function unregisterWebPush(endpoint?: string): Promise<{ removed: number }> {
  return api<{ removed: number }>("/v1/push/register", {
    method: "DELETE",
    body: endpoint ? { endpoint } : {},
  });
}

// ---------- Phase 12: Inspectable Multi-Layer Learner Memory (L2/L3) ----------

export type LearnerMemoryLayer =
  | "l2_preference"
  | "l2_misconception"
  | "l2_fact"
  | "l3_profile";

export type LearnerMemoryOrigin = "auto_tutor" | "auto_mistake" | "user_manual";

export interface LearnerMemoryNote {
  id: string;
  courseId: string | null;
  layer: LearnerMemoryLayer;
  origin: LearnerMemoryOrigin;
  content: string;
  confidence: number;
  enabled: boolean;
  userLocked: boolean;
  evidenceRef?: Record<string, unknown>;
  createdAt: string;
  updatedAt: string;
}

export interface LearnerMemoryResponse {
  enabled: boolean;
  summary: LearnerMemoryNote | null;
  items: LearnerMemoryNote[];
  activeCount: number;
  totalCount: number;
  maxNotes: number;
}

export function fetchLearnerMemory(): Promise<LearnerMemoryResponse> {
  return api<LearnerMemoryResponse>("/v1/me/memory");
}

export function createLearnerMemory(body: {
  layer?: Exclude<LearnerMemoryLayer, "l3_profile">;
  content: string;
  courseId?: string;
}): Promise<LearnerMemoryNote> {
  return api<LearnerMemoryNote>("/v1/me/memory", {
    method: "POST",
    body,
  });
}

export function updateLearnerMemory(
  memoryId: string,
  patch: { content?: string; enabled?: boolean }
): Promise<LearnerMemoryNote> {
  return api<LearnerMemoryNote>(`/v1/me/memory/${memoryId}`, {
    method: "PATCH",
    body: patch,
  });
}

export function deleteLearnerMemory(memoryId: string): Promise<void> {
  return api<void>(`/v1/me/memory/${memoryId}`, {
    method: "DELETE",
  });
}

export function consolidateLearnerMemory(): Promise<
  LearnerMemoryResponse & {
    consolidation?: { addedCount: number; updatedL3: boolean; addedNotes: string[] };
  }
> {
  return api("/v1/me/memory/consolidate", {
    method: "POST",
  });
}
