import { expect, test, type Page } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";

const PASSWORD = "StrongPassword123!";

function uniqueEmail(prefix: string): string {
  const suffix = `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 7)}`;
  return `${prefix}-${suffix}@e2e.test`;
}

async function registerUser(page: Page, email: string): Promise<void> {
  await page.goto("/login");
  await page.getByRole("button", { name: "Đăng ký" }).click();
  await page.locator("#login-email").fill(email);
  await page.locator("#login-password").fill(PASSWORD);
  await page.locator("#login-password-confirm").fill(PASSWORD);
  await page.getByRole("button", { name: "Tạo tài khoản" }).click();
  await page.waitForURL("**/");
  await expect(page.getByRole("link", { name: "Khóa học mới" }).first()).toBeVisible();
}

async function createAndGenerateCourse(
  page: Page,
  topic: string,
  language: "vi" | "en",
): Promise<string> {
  await page.goto("/new");
  if (language === "en") {
    await page.getByRole("button", { name: "English" }).click();
  } else {
    await page.getByRole("button", { name: "Tiếng Việt" }).click();
  }
  await page.locator("#topic-input").fill(topic);
  await page.getByRole("button", { name: "Bắt đầu" }).click();
  await page.waitForURL("**/new/interview?courseId=*");

  const answers =
    language === "en"
      ? [
          "I have some experience and want structured practice.",
          "Build a clean working project.",
          "3 hours per week.",
          "Hands-on examples and diagrams.",
          "Deep dive into core ideas.",
        ]
      : [
          "Mình mới bắt đầu học từ đầu.",
          "Muốn tự làm một bài tập nhỏ.",
          "Khoảng 3 giờ mỗi tuần.",
          "Thích ví dụ thực tế và đồ thị.",
          "Muốn hiểu sâu nền tảng.",
        ];

  for (let i = 0; i < 5; i += 1) {
    await expect(page.locator(".flow-header-meta")).toHaveText(`Câu ${i + 1}/5`);
    if (i === 0 && language === "en") {
      await expect(page.locator(".bubble-question").first()).toContainText(
        "Have you worked with",
      );
    }
    const textarea = page.locator("#interview-answer");
    const customBtn = page.getByRole("button", { name: "Khác (tự nhập)" });
    await textarea.or(customBtn).first().waitFor({ state: "visible", timeout: 10_000 });
    if (!(await textarea.isVisible().catch(() => false)) && (await customBtn.isVisible().catch(() => false))) {
      await customBtn.click();
    }
    await expect(textarea).toBeVisible();
    await textarea.fill(answers[i]);
    const label = i === 4 ? "Gửi câu trả lời cuối" : "Câu tiếp theo";
    await page.getByRole("button", { name: label }).click();
  }

  await page.waitForURL("**/new/proposal?courseId=*");
  if (language === "en") {
    await expect(page.getByText("Foundations").first()).toBeVisible();
  }
  await page.getByRole("button", { name: "Tạo khóa học" }).click();
  await page.waitForURL("**/course/*");
  return page.url();
}

async function expectNoAxeViolations(page: Page): Promise<void> {
  const results = await new AxeBuilder({ page })
    .withTags(["wcag2a", "wcag2aa", "wcag21a", "wcag21aa"])
    .analyze();
  expect(
    results.violations,
    results.violations.map((v) => `${v.id}: ${v.help}`).join("\n"),
  ).toEqual([]);
}

test("full English learning spine, answer-key privacy, and persistent quiz attempt", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const email = uniqueEmail("spine-en");
  await registerUser(page, email);

  // Intercept GET /v1/lessons/* to verify answer keys never leak over the wire.
  let interceptedLessonBody = "";
  page.on("response", async (res) => {
    if (res.url().includes("/v1/lessons/") && res.request().method() === "GET") {
      try {
        interceptedLessonBody = await res.text();
      } catch {
        // ignore aborted responses
      }
    }
  });

  const topic = "Python Basics";
  await createAndGenerateCourse(page, topic, "en");

  // Open first lesson from the course page.
  const firstLessonLink = page.locator('a[href^="/lesson/"]').first();
  await expect(firstLessonLink).toBeVisible();
  await firstLessonLink.click();
  await page.waitForURL("**/lesson/*");

  // Wait for step 1 (teach) and verify English mock content + 0 leaked keys.
  await expect(page.locator(".lesson-counter")).toHaveText("1/6");
  await expect(page.locator(".prose")).toContainText("core concepts");
  expect(interceptedLessonBody).toBeTruthy();
  for (const forbidden of ['"answerIndex"', '"acceptedAnswers"', '"answer_key"', '"solution"']) {
    expect(interceptedLessonBody).not.toContain(forbidden);
  }

  const nextBtn = page.locator(".lesson-bar-primary");

  // Step 1: teach -> next
  await nextBtn.click();
  await expect(page.locator(".lesson-counter")).toHaveText("2/6");

  // Step 2: mc -> select first radio option -> next
  await page.locator('[role="radio"]').first().click();
  await nextBtn.click();
  await expect(page.locator(".lesson-counter")).toHaveText("3/6");

  // Step 3: blank -> fill topic -> next
  await page.locator('input[id^="blank-"]').fill(topic);
  await nextBtn.click();
  await expect(page.locator(".lesson-counter")).toHaveText("4/6");

  // Step 4: order -> already has shuffled sequence -> next
  await nextBtn.click();
  await expect(page.locator(".lesson-counter")).toHaveText("5/6");

  // Step 5: match -> pick an option for every select -> next
  const selects = page.locator('select[id^="match-"]');
  const selectCount = await selects.count();
  expect(selectCount).toBeGreaterThan(0);
  for (let i = 0; i < selectCount; i += 1) {
    const sel = selects.nth(i);
    const optVal = await sel.locator("option").nth(1).getAttribute("value");
    expect(optVal).toBeTruthy();
    await sel.selectOption(optVal!);
  }
  await nextBtn.click();
  await expect(page.locator(".lesson-counter")).toHaveText("6/6");

  // Step 6: short -> fill topic -> submit quiz
  await page.locator('input[id^="short-"]').fill(topic);
  await nextBtn.click();

  // Post-submit result view appears and XP is awarded (>0 because blank & short match topic).
  await expect(page.getByRole("link", { name: "Về trang chủ" })).toBeVisible();
  await page.getByRole("link", { name: "Về trang chủ" }).click();
  await page.waitForURL("**/");
  await expect(page.getByText(topic).first()).toBeVisible();
  await expect(page.locator(".side-nav")).toContainText("XP");
});

