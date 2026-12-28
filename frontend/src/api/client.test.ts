import { afterEach, describe, expect, it, vi } from 'vitest';
import { fetchLimits, uploadDocument } from './client';

describe('API client CSRF handling', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('sends the CSRF token from the API response header on upload', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(JSON.stringify({
        questionsRemainingThisMinute: 7,
        questionsLimitPerMinute: 7,
        questionsRemainingToday: 30,
        questionsLimitPerDay: 30,
        uploadsRemainingToday: 10,
        uploadsLimitPerDay: 10,
        appQuestionsRemainingToday: 100,
        appQuestionsLimitPerDay: 100,
        appUploadsRemainingToday: 20,
        appUploadsLimitPerDay: 20,
        appPagesRemainingToday: 300,
        appPagesLimitPerDay: 300,
        apiRequestsRemainingThisMinute: 60,
        apiRequestsLimitPerMinute: 60,
        minuteResetAtUtc: new Date().toISOString(),
        dailyResetAtUtc: new Date().toISOString(),
      }), {
        status: 200,
        headers: { 'X-XSRF-TOKEN': 'header-token-123' },
      }))
      .mockResolvedValueOnce(new Response(JSON.stringify({
        id: 'doc-1',
        fileName: 'policy.pdf',
        sizeBytes: 12,
        pageCount: 1,
        status: 'QUEUED',
        errorMessage: null,
        aiProvider: null,
        createdAt: new Date().toISOString(),
        updatedAt: new Date().toISOString(),
      }), { status: 202 }));

    vi.stubGlobal('fetch', fetchMock);

    await fetchLimits();
    await uploadDocument(new File(['%PDF-1.4'], 'policy.pdf', { type: 'application/pdf' }));

    expect(fetchMock).toHaveBeenCalledTimes(2);
    const uploadInit = fetchMock.mock.calls[1][1] as RequestInit;
    const headers = uploadInit.headers as Record<string, string>;
    expect(headers['X-XSRF-TOKEN']).toBe('header-token-123');
  });
});
