import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { vi } from 'vitest';
import App from './App';
import * as api from './api/client';

vi.mock('./api/client', async () => {
  const actual = await vi.importActual<typeof import('./api/client')>('./api/client');
  return {
    ...actual,
    fetchLimits: vi.fn(),
    fetchDocuments: vi.fn(),
    uploadDocument: vi.fn(),
    deleteDocument: vi.fn(),
    askQuestion: vi.fn(),
  };
});

const defaultLimits: api.LimitsSnapshot = {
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
  minuteResetAtUtc: new Date(Date.now() + 60_000).toISOString(),
  dailyResetAtUtc: new Date(Date.now() + 4 * 3600_000).toISOString(),
};

describe('AI Document Assistant UI', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.fetchLimits).mockResolvedValue(defaultLimits);
  });

  it('renders empty state, 24h privacy notice, and remaining quotas', async () => {
    vi.mocked(api.fetchDocuments).mockResolvedValue([]);

    render(<App />);

    expect(screen.getByRole('heading', { name: /AI Document Assistant/i })).toBeInTheDocument();
    expect(screen.getByText(/automatically deleted after/i)).toBeInTheDocument();
    expect(screen.getByText(/do not upload sensitive/i)).toBeInTheDocument();

    await waitFor(() => {
      expect(screen.getByText('30 / 30')).toBeInTheDocument();
      expect(screen.getByText(/No documents uploaded yet/i)).toBeInTheDocument();
    });
  });

  it('asks a question on a READY document and reveals the source passage when a citation is clicked', async () => {
    const user = userEvent.setup();
    vi.mocked(api.fetchDocuments).mockResolvedValue([
      {
        id: 'doc-1',
        fileName: 'policy.pdf',
        sizeBytes: 24500,
        pageCount: 4,
        status: 'READY',
        errorMessage: null,
        aiProvider: 'BEDROCK',
        createdAt: new Date().toISOString(),
        updatedAt: new Date().toISOString(),
      },
    ]);
    vi.mocked(api.askQuestion).mockResolvedValue({
      answer: 'Refunds are available within 30 days of purchase [1].',
      citations: [
        {
          index: 1,
          documentId: 'doc-1',
          fileName: 'policy.pdf',
          pageNumber: 2,
          excerpt: 'Customers may request a full refund within 30 days of purchase with receipt.',
          similarity: 0.87,
        },
      ],
      refused: false,
      cacheHit: false,
      topSimilarity: 0.87,
      latencyMs: 42,
      aiProvider: 'MOCK',
      fallbackUsed: true,
    });

    render(<App />);

    await waitFor(() => {
      expect(screen.getByText('policy.pdf')).toBeInTheDocument();
      expect(screen.getByText('Ready')).toBeInTheDocument();
      expect(screen.getByText('LLM · Bedrock')).toBeInTheDocument();
    });

    const textarea = screen.getByLabelText(/Ask a question about your documents/i);
    await user.type(textarea, 'What is the refund policy?');
    await user.click(screen.getByRole('button', { name: /Ask question/i }));

    await waitFor(() => {
      expect(screen.getByText(/Refunds are available within 30 days/i)).toBeInTheDocument();
      expect(screen.getByText('Mock AI (Bedrock fallback)')).toBeInTheDocument();
    });

    const citationBtn = screen.getByRole('button', { name: /\[1\] policy\.pdf · p\. 2/i });
    expect(screen.queryByText(/Customers may request a full refund/i)).not.toBeInTheDocument();

    await user.click(citationBtn);
    expect(screen.getByText(/Customers may request a full refund/i)).toBeInTheDocument();
  });

  it('shows limit-reached warning and disables question submission when daily question quota is zero', async () => {
    vi.mocked(api.fetchLimits).mockResolvedValue({
      ...defaultLimits,
      questionsRemainingToday: 0,
      uploadsRemainingToday: 0,
    });
    vi.mocked(api.fetchDocuments).mockResolvedValue([
      {
        id: 'doc-1',
        fileName: 'guide.pdf',
        sizeBytes: 12000,
        pageCount: 2,
        status: 'READY',
        errorMessage: null,
        aiProvider: 'MOCK',
        createdAt: new Date().toISOString(),
        updatedAt: new Date().toISOString(),
      },
    ]);

    render(<App />);

    await waitFor(() => {
      expect(screen.getByText(/Daily question limit reached/i)).toBeInTheDocument();
      expect(screen.getByText(/You have used all daily uploads/i)).toBeInTheDocument();
    });
    expect(screen.getByRole('button', { name: /Ask question/i })).toBeDisabled();
  });
});