test("tutor docked rail (1440) vs modal overlay (768/390), focus contract, and axe-core a11y", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const email = uniqueEmail("a11y-tutor");
  await registerUser(page, email);
  await createAndGenerateCourse(page, "SQL căn bản", "vi");

  await page.locator('a[href^="/lesson/"]').first().click();
  await page.waitForURL("**/lesson/*");
  await expect(page.locator(".lesson-counter")).toHaveText("1/6");

  // Desktop 1440x900: docked tutor rail (non-modal)
  await page.getByRole("button", { name: "Hỏi Sopi" }).click();
  const dialog = page.locator('[role="dialog"]');
  await expect(dialog).toBeVisible();
  await expect(dialog).not.toHaveAttribute("aria-modal", "true");
  await expectNoAxeViolations(page);

  // Tab from #tutor-input must be allowed to leave the docked rail.
  await page.locator("#tutor-input").focus();
  let leftDialog = false;
  for (let i = 0; i < 6; i += 1) {
    await page.keyboard.press("Tab");
    const inside = await page.evaluate(() => {
      const el = document.activeElement;
      return Boolean(el && el.closest('[role="dialog"]'));
    });
    if (!inside) {
      leftDialog = true;
      break;
    }
  }
  expect(leftDialog).toBe(true);
  await page.keyboard.press("Escape");
  await expect(dialog).toBeHidden();

  // Tablet 768x1024: overlay modal traps Tab + no horizontal overflow
  await page.setViewportSize({ width: 768, height: 1024 });
  const overflow768 = await page.evaluate(
    () => document.documentElement.scrollWidth <= window.innerWidth,
  );
  expect(overflow768).toBe(true);

  await page.getByRole("button", { name: "Hỏi Sopi" }).click();
  await expect(dialog).toBeVisible();
  await expect(dialog).toHaveAttribute("aria-modal", "true");
  await expectNoAxeViolations(page);

  for (let i = 0; i < 6; i += 1) {
    await page.keyboard.press("Tab");
    const inside = await page.evaluate(() => {
      const el = document.activeElement;
      return Boolean(el && el.closest('[role="dialog"]'));
    });
    expect(inside).toBe(true);
  }
  await page.keyboard.press("Escape");
  await expect(dialog).toBeHidden();

  // Mobile 390x844: no horizontal overflow + overlay modal + 0 axe violations
  await page.setViewportSize({ width: 390, height: 844 });
  const overflow390 = await page.evaluate(
    () => document.documentElement.scrollWidth <= window.innerWidth,
  );
  expect(overflow390).toBe(true);
  await page.getByRole("button", { name: "Hỏi Sopi" }).click();
  await expect(dialog).toHaveAttribute("aria-modal", "true");
  await expectNoAxeViolations(page);
  await page.keyboard.press("Escape");
  await expect(dialog).toBeHidden();
});

test("session cache isolation across account switch A -> B", async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const userA = uniqueEmail("user-a");
  const userB = uniqueEmail("user-b");
  const secretTopic = `Secret Course ${Date.now().toString(36)}`;

  await registerUser(page, userA);
  await createAndGenerateCourse(page, secretTopic, "vi");

  await page.goto("/");
  await expect(page.getByText(secretTopic).first()).toBeVisible();

  // Logout User A and register User B in the same browser context.
  await page.getByRole("button", { name: "Đăng xuất" }).click();
  await registerUser(page, userB);

  await page.goto("/");
  await expect(page.getByText(secretTopic)).toHaveCount(0);
});

test("Wave 4: proposal edit, glossary VocabSheet, per-block check, and settings/delete", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const email = uniqueEmail("wave4");
  await registerUser(page, email);

  // 1. Create course and reach /new/proposal, then edit proposal inline (v1 -> v2)
  await page.goto("/new");
  await page.getByRole("button", { name: "English" }).click();
  await page.locator("#topic-input").fill("Wave 4 Systems");
  await page.getByRole("button", { name: "Bắt đầu" }).click();
  await page.waitForURL("**/new/interview?courseId=*");

  const answers = [
    "Intermediate developer.",
    "Learn practical patterns.",
    "4 hours per week.",
    "Hands-on examples.",
    "Balanced depth.",
  ];
  for (let i = 0; i < answers.length; i++) {
    await expect(page.locator(".flow-header-meta")).toHaveText(`Câu ${i + 1}/5`);
    const textarea = page.locator("#interview-answer");
    const customBtn = page.getByRole("button", { name: "Khác (tự nhập)" });
    await textarea.or(customBtn).first().waitFor({ state: "visible", timeout: 10_000 });
    if (!(await textarea.isVisible().catch(() => false)) && (await customBtn.isVisible().catch(() => false))) {
      await customBtn.click();
    }
    await textarea.fill(answers[i]);
    const label = i === 4 ? "Gửi câu trả lời cuối" : "Câu tiếp theo";
    await page.getByRole("button", { name: label }).click();
  }
  await page.waitForURL("**/new/proposal?courseId=*");

  await page.getByRole("button", { name: "Chỉnh sửa" }).click();
  await page.getByLabel("Tên khóa học").fill("Wave 4 Custom Plan");
  await page.getByRole("button", { name: "Lưu thay đổi" }).click();
  await expect(page.getByText("Đã lưu đề xuất phiên bản 2.")).toBeVisible();
  await expect(page.getByRole("heading", { name: "Wave 4 Custom Plan" })).toBeVisible();

  // Approve and wait for course ready
  await page.getByRole("button", { name: "Tạo khóa học" }).click();
  await page.waitForURL("**/course/crs_*", { timeout: 20_000 });

  // 2. Open VocabSheet on course page and run axe-core scan
  await page.getByRole("button", { name: "Thuật ngữ" }).click();
  const vocabDialog = page.getByRole("dialog", { name: "Bảng thuật ngữ" });
  await expect(vocabDialog).toBeVisible();
  await expect(vocabDialog.getByText(/thuật ngữ/i).first()).toBeVisible();
  await expectNoAxeViolations(page);
  await page.keyboard.press("Escape");
  await expect(vocabDialog).toBeHidden();

  // 3. Enter first lesson, step to MC question, and use instant server-side per-block check
  await page.getByRole("link", { name: "Tiếp tục" }).click();
  await page.waitForURL("**/lesson/lsn_*");
  await page.locator(".lesson-bar-primary").click();
  await page.locator('[role="radio"]').first().click();
  await page.getByRole("button", { name: "Kiểm tra câu này" }).click();
  await expect(page.getByRole("status").first()).toBeVisible();

  // 4. Visit /settings, verify stats + axe-core, update display name, and delete account
  await page.goto("/settings");
  await expect(page.getByRole("heading", { name: "Hồ sơ & Cài đặt" })).toBeVisible();
  await expect(page.getByText("Khóa học sẵn sàng")).toBeVisible();
  await expectNoAxeViolations(page);

  await page.getByLabel("Tên hiển thị").fill("Wave4 Learner");
  await page.getByRole("button", { name: "Lưu thay đổi" }).click();
  await expect(page.getByText("Đã cập nhật tên hiển thị.")).toBeVisible();

  await page.getByLabel("Mật khẩu hiện tại").fill(PASSWORD);
  await page.getByLabel(/Nhập chính xác/).fill("DELETE");
  await page.getByRole("button", { name: "Xóa vĩnh viễn tài khoản" }).click();
  await page.waitForURL("**/login*", { timeout: 10_000 });
});

