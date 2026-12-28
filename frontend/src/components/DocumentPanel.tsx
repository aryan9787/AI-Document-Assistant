import { useRef, useState, type DragEvent, type KeyboardEvent } from 'react';
import type { DocumentItem, DocumentStatus } from '../api/client';
import styles from './DocumentPanel.module.css';

interface DocumentPanelProps {
  documents: DocumentItem[];
  uploading: boolean;
  deletingId: string | null;
  uploadError: string | null;
  uploadsRemainingToday: number;
  onDismissError: () => void;
  onUploadFile: (file: File) => void;
  onDeleteDocument: (id: string) => void;
}

const MAX_DOCS_PER_SESSION = 3;

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

function statusMeta(status: DocumentStatus): { label: string; symbol: string; className: string } {
  switch (status) {
    case 'READY':
      return { label: 'Ready', symbol: '✓', className: styles.badgeReady };
    case 'QUEUED':
      return { label: 'Queued', symbol: '○', className: styles.badgeProcessing };
    case 'PROCESSING':
      return { label: 'Processing', symbol: '◔', className: styles.badgeProcessing };
    case 'FAILED':
      return { label: 'Failed', symbol: '!', className: styles.badgeFailed };
  }
}

export function DocumentPanel({
  documents,
  uploading,
  deletingId,
  uploadError,
  uploadsRemainingToday,
  onDismissError,
  onUploadFile,
  onDeleteDocument,
}: DocumentPanelProps) {
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const [dragActive, setDragActive] = useState(false);

  const sessionFull = documents.length >= MAX_DOCS_PER_SESSION;
  const dailyLimitReached = uploadsRemainingToday <= 0;
  const uploadDisabled = uploading || sessionFull || dailyLimitReached;

  const openPicker = () => {
    if (!uploadDisabled) {
      fileInputRef.current?.click();
    }
  };

  const handleKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    if ((e.key === 'Enter' || e.key === ' ') && !uploadDisabled) {
      e.preventDefault();
      openPicker();
    }
  };

  const handleDragOver = (e: DragEvent<HTMLDivElement>) => {
    e.preventDefault();
    if (!uploadDisabled) {
      setDragActive(true);
    }
  };

  const handleDragLeave = () => {
    setDragActive(false);
  };

  const handleDrop = (e: DragEvent<HTMLDivElement>) => {
    e.preventDefault();
    setDragActive(false);
    if (uploadDisabled) return;
    const dropped = e.dataTransfer.files?.[0];
    if (dropped) {
      onUploadFile(dropped);
    }
  };

  return (
    <section className={styles.panel} aria-labelledby="documents-heading">
      <div className={styles.header}>
        <h2 id="documents-heading" className={styles.title}>
          Documents
        </h2>
        <span className={styles.count}>
          {documents.length} / {MAX_DOCS_PER_SESSION} in session
        </span>
      </div>

      <div
        role="button"
        tabIndex={uploadDisabled ? -1 : 0}
        aria-disabled={uploadDisabled}
        aria-label="Upload PDF document"
        className={`${styles.dropzone} ${dragActive ? styles.dropzoneActive : ''} ${
          uploadDisabled ? styles.dropzoneDisabled : ''
        }`}
        onClick={openPicker}
        onKeyDown={handleKeyDown}
        onDragOver={handleDragOver}
        onDragLeave={handleDragLeave}
        onDrop={handleDrop}
      >
        <input
          ref={fileInputRef}
          id="pdf-upload-input"
          type="file"
          accept=".pdf,application/pdf"
          className={styles.fileInput}
          disabled={uploadDisabled}
          aria-label="Choose a PDF file"
          onChange={(e) => {
            const selected = e.target.files?.[0];
            if (selected) {
              onUploadFile(selected);
              e.target.value = '';
            }
          }}
        />
        <p className={styles.dropzoneTitle}>
          {uploading
            ? 'Uploading PDF...'
            : dailyLimitReached
              ? 'Daily upload limit reached'
              : sessionFull
                ? 'Session limit reached (3 documents)'
                : 'Choose a PDF or drop it here'}
        </p>
        <p className={styles.dropzoneHint}>PDF only · Max 10 MB · Max 50 pages · Selectable text required</p>
      </div>

      {dailyLimitReached && (
        <div className={`${styles.alert} ${styles.alertWarning}`} role="status">
          <span>
            You have used all daily uploads. Daily quotas reset at 00:00 UTC. Deleting documents does not reset upload
            quotas.
          </span>
        </div>
      )}

      {uploadError && (
        <div className={`${styles.alert} ${styles.alertError}`} role="alert">
          <span>{uploadError}</span>
          <button type="button" className={styles.dismissBtn} onClick={onDismissError} aria-label="Dismiss upload error">
            Dismiss
          </button>
        </div>
      )}

      {documents.length === 0 ? (
        <div className={styles.emptyState}>
          <p>No documents uploaded yet. Upload up to 3 PDFs to start asking questions with page citations.</p>
        </div>
      ) : (
        <ul className={styles.list} aria-live="polite">
          {documents.map((doc) => {
            const meta = statusMeta(doc.status);
            return (
              <li key={doc.id} className={styles.item}>
                <div className={styles.itemTop}>
                  <span className={styles.fileName}>{doc.fileName}</span>
                  <button
                    type="button"
                    className={styles.deleteBtn}
                    disabled={deletingId === doc.id}
                    onClick={() => onDeleteDocument(doc.id)}
                    aria-label={`Delete ${doc.fileName}`}
                  >
                    {deletingId === doc.id ? 'Deleting...' : 'Delete'}
                  </button>
                </div>

                <div className={styles.metaRow}>
                  <span className={`${styles.badge} ${meta.className}`}>
                    <span aria-hidden="true">{meta.symbol}</span>
                    <span>{meta.label}</span>
                  </span>
                  {doc.status === 'READY' && doc.aiProvider && (
                    <span
                      className={`${styles.badge} ${
                        doc.aiProvider === 'BEDROCK' ? styles.badgeLlm : styles.badgeMock
                      }`}
                      title={
                        doc.aiProvider === 'BEDROCK'
                          ? 'Indexed with AWS Bedrock LLM embeddings'
                          : 'Indexed locally with Mock AI (Bedrock unavailable or disabled)'
                      }
                    >
                      {doc.aiProvider === 'BEDROCK' ? 'LLM · Bedrock' : 'Mock AI'}
                    </span>
                  )}
                  <span>
                    {doc.pageCount} {doc.pageCount === 1 ? 'page' : 'pages'}
                  </span>
                  <span>·</span>
                  <span>{formatBytes(doc.sizeBytes)}</span>
                </div>

                {doc.status === 'FAILED' && doc.errorMessage && (
                  <p className={styles.itemError} role="alert">
                    Error: {doc.errorMessage}
                  </p>
                )}
              </li>
            );
          })}
        </ul>
      )}

      <p className={styles.footerNote}>
        Deleting a document removes its text and chunks immediately, but does not reset daily upload limits.
      </p>
    </section>
  );
}
