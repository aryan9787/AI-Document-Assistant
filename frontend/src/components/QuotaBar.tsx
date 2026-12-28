import type { LimitsSnapshot } from '../api/client';
import styles from './QuotaBar.module.css';

interface QuotaBarProps {
  limits: LimitsSnapshot | null;
}

function formatResetCountdown(isoUtc: string): string {
  const targetMs = Date.parse(isoUtc);
  if (Number.isNaN(targetMs)) {
    return '00:00 UTC';
  }
  const diffMinutes = Math.max(1, Math.ceil((targetMs - Date.now()) / 60_000));
  const hours = Math.floor(diffMinutes / 60);
  const mins = diffMinutes % 60;
  if (hours > 0) {
    return `00:00 UTC (in ${hours}h ${mins}m)`;
  }
  return `00:00 UTC (in ${mins}m)`;
}

function valueClass(remaining: number, limit: number): string {
  if (remaining <= 0) {
    return `${styles.value} ${styles.valueEmpty}`;
  }
  if (remaining <= Math.ceil(limit * 0.25)) {
    return `${styles.value} ${styles.valueLow}`;
  }
  return styles.value;
}

export function QuotaBar({ limits }: QuotaBarProps) {
  if (!limits) {
    return (
      <section className={styles.quotaBar} aria-label="Usage limits">
        <span className={styles.metric}>Loading remaining quotas...</span>
      </section>
    );
  }

  return (
    <section className={styles.quotaBar} aria-label="Usage limits">
      <div className={styles.metric}>
        <span>Questions today:</span>
        <span className={valueClass(limits.questionsRemainingToday, limits.questionsLimitPerDay)}>
          {limits.questionsRemainingToday} / {limits.questionsLimitPerDay}
        </span>
      </div>

      <span className={styles.divider} aria-hidden="true" />

      <div className={styles.metric}>
        <span>Questions this minute:</span>
        <span className={valueClass(limits.questionsRemainingThisMinute, limits.questionsLimitPerMinute)}>
          {limits.questionsRemainingThisMinute} / {limits.questionsLimitPerMinute}
        </span>
      </div>

      <span className={styles.divider} aria-hidden="true" />

      <div className={styles.metric}>
        <span>Uploads today:</span>
        <span className={valueClass(limits.uploadsRemainingToday, limits.uploadsLimitPerDay)}>
          {limits.uploadsRemainingToday} / {limits.uploadsLimitPerDay}
        </span>
      </div>

      <div className={styles.reset}>
        Daily limits reset at {formatResetCountdown(limits.dailyResetAtUtc)}
      </div>
    </section>
  );
}