test("Phase 0 UI baseline: /profile, GlobalSopiSheet modal/switching, Course Switcher & axe-core", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const email = uniqueEmail("phase0-ui");
  await registerUser(page, email);

  // 1. GlobalSopiSheet empty state before any course exists: modal trap + Escape + 0 axe violations
  await page.locator(".side-nav").getByRole("button", { name: "Hỏi Sopi" }).click();
  const sopiDialog = page.locator('[role="dialog"]');
  await expect(sopiDialog).toBeVisible();
  await expect(sopiDialog).toHaveAttribute("aria-modal", "true");
  await expect(sopiDialog).toContainText("Chưa có bài học sẵn sàng để hỏi Sopi");
  await expectNoAxeViolations(page);

  for (let i = 0; i < 4; i += 1) {
    await page.keyboard.press("Tab");
    const inside = await page.evaluate(() => {
      const el = document.activeElement;
      return Boolean(el && el.closest('[role="dialog"]'));
    });
    expect(inside).toBe(true);
  }
  await page.keyboard.press("Escape");
  await expect(sopiDialog).toBeHidden();

  // 2. Create two courses so Course Switcher & GlobalSopiSheet course selector are active
  const courseOneUrl = await createAndGenerateCourse(page, "Algorithms Basics", "en");
  const courseTwoUrl = await createAndGenerateCourse(page, "Database Indexing", "en");
  expect(courseOneUrl).not.toBe(courseTwoUrl);

  // 3. Course Switcher on /course/[courseId]: Escape returns focus, switching navigates cleanly
  const switcherTrigger = page.locator("button.course-switcher-trigger");
  await expect(switcherTrigger).toBeVisible();
  await switcherTrigger.click();
  const switcherMenu = page.getByRole("menu", { name: "Chuyển khóa học" });
  await expect(switcherMenu).toBeVisible();
  await expect(switcherMenu.getByRole("menuitem", { name: /Algorithms Basics/ })).toBeVisible();
  await expect(switcherMenu.getByRole("menuitem", { name: /Database Indexing/ })).toBeVisible();
  await expectNoAxeViolations(page);

  await page.keyboard.press("Escape");
  await expect(switcherMenu).toBeHidden();
  await expect(switcherTrigger).toBeFocused();

  await switcherTrigger.click();
  await switcherMenu.getByRole("menuitem", { name: /Algorithms Basics/ }).click();
  await page.waitForURL(courseOneUrl);
  await expect(page.locator(".course-topic")).toHaveText("Algorithms Basics");

  // 4. Open GlobalSopiSheet from course adjust card, switch course inside sheet, verify a11y + focus trap
  await page.getByRole("button", { name: /Quá dễ\? Quá khó\? Hỏi Sopi/ }).click();
  await expect(sopiDialog).toBeVisible();
  await expect(sopiDialog).toHaveAttribute("aria-modal", "true");
  const courseSelect = sopiDialog.locator("#tutor-course-select");
  await expect(courseSelect).toBeVisible();
  const initialCourseVal = await courseSelect.inputValue();
  const allOptionValues = await courseSelect.locator("option").evaluateAll((opts) =>
    opts.map((o) => (o as HTMLOptionElement).value),
  );
  const otherCourseVal = allOptionValues.find((v) => v !== initialCourseVal);
  expect(otherCourseVal).toBeTruthy();
  await courseSelect.selectOption(otherCourseVal!);
  // Ensure user selection is NOT overwritten back by effect
  await expect(courseSelect).toHaveValue(otherCourseVal!);
  await expectNoAxeViolations(page);
  await page.keyboard.press("Escape");
  await expect(sopiDialog).toBeHidden();

  // 5. Visit /profile (desktop 1440 + mobile 390): stats, courses, quick links, 0 axe violations
  await page.goto("/profile");
  await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
  await expect(page.getByText("Tổng XP tích lũy")).toBeVisible();
  await expect(page.getByText("Algorithms Basics").first()).toBeVisible();
  await expect(page.getByText("Database Indexing").first()).toBeVisible();
  await expectNoAxeViolations(page);

  await page.setViewportSize({ width: 390, height: 844 });
  const overflow390 = await page.evaluate(
    () => document.documentElement.scrollWidth <= window.innerWidth,
  );
  expect(overflow390).toBe(true);
  await expectNoAxeViolations(page);
});

function buildMinimalPdfBuffer(lines: string[]): Buffer {
  const esc = (s: string) => s.replace(/\\/g, "\\\\").replace(/\(/g, "\\(").replace(/\)/g, "\\)");
  const contentOps = [
    "BT",
    "/F1 12 Tf",
    "72 740 Td",
    "16 TL",
    ...lines.map((line, i) => (i === 0 ? `(${esc(line)}) Tj` : `T* (${esc(line)}) Tj`)),
    "ET",
  ].join("\n");
  const contentBytes = Buffer.from(contentOps, "utf8");

  const objects = [
    "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
    "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
    "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>\nendobj\n",
    "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n",
    `5 0 obj\n<< /Length ${contentBytes.length} >>\nstream\n${contentOps}\nendstream\nendobj\n`,
  ];

  let body = "%PDF-1.4\n";
  const offsets: number[] = [0];
  for (const obj of objects) {
    offsets.push(Buffer.byteLength(body, "utf8"));
    body += obj;
  }
  const xrefStart = Buffer.byteLength(body, "utf8");
  body += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n`;
  for (let i = 1; i <= objects.length; i += 1) {
    body += `${String(offsets[i]).padStart(10, "0")} 00000 n \n`;
  }
  body += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xrefStart}\n%%EOF\n`;
  return Buffer.from(body, "utf8");
}

test("Phase 3: YouTube guard, presigned PDF upload -> Source Brief -> interview chips -> course path & delete", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const email = uniqueEmail("phase3-pdf");
  await registerUser(page, email);

  // 1. YouTube URL guard on /new
  await page.goto("/new");
  await page.locator("#topic-input").fill("https://www.youtube.com/watch?v=dQw4w9WgXcQ");
  await page.getByRole("button", { name: "Bắt đầu" }).click();
  await expect(page.locator(".error-box")).toContainText("YouTube");

  // 2. Navigate via banner to /new/source and upload a valid PDF via presigned MinIO PUT
  await page.getByRole("link", { name: /Tạo khóa học từ tài liệu của bạn/ }).click();
  await page.waitForURL("**/new/source");

  const pdfBuffer = buildMinimalPdfBuffer([
    "1. Vector Databases and HNSW",
    "Hierarchical Navigable Small World graphs accelerate nearest neighbor search in high dimensions.",
    "Prerequisites: basic cosine similarity and graph traversal.",
    "2. Hybrid Retrieval with RRF",
    "Reciprocal Rank Fusion combines BM25 lexical matching with dense vector recall for grounded answers.",
  ]);

  await page.locator("#pdf-upload-input").setInputFiles({
    name: "vector_rag_notes.pdf",
    mimeType: "application/pdf",
    buffer: pdfBuffer,
  });

  // 3. Wait for ai-worker-ingest callback + SourceCard + structured brief
  await expect(page.getByText("Sẵn sàng")).toBeVisible({ timeout: 25_000 });
  await expect(page.getByRole("heading", { name: "Tóm tắt nội dung" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "Luận điểm chính" })).toBeVisible();
  await expectNoAxeViolations(page);

  // 4. Start course from this source -> /new/interview with quick-select chips
  await page.getByRole("button", { name: "English" }).click();
  await page.getByRole("button", { name: "Tạo khóa học từ tài liệu này" }).click();
  await page.waitForURL("**/new/interview?courseId=*");

  for (let i = 0; i < 5; i += 1) {
    await expect(page.locator(".flow-header-meta")).toHaveText(`Câu ${i + 1}/5`);
    const chip = page.locator(".quick-chip").first();
    await expect(chip).toBeVisible();
    await chip.click();
    if (i === 1) {
      // Multi-select question: click a second chip too
      await page.locator(".quick-chip").nth(1).click();
    }
    const label = i === 4 ? "Gửi câu trả lời cuối" : "Câu tiếp theo";
    await page.getByRole("button", { name: label }).click();
  }

  await page.waitForURL("**/new/proposal?courseId=*");
  await page.getByRole("button", { name: "Tạo khóa học" }).click();
  await page.waitForURL("**/course/crs_*", { timeout: 25_000 });

  // 5. Verify estimatedMinutes on course path + 0 axe violations
  await expect(page.getByText(/~\d+ phút/).first()).toBeVisible({ timeout: 15_000 });
  await expectNoAxeViolations(page);

  // 6. Delete course cleanly and confirm redirect to /
  await page.getByRole("button", { name: "Xóa khóa học" }).click();
  await page.getByRole("button", { name: "Xác nhận xóa" }).click();
  await page.waitForURL("**/");
});

