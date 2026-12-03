"use client";

import { FormEvent, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  consolidateLearnerMemory,
  createLearnerMemory,
  deleteLearnerMemory,
  fetchLearnerMemory,
  LearnerMemoryLayer,
  LearnerMemoryNote,
  LearnerMemoryOrigin,
  updateLearnerMemory,
} from "@/lib/api";
import { useSessionQueryKey } from "@/app/providers";
import { Badge } from "@/components/ui/Badge";
import { Button } from "@/components/ui/Button";
import { Card } from "@/components/ui/Card";
import Icon from "@/components/ui/Icon";
import { Skeleton } from "@/components/ui/Skeleton";

type FilterTab = "all" | "l2_preference" | "l2_misconception" | "l2_fact";

const FILTER_TABS: { id: FilterTab; label: string }[] = [
  { id: "all", label: "Tất cả" },
  { id: "l2_preference", label: "Phong cách học" },
  { id: "l2_misconception", label: "Lỗi hay gặp" },
  { id: "l2_fact", label: "Ghi chú khác" },
];

const QUICK_CHIPS = [
  "Ưu tiên ví dụ bằng Python",
  "Giải thích ngắn gọn từng bước",
  "Dùng trực giác trước công thức",
];

function originLabel(origin: LearnerMemoryOrigin): string {
  switch (origin) {
    case "auto_tutor":
      return "Tự động từ Sopi";
    case "auto_mistake":
      return "Từ sổ lỗi sai";
    case "user_manual":
      return "Bạn tự thêm";
  }
}

function layerLabel(layer: LearnerMemoryLayer): string {
  switch (layer) {
    case "l2_preference":
      return "Phong cách";
    case "l2_misconception":
      return "Lỗi hay gặp";
    case "l2_fact":
      return "Ghi chú";
    case "l3_profile":
      return "Hồ sơ tổng hợp";
  }
}

