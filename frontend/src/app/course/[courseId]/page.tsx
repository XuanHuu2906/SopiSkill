"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { useEffect, useRef, useState } from "react";
import {
  api,
  ApiError,
  deleteCourse,
  fetchCourseMastery,
  fetchCoursePath,
  fetchCourses,
  fetchCourseSources,
  fetchLearningPath,
  generateRemedialLesson,
  isVerifiedStatus,
  recordRecommendation,
  retryLesson,
  verificationLabel,
  type CoursePathLesson,
  type CoursePathOut,
} from "@/lib/api";
import { useRequireAuth, useSessionQueryKey } from "../../providers";
import { getCachedCourse, putCachedCourse } from "@/lib/offline/db";
import { isLikelyNetworkError } from "@/lib/offline/outbox";
import { prefetchCourseOffline } from "@/lib/offline/prefetch";
import { Badge } from "@/components/ui/Badge";
import { Button, ButtonLink } from "@/components/ui/Button";
import { ProgressBar, ProgressRing } from "@/components/ui/Progress";
import Icon from "@/components/ui/Icon";
import VocabSheet from "@/components/course/VocabSheet";
import { useSopi } from "@/components/layout/SopiContext";

const LESSON_STATUS_LABEL: Record<string, string> = {
  ready: "Sẵn sàng",
  generating: "Đang chuẩn bị…",
  queued: "Đang chuẩn bị…",
  preparing: "Đang chuẩn bị…",
  failed: "Lỗi",
};

function lessonMeta(lesson: CoursePathLesson) {
  const mins = lesson.estimatedMinutes ? `~${lesson.estimatedMinutes} phút · ` : "";
  if (lesson.completed) return `${mins}Đã học`;
  if (lesson.status === "ready") return `${mins}Sẵn sàng`;
  return `${mins}${LESSON_STATUS_LABEL[lesson.status] ?? lesson.status}`;
}

/* The rail glyph tells you what a row *is* at a glance — done, next, or not yet
   reachable. It never invents lock state the API does not return: a lesson is
   only drawn as locked when the learning path named it in `blockedBy`. */
function RailNode({
  state,
  index,
  tone = "muted",
}: {
  state: "done" | "next" | "open" | "blocked";
  index?: number;
  tone?: "muted" | "accent";
}) {
  const glyph =
    state === "done" ? (
      <Icon name="check" size={18} />
    ) : state === "next" ? (
      <Icon name="play" size={16} />
    ) : state === "blocked" ? (
      <span className="course-rail-lock" aria-hidden="true">
        <LockGlyph />
      </span>
    ) : (
      <span className="course-rail-num">{index}</span>
    );
  return (
    <span
      className={[
        "course-rail-node",
        `is-${state}`,
        tone === "accent" ? "is-accent" : "",
      ]
        .filter(Boolean)
        .join(" ")}
      aria-hidden="true"
    >
      {glyph}
    </span>
  );
}

function LockGlyph() {
  return (
    <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <rect x="5" y="11" width="14" height="10" rx="2" />
      <path d="M8.5 11V7.5a3.5 3.5 0 0 1 7 0V11" />
    </svg>
  );
}