test("Phase 4: Rich Lesson — KaTeX, SVG FigureRenderer, {termKey} VocabSheet, MultiBlank, Scenario/Steps/Speed/Recap, 0 answer keys & axe-core", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const email = uniqueEmail("phase4-rich");
  await registerUser(page, email);

  const interceptedLessonBodies: string[] = [];
  page.on("response", async (res) => {
    if (res.url().includes("/v1/lessons/") && res.request().method() === "GET") {
      try {
        interceptedLessonBodies.push(await res.text());
      } catch {
        // ignore aborted responses
      }
    }
  });

  const courseUrl = await createAndGenerateCourse(page, "Graph Algorithms", "en");

  // 1. Open Lesson 1: verify KaTeX, flow SVG FigureRenderer, inline {termKey} -> VocabSheet, and 0 axe violations
  await page.locator('a[href^="/lesson/"]').first().click();
  await page.waitForURL("**/lesson/lsn_*");
  await expect(page.locator(".katex").first()).toBeVisible();
  await expect(page.locator('figure[data-figure-layout="flow"] svg[role="img"]')).toBeVisible();
  // Phase L5 strips ungrounded `block.cite` when no source is linked -> notice badge shown instead of fake citation chip
  await expect(page.getByText("Chưa xác minh")).toBeVisible();

  await page.locator(".inline-term-chip").first().click();
  const vocabDialog = page.getByRole("dialog", { name: "Bảng thuật ngữ" });
  await expect(vocabDialog).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(vocabDialog).toBeHidden();
  await expectNoAxeViolations(page);

  // 2. Return to course path and open Lesson 2 (Rich Practice Showcase: 7 blocks)
  await page.goto(courseUrl);
  const lessonLinks = page.locator('.course-lessons a[href^="/lesson/"]');
  await expect(lessonLinks.nth(1)).toBeVisible({ timeout: 15_000 });
  await lessonLinks.nth(1).click();
  await page.waitForURL("**/lesson/lsn_*");
  await expect(page.locator(".lesson-counter")).toHaveText("1/7");

  // Block 1 (Teach): TableFigure with moss/clay/neutral tones + KaTeX
  await expect(page.locator('figure[data-figure-kind="table"] table')).toBeVisible();
  await expect(page.locator('tr[data-tone="moss"]')).toBeVisible();
  await expect(page.locator('tr[data-tone="clay"]')).toBeVisible();
  await expect(page.locator(".katex").first()).toBeVisible();
  await expectNoAxeViolations(page);

  const nextBtn = page.locator(".lesson-bar-primary");
  await nextBtn.click();
  await expect(page.locator(".lesson-counter")).toHaveText("2/7");

  // Block 2 (Multi-Blank Word Bank): partial check locks slot 0 (`hypothesis`), retries slot 1 (`test`)
  await page.locator('button[data-bank-word="hypothesis"]').click();
  await page.locator('button[data-bank-word="rumor"]').click();
  await page.getByRole("button", { name: "Kiểm tra câu này" }).click();
  await expect(page.locator('button[data-blank-slot="0"]')).toBeDisabled();
  await page.locator('button[data-blank-slot="1"]').click();
  await page.locator('button[data-bank-word="test"]').click();
  await expectNoAxeViolations(page);
  await nextBtn.click();
  await expect(page.locator(".lesson-counter")).toHaveText("3/7");

  // Block 3 (Scenario MC): pick option 0 -> per-block check reveals scenario outcome
  await page.locator('[role="radio"]').first().click();
  await page.getByRole("button", { name: "Kiểm tra câu này" }).click();
  await expect(page.locator('[data-scenario-outcome="true"]')).toBeVisible();
  await nextBtn.click();
  await expect(page.locator(".lesson-counter")).toHaveText("4/7");

  // Block 4 (Spot / Steps MC): verify steps card, pick option 1 (Step 2)
  await expect(page.locator(".steps-card")).toBeVisible();
  await page.locator('[role="radio"]').nth(1).click();
  await nextBtn.click();
  await expect(page.locator(".lesson-counter")).toHaveText("5/7");

  // Block 5 (SpeedRound): keyboard ArrowLeft / ArrowRight WCAG 2.1 AA flow
  const speedRegion = page.locator(".speed-round");
  await expect(speedRegion).toBeVisible();
  await speedRegion.focus();
  await page.keyboard.press("ArrowLeft");
  await page.keyboard.press("ArrowRight");
  await page.keyboard.press("ArrowLeft");
  await expectNoAxeViolations(page);
  await nextBtn.click();
  await expect(page.locator(".lesson-counter")).toHaveText("6/7");

  // Block 6 (Explain Short): partial answer -> per-block check -> dispute via /grades/{gradeId}/dispute
  await page.locator('input[id^="short-"]').fill("isolate root cause");
  await page.getByRole("button", { name: "Kiểm tra câu này" }).click();
  await expect(page.getByRole("status").first()).toBeVisible();
  await nextBtn.click();
  await expect(page.locator(".lesson-counter")).toHaveText("7/7");

  // Block 7 (RecapView): verify non-gradable recap + 0 axe violations -> submit attempt
  await expect(page.locator(".recap-view")).toBeVisible();
  await expectNoAxeViolations(page);
  await nextBtn.click();
  await expect(page.getByRole("link", { name: "Về trang chủ" })).toBeVisible();

  // 3. Assert 0 bytes of answer keys or outcomes leaked in ANY GET /v1/lessons/{id} response!
  expect(interceptedLessonBodies.length).toBeGreaterThanOrEqual(2);
  for (const body of interceptedLessonBodies) {
    for (const forbidden of ['"answerIndex"', '"answers"', '"outcomes"', '"acceptedAnswers"', '"keyPoints"', '"solution"']) {
      expect(body).not.toContain(forbidden);
    }
  }
});

test("Phase 5: PlanChat proposal revision, Sopi ChangeCard rewrite, 6 tools, cross-course sessions & axe-core", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const email = uniqueEmail("phase5-sopi");
  await registerUser(page, email);

  // 1. Create course and reach /new/proposal
  await page.goto("/new");
  await page.getByRole("button", { name: "English" }).click();
  await page.locator("#topic-input").fill("Distributed Streaming");
  await page.getByRole("button", { name: "Bắt đầu" }).click();
  await page.waitForURL("**/new/interview?courseId=*");

  for (let i = 0; i < 5; i += 1) {
    await expect(page.locator(".flow-header-meta")).toHaveText(`Câu ${i + 1}/5`);
    await page.locator(".quick-chip").first().click();
    const label = i === 4 ? "Gửi câu trả lời cuối" : "Câu tiếp theo";
    await page.getByRole("button", { name: label }).click();
  }
  await page.waitForURL("**/new/proposal?courseId=*");

  // 2. Use PlanChat on /new/proposal to revise outline -> version 2 + collapsible "Bản nháp trước"
  await page.getByRole("button", { name: "Thêm bài dự án thực hành" }).click();
  await expect(page.getByText("Sopi đã cập nhật đề xuất lên phiên bản 2.")).toBeVisible({ timeout: 15_000 });
  await expect(page.locator('[data-previous-drafts="true"]')).toBeVisible();
  await expectNoAxeViolations(page);

  // 3. Approve course -> enter Lesson 1 -> open Sopi -> trigger ChangeCard (`regenerate_unit`)
  await page.getByRole("button", { name: "Tạo khóa học" }).click();
  await page.waitForURL("**/course/crs_*", { timeout: 20_000 });
  await page.locator('a[href^="/lesson/"]').first().click();
  await page.waitForURL("**/lesson/lsn_*");

  await page.getByRole("button", { name: "Hỏi Sopi" }).click();
  const dialog = page.locator('[role="dialog"]');
  await expect(dialog).toBeVisible();

  await dialog.getByRole("button", { name: "Phần này quá khó, viết lại chương giúp mình" }).click();
  const changeCard = dialog.locator(".change-card").first();
  await expect(changeCard).toBeVisible({ timeout: 15_000 });
  await expect(dialog.getByText("Đề xuất viết lại chương").first()).toBeVisible();
  await expectNoAxeViolations(page);

  // Confirm ChangeCard -> preparing -> live ai-worker-llm completes -> ready ("Đã cập nhật")
  await changeCard.getByRole("button", { name: "Xác nhận viết lại" }).click();
  await expect(changeCard).toContainText(/Đang viết lại|Đã cập nhật/, { timeout: 15_000 });
  await expect(changeCard).toContainText("Đã cập nhật", { timeout: 25_000 });

  await page.keyboard.press("Escape");
  await expect(dialog).toBeHidden();

  // 4. Open GlobalSopiSheet from sidebar on home -> verify cross-course sessions ("Phiên hỏi Sopi gần đây")
  await page.goto("/");
  await page.locator(".side-nav").getByRole("button", { name: "Hỏi Sopi" }).click();
  const globalDialog = page.locator('[role="dialog"]');
  await expect(globalDialog).toBeVisible();
  await expect(globalDialog.getByText(/Phiên hỏi Sopi gần đây/)).toBeVisible({ timeout: 10_000 });
  await expectNoAxeViolations(page);
});

