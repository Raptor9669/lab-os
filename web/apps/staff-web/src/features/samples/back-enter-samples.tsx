import { newIdempotencyKey } from '@labos/api-client';
import {
  type BackEntryTube,
  type SpecimenList,
  useBackEnterSpecimens,
  useGetBackEntryTubes,
} from '@labos/api-client/specimen';
import { formatDateTimeInput, parseDateTime } from '@labos/i18n';
import { Button, Field, Input, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** What staff type for one tube, from the paper form. */
interface TubeDraft {
  sampleId: string;
  collectedAt: string;
  receivedAt: string;
}

type TubeField = keyof TubeDraft;

/** A sample ID as typed: ten digits; the server checks the rest. */
const SAMPLE_ID = /^[0-9]{10}$/;

/**
 * Entering a back-entered visit's samples (ADR-092): for each tube it needs, the pre-printed
 * downtime label's sample ID and its real times of collection and receipt, from the paper form.
 * One idempotency key covers the form, so a retry never enters them twice.
 */
export function BackEnterSamples({ visitId, onEntered }: { visitId: string; onEntered: (list: SpecimenList) => void }) {
  const { t } = useTranslation(['specimen', 'common']);
  const plan = useGetBackEntryTubes(visitId);
  if (plan.isError) return <ProblemAlert problem={plan.error} onRetry={() => void plan.refetch()} />;
  if (plan.isPending) return <p className="text-muted-foreground">{t('common:status.loading')}</p>;
  return (
    <BackEntryForm visitId={visitId} occurredAt={plan.data.occurredAt} tubes={plan.data.items} onEntered={onEntered} />
  );
}

interface BackEntryFormProps {
  visitId: string;
  occurredAt: string;
  tubes: BackEntryTube[];
  onEntered: (list: SpecimenList) => void;
}

function BackEntryForm({ visitId, occurredAt, tubes, onEntered }: BackEntryFormProps) {
  const { t } = useTranslation(['specimen', 'common']);
  const id = useId();
  const [key] = useState(newIdempotencyKey);
  const [drafts, setDrafts] = useState<TubeDraft[]>(() =>
    tubes.map(() => ({
      sampleId: '',
      collectedAt: formatDateTimeInput(occurredAt),
      receivedAt: formatDateTimeInput(occurredAt),
    })),
  );
  const [problems, setProblems] = useState<Record<string, TubeField[]>>({});
  const enter = useBackEnterSpecimens({ mutation: { onSuccess: onEntered } });

  const change = (index: number, field: TubeField, value: string) => {
    setDrafts((current) => current.map((draft, at) => (at === index ? { ...draft, [field]: value } : draft)));
  };
  // A field's problem: what the desk typed, or what the server refused, by the tube's place in the request.
  const problemOf = (index: number, field: TubeField): string | undefined => {
    if (problems[index]?.includes(field) === true) return t(`backEntry.problems.${field}`);
    const code = enter.error?.errorFor(`samples[${index}].${field}`);
    return code === undefined
      ? undefined
      : t(`backEntry.errors.${code}`, { defaultValue: t('common:errors.fallback') });
  };

  const submit = () => {
    const found: Record<string, TubeField[]> = {};
    const samples = drafts.map((draft, index) => {
      const collectedAt = parseDateTime(draft.collectedAt);
      const receivedAt = parseDateTime(draft.receivedAt);
      const fields: TubeField[] = [];
      if (!SAMPLE_ID.test(draft.sampleId.trim())) fields.push('sampleId');
      if (collectedAt === undefined) fields.push('collectedAt');
      if (receivedAt === undefined) fields.push('receivedAt');
      if (fields.length > 0) found[index] = fields;
      return {
        position: tubes[index]?.position ?? index + 1,
        sampleId: draft.sampleId.trim(),
        collectedAt: collectedAt ?? '',
        receivedAt: receivedAt ?? '',
      };
    });
    setProblems(found);
    if (Object.keys(found).length > 0) return;
    enter.mutate({ visitId, data: { samples }, headers: { 'Idempotency-Key': key } });
  };

  return (
    <form
      noValidate
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <p className="max-w-prose text-sm text-muted-foreground">{t('backEntry.intro')}</p>
      {enter.error === null ? null : <ProblemAlert problem={enter.error} />}
      <Table>
        <TableHead>
          <tr>
            <TableHeader>{t('backEntry.columns.tube')}</TableHeader>
            <TableHeader>{t('backEntry.columns.sampleId')}</TableHeader>
            <TableHeader>{t('backEntry.columns.collectedAt')}</TableHeader>
            <TableHeader>{t('backEntry.columns.receivedAt')}</TableHeader>
          </tr>
        </TableHead>
        <TableBody>
          {tubes.map((tube, index) => {
            const draft = drafts[index];
            if (draft === undefined) return null;
            const name = t(`tubes.${tube.tube}`);
            return (
              <TableRow key={tube.position}>
                <TableCell>
                  <span className="font-medium">{name}</span>
                  <span className="block text-sm text-muted-foreground">{tube.testNames.join(', ')}</span>
                </TableCell>
                {(['sampleId', 'collectedAt', 'receivedAt'] as const).map((field) => (
                  <TableCell key={field}>
                    <Field
                      id={`${id}-${String(tube.position)}-${field}`}
                      label={<span className="sr-only">{t(`backEntry.labels.${field}`, { tube: name })}</span>}
                      hint={field === 'sampleId' ? undefined : t('backEntry.timeHint')}
                      error={problemOf(index, field)}
                      className="w-48"
                    >
                      {(control) => (
                        <Input
                          {...control}
                          value={draft[field]}
                          autoComplete="off"
                          inputMode={field === 'sampleId' ? 'numeric' : undefined}
                          maxLength={20}
                          className={field === 'sampleId' ? 'font-mono' : undefined}
                          onChange={(event) => {
                            change(index, field, event.target.value);
                          }}
                        />
                      )}
                    </Field>
                  </TableCell>
                ))}
              </TableRow>
            );
          })}
        </TableBody>
      </Table>
      <Button type="submit" className="w-fit" disabled={enter.isPending}>
        {enter.isPending ? t('backEntry.submitting') : t('backEntry.submit')}
      </Button>
    </form>
  );
}
