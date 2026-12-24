import { ApiProblem } from '@labos/api-client';
import { useStrikeOutWasteBag, type WasteBag } from '@labos/api-client/statutory';
import { Button, Field, Textarea } from '@labos/ui';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** As long as a reason may be (contract: WasteStrikeOut). */
const MAX_REASON = 500;

interface StrikeOutFormProps {
  bag: WasteBag;
  onCancel: () => void;
  onDone: () => void;
  /** The bag changed meanwhile, so the list should be read again. */
  onStale: () => void;
}

/** Strikes out an entry recorded wrongly, with what was wrong: it stays on the register. */
export function StrikeOutForm({ bag, onCancel, onDone, onStale }: StrikeOutFormProps) {
  const { t } = useTranslation('statutory');
  const id = useId();
  const input = useRef<HTMLTextAreaElement>(null);
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const strikeOut = useStrikeOutWasteBag({
    mutation: {
      onSuccess: onDone,
      onError: (error) => {
        if (error instanceof ApiProblem && (error.status === 412 || error.status === 409)) onStale();
      },
    },
  });

  useEffect(() => {
    input.current?.focus();
  }, []);

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-3 py-2"
      onSubmit={(event) => {
        event.preventDefault();
        const trimmed = reason.trim();
        setMissing(trimmed === '');
        if (trimmed === '') {
          input.current?.focus();
          return;
        }
        strikeOut.mutate({
          bagId: bag.id,
          data: { reason: trimmed },
          headers: { 'If-Match': `"${String(bag.version)}"` },
        });
      }}
    >
      <h3 id={`${id}-title`} className="font-medium">
        {t('strikeOut.title', { barcode: bag.barcode })}
      </h3>
      {strikeOut.error === null ? null : <ProblemAlert problem={strikeOut.error} />}
      <Field
        id={`${id}-reason`}
        label={t('strikeOut.reason')}
        hint={t('strikeOut.hint')}
        error={missing ? t('strikeOut.required') : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            ref={input}
            value={reason}
            maxLength={MAX_REASON}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-3">
        <Button type="submit" disabled={strikeOut.isPending}>
          {strikeOut.isPending ? t('strikeOut.saving') : t('strikeOut.submit')}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t('strikeOut.cancel')}
        </Button>
      </div>
    </form>
  );
}
