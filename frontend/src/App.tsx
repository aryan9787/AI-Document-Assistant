import { useCallback, useEffect, useRef, useState } from 'react';
import {
  ApiClientError,
  askQuestion,
  deleteDocument,
  fetchDocuments,
  fetchLimits,
  uploadDocument,
  type DocumentItem,
  type LimitsSnapshot,
} from './api/client';
import { DocumentPanel } from './components/DocumentPanel';
import { QaPanel, type QaHistoryEntry } from './components/QaPanel';
import { QuotaBar } from './components/QuotaBar';
import styles from './App.module.css';

function formatApiError(err: unknown): string {
  if (err instanceof ApiClientError) {
    if (err.status === 429 && err.retryAfterSeconds) {
      const mins = Math.ceil(err.retryAfterSeconds / 60);
      const waitText = err.retryAfterSeconds < 90
        ? `${err.retryAfterSeconds} seconds`
        : `${mins} minute${mins === 1 ? '' : 's'}`;
      return `${err.message} Retry after about ${waitText}.`;
    }
    return err.message;
  }
  if (err instanceof Error) {
    return err.message;
  }
  return 'An unexpected network error occurred. Please try again.';
}

export default function App() {
  const [documents, setDocuments] = useState<DocumentItem[]>([]);
  const [limits, setLimits] = useState<LimitsSnapshot | null>(null);
  const [entries, setEntries] = useState<QaHistoryEntry[]>([]);

  const [uploading, setUploading] = useState(false);
  const [deletingId, setDeletingId] = useState<string | null>(null);
  const [asking, setAsking] = useState(false);

  const [uploadError, setUploadError] = useState<string | null>(null);
  const [qaError, setQaError] = useState<string | null>(null);

  const pollTimerRef = useRef<number | null>(null);

  const refreshLimits = useCallback(async () => {
    try {
      const snap = await fetchLimits();
      setLimits(snap);
    } catch {
      // Keep last known snapshot on transient poll errors
    }
  }, []);

  const refreshDocuments = useCallback(async () => {
    try {
      const docs = await fetchDocuments();
      setDocuments(docs);
    } catch (err) {
      setUploadError(formatApiError(err));
    }
  }, []);

  // Initial load: bootstrap anonymous session cookie + XSRF-TOKEN cookie and fetch state
  useEffect(() => {
    void (async () => {
      await refreshLimits();
      await refreshDocuments();
    })();
  }, [refreshLimits, refreshDocuments]);

  // Poll documents every 2s while any document is QUEUED or PROCESSING
  const hasProcessingDocuments = documents.some(
    (d) => d.status === 'QUEUED' || d.status === 'PROCESSING'
  );

  useEffect(() => {
    if (!hasProcessingDocuments) {
      if (pollTimerRef.current !== null) {
        window.clearInterval(pollTimerRef.current);
        pollTimerRef.current = null;
      }
      return;
    }

    pollTimerRef.current = window.setInterval(() => {
      void refreshDocuments();
    }, 2000);

    return () => {
      if (pollTimerRef.current !== null) {
        window.clearInterval(pollTimerRef.current);
        pollTimerRef.current = null;
      }
    };
  }, [hasProcessingDocuments, refreshDocuments]);

  const handleUploadFile = async (file: File) => {
    setUploadError(null);
    if (!file.name.toLowerCase().endsWith('.pdf')) {
      setUploadError('Only PDF files (.pdf) are supported.');
      return;
    }
    if (file.size > 10 * 1024 * 1024) {
      setUploadError('Uploaded PDF exceeds the 10 MB size limit.');
      return;
    }

    setUploading(true);
    try {
      const created = await uploadDocument(file);
      setDocuments((prev) => [created, ...prev.filter((d) => d.id !== created.id)]);
      await refreshLimits();
    } catch (err) {
      setUploadError(formatApiError(err));
      await refreshLimits();
    } finally {
      setUploading(false);
    }
  };

  const handleDeleteDocument = async (id: string) => {
    setUploadError(null);
    setDeletingId(id);
    try {
      await deleteDocument(id);
      setDocuments((prev) => prev.filter((d) => d.id !== id));
      await refreshLimits();
    } catch (err) {
      setUploadError(formatApiError(err));
    } finally {
      setDeletingId(null);
    }
  };

  const handleAskQuestion = async (question: string): Promise<boolean> => {
    setQaError(null);
    setAsking(true);
    try {
      const response = await askQuestion(question);
      setEntries((prev) => [
        ...prev,
        {
          id: `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
          question,
          response,
        },
      ]);
      await refreshLimits();
      return true;
    } catch (err) {
      setQaError(formatApiError(err));
      await refreshLimits();
      return false;
    } finally {
      setAsking(false);
    }
  };

  const hasReadyDocuments = documents.some((d) => d.status === 'READY');

  return (
    <div className={styles.page}>
      <header className={styles.topBar}>
        <div className={styles.topBarInner}>
          <div className={styles.brand}>
            <h1 className={styles.title}>AI Document Assistant</h1>
            <p className={styles.subtitle}>
              Ask questions about your PDFs and verify every answer against page-level citations.
            </p>
          </div>
        </div>
      </header>

      <aside className={styles.noticeBanner} aria-label="Privacy and retention notice">
        <div className={styles.noticeInner}>
          <strong>Anonymous session:</strong> Uploaded files, extracted text chunks, and Q&amp;A history are
          automatically deleted after <strong>24 hours</strong>. Please do not upload sensitive or confidential
          documents.
        </div>
      </aside>

      <main className={styles.main}>
        <QuotaBar limits={limits} />

        <div className={styles.workspace}>
          <DocumentPanel
            documents={documents}
            uploading={uploading}
            deletingId={deletingId}
            uploadError={uploadError}
            uploadsRemainingToday={limits?.uploadsRemainingToday ?? 10}
            onDismissError={() => setUploadError(null)}
            onUploadFile={(file) => void handleUploadFile(file)}
            onDeleteDocument={(id) => void handleDeleteDocument(id)}
          />

          <QaPanel
            entries={entries}
            hasReadyDocuments={hasReadyDocuments}
            hasProcessingDocuments={hasProcessingDocuments}
            asking={asking}
            qaError={qaError}
            questionsRemainingToday={limits?.questionsRemainingToday ?? 30}
            questionsRemainingThisMinute={limits?.questionsRemainingThisMinute ?? 7}
            questionsLimitPerMinute={limits?.questionsLimitPerMinute ?? 7}
            onDismissError={() => setQaError(null)}
            onAskQuestion={handleAskQuestion}
          />
        </div>
      </main>
    </div>
  );
}
