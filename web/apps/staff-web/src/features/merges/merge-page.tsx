import { newIdempotencyKey } from '@labos/api-client';
import {
  getSearchPatientsQueryKey,
  type Patient,
  type PatientSummary,
  searchPatients,
  useGetPatient,
  useMergePatients,
} from '@labos/api-client/identity';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
  Field,
  Input,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
  Textarea,
} from '@labos/ui';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { type ReactNode, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { formatMobile, usePatientFormat } from '../patients/format';
import { PATIENTS_FEATURE } from '../patients/permissions';
import { mergeFieldProblem, type ReasonProblem, reasonProblem } from './merge-reason';
import { MergePermissions } from './permissions';

export function MergePage() {
  const { patientId } = useParams({ from: '/patients/$patientId/merge' });
  return (
    <ScreenAccess feature={PATIENTS_FEATURE} permission={MergePermissions.merge}>
      <MergeInto keptId={patientId} />
    </ScreenAccess>
  );
}

/**
 * The lab admin finds the duplicate of this record, sees the two side by side, and merges it in
 * with a reason (ADR-059). Nothing is deleted, and the merge can be undone.
 */
function MergeInto({ keptId }: { keptId: string }) {
  const { t } = useTranslation(['identity', 'common']);
  const kept = useGetPatient(keptId);
  const [duplicateId, setDuplicateId] = useState<string>();
  useDocumentTitle(t('merges.pageTitle'));

  return (
    <div className="flex max-w-5xl flex-col gap-4">
      <Card>
        <CardHeader>
          <h1 className="text-xl font-semibold">{t('merges.pageTitle')}</h1>
          <p className="text-sm text-muted-foreground">{t('merges.intro')}</p>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          {kept.isPending ? (
            <p aria-busy className="text-muted-foreground">
              {t('common:status.loading')}
            </p>
          ) : kept.isError ? (
            <ProblemAlert problem={kept.error} />
          ) : kept.data.mergedInto === undefined ? (
            <>
              <FindDuplicate kept={kept.data} chosen={duplicateId} onChoose={setDuplicateId} />
              {duplicateId === undefined ? null : <Compare kept={kept.data} duplicateId={duplicateId} />}
            </>
          ) : (
            <Alert tone="warning">{t('merges.keptIsMerged')}</Alert>
          )}
        </CardContent>
      </Card>
      <Button asChild variant="secondary" className="w-fit">
        <Link to="/patients/$patientId" params={{ patientId: keptId }}>
          {t('merges.back')}
        </Link>
      </Button>
    </div>
  );
}

function FindDuplicate({
  kept,
  chosen,
  onChoose,
}: {
  kept: Patient;
  chosen: string | undefined;
  onChoose: (id: string | undefined) => void;
}) {
  const { t } = useTranslation(['identity', 'common']);
  const format = usePatientFormat();
  const [draft, setDraft] = useState('');
  const [query, setQuery] = useState('');
  const found = useQuery({
    queryKey: [...getSearchPatientsQueryKey({ query }), 'merge'],
    queryFn: ({ signal }) => searchPatients({ query, limit: 20 }, { signal }),
    enabled: query !== '',
  });
  // Neither the record itself nor one already merged can be merged into it.
  const candidates = (found.data?.items ?? []).filter(
    (each) => each.id !== kept.id && each.mergedIntoNumber === undefined,
  );

  return (
    <section aria-labelledby="merge-find" className="flex flex-col gap-3">
      <h2 id="merge-find" className="font-medium">
        {t('merges.findTitle', { number: kept.patientNumber })}
      </h2>
      <search>
        <form
          noValidate
          className="flex items-end gap-2"
          onSubmit={(event) => {
            event.preventDefault();
            onChoose(undefined);
            setQuery(draft.trim());
          }}
        >
          <Field id="merge-search" label={t('merges.findLabel')} className="max-w-xl flex-1">
            {(control) => (
              <Input
                {...control}
                value={draft}
                autoComplete="off"
                spellCheck={false}
                maxLength={100}
                onChange={(event) => {
                  setDraft(event.target.value);
                }}
              />
            )}
          </Field>
          <Button type="submit">{t('search.submit')}</Button>
        </form>
      </search>
      {query === '' ? null : found.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : found.isError ? (
        <ProblemAlert problem={found.error} onRetry={() => void found.refetch()} />
      ) : candidates.length === 0 ? (
        <p className="text-muted-foreground">{t('merges.noneFound')}</p>
      ) : (
        <ul className="flex flex-col gap-2">
          {candidates.map((candidate: PatientSummary) => (
            <li key={candidate.id}>
              <Button
                variant={candidate.id === chosen ? 'primary' : 'secondary'}
                aria-pressed={candidate.id === chosen}
                className="h-auto w-full max-w-xl justify-start text-left"
                onClick={() => {
                  onChoose(candidate.id);
                }}
              >
                <span className="font-mono">{candidate.patientNumber}</span> {candidate.fullName} ·{' '}
                {format.sexAndAge(candidate.sex, candidate.age)}
              </Button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

/** The two records side by side, and the merge once the admin has given why they are one person. */
function Compare({ kept, duplicateId }: { kept: Patient; duplicateId: string }) {
  const { t } = useTranslation(['identity', 'common']);
  const format = usePatientFormat();
  const clock = useLabClock();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const duplicate = useGetPatient(duplicateId);
  const merge = useMergePatients();
  const [reason, setReason] = useState('');
  const [problem, setProblem] = useState<ReasonProblem>();
  const [idempotencyKey] = useState(newIdempotencyKey);

  if (duplicate.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  if (duplicate.isError) return <ProblemAlert problem={duplicate.error} />;
  const other = duplicate.data;
  const reasonError = problem ?? mergeFieldProblem(merge.error, 'reason');
  const fieldProblem =
    mergeFieldProblem(merge.error, 'mergedPatientId') ?? mergeFieldProblem(merge.error, 'keptPatientId');

  const row = (label: string, pick: (patient: Patient) => ReactNode) => (
    <TableRow>
      <TableCell className="font-medium">{label}</TableCell>
      <TableCell>{pick(kept)}</TableCell>
      <TableCell>{pick(other)}</TableCell>
    </TableRow>
  );
  const mobiles = (patient: Patient) =>
    patient.contacts.map((contact) => formatMobile(contact.mobile)).join(', ') || '—';

  const submit = () => {
    const found = reasonProblem(reason);
    setProblem(found);
    if (found !== undefined) return;
    merge.mutate(
      {
        data: { keptPatientId: kept.id, mergedPatientId: other.id, reason: reason.trim() },
        headers: { 'Idempotency-Key': idempotencyKey },
      },
      {
        onSuccess: () => {
          // Both records, and the person's visits, dues and advances, read differently now.
          void queryClient.invalidateQueries();
          void navigate({
            to: '/patients/$patientId',
            params: { patientId: kept.id },
            state: { mergedNumber: other.patientNumber },
          });
        },
      },
    );
  };

  return (
    <section aria-labelledby="merge-compare" className="flex flex-col gap-4">
      <h2 id="merge-compare" className="font-medium">
        {t('merges.compareTitle')}
      </h2>
      <Table>
        <TableHead>
          <tr>
            <TableHeader>
              <span className="sr-only">{t('merges.detail')}</span>
            </TableHeader>
            <TableHeader>{t('merges.keptColumn')}</TableHeader>
            <TableHeader>{t('merges.duplicateColumn')}</TableHeader>
          </tr>
        </TableHead>
        <TableBody>
          {row(t('patient.number'), (patient) => (
            <span className="font-mono">{patient.patientNumber}</span>
          ))}
          {row(t('merges.name'), (patient) => patient.fullName)}
          {row(t('patient.sexAge'), (patient) => `${format.sex(patient.sex)}, ${format.age(patient.age, 'long')}`)}
          {row(t('patient.birth'), (patient) => format.birth(patient.birthDate))}
          {row(t('patient.contacts'), mobiles)}
          {row(
            t('patient.address'),
            (patient) => [patient.address?.line, patient.address?.pincode].filter(Boolean).join(', ') || '—',
          )}
          {row(t('patient.registeredAt'), (patient) => formatDateTime(patient.registeredAt, clock))}
        </TableBody>
      </Table>
      {fieldProblem === undefined ? null : (
        <Alert tone="danger">{t(`merges.refused.${refusalKey(fieldProblem)}`)}</Alert>
      )}
      {merge.isError && fieldProblem === undefined && reasonError === undefined ? (
        <ProblemAlert problem={merge.error} />
      ) : null}
      <form
        noValidate
        className="flex max-w-xl flex-col gap-3"
        onSubmit={(event) => {
          event.preventDefault();
          submit();
        }}
      >
        <Field
          id="merge-reason"
          label={t('merges.reason')}
          hint={t('merges.reasonHint')}
          error={
            reasonError === undefined
              ? undefined
              : t(`merges.reasonProblem.${reasonError === 'Size' ? 'Size' : 'Required'}`)
          }
          required
        >
          {(control) => (
            <Textarea
              {...control}
              value={reason}
              rows={3}
              onChange={(event) => {
                setReason(event.target.value);
              }}
            />
          )}
        </Field>
        <Button type="submit" className="w-fit" disabled={merge.isPending}>
          {merge.isPending
            ? t('merges.merging')
            : t('merges.confirm', { duplicate: other.patientNumber, kept: kept.patientNumber })}
        </Button>
      </form>
    </section>
  );
}

/** The message for a record the server wouldn't merge; any other reason reads as the last. */
function refusalKey(code: string): 'Merged' | 'HasMerges' | 'Unknown' {
  return code === 'Merged' || code === 'HasMerges' ? code : 'Unknown';
}
