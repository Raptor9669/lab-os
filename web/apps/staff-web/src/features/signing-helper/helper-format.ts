import type { SigningHelper } from '@labos/api-client/connect';
import type { BadgeProps } from '@labos/ui';

/** How each state of a signing helper shows. */
export const HELPER_STATUS_TONES: Record<SigningHelper['status'], NonNullable<BadgeProps['tone']>> = {
  online: 'success',
  offline: 'warning',
  revoked: 'neutral',
};
