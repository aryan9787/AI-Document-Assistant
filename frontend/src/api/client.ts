export type DocumentStatus = 'QUEUED' | 'PROCESSING' | 'READY' | 'FAILED';
export type AiProviderKind = 'BEDROCK' | 'MOCK';

export interface DocumentItem {
  id: string;
  fileName: string;
  sizeBytes: number;
  pageCount: number;
  status: DocumentStatus;
  errorMessage: string | null;
  aiProvider: AiProviderKind | null;
  createdAt: string;
  updatedAt: string;
}

export interface CitationItem {
  index: number;
  documentId: string;
  fileName: string;
  pageNumber: number;
  excerpt: string;
  similarity: number;
}

export interface QuestionAnswerResponse {
  answer: string;
  citations: CitationItem[];
  refused: boolean;
  cacheHit: boolean;
  topSimilarity: number;
  latencyMs: number;
  aiProvider: AiProviderKind;
  fallbackUsed: boolean;
}

export interface LimitsSnapshot {
  questionsRemainingThisMinute: number;
  questionsLimitPerMinute: number;
  questionsRemainingToday: number;
  questionsLimitPerDay: number;
  uploadsRemainingToday: number;
  uploadsLimitPerDay: number;
  appQuestionsRemainingToday: number;
  appQuestionsLimitPerDay: number;
  appUploadsRemainingToday: number;
  appUploadsLimitPerDay: number;
  appPagesRemainingToday: number;
  appPagesLimitPerDay: number;
  apiRequestsRemainingThisMinute: number;
  apiRequestsLimitPerMinute: number;
  minuteResetAtUtc: string;
  dailyResetAtUtc: string;
}

export class ApiClientError extends Error {
  public readonly status: number;
  public readonly code: string;
  public readonly retryAfterSeconds: number | null;

  constructor(status: number, code: string, message: string, retryAfterSeconds: number | null = null) {
    super(message);
    this.name = 'ApiClientError';
    this.status = status;
    this.code = code;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL ?? 'http://localhost:8080').replace(/\/+$/, '');

function readCookie(name: string): string | null {
  const escaped = name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const match = document.cookie.match(new RegExp(`(?:^|; )${escaped}=([^;]*)`));
  return match ? decodeURIComponent(match[1]) : null;
}

async function parseErrorResponse(res: Response): Promise<ApiClientError> {
  const retryHeader = res.headers.get('Retry-After');
  const retryAfterSeconds = retryHeader ? Number.parseInt(retryHeader, 10) : null;
  try {
    const data = (await res.json()) as { code?: string; message?: string };
    return new ApiClientError(
      res.status,
      data.code ?? 'HTTP_ERROR',
      data.message ?? `Request failed with status ${res.status}.`,
      Number.isFinite(retryAfterSeconds) ? retryAfterSeconds : null
    );
  } catch {
    return new ApiClientError(
      res.status,
      'HTTP_ERROR',
      `Request failed with status ${res.status}.`,
      Number.isFinite(retryAfterSeconds) ? retryAfterSeconds : null
    );
  }
}

function buildMutationHeaders(extra?: Record<string, string>): HeadersInit {
  const headers: Record<string, string> = { ...(extra ?? {}) };
  const xsrf = readCookie('XSRF-TOKEN');
  if (xsrf) {
    headers['X-XSRF-TOKEN'] = xsrf;
  }
  return headers;
}

export async function fetchLimits(): Promise<LimitsSnapshot> {
  const res = await fetch(`${API_BASE_URL}/api/limits`, {
    method: 'GET',
    credentials: 'include',
  });
  if (!res.ok) {
    throw await parseErrorResponse(res);
  }
  return (await res.json()) as LimitsSnapshot;
}

export async function fetchDocuments(): Promise<DocumentItem[]> {
  const res = await fetch(`${API_BASE_URL}/api/documents`, {
    method: 'GET',
    credentials: 'include',
  });
  if (!res.ok) {
    throw await parseErrorResponse(res);
  }
  return (await res.json()) as DocumentItem[];
}

export async function uploadDocument(file: File): Promise<DocumentItem> {
  const formData = new FormData();
  formData.append('file', file);

  const res = await fetch(`${API_BASE_URL}/api/documents`, {
    method: 'POST',
    credentials: 'include',
    headers: buildMutationHeaders(),
    body: formData,
  });
  if (!res.ok) {
    throw await parseErrorResponse(res);
  }
  return (await res.json()) as DocumentItem;
}

export async function deleteDocument(id: string): Promise<void> {
  const res = await fetch(`${API_BASE_URL}/api/documents/${encodeURIComponent(id)}`, {
    method: 'DELETE',
    credentials: 'include',
    headers: buildMutationHeaders(),
  });
  if (!res.ok) {
    throw await parseErrorResponse(res);
  }
}

export async function askQuestion(question: string): Promise<QuestionAnswerResponse> {
  const res = await fetch(`${API_BASE_URL}/api/questions`, {
    method: 'POST',
    credentials: 'include',
    headers: buildMutationHeaders({ 'Content-Type': 'application/json' }),
    body: JSON.stringify({ question }),
  });
  if (!res.ok) {
    throw await parseErrorResponse(res);
  }
  return (await res.json()) as QuestionAnswerResponse;
}