export default function LearnerMemoryCard({ enabled }: { enabled: boolean }) {
  const queryClient = useQueryClient();
  const memoryKey = useSessionQueryKey("me-learner-memory");

  const [filter, setFilter] = useState<FilterTab>("all");
  const [draftContent, setDraftContent] = useState("");
  const [draftLayer, setDraftLayer] = useState<Exclude<LearnerMemoryLayer, "l3_profile">>("l2_preference");
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editValue, setEditValue] = useState("");
  const [feedback, setFeedback] = useState<string | null>(null);

  const memoryQuery = useQuery({
    queryKey: memoryKey,
    enabled,
    queryFn: fetchLearnerMemory,
    retry: false,
  });

  const invalidate = () => queryClient.invalidateQueries({ queryKey: memoryKey });

  const createMut = useMutation({
    mutationFn: (body: { layer: Exclude<LearnerMemoryLayer, "l3_profile">; content: string }) =>
      createLearnerMemory(body),
    onSuccess: () => {
      setDraftContent("");
      setFeedback("Đã lưu ghi nhớ mới cho Sopi.");
      invalidate();
    },
    onError: (err: Error) => {
      setFeedback(err.message || "Không thể lưu ghi nhớ.");
    },
  });

  const updateMut = useMutation({
    mutationFn: ({ id, patch }: { id: string; patch: { content?: string; enabled?: boolean } }) =>
      updateLearnerMemory(id, patch),
    onSuccess: () => {
      setEditingId(null);
      setEditValue("");
      setFeedback(null);
      invalidate();
    },
    onError: (err: Error) => {
      setFeedback(err.message || "Không thể cập nhật ghi nhớ.");
    },
  });

  const deleteMut = useMutation({
    mutationFn: (id: string) => deleteLearnerMemory(id),
    onSuccess: () => {
      setFeedback(null);
      invalidate();
    },
    onError: (err: Error) => {
      setFeedback(err.message || "Không thể xóa ghi nhớ.");
    },
  });

  const consolidateMut = useMutation({
    mutationFn: () => consolidateLearnerMemory(),
    onSuccess: () => {
      setFeedback("Đã làm mới hồ sơ tổng hợp L3.");
      invalidate();
    },
    onError: (err: Error) => {
      setFeedback(err.message || "Không thể làm mới tổng hợp lúc này.");
    },
  });

  const handleSubmit = (e: FormEvent) => {
    e.preventDefault();
    const trimmed = draftContent.trim();
    if (trimmed.length < 3 || createMut.isPending) return;
    createMut.mutate({ layer: draftLayer, content: trimmed });
  };

  const startEdit = (note: LearnerMemoryNote) => {
    setEditingId(note.id);
    setEditValue(note.content);
  };

  const saveEdit = (id: string) => {
    const trimmed = editValue.trim();
    if (trimmed.length < 3 || updateMut.isPending) return;
    updateMut.mutate({ id, patch: { content: trimmed } });
  };

  const data = memoryQuery.data;
  const l2Items = (data?.items ?? []).filter((item) => item.layer !== "l3_profile");
  const visibleItems =
    filter === "all" ? l2Items : l2Items.filter((item) => item.layer === filter);

  return (
    <section
      aria-labelledby="profile-memory-heading"
      style={{ marginTop: 28 }}
      data-testid="profile-learner-memory"
    >
      <div className="section-head">
        <div>
          <h2 id="profile-memory-heading" className="section-title">
            Sopi nhớ gì về bạn
          </h2>
          <p className="caption" style={{ marginTop: 4 }}>
            Bộ nhớ học tập minh bạch giúp Sopi Tutor &amp; bài học mới điều chỉnh theo phong cách của bạn. Bạn có toàn quyền bật/tắt, sửa hoặc xóa.
          </p>
        </div>
        {data && (
          <Badge tone="accent" data-testid="memory-active-count">
            {data.activeCount}/{data.maxNotes} đang bật
          </Badge>
        )}
      </div>

      {memoryQuery.isLoading && (
        <Card>
          <Skeleton height={20} width="60%" />
          <div style={{ marginTop: 10 }}>
            <Skeleton height={44} width="100%" />
          </div>
        </Card>
      )}

      {memoryQuery.isError && (
        <div className="error-box" role="alert">
          Không tải được bộ nhớ học tập: {memoryQuery.error.message}
        </div>
      )}

      {data && (
        <Card>
          {/* L3 Profile Summary */}
          <div
            style={{
              display: "flex",
              justifyContent: "space-between",
              alignItems: "flex-start",
              gap: 12,
              padding: "12px 14px",
              borderRadius: 12,
              background: "var(--surface-tint, rgba(0,0,0,0.03))",
              border: "1px solid var(--border-subtle, rgba(0,0,0,0.08))",
              marginBottom: 16,
              flexWrap: "wrap",
            }}
            data-testid="memory-l3-summary"
          >
            <div style={{ flex: "1 1 240px" }}>
              <div style={{ display: "flex", alignItems: "center", gap: 6, fontWeight: 600, fontSize: 14 }}>
                <Icon name="sparkle" size={16} />
                <span>Hồ sơ tổng hợp (L3)</span>
              </div>
              <p className="caption" style={{ marginTop: 6, marginBottom: 0, lineHeight: 1.5 }}>
                {data.summary?.content
                  ? data.summary.content
                  : "Chưa có bản tổng hợp L3. Thêm vài sở thích học tập hoặc trò chuyện cùng Sopi rồi bấm Làm mới."}
              </p>
            </div>
            <Button
              type="button"
              variant="secondary"
              size="sm"
              onClick={() => consolidateMut.mutate()}
              disabled={consolidateMut.isPending}
              data-testid="memory-consolidate-btn"
            >
              {consolidateMut.isPending ? "Đang tổng hợp…" : "Làm mới tổng hợp"}
            </Button>
          </div>

          {/* Filter Tabs */}
          <div
            role="tablist"
            aria-label="Lọc ghi nhớ theo nhóm"
            style={{ display: "flex", gap: 8, flexWrap: "wrap", marginBottom: 14 }}
          >
            {FILTER_TABS.map((tab) => {
              const active = filter === tab.id;
              return (
                <button
                  key={tab.id}
                  type="button"
                  role="tab"
                  aria-selected={active}
                  onClick={() => setFilter(tab.id)}
                  style={{
                    padding: "6px 12px",
                    borderRadius: 999,
                    border: active ? "1px solid var(--accent, #2563eb)" : "1px solid var(--border-subtle, rgba(0,0,0,0.14))",
                    background: active ? "var(--accent, #2563eb)" : "transparent",
                    color: active ? "#fff" : "var(--ink, #1f2937)",
                    fontSize: 13,
                    fontWeight: 600,
                    cursor: "pointer",
                  }}
                >
                  {tab.label}
                </button>
              );
            })}
          </div>

          {feedback && (
            <div
              role="status"
              style={{
                fontSize: 13,
                marginBottom: 12,
                padding: "8px 12px",
                borderRadius: 8,
                background: "var(--surface-tint, rgba(0,0,0,0.04))",
              }}
            >
              {feedback}
            </div>
          )}

          {/* L2 Memory List */}
          {visibleItems.length === 0 ? (
            <p className="caption" style={{ margin: "8px 0 16px" }}>
              Chưa có ghi nhớ nào trong mục này. Bạn có thể tự thêm sở thích học tập bên dưới.
            </p>
          ) : (
            <ul
              style={{
                listStyle: "none",
                margin: "0 0 18px",
                padding: 0,
                display: "grid",
                gap: 10,
              }}
              data-testid="memory-notes-list"
            >
              {visibleItems.map((note) => {
                const isEditing = editingId === note.id;
                return (
                  <li
                    key={note.id}
                    data-testid="memory-note-item"
                    data-memory-id={note.id}
                    style={{
                      display: "flex",
                      alignItems: "flex-start",
                      gap: 12,
                      padding: "10px 12px",
                      borderRadius: 10,
                      border: "1px solid var(--border-subtle, rgba(0,0,0,0.1))",
                      opacity: note.enabled ? 1 : 0.65,
                    }}
                  >
                    <button
                      type="button"
                      role="switch"
                      aria-checked={note.enabled}
                      aria-label={`Bật hoặc tắt ghi nhớ: ${note.content}`}
                      onClick={() => updateMut.mutate({ id: note.id, patch: { enabled: !note.enabled } })}
                      disabled={updateMut.isPending}
                      data-testid="memory-toggle-switch"
                      style={{
                        flexShrink: 0,
                        marginTop: 2,
                        width: 40,
                        height: 22,
                        borderRadius: 999,
                        border: "none",
                        background: note.enabled ? "var(--accent, #2563eb)" : "var(--border-strong, #9ca3af)",
                        position: "relative",
                        cursor: "pointer",
                        transition: "background 150ms ease",
                      }}
                    >
                      <span
                        aria-hidden="true"
                        style={{
                          position: "absolute",
                          top: 3,
                          left: note.enabled ? 21 : 3,
                          width: 16,
                          height: 16,
                          borderRadius: "50%",
                          background: "#fff",
                          transition: "left 150ms ease",
                        }}
                      />
                    </button>

                    <div style={{ flex: 1, minWidth: 0 }}>
                      {isEditing ? (
                        <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
                          <input
                            type="text"
                            value={editValue}
                            maxLength={280}
                            onChange={(e) => setEditValue(e.target.value)}
                            aria-label="Sửa nội dung ghi nhớ"
                            data-testid="memory-edit-input"
                            style={{
                              flex: "1 1 200px",
                              padding: "6px 10px",
                              borderRadius: 8,
                              border: "1px solid var(--border-strong, rgba(0,0,0,0.22))",
                              fontSize: 14,
                            }}
                          />
                          <Button
                            type="button"
                            size="sm"
                            onClick={() => saveEdit(note.id)}
                            disabled={updateMut.isPending || editValue.trim().length < 3}
                            data-testid="memory-edit-save-btn"
                          >
                            Lưu
                          </Button>
                          <Button
                            type="button"
                            variant="secondary"
                            size="sm"
                            onClick={() => {
                              setEditingId(null);
                              setEditValue("");
                            }}
                          >
                            Hủy
                          </Button>
                        </div>
                      ) : (
                        <>
                          <div style={{ fontSize: 14, fontWeight: 500, wordBreak: "break-word" }}>
                            {note.content}
                          </div>
                          <div style={{ display: "flex", gap: 6, flexWrap: "wrap", marginTop: 6 }}>
                            <Badge tone="muted">{originLabel(note.origin)}</Badge>
                            <Badge tone="accent">{layerLabel(note.layer)}</Badge>
                          </div>
                        </>
                      )}
                    </div>

                    {!isEditing && (
                      <div style={{ display: "flex", gap: 6, flexShrink: 0 }}>
                        <Button
                          type="button"
                          variant="secondary"
                          size="sm"
                          onClick={() => startEdit(note)}
                          data-testid="memory-edit-btn"
                        >
                          Sửa
                        </Button>
                        <Button
                          type="button"
                          variant="secondary"
                          size="sm"
                          onClick={() => deleteMut.mutate(note.id)}
                          disabled={deleteMut.isPending}
                          data-testid="memory-delete-btn"
                        >
                          Xóa
                        </Button>
                      </div>
                    )}
                  </li>
                );
              })}
            </ul>
          )}

          {/* Add manual preference form */}
          <form
            onSubmit={handleSubmit}
            style={{
              paddingTop: 14,
              borderTop: "1px solid var(--border-subtle, rgba(0,0,0,0.08))",
              display: "grid",
              gap: 10,
            }}
            data-testid="memory-add-form"
          >
            <label htmlFor="learner-memory-input" style={{ fontSize: 14, fontWeight: 600 }}>
              Thêm sở thích học tập
            </label>
            <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
              <select
                aria-label="Chọn nhóm ghi nhớ"
                value={draftLayer}
                onChange={(e) =>
                  setDraftLayer(e.target.value as Exclude<LearnerMemoryLayer, "l3_profile">)
                }
                style={{
                  padding: "8px 10px",
                  borderRadius: 8,
                  border: "1px solid var(--border-strong, rgba(0,0,0,0.2))",
                  fontSize: 13,
                  background: "var(--surface, #fff)",
                }}
              >
                <option value="l2_preference">Phong cách học</option>
                <option value="l2_fact">Ghi chú cá nhân</option>
                <option value="l2_misconception">Lỗi cần tránh</option>
              </select>
              <input
                id="learner-memory-input"
                type="text"
                maxLength={280}
                value={draftContent}
                onChange={(e) => setDraftContent(e.target.value)}
                placeholder="VD: Ưu tiên ví dụ Python và giải thích ngắn gọn…"
                data-testid="memory-add-input"
                style={{
                  flex: "1 1 240px",
                  padding: "8px 12px",
                  borderRadius: 8,
                  border: "1px solid var(--border-strong, rgba(0,0,0,0.2))",
                  fontSize: 14,
                }}
              />
              <Button
                type="submit"
                size="md"
                disabled={createMut.isPending || draftContent.trim().length < 3}
                data-testid="memory-add-submit"
              >
                {createMut.isPending ? "Đang lưu…" : "Lưu ghi nhớ"}
              </Button>
            </div>
            <div style={{ display: "flex", gap: 6, flexWrap: "wrap", alignItems: "center" }}>
              <span className="caption">Gợi ý nhanh:</span>
              {QUICK_CHIPS.map((chip) => (
                <button
                  key={chip}
                  type="button"
                  onClick={() => setDraftContent(chip)}
                  style={{
                    padding: "4px 10px",
                    borderRadius: 999,
                    border: "1px solid var(--border-subtle, rgba(0,0,0,0.16))",
                    background: "var(--surface-tint, rgba(0,0,0,0.03))",
                    color: "var(--ink, #1f2937)",
                    fontSize: 12,
                    cursor: "pointer",
                  }}
                >
                  + {chip}
                </button>
              ))}
            </div>
          </form>
        </Card>
      )}
    </section>
  );
}
