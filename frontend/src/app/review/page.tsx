"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useSearchParams } from "next/navigation";
import { Suspense, useEffect, useMemo, useRef, useState } from "react";
import {
  ApiError,
  fetchDueReviews,
  gradeReview,
  newClientId,
  reviewStateLabel,
  submitActiveRecallReview,
  type DueReview,
  type ReviewSubmitResult,
} from "@/lib/api";
import { useRequireAuth, useSessionQueryKey } from "../providers";
import { Button, ButtonLink } from "@/components/ui/Button";
import { Badge } from "@/components/ui/Badge";
import { Card } from "@/components/ui/Card";
import { Skeleton } from "@/components/ui/Skeleton";
import MathText from "@/components/lesson/MathText";

const RATINGS: { value: number; label: string; hint: string }[] = [
  { value: 1, label: "Quên", hint: "Không nhớ được nội dung" },
  { value: 2, label: "Khó", hint: "Nhớ mang máng, cần xem lại" },
  { value: 3, label: "Được", hint: "Nhớ được sau khi nghĩ" },
  { value: 4, label: "Dễ", hint: "Nhớ ngay, không cần nghĩ" },
];

const OBJECTIVE_RATING_LABEL: Record<number, { label: string; tone: "danger" | "accent" | "success" }> = {
  1: { label: "FSRS-6: Quên (Again)", tone: "danger" },
  2: { label: "FSRS-6: Khó (Hard)", tone: "accent" },
  3: { label: "FSRS-6: Được (Good)", tone: "accent" },
  4: { label: "FSRS-6: Dễ (Easy)", tone: "success" },
};

const LETTERS = ["A", "B", "C", "D", "E", "F"];

function formatReviewSolution(solution: Record<string, unknown> | null | undefined): string | null {
  if (!solution) return null;
  if (typeof solution.correctOption === "string") return solution.correctOption;
  if (typeof solution.answer === "string") return solution.answer;
  if (Array.isArray(solution.answers)) return solution.answers.map(String).join(", ");
  if (Array.isArray(solution.acceptedAnswers)) return String(solution.acceptedAnswers[0] ?? "");
  if (Array.isArray(solution.items)) return solution.items.map(String).join(" → ");
  if (Array.isArray(solution.pairs)) {
    return solution.pairs
      .map((p) => (Array.isArray(p) ? `${p[0]} ↔ ${p[1]}` : JSON.stringify(p)))
      .join(" | ");
  }
  return null;
}

