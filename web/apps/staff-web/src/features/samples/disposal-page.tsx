import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  getListDisposalsDueQueryKey,
  listSpecimens,
  type Specimen,
  useDisposeSpecimens,
  useListDisposalsDue,
  WasteCategory,
} from '@labos/api-client/specimen';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
  ChoiceGroup,
  Field,
  Input,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { SAMPLES_FEATURE, SamplePermissions } from './permissions';
import { SampleNote } from './sample-note';
import { SampleStatus } from './sample-status';
import { useTubeName } from './tube-name';

const CATEGORIES = Object.values(WasteCategory);
/** A sample ID as a scanner or a person types it: 10 digits; the server checks the last one. */
const SAMPLE_ID = /^[0-9]{10}$/;

export function DisposalPage() {
  const { t } = useTranslation('specimen');
  useDocumentTitle(t('disposal.title'));
  return (
    <ScreenAccess feature={SAMPLES_FEATURE} permission={SamplePermissions.dispose}>
      <Disposal />
    </ScreenAccess>
  );
}

/**
 * The bench's disposal (REQ-SPEC-011, ADR-064): the samples kept as long as the lab sets, with any
 * others added by their ID, disposed of together into the waste category they go to.
 */
function Disposal() {
  const { t } = useTranslation(['specimen', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const due = useListDisposalsDue();
  const [added, setAdded] = useState<Specimen[]>([]);
  const [left, setLeft] = useState<Set<string>>(new Set());
  const [category, setCategory] = useState<WasteCategory>();
  const [problem, setProblem] = useState<'categoryRequired' | 'noneChosen'>();
  const [done, setDone] = useState<string>();
  const [key, setKey] = useState(newIdempotencyKey);
  const categoryInput = useRef<HTMLInputElement>(null);
  const listed = [
    ...added,
    ...(due.data?.items ?? []).filter((sample) => !added.some((each) => each.id === sample.id)),
  ];
  const chosen = listed.filter((sample) => sample.keptFor === undefined && !left.has(sample.id));
  const dispose = useDisposeSpecimens({
    mutation: {
      onSuccess: (disposed, { data }) => {
        void queryClient.invalidateQueries({ queryKey: getListDisposalsDueQueryKey() });
        setAdded((list) => list.filter((sample) => !data.specimenIds.includes(sample.id)));
        setKey(newIdempotencyKey());
        setDone(t('disposal.done', { count: disposed.items.length, category: t(`categories.${data.category}`) }));
      },
    },
  });

  return (
    <Card className="max-w-6xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('disposal.title')}</h1>
        <p className="max-w-prose text-muted-foreground">{t('disposal.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        <AddSample
          listed={listed}
          onAdd={(sample) => {
            setDone(undefined);
            setAdded((list) => [sample, ...list]);
            setLeft((current) => {
              const next = new Set(current);
              next.delete(sample.id);
              return next;
            });
          }}
        />
        {due.isError ? (
          <ProblemAlert problem={due.error} onRetry={() => void due.refetch()} />
        ) : due.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : listed.length === 0 ? (
          <p className="text-muted-foreground">{t('disposal.empty')}</p>
        ) : (
          <form
            noValidate
            className="flex flex-col gap-4"
            onSubmit={(event) => {
              event.preventDefault();
              setDone(undefined);
              if (chosen.length === 0) {
                setProblem('noneChosen');
                return;
              }
              if (category === undefined) {
                setProblem('categoryRequired');
                categoryInput.current?.focus();
                return;
              }
              setProblem(undefined);
              dispose.mutate({
                data: { specimenIds: chosen.map((sample) => sample.id), category },
                headers: { 'Idempotency-Key': key },
              });
            }}
          >
            <MoreRows more={due.data.more} />
            <DueTable
              samples={listed}
              left={left}
              onToggle={(sample, keep) => {
                setLeft((current) => {
                  const next = new Set(current);
                  if (keep) next.delete(sample.id);
                  else next.add(sample.id);
                  return next;
                });
              }}
            />
            {dispose.error === null ? null : <ProblemAlert problem={dispose.error} />}
            {problem === 'noneChosen' ? <Alert tone="warning">{t('disposal.noneChosen')}</Alert> : null}
            <ChoiceGroup<WasteCategory>
              name={`${id}-category`}
              legend={t('disposal.category')}
              choices={CATEGORIES.map((value) => ({ value, label: t(`categories.${value}`) }))}
              value={category}
              onChange={(value) => {
                setCategory(value);
                setProblem(undefined);
              }}
              error={problem === 'categoryRequired' ? t('disposal.categoryRequired') : undefined}
              inputRef={categoryInput}
              required
            />
            <Button type="submit" variant="danger" className="w-fit" disabled={dispose.isPending}>
              {dispose.isPending ? t('disposal.submitting') : t('disposal.submit', { count: chosen.length })}
            </Button>
          </form>
        )}
      </CardContent>
    </Card>
  );
}

/** Adds a sample that isn't due, such as a rejected one, by its scanned or typed ID. */
function AddSample({ listed, onAdd }: { listed: Specimen[]; onAdd: (sample: Specimen) => void }) {
  const { t } = useTranslation('specimen');
  const id = useId();
  const [typed, setTyped] = useState('');
  const [message, setMessage] = useState<string>();
  const find = useMutation<Specimen | undefined, ApiProblem, string>({
    mutationFn: async (sampleId) => (await listSpecimens({ sampleId })).items[0],
    onSuccess: (sample, sampleId) => {
      if (sample === undefined) setMessage(t('disposal.notFound', { sampleId }));
      else if (listed.some((each) => each.id === sample.id)) setMessage(t('disposal.already', { sampleId }));
      else {
        setTyped('');
        onAdd(sample);
      }
    },
  });
  return (
    <form
      noValidate
      aria-label={t('disposal.add')}
      className="flex flex-wrap items-end gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        const sampleId = typed.trim();
        setMessage(undefined);
        if (!SAMPLE_ID.test(sampleId)) {
          setMessage(t('validation.sampleIdFormat'));
          return;
        }
        find.mutate(sampleId);
      }}
    >
      <Field id={`${id}-sample`} label={t('disposal.add')} error={message}>
        {(control) => (
          <Input
            {...control}
            value={typed}
            inputMode="numeric"
            autoComplete="off"
            maxLength={12}
            className="max-w-48 font-mono tabular-nums"
            onChange={(event) => {
              setTyped(event.target.value);
            }}
          />
        )}
      </Field>
      <Button type="submit" variant="secondary" disabled={find.isPending}>
        {t('disposal.addSubmit')}
      </Button>
      {find.error instanceof ApiProblem && find.error.errors.length === 0 ? (
        <ProblemAlert problem={find.error} />
      ) : null}
    </form>
  );
}

interface DueTableProps {
  samples: Specimen[];
  left: Set<string>;
  onToggle: (sample: Specimen, dispose: boolean) => void;
}

function DueTable({ samples, left, onToggle }: DueTableProps) {
  const { t } = useTranslation('specimen');
  const tubeName = useTubeName();
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>
            <span className="sr-only">{t('disposal.columns.choose')}</span>
          </TableHeader>
          <TableHeader>{t('disposal.columns.sampleId')}</TableHeader>
          <TableHeader>{t('disposal.columns.patient')}</TableHeader>
          <TableHeader>{t('disposal.columns.tube')}</TableHeader>
          <TableHeader>{t('disposal.columns.status')}</TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {samples.map((sample) => (
          <TableRow key={sample.id}>
            <TableCell>
              <input
                type="checkbox"
                className="size-5 shrink-0 accent-primary"
                checked={sample.keptFor === undefined && !left.has(sample.id)}
                disabled={sample.keptFor !== undefined}
                aria-label={t('disposal.choose', { sampleId: sample.sampleId })}
                onChange={(event) => {
                  onToggle(sample, event.target.checked);
                }}
              />
            </TableCell>
            <TableCell className="font-mono tabular-nums">{sample.sampleId}</TableCell>
            <TableCell>{sample.patient.fullName}</TableCell>
            <TableCell>{tubeName(sample)}</TableCell>
            <TableCell>
              <SampleStatus status={sample.status} /> <SampleNote sample={sample} />
              {sample.keptFor === undefined ? null : (
                <p className="text-sm text-muted-foreground">{t(`disposal.keep.${sample.keptFor}`)}</p>
              )}
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
