import { useState, type FormEvent, type KeyboardEvent } from 'react';
import type { CitationItem, QuestionAnswerResponse } from '../api/client';
import styles from './QaPanel.module.css';

export interface QaHistoryEntry {
  id: string;
  question: string;
  response: QuestionAnswerResponse;
}

interface QaPanelProps {
  entries: QaHistoryEntry[];
  hasReadyDocuments: boolean;
  hasProcessingDocuments: boolean;
  asking: boolean;
  qaError: string | null;
  questionsRemainingToday: number;
  questionsRemainingThisMinute: number;
  questionsLimitPerMinute: number;
  onDismissError: () => void;
  onAskQuestion: (question: string) => Promise<boolean>;
}

const MAX_QUESTION_CHARS = 500;

export function QaPanel({
  entries,
  hasReadyDocuments,
  hasProcessingDocuments,
  asking,
  qaError,
  questionsRemainingToday,
  questionsRemainingThisMinute,
  questionsLimitPerMinute,
  onDismissError,
  onAskQuestion,
}: QaPanelProps) {
  const [question, setQuestion] = useState('');
  const [selectedCitations, setSelectedCitations] = useState<Record<string, number | null>>({});

  const dailyLimitReached = questionsRemainingToday <= 0;
  const minuteLimitReached = questionsRemainingThisMinute <= 0;
  const canAsk = hasReadyDocuments && !asking && !dailyLimitReached && !minuteLimitReached;

  const submit = async () => {
    const trimmed = question.trim();
    if (!trimmed || !canAsk || trimmed.length > MAX_QUESTION_CHARS) {
      return;
    }
    const ok = await onAskQuestion(trimmed);
    if (ok) {
      setQuestion('');
    }
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    await submit();
  };

  const handleKeyDown = async (e: KeyboardEvent<HTMLTextAreaElement>) => {
    if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') {
      e.preventDefault();
      await submit();
    }
  };

  const toggleCitation = (entryId: string, citationIndex: number) => {
    setSelectedCitations((prev) => ({
      ...prev,
      [entryId]: prev[entryId] === citationIndex ? null : citationIndex,
    }));
  };

  const getActiveCitation = (entry: QaHistoryEntry): CitationItem | null => {
    const activeIndex = selectedCitations[entry.id];
    if (activeIndex == null) return null;
    return entry.response.citations.find((c) => c.index === activeIndex) ?? null;
  };

  return (
    <section className={styles.panel} aria-labelledby="qa-heading">
      <div className={styles.header}>
        <h2 id="qa-heading" className={styles.title}>
          Questions &amp; Answers
        </h2>
        <span className={styles.statusHint}>
          {hasReadyDocuments
            ? 'Answers come strictly from your uploaded documents'
            : hasProcessingDocuments
              ? 'Waiting for document ingestion to finish...'
              : 'Upload a PDF to enable questions'}
        </span>
      </div>

      {dailyLimitReached && (
        <div className={`${styles.alert} ${styles.alertWarning}`} role="status">
          <span>Daily question limit reached. Quotas reset at 00:00 UTC.</span>
        </div>
      )}

      {!dailyLimitReached && minuteLimitReached && (
        <div className={`${styles.alert} ${styles.alertWarning}`} role="status">
          <span>
            Per-minute question limit reached ({questionsLimitPerMinute}/min). Please wait up to 60 seconds before
            asking again.
          </span>
        </div>
      )}

      {qaError && (
        <div className={`${styles.alert} ${styles.alertError}`} role="alert">
          <span>{qaError}</span>
          <button type="button" className={styles.dismissBtn} onClick={onDismissError} aria-label="Dismiss question error">
            Dismiss
          </button>
        </div>
      )}

      <div className={styles.feed} aria-live="polite">
        {entries.length === 0 ? (
          <div className={styles.emptyState}>
            {hasReadyDocuments ? (
              <p>Your documents are ready. Ask a question below and click any citation to inspect the source passage.</p>
            ) : hasProcessingDocuments ? (
              <p>Your uploaded PDF is being parsed and indexed. You can ask questions as soon as its status shows Ready.</p>
            ) : (
              <p>Upload at least one PDF in the Documents panel to start asking questions.</p>
            )}
          </div>
        ) : (
          entries.map((entry) => {
            const activeCitation = getActiveCitation(entry);
            return (
              <article key={entry.id} className={styles.entry}>
                <div className={styles.questionBlock}>
                  <span className={styles.questionLabel}>Question</span>
                  <p className={styles.questionText}>{entry.question}</p>
                </div>

                <div>
                  <div className={styles.answerHeader}>
                    <span className={styles.answerLabel}>Answer</span>
                    <span
                      className={`${styles.tag} ${
                        entry.response.aiProvider === 'BEDROCK' ? styles.tagLlm : styles.tagMock
                      }`}
                      title={
                        entry.response.aiProvider === 'BEDROCK'
                          ? 'Generated using AWS Bedrock LLM'
                          : entry.response.fallbackUsed
                            ? 'AWS Bedrock was unavailable; automatically fell back to local Mock AI'
                            : 'Generated locally using Mock AI'
                      }
                    >
                      {entry.response.aiProvider === 'BEDROCK'
                        ? 'LLM · Bedrock'
                        : entry.response.fallbackUsed
                          ? 'Mock AI (Bedrock fallback)'
                          : 'Mock AI'}
                    </span>
                    {entry.response.refused && (
                      <span className={`${styles.tag} ${styles.tagRefused}`}>
                        <span aria-hidden="true">!</span> Not found in documents
                      </span>
                    )}
                    {entry.response.cacheHit && (
                      <span className={`${styles.tag} ${styles.tagCached}`}>Cached response</span>
                    )}
                  </div>
                  <p className={styles.answerText}>{entry.response.answer}</p>
                </div>

                {entry.response.citations.length > 0 && (
                  <div className={styles.citationsSection}>
                    <span className={styles.citationsLabel}>
                      Citations (click to inspect source passage):
                    </span>
                    <div className={styles.citationList}>
                      {entry.response.citations.map((cit) => {
                        const isActive = activeCitation?.index === cit.index;
                        return (
                          <button
                            key={cit.index}
                            type="button"
                            className={`${styles.citationBtn} ${isActive ? styles.citationBtnActive : ''}`}
                            aria-expanded={isActive}
                            onClick={() => toggleCitation(entry.id, cit.index)}
                          >
                            [{cit.index}] {cit.fileName} · p. {cit.pageNumber}
                          </button>
                        );
                      })}
                    </div>

                    {activeCitation && (
                      <div
                        className={styles.passageBox}
                        role="region"
                        aria-label={`Source passage for citation ${activeCitation.index}`}
                      >
                        <div className={styles.passageHeader}>
                          <span>
                            [{activeCitation.index}] {activeCitation.fileName} — Page {activeCitation.pageNumber}
                          </span>
                          <span className={styles.passageMeta}>
                            Match score: {(activeCitation.similarity * 100).toFixed(0)}%
                          </span>
                        </div>
                        <p className={styles.passageText}>{activeCitation.excerpt}</p>
                      </div>
                    )}
                  </div>
                )}
              </article>
            );
          })
        )}
      </div>

      <form className={styles.form} onSubmit={handleSubmit}>
        <label htmlFor="question-input" className={styles.inputLabel}>
          Ask a question about your documents
        </label>
        <textarea
          id="question-input"
          className={styles.textarea}
          maxLength={MAX_QUESTION_CHARS}
          value={question}
          disabled={!hasReadyDocuments || asking || dailyLimitReached}
          placeholder={
            hasReadyDocuments
              ? 'Example: What is the refund deadline mentioned in the policy? (Ctrl+Enter to submit)'
              : 'Upload a PDF and wait until it is Ready...'
          }
          onChange={(e) => setQuestion(e.target.value)}
          onKeyDown={handleKeyDown}
        />
        <div className={styles.formFooter}>
          <span
            className={`${styles.charCount} ${
              question.length > MAX_QUESTION_CHARS - 40 ? styles.charCountWarn : ''
            }`}
          >
            {question.length} / {MAX_QUESTION_CHARS} characters
          </span>
          <button
            type="submit"
            className={styles.submitBtn}
            disabled={!canAsk || question.trim().length === 0}
          >
            {asking ? 'Searching documents...' : 'Ask question'}
          </button>
        </div>
      </form>
    </section>
  );
}