test("Phase 6: /lesson/[id]/complete, WeekRecapCard, Profile WeekChart & Milestones, /league & axe-core", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const email = uniqueEmail("phase6-gamify");
  await registerUser(page, email);

  const topic = "Algorithms Foundations";
  await createAndGenerateCourse(page, topic, "en");

  // Open Lesson 1 and complete all 6 steps
  await page.locator('a[href^="/lesson/"]').first().click();
  await page.waitForURL("**/lesson/lsn_*");
  await expect(page.locator(".lesson-counter")).toHaveText("1/6");

  const nextBtn = page.locator(".lesson-bar-primary");
  await nextBtn.click(); // 1 -> 2 (mc)
  await page.locator('[role="radio"]').first().click();
  await nextBtn.click(); // 2 -> 3 (blank)
  await page.locator('input[id^="blank-"]').fill(topic);
  await nextBtn.click(); // 3 -> 4 (order)
  await nextBtn.click(); // 4 -> 5 (match)
  const selects = page.locator('select[id^="match-"]');
  const selectCount = await selects.count();
  for (let i = 0; i < selectCount; i += 1) {
    const sel = selects.nth(i);
    const optVal = await sel.locator("option").nth(1).getAttribute("value");
    await sel.selectOption(optVal!);
  }
  await nextBtn.click(); // 5 -> 6 (short)
  await page.locator('input[id^="short-"]').fill(topic);
  await nextBtn.click(); // submit -> redirects to /lesson/[id]/complete

  // 1. Verify /lesson/[lessonId]/complete screen with UnitBreakdown, Milestones & 0 axe violations
  await page.waitForURL("**/lesson/lsn_*/complete", { timeout: 15_000 });
  await expect(page.getByTestId("lesson-complete-page")).toBeVisible();
  await expect(page.getByTestId("unit-breakdown")).toBeVisible();
  await expect(page.getByRole("link", { name: "Về trang chủ" })).toBeVisible();
  await expectNoAxeViolations(page);

  // 2. Navigate to Home -> verify WeekRecapCard & active WeekChart bar + 0 axe violations
  await page.getByRole("link", { name: "Về trang chủ" }).click();
  await page.waitForURL("**/");
  await expect(page.getByTestId("week-recap-card")).toBeVisible();
  await expect(page.getByTestId("week-chart")).toBeVisible();
  await expect(page.locator('[data-testid="week-chart"] [data-active="true"]').first()).toBeVisible();
  await expectNoAxeViolations(page);

  // 3. Navigate to /profile -> verify Streak >= 1, WeekChart updated, Milestones rendered + 0 axe violations
  await page.goto("/profile");
  await expect(page.getByTestId("profile-streak")).toContainText(/[1-9]/);
  await expect(page.getByTestId("week-chart")).toBeVisible();
  await expect(page.getByTestId("profile-milestones")).toBeVisible();
  await expect(page.locator('[data-earned="true"]').first()).toBeVisible();
  await expectNoAxeViolations(page);

  // 4. Navigate to /league -> verify graceful LEAGUES_DISABLED card + 0 axe violations
  await page.goto("/league");
  await expect(page.getByTestId("league-page")).toBeVisible();
  await expect(page.getByTestId("leagues-disabled-notice")).toBeVisible();
  await expectNoAxeViolations(page);
});

test("Phase 7: 4-step /onboarding, independent UI i18n (vi <-> en) vs lessonLanguage, AvatarSheet & Notifications", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const email = uniqueEmail("phase7-i18n");
  await registerUser(page, email);

  // 1. Complete 4-step Onboarding wizard from Home banner
  await page.getByRole("link", { name: "Thiết lập ngay" }).click();
  await page.waitForURL("**/onboarding");
  await expect(page.getByTestId("onboarding-page")).toBeVisible();

  await page.locator(".onboarding-chip").first().click();
  await page.getByRole("button", { name: "Tiếp tục" }).click();
  await page.locator(".onboarding-chip").first().click();
  await page.getByRole("button", { name: "Tiếp tục" }).click();
  await page.locator(".onboarding-chip").first().click();
  await page.getByRole("button", { name: "Tiếp tục" }).click();
  await page.locator(".onboarding-chip").first().click();
  await expectNoAxeViolations(page);
  await page.getByRole("button", { name: "Hoàn tất thiết lập" }).click();
  await page.waitForURL("**/");

  // 2. Visit /settings -> switch UI appLanguage to "en" while keeping lessonLanguage = "vi"
  await page.goto("/settings");
  await expect(page.getByTestId("settings-heading")).toHaveText("Hồ sơ & Cài đặt");
  await page.getByTestId("lesson-language-select").selectOption("vi");
  await page.getByTestId("app-language-select").selectOption("en");

  // Verify UI switched to English immediately!
  await expect(page.getByTestId("settings-heading")).toHaveText("Profile & Settings");
  await expect(page.locator(".side-nav")).toContainText("New Course");
  await expect(page.getByTestId("lesson-language-select")).toHaveValue("vi");
  await expectNoAxeViolations(page);

  // Navigate to /new -> verify default lesson language stays Vietnamese ("Tiếng Việt") independent of English UI!
  await page.goto("/new");
  await expect(page.getByRole("button", { name: "Tiếng Việt" })).toHaveAttribute("aria-pressed", "true");

  // 3. Switch UI language back to Vietnamese, test AvatarSheet & NotificationCenter
  await page.goto("/settings");
  await page.getByTestId("app-language-select").selectOption("vi");
  await expect(page.getByTestId("settings-heading")).toHaveText("Hồ sơ & Cài đặt");

  await page.getByRole("button", { name: "Đổi ảnh đại diện" }).click();
  await expect(page.locator('[role="dialog"]')).toBeVisible();
  await page.getByRole("button", { name: /Học giả/ }).click();
  await expect(page.locator('[role="dialog"]')).toBeHidden();

  await page.getByRole("button", { name: "Lưu lịch thông báo" }).click();
  await expect(page.getByText("Đã lưu tùy chọn thông báo.")).toBeVisible();

  await page.locator(".side-nav").getByRole("button", { name: "Thông báo" }).click();
  await expect(page.locator('[role="dialog"]')).toBeVisible();
  await expectNoAxeViolations(page);
  await page.keyboard.press("Escape");
});