function ReviewPromptCard({
  card,
  result,
  isPending,
  onSubmitRecall,
  onFallbackGrade,
  onNextAfterResult,
}: {
  card: DueReview;
  result: ReviewSubmitResult | null;
  isPending: boolean;
  onSubmitRecall: (card: DueReview, answer: unknown, hintUsed: boolean, durationMs: number) => void;
  onFallbackGrade: (cardId: string, rating: number) => void;
  onNextAfterResult: (cardId: string) => void;
}) {
  const prompt = card.promptBlock ?? null;
  const btype = prompt ? String(prompt.type ?? "") : "";
  const isMultiBlank = btype === "blank" && Array.isArray(prompt?.parts) && Array.isArray(prompt?.bank);

  const [mcChoice, setMcChoice] = useState<number | null>(null);
  const [textAns, setTextAns] = useState("");
  const [multiBlanks, setMultiBlanks] = useState<string[]>([]);
  const [orderIds, setOrderIds] = useState<number[]>(() =>
    btype === "order" && Array.isArray(prompt?.items)
      ? (prompt.items as { id: number }[]).map((x) => x.id)
      : []
  );
  const [matchLeftIdx, setMatchLeftIdx] = useState<number | null>(null);
  const [matchPairs, setMatchPairs] = useState<Record<number, number>>({});
  const [speedChoices, setSpeedChoices] = useState<number[]>([]);
  const [hintUsed, setHintUsed] = useState(false);
  const [revealedFallback, setRevealedFallback] = useState(false);
  const startedAtRef = useRef<number>(Date.now());

  useEffect(() => {
    startedAtRef.current = Date.now();
    setMcChoice(null);
    setTextAns("");
    setMultiBlanks(
      isMultiBlank ? new Array(Math.max(0, (prompt!.parts as string[]).length - 1)).fill("") : []
    );
    setOrderIds(
      btype === "order" && Array.isArray(prompt?.items)
        ? (prompt.items as { id: number }[]).map((x) => x.id)
        : []
    );
    setMatchLeftIdx(null);
    setMatchPairs({});
    setSpeedChoices(
      btype === "speed" && Array.isArray(prompt?.items)
        ? new Array((prompt.items as unknown[]).length).fill(-1)
        : []
    );
    setHintUsed(false);
    setRevealedFallback(false);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [card.cardId]);

  const computeAnswer = (): { valid: boolean; value: unknown } => {
    if (!prompt) return { valid: false, value: null };
    switch (btype) {
      case "mc":
        return { valid: mcChoice !== null, value: mcChoice };
      case "blank":
        if (isMultiBlank) {
          return {
            valid: multiBlanks.length > 0 && multiBlanks.every((s) => s.trim().length > 0),
            value: multiBlanks,
          };
        }
        return { valid: textAns.trim().length > 0, value: textAns.trim() };
      case "short":
        return { valid: textAns.trim().length > 0, value: textAns.trim() };
      case "order":
        return { valid: orderIds.length > 0, value: orderIds };
      case "match": {
        const leftLen = Array.isArray(prompt.left) ? (prompt.left as unknown[]).length : 0;
        return {
          valid: leftLen > 0 && Object.keys(matchPairs).length === leftLen,
          value: Array.from({ length: leftLen }, (_, i) => matchPairs[i]),
        };
      }
      case "speed":
        return {
          valid: speedChoices.length > 0 && speedChoices.every((v) => v >= 0),
          value: speedChoices,
        };
      default:
        return { valid: false, value: null };
    }
  };

  const { valid, value } = computeAnswer();
  const retPct =
    typeof card.retrievability === "number" ? Math.round(card.retrievability * 100) : null;

  const submitCurrent = () => {
    if (!valid || result) return;
    const dur = Math.max(0, Date.now() - startedAtRef.current);
    onSubmitRecall(card, value, hintUsed, dur);
  };

  const solText = formatReviewSolution(result?.solution);
  const ratingMeta = result?.inferredRating ? OBJECTIVE_RATING_LABEL[result.inferredRating] : null;

  return (
    <Card data-testid={`review-card-${card.cardId}`}>
      <div
        style={{
          display: "flex",
          justifyContent: "space-between",
          gap: 10,
          alignItems: "flex-start",
          flexWrap: "wrap",
          marginBottom: 8,
        }}
      >
        <div>
          <span className="caption" style={{ display: "block", marginBottom: 2 }}>
            {card.courseTopic ? `${card.courseTopic} · ` : ""}
            {card.lessonTitle}
          </span>
          <h2 className="section-title" style={{ margin: 0 }}>
            {card.conceptTitle || card.lessonTitle}
          </h2>
        </div>
        <div style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
          {card.cardKind === "mistake_retry" && (
            <Badge tone="accent">Sửa lỗi từng sai</Badge>
          )}
          <Badge tone="muted">{reviewStateLabel(card.state)}</Badge>
          {retPct !== null && (
            <Badge tone={retPct < 75 ? "danger" : retPct < 88 ? "accent" : "success"}>
              Trí nhớ ~{retPct}%
            </Badge>
          )}
          {card.overdueDays > 0 && <Badge tone="danger">Trễ {card.overdueDays} ngày</Badge>}
        </div>
      </div>

      {!prompt ? (
        <>
          {!revealedFallback ? (
            <Button variant="secondary" size="md" onClick={() => setRevealedFallback(true)}>
              Hiện gợi ý tự ôn
            </Button>
          ) : (
            <div style={{ display: "flex", gap: 8, flexWrap: "wrap", marginTop: 10 }}>
              {RATINGS.map((r) => (
                <Button
                  key={r.value}
                  variant={r.value <= 2 ? "danger" : r.value === 3 ? "secondary" : "success"}
                  size="sm"
                  disabled={isPending}
                  onClick={() => onFallbackGrade(card.cardId, r.value)}
                >
                  {r.label}
                </Button>
              ))}
            </div>
          )}
        </>
      ) : (
        <div style={{ display: "grid", gap: 14, marginTop: 10 }}>
          {btype === "mc" && (
            <>
              <p style={{ margin: 0, fontWeight: 600 }}>
                <MathText text={String(prompt.question ?? "")} />
              </p>
              <div style={{ display: "grid", gap: 8 }}>
                {((prompt.options as string[]) ?? []).map((opt, idx) => (
                  <button
                    key={idx}
                    type="button"
                    disabled={!!result}
                    aria-pressed={mcChoice === idx}
                    onClick={() => setMcChoice(idx)}
                    style={{
                      display: "flex",
                      alignItems: "center",
                      gap: 10,
                      textAlign: "left",
                      padding: "10px 14px",
                      borderRadius: "var(--radius-md)",
                      border:
                        mcChoice === idx
                          ? "2px solid var(--accent)"
                          : "1px solid var(--border)",
                      background:
                        mcChoice === idx ? "var(--surface-tint)" : "var(--surface)",
                      color: "var(--text)",
                      cursor: result ? "default" : "pointer",
                    }}
                  >
                    <span className="option-letter">{LETTERS[idx] ?? idx + 1}</span>
                    <span>
                      <MathText text={opt} />
                    </span>
                  </button>
                ))}
              </div>
            </>
          )}

          {btype === "blank" && !isMultiBlank && (
            <div style={{ display: "grid", gap: 8 }}>
              <p style={{ margin: 0, fontWeight: 600 }}>
                <MathText text={String(prompt.sentence ?? "")} />
              </p>
              <label style={{ display: "grid", gap: 6 }}>
                <span className="caption">Nhập từ/khái niệm cần nhớ</span>
                <input
                  type="text"
                  className="field-input"
                  value={textAns}
                  disabled={!!result}
                  onChange={(e) => setTextAns(e.target.value)}
                  placeholder="Nhập câu trả lời của bạn…"
                  aria-label="Câu trả lời điền chỗ trống"
                />
              </label>
            </div>
          )}

          {isMultiBlank && (
            <div style={{ display: "grid", gap: 10 }}>
              <p style={{ margin: 0, fontWeight: 600 }}>Chọn từ phù hợp điền vào từng chỗ trống:</p>
              <p style={{ margin: 0, lineHeight: 1.7 }}>
                {(prompt.parts as string[]).map((part, pIdx) => (
                  <span key={pIdx}>
                    <MathText text={part} />
                    {pIdx < multiBlanks.length && (
                      <strong
                        style={{
                          display: "inline-block",
                          minWidth: 90,
                          margin: "0 6px",
                          padding: "2px 8px",
                          borderRadius: 6,
                          border: "1px dashed var(--accent)",
                          background: "var(--surface-tint)",
                          textAlign: "center",
                        }}
                      >
                        {multiBlanks[pIdx] || `(${pIdx + 1})`}
                      </strong>
                    )}
                  </span>
                ))}
              </p>
              <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
                {((prompt.bank as string[]) ?? []).map((word) => {
                  const usedAt = multiBlanks.findIndex((b) => b === word);
                  return (
                    <Button
                      key={word}
                      size="sm"
                      disabled={!!result}
                      variant={usedAt >= 0 ? "primary" : "secondary"}
                      onClick={() => {
                        setMultiBlanks((prev) => {
                          const next = [...prev];
                          if (usedAt >= 0) {
                            next[usedAt] = "";
                            return next;
                          }
                          const emptyIdx = next.findIndex((s) => !s);
                          if (emptyIdx >= 0) next[emptyIdx] = word;
                          return next;
                        });
                      }}
                    >
                      {word}
                    </Button>
                  );
                })}
              </div>
            </div>
          )}

          {btype === "short" && (
            <div style={{ display: "grid", gap: 8 }}>
              <p style={{ margin: 0, fontWeight: 600 }}>
                <MathText text={String(prompt.question ?? "")} />
              </p>
              <label style={{ display: "grid", gap: 6 }}>
                <span className="caption">Trả lời bằng lời của bạn (Feynman Active Recall)</span>
                <textarea
                  rows={3}
                  className="field-input"
                  value={textAns}
                  disabled={!!result}
                  onChange={(e) => setTextAns(e.target.value)}
                  placeholder="Giải thích ngắn gọn bản chất hoặc từ khóa cốt lõi…"
                  aria-label="Câu trả lời tự luận ngắn"
                />
              </label>
            </div>
          )}

          {btype === "order" && (
            <div style={{ display: "grid", gap: 8 }}>
              <p style={{ margin: 0, fontWeight: 600 }}>
                <MathText text={String(prompt.prompt ?? "Sắp xếp đúng thứ tự")} />
              </p>
              {orderIds.map((itemId, idx) => {
                const itemObj = ((prompt.items as { id: number; text: string }[]) ?? []).find(
                  (x) => x.id === itemId
                );
                return (
                  <div
                    key={itemId}
                    style={{
                      display: "flex",
                      justifyContent: "space-between",
                      alignItems: "center",
                      gap: 8,
                      padding: "8px 12px",
                      border: "1px solid var(--border)",
                      borderRadius: "var(--radius-md)",
                    }}
                  >
                    <span>
                      {idx + 1}. <MathText text={itemObj?.text ?? String(itemId)} />
                    </span>
                    {!result && (
                      <div style={{ display: "flex", gap: 4 }}>
                        <Button
                          size="sm"
                          variant="ghost"
                          disabled={idx === 0}
                          aria-label="Lên trên"
                          onClick={() =>
                            setOrderIds((prev) => {
                              const next = [...prev];
                              [next[idx - 1], next[idx]] = [next[idx], next[idx - 1]];
                              return next;
                            })
                          }
                        >
                          ↑
                        </Button>
                        <Button
                          size="sm"
                          variant="ghost"
                          disabled={idx === orderIds.length - 1}
                          aria-label="Xuống dưới"
                          onClick={() =>
                            setOrderIds((prev) => {
                              const next = [...prev];
                              [next[idx + 1], next[idx]] = [next[idx], next[idx + 1]];
                              return next;
                            })
                          }
                        >
                          ↓
                        </Button>
                      </div>
                    )}
                  </div>
                );
              })}
            </div>
          )}

          {btype === "match" && (
            <div style={{ display: "grid", gap: 10 }}>
              <p style={{ margin: 0, fontWeight: 600 }}>
                <MathText text={String(prompt.prompt ?? "Ghép cặp tương ứng")} />
              </p>
              <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
                <div style={{ display: "grid", gap: 6 }}>
                  {((prompt.left as string[]) ?? []).map((leftText, lIdx) => (
                    <Button
                      key={lIdx}
                      size="sm"
                      disabled={!!result}
                      variant={matchLeftIdx === lIdx ? "primary" : matchPairs[lIdx] != null ? "success" : "secondary"}
                      onClick={() => setMatchLeftIdx(lIdx)}
                    >
                      {leftText}
                    </Button>
                  ))}
                </div>
                <div style={{ display: "grid", gap: 6 }}>
                  {((prompt.right as { id: number; text: string }[]) ?? []).map((rObj) => {
                    const isUsed = Object.values(matchPairs).includes(rObj.id);
                    return (
                      <Button
                        key={rObj.id}
                        size="sm"
                        disabled={!!result || matchLeftIdx === null}
                        variant={isUsed ? "secondary" : "ghost"}
                        onClick={() => {
                          if (matchLeftIdx === null) return;
                          setMatchPairs((prev) => ({ ...prev, [matchLeftIdx]: rObj.id }));
                          setMatchLeftIdx(null);
                        }}
                      >
                        {rObj.text}
                      </Button>
                    );
                  })}
                </div>
              </div>
            </div>
          )}

          {btype === "speed" && (
            <div style={{ display: "grid", gap: 10 }}>
              <p style={{ margin: 0, fontWeight: 600 }}>
                <MathText text={String(prompt.prompt ?? "Trả lời nhanh")} />
              </p>
              {((prompt.items as { prompt: string; choices: string[] }[]) ?? []).map((it, sIdx) => (
                <div key={sIdx} style={{ display: "grid", gap: 6 }}>
                  <span className="caption">{it.prompt}</span>
                  <div style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
                    {it.choices.map((ch, cIdx) => (
                      <Button
                        key={cIdx}
                        size="sm"
                        disabled={!!result}
                        variant={speedChoices[sIdx] === cIdx ? "primary" : "secondary"}
                        onClick={() =>
                          setSpeedChoices((prev) => {
                            const next = [...prev];
                            next[sIdx] = cIdx;
                            return next;
                          })
                        }
                      >
                        {ch}
                      </Button>
                    ))}
                  </div>
                </div>
              ))}
            </div>
          )}

          {hintUsed && card.misconceptionNote && !result && (
            <div className="notice-box" role="status">
              <strong>Gợi ý chẩn đoán:</strong> {card.misconceptionNote}
            </div>
          )}

          {!result ? (
            <div style={{ display: "flex", gap: 8, flexWrap: "wrap", alignItems: "center" }}>
              <Button
                variant="primary"
                size="md"
                disabled={!valid || isPending}
                onClick={submitCurrent}
              >
                {isPending ? "Đang chấm…" : "Kiểm tra nhớ lại"}
              </Button>
              {!hintUsed && (
                <Button variant="ghost" size="sm" onClick={() => setHintUsed(true)}>
                  Cần gợi ý nhỏ (tính FSRS Khó)
                </Button>
              )}
              <ButtonLink href={`/lesson/${card.lessonId}`} variant="ghost" size="sm">
                Mở lại bài học
              </ButtonLink>
            </div>
          ) : (
            <div
              className={result.correct ? "notice-box" : "error-box"}
              role="status"
              style={{ display: "grid", gap: 8 }}
            >
              <div style={{ display: "flex", gap: 8, flexWrap: "wrap", alignItems: "center" }}>
                <strong>
                  {result.correct ? "Nhớ chính xác!" : "Chưa chính xác — đã đưa vào vòng ôn tăng cường"}
                </strong>
                {ratingMeta && <Badge tone={ratingMeta.tone}>{ratingMeta.label}</Badge>}
                {result.mistakeResolved && (
                  <Badge tone="success">Đã xóa khỏi sổ lỗi sai (2 lần đúng liên tiếp)</Badge>
                )}
              </div>
              {result.diagnosticHint && !result.correct && (
                <p style={{ margin: 0 }}>{result.diagnosticHint}</p>
              )}
              {result.keyPointSummary && (
                <div style={{ display: "grid", gap: 4 }}>
                  <div>
                    <Badge tone={result.correct ? "success" : "accent"}>
                      Đã chạm {result.keyPointSummary.passedCount}/{result.keyPointSummary.totalCount} ý cốt lõi
                    </Badge>
                  </div>
                  {result.keyPointChecks && result.keyPointChecks.length > 0 && (
                    <ul
                      aria-label="Phân tích ý cốt lõi"
                      style={{
                        listStyle: "none",
                        margin: 0,
                        padding: 0,
                        display: "grid",
                        gap: 2,
                        fontSize: 13,
                        color: "var(--ink)",
                      }}
                    >
                      {result.keyPointChecks.map((kp) => (
                        <li
                          key={kp.index}
                          style={{
                            display: "flex",
                            alignItems: "baseline",
                            gap: 6,
                            color: kp.passed ? "var(--moss-deep)" : "var(--ink-2)",
                            fontWeight: kp.passed ? 600 : 400,
                          }}
                        >
                          <span aria-hidden="true">{kp.passed ? "✓" : "○"}</span>
                          <span>{kp.text}</span>
                        </li>
                      ))}
                    </ul>
                  )}
                </div>
              )}
              {solText && (
                <p style={{ margin: 0 }}>
                  <strong>Đáp án chuẩn:</strong> <MathText text={solText} />
                </p>
              )}
              <div>
                <Button variant="secondary" size="sm" onClick={() => onNextAfterResult(card.cardId)}>
                  {result.correct ? "Sang thẻ tiếp theo →" : "Đã hiểu — tiếp tục hàng ôn"}
                </Button>
              </div>
            </div>
          )}
        </div>
      )}
    </Card>
  );
}

function ReviewQueue() {
  const params = useSearchParams();
  const courseId = params.get("courseId") ?? undefined;
  const { isAuthenticated, isLoading: authLoading } = useRequireAuth();
  const queryClient = useQueryClient();

  const dueKey = useSessionQueryKey("reviews-due", courseId ?? "all");
  const sessionPrefix = useSessionQueryKey();
  const [resultsByCard, setResultsByCard] = useState<Record<string, ReviewSubmitResult>>({});
  const [reviewedCount, setReviewedCount] = useState(0);
  const [heartNotice, setHeartNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const reviewKeyRef = useRef<Record<string, string>>({});

  const due = useQuery({
    queryKey: dueKey,
    enabled: isAuthenticated,
    queryFn: () => fetchDueReviews(courseId, 20),
    retry: false,
  });

  const submitRecall = useMutation({
    mutationFn: ({
      card,
      answer,
      hintUsed,
      durationMs,
    }: {
      card: DueReview;
      answer: unknown;
      hintUsed: boolean;
      durationMs: number;
    }) =>
      submitActiveRecallReview(card.cardId, {
        answer,
        clientReviewId: reviewKeyRef.current[card.cardId] ?? newClientId("rv"),
        durationMs,
        hintUsed,
        blockIndex: card.promptBlockIndex,
        epochDay: card.promptEpochDay,
      }),
    onSuccess: (data, variables) => {
      delete reviewKeyRef.current[variables.card.cardId];
      setReviewedCount((n) => n + 1);
      setError(null);
      setResultsByCard((prev) => ({ ...prev, [variables.card.cardId]: data }));
      if (data.heartsRefilled) {
        setHeartNotice(
          `Đã hồi +1 tim từ ôn tập Active Recall đúng! (${data.hearts ?? 5}/${data.heartsMax ?? 5} tim)`
        );
      }
      queryClient.invalidateQueries({ queryKey: sessionPrefix });
    },
    onError: (err) => {
      setError(
        err instanceof ApiError
          ? err.message
          : "Không chấm được kết quả ôn tập, vui lòng thử lại."
      );
    },
  });

  const legacyGrade = useMutation({
    mutationFn: ({ cardId, rating }: { cardId: string; rating: number }) =>
      gradeReview(cardId, {
        rating,
        clientReviewId: reviewKeyRef.current[cardId] ?? newClientId("rv"),
      }),
    onSuccess: (data, variables) => {
      delete reviewKeyRef.current[variables.cardId];
      setReviewedCount((n) => n + 1);
      setError(null);
      if (data.heartsRefilled) {
        setHeartNotice(
          `Đã hồi +1 tim từ ôn tập FSRS! (${data.hearts ?? 5}/${data.heartsMax ?? 5} tim)`
        );
      }
      queryClient.invalidateQueries({ queryKey: sessionPrefix });
      queryClient.invalidateQueries({ queryKey: dueKey });
    },
    onError: (err) => {
      setError(
        err instanceof ApiError
          ? err.message
          : "Không gửi được kết quả ôn tập, vui lòng thử lại."
      );
    },
  });

  const handleSubmitRecall = (
    card: DueReview,
    answer: unknown,
    hintUsed: boolean,
    durationMs: number
  ) => {
    if (!reviewKeyRef.current[card.cardId]) {
      reviewKeyRef.current[card.cardId] = newClientId("rv");
    }
    submitRecall.mutate({ card, answer, hintUsed, durationMs });
  };

  const handleFallbackGrade = (cardId: string, rating: number) => {
    if (!reviewKeyRef.current[cardId]) {
      reviewKeyRef.current[cardId] = newClientId("rv");
    }
    legacyGrade.mutate({ cardId, rating });
  };

  const handleNextAfterResult = (cardId: string) => {
    setResultsByCard((prev) => {
      const next = { ...prev };
      delete next[cardId];
      return next;
    });
    void queryClient.invalidateQueries({ queryKey: dueKey });
  };

  const disabled = due.error instanceof ApiError && due.error.status === 503;
  const items = useMemo<DueReview[]>(() => due.data?.items ?? [], [due.data]);

  if (authLoading) {
    return (
      <div className="container">
        <div style={{ display: "grid", gap: 16 }}>
          <Skeleton height={28} width="40%" />
          <Skeleton height={96} />
          <Skeleton height={96} />
        </div>
      </div>
    );
  }
  if (!isAuthenticated) {
    return <div className="container">Đang chuyển tới trang đăng nhập…</div>;
  }

  return (
    <div className="container">
      <header
        style={{
          display: "flex",
          alignItems: "flex-end",
          justifyContent: "space-between",
          gap: 16,
          flexWrap: "wrap",
          marginBottom: 20,
        }}
      >
        <div>
          <span className="eyebrow">Active Recall · FSRS-6</span>
          <h1 className="page-title" style={{ margin: "4px 0 0" }}>
            Ôn tập chủ động
          </h1>
        </div>
        <ButtonLink href="/" variant="ghost" size="sm">
          ← Trang chủ
        </ButtonLink>
      </header>

      {disabled && (
        <Card variant="tint">
          <p className="muted" style={{ margin: 0 }}>
            Tính năng ôn tập chưa được bật trên hệ thống này.
          </p>
        </Card>
      )}

      {!disabled && due.isLoading && (
        <div style={{ display: "grid", gap: 12 }}>
          <Skeleton height={96} />
          <Skeleton height={96} />
        </div>
      )}

      {!disabled && due.isError && !(due.error instanceof ApiError && due.error.status === 503) && (
        <div className="error-box" role="alert">
          Không tải được thẻ ôn tập: {due.error.message}
          <div style={{ marginTop: 8 }}>
            <Button variant="secondary" size="sm" onClick={() => due.refetch()}>
              Thử lại
            </Button>
          </div>
        </div>
      )}

      {!disabled && due.data && items.length === 0 && (
        <Card variant="tint">
          <p className="muted" style={{ margin: 0 }}>
            {reviewedCount > 0
              ? `Đã hoàn thành ${reviewedCount} lượt Active Recall. Hiện không còn thẻ nào đến hạn.`
              : "Hôm nay không có thẻ nào đến hạn. Hãy học thêm bài để hệ thống tạo lịch FSRS-6."}
          </p>
        </Card>
      )}

      {!disabled && items.length > 0 && (
        <div
          style={{
            display: "flex",
            alignItems: "center",
            gap: 8,
            marginBottom: 12,
            flexWrap: "wrap",
          }}
        >
          <Badge tone="accent">{items.length} thẻ đến hạn</Badge>
          {reviewedCount > 0 && <Badge tone="success">đã ôn {reviewedCount}</Badge>}
        </div>
      )}

      {heartNotice && (
        <div className="notice-box" role="status" style={{ marginBottom: 14 }}>
          {heartNotice}
        </div>
      )}

      {error && (
        <div className="error-box" role="alert" style={{ marginBottom: 14 }}>
          {error}
        </div>
      )}

      <div style={{ display: "grid", gap: 16 }}>
        {!disabled &&
          items.map((card) => (
            <ReviewPromptCard
              key={card.cardId}
              card={card}
              result={resultsByCard[card.cardId] ?? null}
              isPending={submitRecall.isPending || legacyGrade.isPending}
              onSubmitRecall={handleSubmitRecall}
              onFallbackGrade={handleFallbackGrade}
              onNextAfterResult={handleNextAfterResult}
            />
          ))}
      </div>
    </div>
  );
}

export default function ReviewPage() {
  return (
    <Suspense fallback={<div className="container">Đang tải…</div>}>
      <ReviewQueue />
    </Suspense>
  );
}
