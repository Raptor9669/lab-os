import type { ApiProblem } from '@labos/api-client';
import type { resources } from '@labos/i18n';
import { Alert, Button } from '@labos/ui';
import { useTranslation } from 'react-i18next';

type ProblemCode = Exclude<keyof (typeof resources)['en']['common']['errors'], 'fallback' | 'reference'>;

/** The message for [problem] in the user's language, or a general one for a code the app doesn't know. */
export function useProblemMessage(): (problem: ApiProblem) => string {
  const { t, i18n } = useTranslation();
  return (problem) =>
    i18n.exists(problem.i18nKey) ? t(problem.i18nKey as `errors.${ProblemCode}`) : t('errors.fallback');
}

export interface ProblemAlertProps {
  problem: ApiProblem;
  onRetry?: () => void;
}

/** A problem from the API, with the reference support needs to find it in the logs. */
export function ProblemAlert({ problem, onRetry }: ProblemAlertProps) {
  const { t } = useTranslation();
  const message = useProblemMessage();
  return (
    <Alert tone="danger" className="flex flex-col gap-2">
      <p>{message(problem)}</p>
      {problem.requestId === undefined ? null : (
        <p className="text-xs opacity-80">{t('errors.reference', { requestId: problem.requestId })}</p>
      )}
      {onRetry === undefined ? null : (
        <Button variant="secondary" size="sm" className="w-fit" onClick={onRetry}>
          {t('actions.retry')}
        </Button>
      )}
    </Alert>
  );
}
