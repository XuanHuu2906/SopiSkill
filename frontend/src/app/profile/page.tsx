"use client";

import Link from "next/link";
import { useQuery } from "@tanstack/react-query";
import { fetchCourses, fetchKnowledgeMap, fetchMeProfile } from "@/lib/api";
import { useRequireAuth, useSessionQueryKey } from "../providers";
import { Badge } from "@/components/ui/Badge";
import { ButtonLink } from "@/components/ui/Button";
import { Card } from "@/components/ui/Card";
import Icon from "@/components/ui/Icon";
import { ProgressRing } from "@/components/ui/Progress";
import { Skeleton, SkeletonStack } from "@/components/ui/Skeleton";
import WeekChart from "@/components/gamification/WeekChart";
import LearnerMemoryCard from "@/components/profile/LearnerMemoryCard";

function formatJoined(iso: string | null | undefined): string {
  if (!iso) return "Thành viên SopiSkill";
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return "Thành viên SopiSkill";
  return `Tham gia tháng ${d.getMonth() + 1}/${d.getFullYear()}`;
}

export default function ProfilePage() {
  const { user, isAuthenticated, isLoading: authLoading } = useRequireAuth();
  const profileKey = useSessionQueryKey("me-profile");
  const coursesKey = useSessionQueryKey("courses", { limit: 20 });
  const knowledgeKey = useSessionQueryKey("me-knowledge-map");

  const profile = useQuery({
    queryKey: profileKey,
    enabled: isAuthenticated,
    queryFn: fetchMeProfile,
  });

  const courses = useQuery({
    queryKey: coursesKey,
    enabled: isAuthenticated,
    queryFn: () => fetchCourses(20, 0),
  });

  const knowledgeMap = useQuery({
    queryKey: knowledgeKey,
    enabled: isAuthenticated,
    queryFn: fetchKnowledgeMap,
    retry: false,
  });

  if (authLoading) return <p className="muted">Đang kiểm tra phiên đăng nhập…</p>;
  if (!isAuthenticated) return <p className="muted">Đang chuyển tới trang đăng nhập…</p>;

  const data = profile.data;
  const name = data?.displayName ?? user?.displayName ?? "Người học";
  const initial = (name.trim()[0] ?? "S").toUpperCase();

  return (
    <div className="profile-page">
      <header className="profile-header">
        <div className="profile-identity">
          <div className="profile-avatar" aria-hidden="true">
            {initial}
          </div>
          <div>
            <h1 className="page-title">{name}</h1>
            <p className="caption" style={{ marginTop: 4 }}>
              {formatJoined(data?.createdAt)}
              {data ? ` · ${data.coursesTotal} khóa học · Múi giờ ${data.timezone}` : ""}
            </p>
          </div>
        </div>
        <ButtonLink href="/settings" variant="secondary" size="md">
          <Icon name="settings" size={18} />
          Cài đặt
        </ButtonLink>
      </header>

      {profile.isLoading && (
        <div className="profile-stats-grid">
          {[0, 1, 2, 3].map((i) => (
            <div key={i} className="profile-stat-tile">
              <Skeleton height={34} width={34} />
              <Skeleton height={30} width={72} />
              <Skeleton height={16} width={110} />
            </div>
          ))}
        </div>
      )}

      {profile.isError && (
        <div className="error-box" role="alert">
          Không tải được thống kê hồ sơ: {profile.error.message}
        </div>
      )}

      {data && (
        <>
          <section className="profile-stats-grid" aria-label="Tổng quan học tập">
            <div className="profile-stat-tile" data-testid="profile-streak">
              <span className="profile-stat-icon" aria-hidden="true">
                <Icon name="flame" size={18} />
              </span>
              <span className="profile-stat-value">{data.streakDays}</span>
              <span className="profile-stat-label">
                Chuỗi ngày (kỷ lục {data.bestStreakDays} · {data.streakFreezes} đóng băng)
              </span>
            </div>
            <div className="profile-stat-tile" data-testid="profile-xp">
              <span className="profile-stat-icon" aria-hidden="true">
                <Icon name="bolt" size={18} />
              </span>
              <span className="profile-stat-value">{data.xp.toLocaleString("vi-VN")}</span>
              <span className="profile-stat-label">Tổng XP tích lũy</span>
            </div>
            <div className="profile-stat-tile" data-testid="profile-accuracy">
              <span className="profile-stat-icon" aria-hidden="true">
                <Icon name="checkCircle" size={18} />
              </span>
              <span className="profile-stat-value">{data.accuracyPercent}%</span>
              <span className="profile-stat-label">
                Độ chính xác ({data.lessonsCompleted}/{data.lessonsTotal} bài)
              </span>
            </div>
            <div className="profile-stat-tile" data-testid="profile-hearts">
              <span className="profile-stat-icon" aria-hidden="true">
                <Icon name="heart" size={18} />
              </span>
              <span className="profile-stat-value">
                {data.hearts}/{data.heartsMax}
              </span>
              <span className="profile-stat-label">Tim hiện có (ôn FSRS hồi +1)</span>
            </div>
          </section>

          <section aria-labelledby="profile-week-heading" style={{ marginTop: 28 }}>
            <div className="section-head">
              <h2 id="profile-week-heading" className="section-title">
                Biểu đồ 7 ngày qua
              </h2>
              <Badge tone="accent">Mục tiêu {data.goalLessons} bài/ngày</Badge>
            </div>
            <Card>
              <WeekChart days={data.weekChart} title="Biểu đồ hoạt động 7 ngày trên hồ sơ" />
            </Card>
          </section>

          <section aria-labelledby="profile-milestones-heading" style={{ marginTop: 28 }}>
            <div className="section-head">
              <h2 id="profile-milestones-heading" className="section-title">
                Huy hiệu & Cột mốc
              </h2>
              <Badge tone="success" data-testid="milestones-count">
                {data.milestonesEarned}/{data.milestonesTotal} đã đạt
              </Badge>
            </div>
            <div className="milestones-grid" data-testid="profile-milestones">
              {data.milestones.map((m) => (
                <div
                  key={m.code}
                  className={`milestone-card${m.earned ? " is-earned" : " is-locked"}`}
                  data-milestone-code={m.code}
                  data-earned={m.earned ? "true" : "false"}
                >
                  <div className="milestone-icon" aria-hidden="true">
                    <Icon name={m.earned ? "trophy" : "shield"} size={18} />
                  </div>
                  <div style={{ minWidth: 0 }}>
                    <div className="milestone-title">{m.title}</div>
                    <div className="milestone-desc">{m.description}</div>
                  </div>
                </div>
              ))}
            </div>
          </section>
        </>
      )}

      <section aria-labelledby="profile-courses-heading" style={{ marginTop: 32 }}>
        <div className="section-head">
          <h2 id="profile-courses-heading" className="section-title">
            Tiến độ khóa học
          </h2>
          <Link href="/new" className="link" style={{ fontSize: 15, fontWeight: 600 }}>
            Khóa học mới
          </Link>
        </div>

        {courses.isLoading && <SkeletonStack rows={3} />}
        {courses.data && courses.data.items.length === 0 && (
          <p className="muted">Bạn chưa có khóa học nào. Bắt đầu tạo khóa đầu tiên nhé.</p>
        )}
        {courses.data && courses.data.items.length > 0 && (
          <div className="course-grid">
            {courses.data.items.map((course) => (
              <Link key={course.id} href={`/course/${course.id}`} className="course-card">
                <ProgressRing
                  percent={course.progress.percent}
                  size={52}
                  thickness={4}
                  label={`${course.progress.percent}%`}
                />
                <span style={{ flex: 1, minWidth: 0 }}>
                  <span className="course-card-title" style={{ display: "block" }}>
                    {course.topic}
                  </span>
                  <span className="course-card-meta" style={{ display: "block" }}>
                    {course.progress.completed}/{course.progress.total} bài ·{" "}
                    {course.progress.percent}%
                  </span>
                </span>
              </Link>
            ))}
          </div>
        )}
      </section>

      {knowledgeMap.data && (knowledgeMap.data.concepts.length > 0 || knowledgeMap.data.mistakes.length > 0) && (
        <section aria-labelledby="profile-olm-heading" style={{ marginTop: 28 }}>
          <div className="section-head">
            <h2 id="profile-olm-heading" className="section-title">
              Bản đồ Tri thức Liên môn (OLM)
            </h2>
            <div style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
              <Badge tone="success">{knowledgeMap.data.summary.masteredCount} thành thạo</Badge>
              {knowledgeMap.data.summary.rustyCount > 0 && (
                <Badge tone="accent">{knowledgeMap.data.summary.rustyCount} cần ôn</Badge>
              )}
              {knowledgeMap.data.summary.strugglingCount > 0 && (
                <Badge tone="danger">{knowledgeMap.data.summary.strugglingCount} yếu</Badge>
              )}
            </div>
          </div>

          {knowledgeMap.data.concepts.length > 0 && (
            <Card data-testid="profile-knowledge-map">
              <ul className="unit-breakdown-list">
                {knowledgeMap.data.concepts.slice(0, 12).map((c) => {
                  const tone =
                    c.olmState === "mastered"
                      ? "success"
                      : c.olmState === "struggling"
                        ? "danger"
                        : c.olmState === "rusty"
                          ? "accent"
                          : "muted";
                  return (
                    <li key={c.skillId} className="unit-breakdown-row">
                      <div>
                        <div style={{ fontWeight: 600 }}>{c.title}</div>
                        <div className="caption">
                          {c.courseTitle} · P={Math.round(c.proficiencyScore * 100)}% · R={Math.round(c.retrievability * 100)}%
                        </div>
                      </div>
                      <Badge tone={tone}>{Math.round(c.effectiveMastery * 100)}%</Badge>
                    </li>
                  );
                })}
              </ul>
            </Card>
          )}

          {knowledgeMap.data.mistakes.filter((m) => m.status === "open").length > 0 && (
            <Card variant="tint" style={{ marginTop: 14 }} data-testid="profile-mistake-notebook">
              <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: 8, marginBottom: 10 }}>
                <h3 style={{ margin: 0, fontSize: 16 }}>
                  Sổ lỗi sai đang mở ({knowledgeMap.data.summary.openMistakesCount})
                </h3>
                <ButtonLink href="/review" variant="secondary" size="sm">
                  Ôn sửa lỗi ngay
                </ButtonLink>
              </div>
              <ul style={{ margin: 0, paddingLeft: 18, display: "grid", gap: 8 }}>
                {knowledgeMap.data.mistakes
                  .filter((m) => m.status === "open")
                  .slice(0, 8)
                  .map((m) => (
                    <li key={m.id} style={{ fontSize: 14 }}>
                      <Link className="link" href={`/lesson/${m.lessonId}`}>
                        <strong>{m.lessonTitle}</strong>
                      </Link>
                      {" · "}
                      {m.conceptTitle || m.blockType} ({m.errorCount} lần sai · {m.consecutiveCorrect}/2 lần đúng lại)
                      {m.misconceptionNote && (
                        <div className="caption">{m.misconceptionNote}</div>
                      )}
                    </li>
                  ))}
              </ul>
            </Card>
          )}
        </section>
      )}

      <LearnerMemoryCard enabled={isAuthenticated} />

      <section className="list-group" aria-label="Lối tắt tài khoản">
        <span className="list-group-title">Quản lý học tập</span>
        <div className="list-group-card">
          <Link href="/review" className="list-group-row">
            <Icon name="sparkle" size={20} />
            <span style={{ flex: 1 }}>Ôn tập ngắt quãng (Hồi tim FSRS)</span>
            {data && data.reviewsDue > 0 && (
              <span className="caption" style={{ color: "var(--ember-deep)", fontWeight: 600 }}>
                {data.reviewsDue} đến hạn
              </span>
            )}
            <Icon name="arrowRight" size={18} />
          </Link>
          <Link href="/league" className="list-group-row">
            <Icon name="trophy" size={20} />
            <span style={{ flex: 1 }}>Bảng xếp hạng tuần (Leagues)</span>
            <Icon name="arrowRight" size={18} />
          </Link>
          <Link href="/sources" className="list-group-row">
            <Icon name="book" size={20} />
            <span style={{ flex: 1 }}>Thư viện tài liệu nguồn</span>
            <Icon name="arrowRight" size={18} />
          </Link>
          <Link href="/settings" className="list-group-row">
            <Icon name="settings" size={20} />
            <span style={{ flex: 1 }}>Cài đặt tài khoản & giao diện</span>
            <Icon name="arrowRight" size={18} />
          </Link>
        </div>
      </section>
    </div>
  );
}