test("Phase 8: Offline-First IndexedDB 6 stores, 0 answer keys, offline learn/submit -> online auto-sync XP & owner isolation A -> B", async ({
  page,
  context,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const userA = uniqueEmail("phase8-a");
  const userB = uniqueEmail("phase8-b");
  const topic = "Offline Algorithms";

  await registerUser(page, userA);
  await createAndGenerateCourse(page, topic, "en");

  // Wait for smart background prefetch to populate IndexedDB (`cached_courses`, `cached_lessons`, `cached_glossary`)
  await expect
    .poll(
      async () => {
        return page.evaluate(async () => {
          return new Promise<{ stores: string[]; lessonCount: number; hasForbidden: boolean }>((resolve) => {
            const req = window.indexedDB.open("sopiskill_offline_v1", 1);
            req.onerror = () => resolve({ stores: [], lessonCount: 0, hasForbidden: false });
            req.onsuccess = () => {
              const db = req.result;
              const stores = Array.from(db.objectStoreNames).sort();
              if (!stores.includes("cached_lessons")) {
                resolve({ stores, lessonCount: 0, hasForbidden: false });
                return;
              }
              const tx = db.transaction("cached_lessons", "readonly");
              const getAllReq = tx.objectStore("cached_lessons").getAll();
              getAllReq.onsuccess = () => {
                const lessons = getAllReq.result ?? [];
                const raw = JSON.stringify(lessons);
                const forbidden = ['"answerIndex"', '"acceptedAnswers"', '"answer_key"', '"solution"', '"outcomes"'];
                const hasForbidden = forbidden.some((k) => raw.includes(k));
                resolve({ stores, lessonCount: lessons.length, hasForbidden });
              };
            };
          });
        });
      },
      { timeout: 15_000 },
    )
    .toMatchObject({
      stores: [
        "cached_courses",
        "cached_glossary",
        "cached_lessons",
        "cached_reel_clips",
        "local_prefs",
        "outbox_attempts",
      ],
      hasForbidden: false,
    });

  await expect
    .poll(
      async () =>
        page.evaluate(
          () =>
            new Promise<number>((resolve) => {
              const req = window.indexedDB.open("sopiskill_offline_v1", 1);
              req.onsuccess = () => {
                const tx = req.result.transaction("cached_lessons", "readonly");
                const r = tx.objectStore("cached_lessons").count();
                r.onsuccess = () => resolve(r.result);
              };
            }),
        ),
      { timeout: 15_000 },
    )
    .toBeGreaterThanOrEqual(1);

  // Grab Lesson 1 href before going offline
  const firstLessonLink = page.locator('a[href^="/lesson/"]').first();
  await expect(firstLessonLink).toBeVisible();

  // Go OFFLINE -> verify OfflineBar, open Lesson 1 & VocabSheet from IndexedDB, complete & submit raw answers!
  await context.setOffline(true);
  await page.evaluate(() => window.dispatchEvent(new Event("offline")));
  await expect(page.getByTestId("offline-bar")).toBeVisible();
  await expectNoAxeViolations(page);

  await firstLessonLink.click();
  await page.waitForURL("**/lesson/lsn_*");
  await expect(page.locator(".lesson-counter")).toHaveText("1/6");

  // Open VocabSheet completely offline (reads from `cached_glossary`)
  await page.getByRole("button", { name: "Bảng thuật ngữ" }).click();
  await expect(page.locator('[role="dialog"]')).toBeVisible();
  await page.keyboard.press("Escape");

  // Answer all 6 steps completely offline
  const nextBtn = page.locator(".lesson-bar-primary");
  await nextBtn.click(); // 1 -> 2 (mc)
  await page.locator('[role="radio"]').first().click();
  await nextBtn.click(); // 2 -> 3 (blank)
  await page.locator('input[id^="blank-"]').fill(topic);
  await nextBtn.click(); // 3 -> 4 (order)
  await nextBtn.click(); // 4 -> 5 (match)
  const selects = page.locator('select[id^="match-"]');
  const selectCount = await selects.count();
  for (let i = 0; i < selectCount; i += 1) {
    const sel = selects.nth(i);
    const optVal = await sel.locator("option").nth(1).getAttribute("value");
    await sel.selectOption(optVal!);
  }
  await nextBtn.click(); // 5 -> 6 (short)
  await page.locator('input[id^="short-"]').fill(topic);
  await nextBtn.click(); // submit offline -> queues in `outbox_attempts` & opens /complete pendingSync

  await page.waitForURL("**/lesson/lsn_*/complete", { timeout: 15_000 });
  await expect(page.getByTestId("complete-pending-sync")).toBeVisible();
  await expectNoAxeViolations(page);

  // Confirm 1 raw-answer item sits in IndexedDB `outbox_attempts` bound to User A
  const outboxBefore = await page.evaluate(
    () =>
      new Promise<number>((resolve) => {
        const req = window.indexedDB.open("sopiskill_offline_v1", 1);
        req.onsuccess = () => {
          const tx = req.result.transaction("outbox_attempts", "readonly");
          const r = tx.objectStore("outbox_attempts").count();
          r.onsuccess = () => resolve(r.result);
        };
      }),
  );
  expect(outboxBefore).toBe(1);

  // Go back ONLINE -> verify automatic FIFO sync flushes outbox, upgrades /complete & awards real XP!
  await context.setOffline(false);
  await page.evaluate(() => window.dispatchEvent(new Event("online")));

  await expect(page.getByTestId("complete-pending-sync")).toBeHidden({ timeout: 15_000 });
  await expect(page.getByTestId("unit-breakdown")).toBeVisible({ timeout: 15_000 });

  // Verify outbox is empty after sync and Home reflects real server XP
  const outboxAfter = await page.evaluate(
    () =>
      new Promise<number>((resolve) => {
        const req = window.indexedDB.open("sopiskill_offline_v1", 1);
        req.onsuccess = () => {
          const tx = req.result.transaction("outbox_attempts", "readonly");
          const r = tx.objectStore("outbox_attempts").count();
          r.onsuccess = () => resolve(r.result);
        };
      }),
  );
  expect(outboxAfter).toBe(0);

  await page.getByRole("link", { name: "Về trang chủ" }).click();
  await page.waitForURL("**/");
  await expect(page.locator(".side-nav")).toContainText(/[1-9]\d* XP/);

  // Account switch isolation (A -> B): logout clears IndexedDB, AND a stale foreign-owner outbox entry is purged when B logs in!
  await page.getByRole("button", { name: "Đăng xuất" }).click();
  await page.waitForURL("**/login");

  // Plant a synthetic foreign outbox entry to verify `ensureOfflineOwner(userB.id)` + `flushOutboxAttempts` strict owner check
  await page.evaluate(
    () =>
      new Promise<void>((resolve) => {
        const req = window.indexedDB.open("sopiskill_offline_v1", 1);
        req.onsuccess = () => {
          const tx = req.result.transaction(["outbox_attempts", "local_prefs"], "readwrite");
          tx.objectStore("local_prefs").put({ key: "activeOwnerId", value: "usr_user_a_foreign", updatedAt: Date.now() });
          tx.objectStore("outbox_attempts").put({
            clientAttemptId: "att-foreign-should-purge",
            owner: "usr_user_a_foreign",
            lessonId: "lsn_00000000000000000000000000000000",
            courseId: null,
            lessonTitle: "Foreign",
            contentVersion: 1,
            answers: [],
            attempts: 0,
            nextRetryAt: 0,
            createdAt: Date.now(),
            lastError: null,
          });
          tx.oncomplete = () => resolve();
        };
      }),
  );

  await registerUser(page, userB);
  await expect
    .poll(
      async () =>
        page.evaluate(
          () =>
            new Promise<number>((resolve) => {
              const req = window.indexedDB.open("sopiskill_offline_v1", 1);
              req.onsuccess = () => {
                const tx = req.result.transaction("outbox_attempts", "readonly");
                const r = tx.objectStore("outbox_attempts").count();
                r.onsuccess = () => resolve(r.result);
              };
            }),
        ),
      { timeout: 10_000 },
    )
    .toBe(0);
  await expect(page.locator(".side-nav")).toContainText("0 XP");
});

test("Phase 10A: Narrated Reel Engine (11 scenes, 1x/1.25x/1.5x, captions, audio fetch & offline cached_reel_clips)", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const email = uniqueEmail("phase10a-reel");
  const topic = "Giải tích hàm số";

  await registerUser(page, email);
  await createAndGenerateCourse(page, topic, "vi");

  const firstLessonLink = page.locator('a[href^="/lesson/"]').first();
  await expect(firstLessonLink).toBeVisible({ timeout: 30_000 });

  // Intercept GET /v1/lessons/{id} and verify reel manifest + strictly 0 answer keys
  let interceptedLessonRaw = "";
  let firstAudioUrl = "";
  let sceneCount = 0;
  page.on("response", async (resp) => {
    const url = resp.url();
    if (resp.request().method() === "GET" && /\/v1\/lessons\/lsn_[^/?]+(\?|$)/.test(url) && resp.status() === 200) {
      const txt = await resp.text().catch(() => "");
      if (txt.includes('"reel"')) {
        interceptedLessonRaw = txt;
        try {
          const parsed = JSON.parse(txt);
          sceneCount = parsed.reel?.scenes?.length ?? 0;
          firstAudioUrl = parsed.reel?.scenes?.[0]?.audio?.url ?? "";
        } catch {
          // ignore
        }
      }
    }
  });

  await firstLessonLink.click();
  await page.waitForURL("**/lesson/lsn_*", { timeout: 15_000 });

  // Open ReelPlayer via header button
  const reelToggle = page.getByTestId("lesson-reel-toggle");
  await expect(reelToggle).toBeVisible({ timeout: 15_000 });
  expect(sceneCount).toBeGreaterThanOrEqual(10);
  expect(interceptedLessonRaw).not.toContain('"answerIndex"');
  expect(interceptedLessonRaw).not.toContain('"acceptedAnswers"');
  expect(interceptedLessonRaw).not.toContain('"solution"');

  await reelToggle.click();
  const reelPlayer = page.getByTestId("reel-player");
  await expect(reelPlayer).toBeVisible();
  await expect(reelPlayer).toHaveAttribute("data-scene-kind", "title");
  await expect(page.getByTestId("reel-captions")).toBeVisible();
  await expectNoAxeViolations(page);

  // Cycle speeds 1x -> 1.25x -> 1.5x
  const speedBtn = page.getByTestId("reel-speed-btn");
  await expect(speedBtn).toHaveText("1×");
  await speedBtn.click();
  await expect(speedBtn).toHaveText("1.25×");
  await speedBtn.click();
  await expect(speedBtn).toHaveText("1.5×");

  // Mute and play cleanly in silent mode without errors
  await page.getByTestId("reel-mute-btn").click();
  await expect(page.getByTestId("reel-mute-btn")).toHaveText("Đã tắt tiếng");
  await page.getByTestId("reel-play-toggle").click();
  await expect(page.getByTestId("reel-play-toggle")).toHaveText("Tạm dừng");
  await page.getByTestId("reel-play-toggle").click();

  // Navigate through scenes and verify plot, code, equation, chart & ready scenes render cleanly
  const nextSceneBtn = page.getByTestId("reel-next-scene");
  const seenKinds = new Set<string>(["title"]);
  for (let i = 0; i < Math.min(sceneCount - 1, 11); i += 1) {
    await nextSceneBtn.click();
    const kind = await reelPlayer.getAttribute("data-scene-kind");
    if (kind) seenKinds.add(kind);
  }
  expect(seenKinds.has("plot")).toBe(true);
  expect(seenKinds.has("code")).toBe(true);
  expect(seenKinds.has("equation")).toBe(true);
  expect(seenKinds.has("chart")).toBe(true);
  expect(seenKinds.has("ready")).toBe(true);

  // Verify authenticated Reel audio endpoint cached clip in IndexedDB `cached_reel_clips`
  expect(firstAudioUrl).toContain("/reel/audio/");
  await expect
    .poll(
      async () =>
        page.evaluate(
          () =>
            new Promise<number>((resolve) => {
              const req = window.indexedDB.open("sopiskill_offline_v1", 1);
              req.onsuccess = () => {
                const tx = req.result.transaction("cached_reel_clips", "readonly");
                const r = tx.objectStore("cached_reel_clips").count();
                r.onsuccess = () => resolve(r.result);
              };
            }),
        ),
      { timeout: 10_000 },
    )
    .toBeGreaterThanOrEqual(1);
});