export default function CoursePage() {
  const { courseId } = useParams<{ courseId: string }>();
  const router = useRouter();
  const queryClient = useQueryClient();
  const { user, isAuthenticated, isLoading: authLoading } = useRequireAuth();
  const { openSopi } = useSopi();
  const [vocabOpen, setVocabOpen] = useState(false);
  const [switcherOpen, setSwitcherOpen] = useState(false);
  const [confirmDeleteOpen, setConfirmDeleteOpen] = useState(false);
  const [deleteError, setDeleteError] = useState<string | null>(null);
  const [retryingLessonId, setRetryingLessonId] = useState<string | null>(null);
  const switcherRef = useRef<HTMLDivElement | null>(null);
  const switcherTriggerRef = useRef<HTMLButtonElement | null>(null);
  const courseKey = useSessionQueryKey("course", courseId);

  useEffect(() => {
    if (!switcherOpen) return;
    function onKeyDown(e: KeyboardEvent) {
      if (e.key === "Escape") {
        e.preventDefault();
        setSwitcherOpen(false);
        switcherTriggerRef.current?.focus();
      }
    }
    function onPointerDown(e: MouseEvent) {
      if (switcherRef.current && !switcherRef.current.contains(e.target as Node)) {
        setSwitcherOpen(false);
      }
    }
    document.addEventListener("keydown", onKeyDown);
    document.addEventListener("mousedown", onPointerDown);
    return () => {
      document.removeEventListener("keydown", onKeyDown);
      document.removeEventListener("mousedown", onPointerDown);
    };
  }, [switcherOpen]);
  const sourcesKey = useSessionQueryKey("course-sources", courseId);
  const allCoursesKey = useSessionQueryKey("courses", { limit: 10 });

  const allCourses = useQuery({
    queryKey: allCoursesKey,
    enabled: isAuthenticated,
    queryFn: () => fetchCourses(10, 0),
    retry: false,
  });

  const course = useQuery<CoursePathOut>({
    queryKey: courseKey,
    networkMode: "always",
    enabled: !!courseId && isAuthenticated,
    queryFn: async () => {
      if (user?.id && typeof navigator !== "undefined" && !navigator.onLine) {
        const cached = await getCachedCourse<CoursePathOut>(courseId, user.id);
        if (cached) return cached;
      }
      try {
        const fresh = await fetchCoursePath(courseId);
        if (user?.id) {
          void putCachedCourse(courseId, user.id, fresh).catch(() => {});
          void prefetchCourseOffline(fresh, user.id).catch(() => {});
        }
        return fresh;
      } catch (err) {
        if (user?.id && isLikelyNetworkError(err)) {
          const cached = await getCachedCourse<CoursePathOut>(courseId, user.id);
          if (cached) return cached;
        }
        throw err;
      }
    },
    refetchInterval: (q) => {
      if (typeof navigator !== "undefined" && !navigator.onLine) return false;
      const data = q.state.data;
      if (!data) return false;
      if (data.hasPreparingLessons) return 5000;
      return ["ready", "failed"].includes(data.status) ? false : 2000;
    },
  });

  // Redirect unapproved courses back to their setup step instead of showing an empty 0/0 syllabus
  useEffect(() => {
    if (!course.data) return;
    if (course.data.status === "interviewing") {
      router.replace(`/new/interview?courseId=${encodeURIComponent(courseId)}`);
    } else if (course.data.status === "proposal_ready") {
      router.replace(`/new/proposal?courseId=${encodeURIComponent(courseId)}`);
    }
  }, [course.data, courseId, router]);

  // Warm Next.js App Router JS chunks + SW cache for up to 3 ready lessons & /complete
  useEffect(() => {
    if (!course.data || (typeof navigator !== "undefined" && !navigator.onLine)) return;
    const readyIds: string[] = [];
    for (const u of course.data.units ?? []) {
      for (const l of u.lessons ?? []) {
        if (l.status === "ready") readyIds.push(l.id);
      }
    }
    for (const id of readyIds.slice(0, 3)) {
      router.prefetch(`/lesson/${id}`);
      router.prefetch(`/lesson/${id}/complete`);
    }
  }, [course.data, router]);

  const deleteCourseMut = useMutation({
    mutationFn: () => deleteCourse(courseId),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: allCoursesKey });
      router.push("/");
    },
    onError: (err) => {
      setDeleteError(err instanceof Error ? err.message : "Không thể xóa khóa học.");
    },
  });

  async function handleRetryLesson(lessonId: string) {
    setRetryingLessonId(lessonId);
    try {
      await retryLesson(lessonId);
      await course.refetch();
    } finally {
      setRetryingLessonId(null);
    }
  }

  const sources = useQuery({
    queryKey: sourcesKey,
    enabled: !!courseId && isAuthenticated,
    queryFn: () => fetchCourseSources(courseId),
    retry: false,
  });

  const masteryKey = useSessionQueryKey("course-mastery", courseId);
  const pathKey = useSessionQueryKey("course-learning-path", courseId);

  const mastery = useQuery({
    queryKey: masteryKey,
    enabled: !!courseId && isAuthenticated,
    queryFn: () => fetchCourseMastery(courseId),
    retry: false,
  });

  const learningPath = useQuery({
    queryKey: pathKey,
    enabled: !!courseId && isAuthenticated,
    queryFn: () => fetchLearningPath(courseId),
    retry: false,
  });

  const p50Disabled =
    (mastery.error instanceof ApiError && mastery.error.status === 503) ||
    (learningPath.error instanceof ApiError && learningPath.error.status === 503);

  const reportedToken = useRef<string | null>(null);
  const recommendationToken = learningPath.data?.recommendationToken ?? null;
  useEffect(() => {
    if (!courseId || !recommendationToken) return;
    if (reportedToken.current === recommendationToken) return;
    reportedToken.current = recommendationToken;
    recordRecommendation(courseId, recommendationToken).catch(() => {});
  }, [courseId, recommendationToken]);

  const [remedialNotice, setRemedialNotice] = useState<string | null>(null);
  const remedialMut = useMutation({
    mutationFn: (unitId: string) => generateRemedialLesson(courseId, unitId),
    onSuccess: (res) => {
      setRemedialNotice(`Đang tạo bài củng cố 3 phút: "${res.title}"`);
      void queryClient.invalidateQueries({ queryKey: courseKey });
      void queryClient.invalidateQueries({ queryKey: pathKey });
    },
  });

  if (!courseId) return <p className="muted">Thiếu courseId.</p>;
  if (authLoading) return <p className="muted">Đang kiểm tra phiên đăng nhập…</p>;
  if (!isAuthenticated) return <p className="muted">Đang chuyển tới trang đăng nhập…</p>;
  if (course.data?.status === "interviewing") {
    return <p className="muted">Đang chuyển tới bước khảo sát mục tiêu khóa học…</p>;
  }
  if (course.data?.status === "proposal_ready") {
    return (
      <div className="course-page">
        <p className="muted">
          Khóa học này đang chờ duyệt kế hoạch.{" "}
          <Link className="link" href={`/new/proposal?courseId=${encodeURIComponent(courseId)}`}>
            Mở kế hoạch khóa học
          </Link>
        </p>
      </div>
    );
  }

  const progress = course.data?.progress;
  // `nextLesson` is the backend's recommendation, but /learning-path is behind
  // a feature flag on some deployments. Falling back to the first unfinished
  // lesson keeps "Tiếp tục" honest: it is derived from course state, it does
  // not claim the recommendation or its blocking rules.
  const firstUnfinished = course.data?.units
    .flatMap((unit) => unit.lessons)
    .find((lesson) => !lesson.completed && lesson.status === "ready");
  const resumeLessonId =
    learningPath.data?.nextLesson?.lessonId ?? firstUnfinished?.id ?? null;
  const blockedIds = new Set(
    (learningPath.data?.blockedBy ?? []).map((blocked) => blocked.lessonId),
  );

  function nodeState(lesson: CoursePathLesson) {
    if (lesson.completed) return "done" as const;
    if (lesson.state === "preparing" || lesson.status === "queued" || lesson.status === "generating") {
      return "blocked" as const;
    }
    if (resumeLessonId === lesson.id && lesson.status === "ready") return "next" as const;
    if (blockedIds.has(lesson.id)) return "blocked" as const;
    return "open" as const;
  }

  return (
    <div className="course-page">
      <div className="course-head">
        <div className="course-head-main">
          <div className="course-switcher-wrap" ref={switcherRef}>
            <h1 style={{ margin: 0 }}>
              <button
                ref={switcherTriggerRef}
                type="button"
                className="course-switcher-trigger"
                aria-expanded={switcherOpen}
                aria-haspopup="menu"
                onClick={() => setSwitcherOpen((v) => !v)}
              >
                <span className="course-topic">{course.data?.topic ?? "Đang tải…"}</span>
                {(allCourses.data?.items.length ?? 0) > 1 && (
                  <Icon name="chevronDown" size={22} />
                )}
              </button>
            </h1>
            {switcherOpen && allCourses.data && (
              <div className="course-switcher-menu" role="menu" aria-label="Chuyển khóa học">
                {allCourses.data.items.map((item) => {
                  const itemHref =
                    item.status === "interviewing"
                      ? `/new/interview?courseId=${encodeURIComponent(item.id)}`
                      : item.status === "proposal_ready"
                        ? `/new/proposal?courseId=${encodeURIComponent(item.id)}`
                        : `/course/${item.id}`;
                  return (
                  <Link
                    key={item.id}
                    href={itemHref}
                    role="menuitem"
                    className={`course-switcher-item${item.id === courseId ? " is-current" : ""}`}
                    onClick={() => setSwitcherOpen(false)}
                  >
                    <ProgressRing
                      percent={item.progress.percent}
                      size={22}
                      thickness={3}
                      label={`${item.progress.percent}%`}
                    />
                    <span style={{ flex: 1, minWidth: 0, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                      {item.topic}
                    </span>
                    <span className="caption">{item.progress.percent}%</span>
                  </Link>
                  );
                })}
                <Link
                  href="/new"
                  role="menuitem"
                  className="course-switcher-item"
                  onClick={() => setSwitcherOpen(false)}
                  style={{ color: "var(--ember-deep)" }}
                >
                  <Icon name="plus" size={18} />
                  <span>Tạo khóa học mới</span>
                </Link>
              </div>
            )}
          </div>
          <div className="course-progress-row">
            <ProgressBar
              percent={progress?.percent ?? 0}
              label={`Hoàn thành ${progress?.percent ?? 0} phần trăm`}
            />
            <span className="course-progress-text">
              {progress
                ? `${progress.percent}% · còn ${progress.total - progress.completed}/${progress.total}`
                : "—"}
            </span>
          </div>
        </div>
        <div style={{ display: "flex", gap: 8, alignItems: "center", flexWrap: "wrap" }}>
          <Button variant="secondary" size="md" onClick={() => setVocabOpen(true)}>
            <Icon name="learn" size={16} />
            Thuật ngữ
          </Button>
          {resumeLessonId ? (
            <ButtonLink href={`/lesson/${resumeLessonId}`} size="lg" className="course-resume">
              <Icon name="play" size={16} />
              Tiếp tục
            </ButtonLink>
          ) : (
            <Badge tone="muted">Đã hết bài</Badge>
          )}
        </div>
      </div>

      <VocabSheet courseId={courseId} open={vocabOpen} onClose={() => setVocabOpen(false)} />

      {course.isLoading && (
        <div className="course-timeline">
          <p className="muted course-empty">Đang tải khóa học…</p>
        </div>
      )}

      {course.isError && (
        <div className="error-box" role="alert">
          Không tải được khóa học: {course.error.message}
          <div style={{ marginTop: 8 }}>
            <Button variant="secondary" size="sm" onClick={() => course.refetch()}>
              Thử lại
            </Button>
          </div>
        </div>
      )}

      {course.data?.status === "failed" && (
        <div className="error-box" role="alert">
          Sinh khóa học thất bại.
          <div style={{ marginTop: 8 }}>
            <Button
              variant="secondary"
              size="sm"
              onClick={() => api(`/v1/courses/${courseId}/retry`, { method: "POST" })}
            >
              Thử lại
            </Button>
          </div>
        </div>
      )}

      {sources.data && sources.data.items.length > 0 && (
        <Link className="course-source-chip" href={`/sources?courseId=${courseId}`}>
          <span className="course-source-glyph" aria-hidden="true">
            <Icon name="file" size={18} />
          </span>
          <span className="course-source-body">
            <span className="course-source-eyebrow">Nguồn của khóa học</span>
            <span className="course-source-title">
              {sources.data.items[0].source.title}
              {sources.data.total > 1 ? ` · +${sources.data.total - 1}` : ""}
            </span>
          </span>
        </Link>
      )}

      <div className="course-timeline">
        {course.data?.units.map((unit, unitPosition) => {
          const done = unit.lessons.filter((l) => l.completed).length;
          const isLastUnit = unitPosition === course.data!.units.length - 1;
          return (
            <section
              key={unit.id}
              className={`course-unit${isLastUnit ? " is-last" : ""}`}
              aria-labelledby={`unit-${unit.id}`}
            >
              {/* The API's unit title is the chapter name, so repeating it in
                  the eyebrow would just stutter; the count is the useful bit. */}
              <span className="eyebrow course-unit-eyebrow">
                Trang {unit.orderIndex + 1} · đã xong {done}/{unit.lessons.length}
              </span>
              <h2 id={`unit-${unit.id}`} className="course-unit-title">
                {unit.title}
              </h2>
              {unit.blurb && <p className="course-unit-blurb">{unit.blurb}</p>}

              <ol className="course-lessons">
                {unit.lessons.map((lesson) => {
                  const state = nodeState(lesson);
                  const isPreparing =
                    lesson.state === "preparing" ||
                    lesson.status === "queued" ||
                    lesson.status === "generating";
                  const isFailed = lesson.state === "failed" || lesson.status === "failed";
                  const isNext = state === "next" && !isPreparing && !isFailed;
                  return (
                    <li key={lesson.id} className={`course-lesson is-${state}`}>
                      <span className="course-rail" aria-hidden="true">
                        <RailNode state={state} index={lesson.orderIndex + 1} />
                      </span>

                      {isPreparing ? (
                        <div className="course-lesson-row" aria-disabled="true" style={{ opacity: 0.72, cursor: "default" }}>
                          <span className="course-lesson-title">{lesson.title}</span>
                          <span className="course-lesson-meta">{lessonMeta(lesson)}</span>
                        </div>
                      ) : isFailed ? (
                        <div className="course-lesson-row" style={{ gap: 12 }}>
                          <span className="course-lesson-title">{lesson.title}</span>
                          <span className="course-lesson-meta">
                            <Button
                              variant="secondary"
                              size="sm"
                              disabled={retryingLessonId === lesson.id}
                              onClick={() => void handleRetryLesson(lesson.id)}
                            >
                              {retryingLessonId === lesson.id ? "Đang gửi…" : "Thử lại"}
                            </Button>
                          </span>
                        </div>
                      ) : isNext ? (
                        <Link href={`/lesson/${lesson.id}`} className="course-next-card">
                          <span className="course-next-eyebrow">
                            Học tiếp
                            {lesson.estimatedMinutes ? ` · ~${lesson.estimatedMinutes} phút` : ""}
                            {learningPath.data?.nextLesson?.reason?.message
                              ? ` · ${learningPath.data.nextLesson.reason.message}`
                              : ""}
                          </span>
                          <span className="course-next-title">{lesson.title}</span>
                          <span className="course-next-cta">
                            <Icon name="play" size={16} />
                            Bắt đầu bài học
                          </span>
                        </Link>
                      ) : (
                        <Link
                          href={`/lesson/${lesson.id}`}
                          className="course-lesson-row"
                        >
                          <span className="course-lesson-title">{lesson.title}</span>
                          <span className="course-lesson-meta">
                            {state === "blocked" ? "Đã khóa · " : ""}
                            {lessonMeta(lesson)}
                          </span>
                        </Link>
                      )}
                    </li>
                  );
                })}
              </ol>
              {!p50Disabled &&
                (mastery.data?.items ?? []).some(
                  (s) => s.olmState === "struggling" || s.olmState === "rusty" || (s.openMistakesCount ?? 0) > 0
                ) &&
                unit.lessons.some((l) => l.completed) && (
                  <div style={{ marginTop: 10 }}>
                    <Button
                      size="sm"
                      variant="secondary"
                      disabled={remedialMut.isPending}
                      onClick={() => remedialMut.mutate(unit.id)}
                    >
                      {remedialMut.isPending ? "Đang tạo bài củng cố…" : "Tạo bài củng cố 3 phút"}
                    </Button>
                  </div>
                )}
            </section>
          );
        })}
      </div>

      {remedialNotice && (
        <div className="notice-box" role="status" style={{ marginBottom: 14 }}>
          {remedialNotice}
        </div>
      )}

      {!p50Disabled && learningPath.data && learningPath.data.blockedBy.length > 0 && (
        <div className="course-nudge">
          <span className="course-nudge-title">Gợi ý củng cố nền tảng (bài học vẫn mở tự do)</span>
          <ul className="course-nudge-list">
            {learningPath.data.blockedBy.slice(0, 3).map((blocked, idx) => (
              <li key={blocked.skillId ?? blocked.lessonId ?? idx}>
                <strong>{blocked.title}</strong>
                {typeof blocked.currentMastery === "number" && typeof blocked.requiredMastery === "number"
                  ? ` — hiện đạt ${Math.round(blocked.currentMastery * 100)}% (khuyến nghị ≥ ${Math.round(blocked.requiredMastery * 100)}%)`
                  : (blocked.prerequisites ?? []).length > 0
                    ? ` — cần: ${(blocked.prerequisites ?? [])
                        .filter((p) => !p.met)
                        .map((p) => `${p.title} (${Math.round(p.masteryScore * 100)}%)`)
                        .join(", ")}`
                    : ""}
              </li>
            ))}
          </ul>
        </div>
      )}

      {learningPath.data && learningPath.data.reviewDueCount > 0 && (
        <Link className="course-nudge is-link" href={`/review?courseId=${courseId}`}>
          <span className="course-nudge-title">
            {learningPath.data.reviewDueCount} thẻ đến hạn ôn
          </span>
          <span className="course-nudge-sub">
            Ôn đúng lúc để điểm nắm kỹ năng không tụt
          </span>
        </Link>
      )}

      {!p50Disabled && mastery.data && mastery.data.items.length > 0 && (
        <details
          className="course-disclosure"
          open={mastery.data.items.some(
            (s) => s.olmState === "struggling" || s.olmState === "rusty" || (s.openMistakesCount ?? 0) > 0
          )}
        >
          <summary>
            <span>Bản đồ năng lực &amp; Trí nhớ (Open Learner Model)</span>
            <Icon name="chevronDown" size={18} />
          </summary>
          <p className="caption">
            Mô hình Beta-Binomial x FSRS-6 tách biệt <strong>Năng lực (P)</strong> và{" "}
            <strong>Độ nhớ còn lại (R)</strong> theo đường cong quên.
          </p>
          <ul className="course-list" data-testid="course-olm-list">
            {mastery.data.items.map((item) => {
              const prof = typeof item.proficiencyScore === "number" ? item.proficiencyScore : item.masteryScore;
              const ret = typeof item.retrievability === "number" ? item.retrievability : 1.0;
              const tone =
                item.olmState === "mastered"
                  ? "success"
                  : item.olmState === "struggling"
                    ? "danger"
                    : item.olmState === "rusty"
                      ? "accent"
                      : "muted";
              const stateText =
                item.olmState === "mastered"
                  ? "Thành thạo"
                  : item.olmState === "struggling"
                    ? "Cần củng cố"
                    : item.olmState === "rusty"
                      ? "Cần ôn (Rusty)"
                      : "Chưa học";
              return (
                <li
                  key={item.skillId}
                  style={{ display: "grid", gap: 4, paddingBlock: 6 }}
                >
                  <div style={{ display: "flex", alignItems: "center", gap: 8, flexWrap: "wrap" }}>
                    <span style={{ flex: 1, fontSize: 15, fontWeight: 600 }}>{item.title}</span>
                    <Badge tone="muted">{item.bloomLevel}</Badge>
                    <Badge tone={tone}>
                      {Math.round(item.masteryScore * 100)}% · {stateText}
                    </Badge>
                  </div>
                  <div style={{ display: "flex", gap: 12, flexWrap: "wrap", fontSize: 12 }} className="caption">
                    <span>Năng lực P: {Math.round(prof * 100)}%</span>
                    <span>Độ nhớ R: {Math.round(ret * 100)}%</span>
                    {typeof item.confidence === "number" && (
                      <span>Độ tin cậy: {Math.round(item.confidence * 100)}%</span>
                    )}
                    {(item.openMistakesCount ?? 0) > 0 && (
                      <span style={{ color: "var(--ember-deep)", fontWeight: 600 }}>
                        {item.openMistakesCount} lỗi chưa sửa
                      </span>
                    )}
                    {typeof item.transferSimilarity === "number" && item.transferredFromCourseTitle && (
                      <span>
                        Chuyển giao {Math.round(item.transferSimilarity * 100)}% từ &ldquo;{item.transferredFromCourseTitle}&rdquo;
                      </span>
                    )}
                  </div>
                </li>
              );
            })}
          </ul>
        </details>
      )}

      {sources.data && (
        <details className="course-disclosure">
          <summary>
            <span>Nguồn tham khảo ({sources.data.total})</span>
            <Icon name="chevronDown" size={18} />
          </summary>
          {sources.data.notice && <p className="caption">{sources.data.notice}</p>}
          {sources.data.items.length === 0 && (
            <p className="muted">Khóa học này chưa gắn nguồn tài liệu nào.</p>
          )}
          <ul className="source-list">
            {sources.data.items.map(({ source }) => (
              <li key={source.id}>
                <strong>{source.title}</strong>
                {source.publisher && <span className="muted"> — {source.publisher}</span>}
                <div className="caption">
                  {source.canonicalUrl && (
                    <a
                      className="link"
                      href={source.canonicalUrl}
                      target="_blank"
                      rel="noopener noreferrer nofollow"
                    >
                      {source.canonicalUrl}
                    </a>
                  )}
                  {source.sourceUpdatedAt && ` · cập nhật ${source.sourceUpdatedAt.slice(0, 10)}`}
                  {source.version && ` · phiên bản ${source.version}`}
                </div>
                <Badge tone={isVerifiedStatus(source.verificationStatus) ? "success" : "muted"}>
                  {verificationLabel(source.verificationStatus)}
                </Badge>
              </li>
            ))}
          </ul>
        </details>
      )}

      {course.data?.status === "ready" && (
        <>
          <button
            type="button"
            className="course-adjust-card"
            onClick={() => openSopi(courseId)}
          >
            <div>
              <div style={{ fontSize: 17, fontWeight: 700, color: "var(--ink)" }}>
                Quá dễ? Quá khó? Hỏi Sopi
              </div>
              <div style={{ fontSize: 14, color: "var(--ink-2)", marginTop: 2 }}>
                Hỏi Sopi giải thích sâu hơn, lấy thêm ví dụ hoặc gợi ý cách học phù hợp với bạn.
              </div>
            </div>
            <Icon name="chat" size={20} />
          </button>
          <div style={{ marginTop: 18, display: "flex", alignItems: "center", justifyContent: "space-between", gap: 12, flexWrap: "wrap" }}>
            <p className="caption course-footnote" style={{ margin: 0, flex: 1 }}>
              Nội dung bài học do AI sinh. Kiến thức chưa được đối chiếu với nguồn trừ khi bài
              học ghi rõ trạng thái đã xác minh.
            </p>
            {!confirmDeleteOpen ? (
              <Button
                variant="secondary"
                size="sm"
                onClick={() => {
                  setDeleteError(null);
                  setConfirmDeleteOpen(true);
                }}
              >
                Xóa khóa học
              </Button>
            ) : (
              <div style={{ display: "flex", alignItems: "center", gap: 8, flexWrap: "wrap" }} role="group" aria-label="Xác nhận xóa khóa học">
                <span className="caption" style={{ color: "var(--ink)" }}>Xóa khóa học này?</span>
                <Button
                  variant="secondary"
                  size="sm"
                  disabled={deleteCourseMut.isPending}
                  onClick={() => setConfirmDeleteOpen(false)}
                >
                  Hủy
                </Button>
                <Button
                  variant="primary"
                  size="sm"
                  disabled={deleteCourseMut.isPending}
                  onClick={() => deleteCourseMut.mutate()}
                >
                  {deleteCourseMut.isPending ? "Đang xóa…" : "Xác nhận xóa"}
                </Button>
              </div>
            )}
          </div>
          {deleteError && (
            <div className="error-box" role="alert" style={{ marginTop: 10 }}>
              {deleteError}
            </div>
          )}
        </>
      )}
    </div>
  );
}
