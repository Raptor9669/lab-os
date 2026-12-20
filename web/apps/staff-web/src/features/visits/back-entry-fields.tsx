import { type ApiProblem } from '@labos/api-client';
import { formatDateTimeInput, parseDateTime } from '@labos/i18n';
import { Field, Input } from '@labos/ui';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';

/** A paper bill number as typed: 1 to 40 letters, digits, slashes or hyphens (server: BackEntryRules). */
export const PAPER_REFERENCE = /^[A-Za-z0-9/-]{1,40}$/;

/** What the desk types for a visit done on paper during an outage (ADR-092). */
export interface BackEntryDraft {
  on: boolean;
  /** When the visit really happened, in India, as DD-MM-YYYY HH:MM. */
  occurredAt: string;
  paperReference: string;
}

export function emptyBackEntry(): BackEntryDraft {
  return { on: false, occurredAt: formatDateTimeInput(new Date()), paperReference: '' };
}

export type BackEntryProblem = 'occurredAt' | 'paperReference';

/** The back-entry the server takes, or the field the desk must fix first. */
export function checkBackEntry(
  draft: BackEntryDraft,
): { ok: true; value: { occurredAt: string; paperReference?: string } } | { ok: false; problem: BackEntryProblem } {
  const occurredAt = parseDateTime(draft.occurredAt);
  if (occurredAt === undefined) return { ok: false, problem: 'occurredAt' };
  const reference = draft.paperReference.trim();
  if (reference !== '' && !PAPER_REFERENCE.test(reference)) return { ok: false, problem: 'paperReference' };
  return { ok: true, value: { occurredAt, ...(reference === '' ? {} : { paperReference: reference }) } };
}

interface BackEntryFieldsProps {
  draft: BackEntryDraft;
  onChange: (draft: BackEntryDraft) => void;
  /** The field the desk's last try failed on. */
  problem: BackEntryProblem | undefined;
  /** The server's refusal of the visit, whose back-entry fields show here. */
  error: ApiProblem | null;
}

/**
 * Marks the visit as done on paper during an outage (ADR-092): when it really happened, at most 7
 * days ago, and the paper form's bill number. It takes today's number, prices and bill.
 */
export function BackEntryFields({ draft, onChange, problem, error }: BackEntryFieldsProps) {
  const { t } = useTranslation('orders');
  const id = useId();
  const occurredError =
    problem === 'occurredAt'
      ? t('newVisit.backEntry.problems.occurredAt')
      : error?.errorFor('backEntry.occurredAt') === undefined
        ? undefined
        : t('newVisit.backEntry.problems.range');
  const referenceCode = error?.errorFor('backEntry.paperReference');
  const referenceError =
    referenceCode === 'Used'
      ? t('newVisit.backEntry.problems.paperReferenceUsed')
      : problem === 'paperReference' || referenceCode !== undefined
        ? t('newVisit.backEntry.problems.paperReference')
        : undefined;
  return (
    <fieldset className="flex flex-col gap-3 rounded-md border border-border p-4">
      <legend className="px-1 text-sm font-medium">{t('newVisit.backEntry.legend')}</legend>
      <label htmlFor={`${id}-on`} className="flex items-center gap-2 text-sm">
        <input
          id={`${id}-on`}
          type="checkbox"
          className="size-4 accent-primary"
          checked={draft.on}
          onChange={(event) => {
            onChange({ ...draft, on: event.target.checked });
          }}
        />
        {t('newVisit.backEntry.on')}
      </label>
      {draft.on ? (
        <>
          <p className="max-w-prose text-sm text-muted-foreground">{t('newVisit.backEntry.intro')}</p>
          <div className="flex flex-wrap items-start gap-4">
            <Field
              id={`${id}-occurred`}
              label={t('newVisit.backEntry.occurredAt')}
              hint={t('newVisit.backEntry.occurredAtHint')}
              error={occurredError}
              required
              className="w-64"
            >
              {(control) => (
                <Input
                  {...control}
                  value={draft.occurredAt}
                  autoComplete="off"
                  onChange={(event) => {
                    onChange({ ...draft, occurredAt: event.target.value });
                  }}
                />
              )}
            </Field>
            <Field
              id={`${id}-reference`}
              label={t('newVisit.backEntry.paperReference')}
              hint={t('newVisit.backEntry.paperReferenceHint')}
              error={referenceError}
              className="w-64"
            >
              {(control) => (
                <Input
                  {...control}
                  value={draft.paperReference}
                  autoComplete="off"
                  maxLength={60}
                  onChange={(event) => {
                    onChange({ ...draft, paperReference: event.target.value });
                  }}
                />
              )}
            </Field>
          </div>
        </>
      ) : null}
    </fieldset>
  );
}