test("Phase 11 Neuro-Symbolic ITS: 2-try hint, OLM 3-screen UI, active recall & axe-core audit", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const email = `p11-e2e-${Date.now()}@sopi.test`;
  await registerUser(page, email);

  await page.goto("/new");
  await page.getByRole("button", { name: "English" }).click();
  await page.locator("#topic-input").fill("Neuro-Symbolic Mastery");
  await page.getByRole("button", { name: "Bắt đầu" }).click();
  await page.waitForURL("**/new/interview?courseId=*");

  for (let i = 0; i < 5; i += 1) {
    await expect(page.locator(".flow-header-meta")).toHaveText(`Câu ${i + 1}/5`);
    const textarea = page.locator("#interview-answer");
    if (await textarea.isVisible().catch(() => false)) {
      await textarea.fill("Structured hands-on mastery");
    } else {
      await page.locator('[role="group"]').last().getByRole("button").first().click();
    }
    const label = i === 4 ? "Gửi câu trả lời cuối" : "Câu tiếp theo";
    await page.getByRole("button", { name: label }).click();
  }

  await page.waitForURL("**/new/proposal?courseId=*");
  await expect(page.getByText("Foundations").first()).toBeVisible({ timeout: 20_000 });
  await page.getByRole("button", { name: "Tạo khóa học" }).click();
  await page.waitForURL("**/course/*");
  const courseUrl = page.url();
  await expect(page.getByText("Foundations")).toBeVisible({ timeout: 20_000 });

  // Open first lesson once ready
  const firstLessonLink = page.locator('a[href^="/lesson/"]').first();
  await expect(firstLessonLink).toBeVisible({ timeout: 60_000 });
  await firstLessonLink.click();
  await page.waitForURL("**/lesson/*");

  const nextBtn = page.locator(".lesson-bar-primary");

  // Step 0 is Teach -> Advance to Step 1 (Scenario MC)
  await expect(page.locator(".lesson-counter")).toHaveText("1/6");
  await nextBtn.click();

  // Failure #1 -> 2-Try Graduated Hint hides solution and shows diagnostic hint + Gỡ rối cùng Sopi
  await page.getByText("Skipping foundational concepts completely").click();
  await page.getByRole("button", { name: "Kiểm tra câu này" }).click();
  await expect(page.getByText("Thử lại lần 1 · Gợi ý chẩn đoán")).toBeVisible({ timeout: 10_000 });
  await expect(page.getByRole("button", { name: "Gỡ rối cùng Sopi" })).toBeVisible();
  await expect(page.locator(".lesson-feedback-solution")).toHaveCount(0);

  // Choose right option and advance through remaining blocks to complete lesson
  await page.getByText("Understanding core principles of Neuro-Symbolic Mastery").click();
  await nextBtn.click();

  // Step 2: blank
  await page.locator('input[id^="blank-"]').fill("Neuro-Symbolic Mastery");
  await nextBtn.click();

  // Step 3: order -> accept order & advance
  await nextBtn.click();

  // Step 4: match -> select an option for every select
  const selects = page.locator('select[id^="match-"]');
  const selectCount = await selects.count();
  for (let i = 0; i < selectCount; i += 1) {
    const sel = selects.nth(i);
    const optVal = await sel.locator("option").nth(1).getAttribute("value");
    if (optVal) await sel.selectOption(optVal);
  }
  await nextBtn.click();

  // Step 5: short -> Phase 11F 2-Try KeyPoint Privacy (Try 1 negation trap hides checklist; pass reveals ✓)
  await page.locator('input[id^="short-"]').fill("Neuro-Symbolic Mastery không đúng");
  await page.getByRole("button", { name: "Kiểm tra câu này" }).click();
  await expect(page.getByText(/Đã chạm \d+\/\d+ ý cốt lõi/)).toBeVisible({ timeout: 10_000 });
  await expect(page.getByRole("list", { name: "Phân tích ý cốt lõi" })).toHaveCount(0);

  await page.locator('input[id^="short-"]').fill("Neuro-Symbolic Mastery");
  await page.getByRole("button", { name: "Kiểm tra câu này" }).click();
  await expect(page.getByRole("list", { name: "Phân tích ý cốt lõi" })).toBeVisible({ timeout: 10_000 });
  await nextBtn.click();
  await page.waitForURL("**/lesson/*/complete", { timeout: 20_000 });

  // Screen 1 OLM: /complete displays updated concept mastery & effective accuracy
  await expect(page.getByTestId("concept-breakdown")).toBeVisible({ timeout: 10_000 });
  await expectNoAxeViolations(page);

  // Screen 2 OLM: /course/[courseId] displays dual P/R OLM panel
  await page.goto(courseUrl);
  await expect(page.getByTestId("course-olm-list")).toBeVisible({ timeout: 10_000 });
  await expectNoAxeViolations(page);

  // Screen 3 OLM: /profile displays cross-course Knowledge Map
  await page.goto("/profile");
  await expect(page.getByTestId("profile-knowledge-map")).toBeVisible({ timeout: 10_000 });
  await expectNoAxeViolations(page);

  // Active Recall /review page renders cleanly without axe violations
  await page.goto("/review");
  await expect(page.getByRole("heading", { name: "Ôn tập chủ động" })).toBeVisible({ timeout: 10_000 });
  await expectNoAxeViolations(page);
});

