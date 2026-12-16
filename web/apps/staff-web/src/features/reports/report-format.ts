import type { ReportStatus } from '@labos/api-client/reporting';
import type { BadgeProps } from '@labos/ui';

type Tone = NonNullable<BadgeProps['tone']>;

/** A draft still waits for the bench; a ready report waits for a signatory. */
export const REPORT_STATUS_TONES: Record<ReportStatus, Tone> = {
  draft: 'neutral',
  ready: 'info',
};
