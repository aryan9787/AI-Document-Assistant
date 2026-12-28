import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { expect, test } from '@playwright/test';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const samplePdf = path.resolve(
  __dirname,
  '../../../AI Document Assistant - Prompt/eval/pdfs/company_travel_policy.pdf'
);
const screenshotDir = path.resolve(__dirname, '../../docs/screenshots');
const captureScreenshots = process.env.CAPTURE_SCREENSHOTS === 'true';

test('end-to-end flow: upload PDF, wait for READY, get cited answer, inspect passage, and refuse unanswerable question', async ({
  page,
}) => {
  test.skip(!fs.existsSync(samplePdf), `Sample PDF not found at ${samplePdf}`);
  await page.setViewportSize({ width: 1280, height: 800 });
  await page.goto('/');

  // 1. Verify privacy notice & empty state
  await expect(page.getByRole('heading', { name: 'AI Document Assistant' })).toBeVisible();
  await expect(page.getByText(/automatically deleted after/i)).toBeVisible();

  if (captureScreenshots) {
    fs.mkdirSync(screenshotDir, { recursive: true });
    await page.screenshot({ path: path.join(screenshotDir, 'empty-state.png'), fullPage: false });
  }

  // 2. Upload sample PDF
  const fileInput = page.locator('#pdf-upload-input');
  await fileInput.setInputFiles(samplePdf);

  // 3. Wait until background PostgreSQL worker finishes ingestion and UI shows Ready
  await expect(page.getByText('company_travel_policy.pdf')).toBeVisible({ timeout: 15_000 });
  await expect(page.getByText('Ready')).toBeVisible({ timeout: 30_000 });

  // 4. Ask an answerable question and verify cited answer + source passage disclosure
  const textarea = page.getByLabel(/Ask a question about your documents/i);
  await textarea.fill('What are the daily meal reimbursement caps for domestic and international travel?');
  await page.getByRole('button', { name: /Ask question/i }).click();

  await expect(page.getByText(/65 USD/i)).toBeVisible({ timeout: 15_000 });
  const citationButton = page.getByRole('button', { name: /company_travel_policy\.pdf · p\. 2/i }).first();
  await expect(citationButton).toBeVisible();
  await citationButton.click();

  await expect(page.getByRole('region', { name: /Source passage for citation/i })).toContainText('65 USD');

  if (captureScreenshots) {
    await page.screenshot({ path: path.join(screenshotDir, 'cited-answer.png'), fullPage: false });
  }

  // 5. Ask an unanswerable question and verify clean refusal
  await textarea.fill('What is the reimbursement limit for pet boarding fees?');
  await page.getByRole('button', { name: /Ask question/i }).click();

  await expect(page.getByText("I couldn't find this in your documents.")).toBeVisible({ timeout: 15_000 });
});