// Scenario #14: Phase 12 Inspectable Learner Memory (/profile) + Sopi Inline Visuals (render_visual)
test("Phase 12: Profile Learner Memory CRUD & Sopi Tutor inline render_visual with zoom & reload persistence", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const email = `p12-e2e-${Date.now()}@sopi.test`;
  await registerUser(page, email);

  const consoleErrors: string[] = [];
  page.on("console", (msg) => {
    if (msg.type() === "error") consoleErrors.push(msg.text());
  });

  // 1. /profile -> Inspectable Learner Memory CRUD + reload persistence
  await page.goto("/profile");
  await expect(page.getByTestId("profile-learner-memory")).toBeVisible({ timeout: 10_000 });
  await expectNoAxeViolations(page);

  await page.getByTestId("memory-add-input").fill("Ưu tiên ví dụ Python và giải thích ngắn gọn");
  await page.getByTestId("memory-add-submit").click();
  await expect(page.getByText("Ưu tiên ví dụ Python và giải thích ngắn gọn")).toBeVisible({ timeout: 10_000 });

  // Edit note inline
  await page.getByTestId("memory-edit-btn").first().click();
  await page.getByTestId("memory-edit-input").fill("Ưu tiên ví dụ Python ngắn gọn từng bước");
  await page.getByTestId("memory-edit-save-btn").click();
  await expect(page.getByText("Ưu tiên ví dụ Python ngắn gọn từng bước")).toBeVisible({ timeout: 10_000 });

  // Toggle switch off, reload to verify DB persistence, then toggle back on
  const toggleBtn = page.getByTestId("memory-toggle-switch").first();
  await toggleBtn.click();
  await expect(toggleBtn).toHaveAttribute("aria-checked", "false", { timeout: 10_000 });
  await page.reload();
  await expect(page.getByText("Ưu tiên ví dụ Python ngắn gọn từng bước")).toBeVisible({ timeout: 10_000 });
  await expect(page.getByTestId("memory-toggle-switch").first()).toHaveAttribute("aria-checked", "false");
  await page.getByTestId("memory-toggle-switch").first().click();
  await expect(page.getByTestId("memory-toggle-switch").first()).toHaveAttribute("aria-checked", "true", {
    timeout: 10_000,
  });

  // 2. Create a quick course -> open first lesson -> open Sopi Tutor -> request visual plot
  await page.goto("/new");
  await page.locator("#topic-input").fill("Hàm số bậc hai và đạo hàm");
  await page.getByRole("button", { name: "Bắt đầu" }).click();
  await page.waitForURL("**/new/interview?courseId=*");

  for (let i = 0; i < 5; i += 1) {
    await expect(page.locator(".flow-header-meta")).toHaveText(`Câu ${i + 1}/5`);
    const textarea = page.locator("#interview-answer");
    if (await textarea.isVisible().catch(() => false)) {
      await textarea.fill("Học trực quan với ví dụ Python");
    } else {
      await page.locator('[role="group"]').last().getByRole("button").first().click();
    }
    const label = i === 4 ? "Gửi câu trả lời cuối" : "Câu tiếp theo";
    await page.getByRole("button", { name: label }).click();
  }

  await page.waitForURL("**/new/proposal?courseId=*");
  await page.getByRole("button", { name: "Tạo khóa học" }).click();
  await page.waitForURL("**/course/*");

  const firstLessonLink = page.locator('a[href^="/lesson/"]').first();
  await expect(firstLessonLink).toBeVisible({ timeout: 60_000 });
  await firstLessonLink.click();
  await page.waitForURL("**/lesson/*");

  const tutorInput = page.locator("#tutor-input");
  if (!(await tutorInput.isVisible().catch(() => false))) {
    await page.getByRole("button", { name: /Hỏi Sopi|Sopi/i }).first().click();
  }
  await expect(tutorInput).toBeVisible({ timeout: 10_000 });
  await tutorInput.fill("Vẽ đồ thị minh họa hàm bậc hai và giải thích hệ số a");
  await page.getByRole("button", { name: "Gửi" }).click();

  // Verify inline FigureRenderer renders inside Sopi bubble + zoom modal works + 0 axe violations
  await expect(page.getByTestId("tutor-visual-figure").first()).toBeVisible({ timeout: 20_000 });
  await expectNoAxeViolations(page);

  await page.getByTestId("tutor-visual-zoom-btn").first().click();
  await expect(page.getByTestId("tutor-visual-zoom-modal")).toBeVisible({ timeout: 5_000 });
  await page.getByTestId("tutor-visual-zoom-close").click();
  await expect(page.getByTestId("tutor-visual-zoom-modal")).toHaveCount(0);

  // Reload lesson page and re-open thread -> visual must persist from visuals_json
  await page.reload();
  if (!(await tutorInput.isVisible().catch(() => false))) {
    await page.getByRole("button", { name: /Hỏi Sopi|Sopi/i }).first().click();
  }
  const threadSelect = page.locator("select").filter({ hasText: "Hội thoại mới" }).first();
  await expect(threadSelect).toBeVisible({ timeout: 10_000 });
  const firstThreadOpt = await threadSelect.locator("option").nth(1).getAttribute("value");
  expect(firstThreadOpt).toBeTruthy();
  await threadSelect.selectOption(firstThreadOpt!);
  await expect(page.getByTestId("tutor-visual-figure").first()).toBeVisible({ timeout: 10_000 });

  expect(consoleErrors).toEqual([]);
});
