import { useListAnalyzers } from '@labos/api-client/instruments';
import { useOutcome } from '@labos/api-client/outcomes';
import {
  getListQcControlIdsQueryKey,
  type QcControlId,
  type QcControlIdList,
  useListQcControlIds,
  useListQcMaterials,
  useSetQcControlId,
} from '@labos/api-client/quality';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
  Field,
  Input,
  Select,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useQcNames } from './qc-format';

/** The longest sample ID of a control (server: QcControlId.SAMPLE_ID). */
const MAX_SAMPLE_ID = 80;

/** Which material each sample ID an analyzer sends for a control is (REQ-QUAL-013, ADR-123). */
export function ControlIds() {
  const { t } = useTranslation(['quality', 'common']);
  const names = useQcNames();
  const queryClient = useQueryClient();
  const list = useListQcControlIds();
  const [done, setDone] = useOutcome();
  const kept = (controls: QcControlIdList) => {
    queryClient.setQueryData(getListQcControlIdsQueryKey(), controls);
  };
  const stop = useSetQcControlId({
    mutation: {
      onSuccess: (controls, { data }) => {
        kept(controls);
        setDone(t('setup.controls.stopped', { sampleId: data.sampleId }));
      },
    },
  });
  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h2 className="text-lg font-semibold">{t('setup.controls.title')}</h2>
        <p className="max-w-prose text-muted-foreground">{t('setup.controls.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {stop.error === null || done !== undefined ? null : <ProblemAlert problem={stop.error} />}
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : list.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('setup.controls.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <TableRow>
                <TableHeader>{t('setup.controls.analyzer')}</TableHeader>
                <TableHeader>{t('setup.controls.sampleId')}</TableHeader>
                <TableHeader>{t('setup.controls.material')}</TableHeader>
                <TableHeader>
                  <span className="sr-only">{t('setup.materials.actions')}</span>
                </TableHeader>
              </TableRow>
            </TableHead>
            <TableBody>
              {list.data.items.map((control) => (
                <TableRow key={`${control.analyzer.id}/${control.sampleId}`}>
                  <TableCell>{control.analyzer.name}</TableCell>
                  <TableCell className="font-mono">{control.sampleId}</TableCell>
                  <TableCell>{names.material(control.material)}</TableCell>
                  <TableCell>
                    <Button
                      size="sm"
                      variant="secondary"
                      disabled={stop.isPending}
                      aria-label={t('setup.controls.stopLabel', {
                        sampleId: control.sampleId,
                        analyzer: control.analyzer.name,
                      })}
                      onClick={() => {
                        setDone(undefined);
                        stop.mutate({ data: { analyzerId: control.analyzer.id, sampleId: control.sampleId } });
                      }}
                    >
                      {t('setup.controls.stop')}
                    </Button>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
        <ControlIdForm
          onSet={(controls, sampleId) => {
            kept(controls);
            setDone(t('setup.controls.saved', { sampleId }));
          }}
        />
      </CardContent>
    </Card>
  );
}

type Problems = Partial<Record<'sampleId' | 'material', string>>;

/** Says which material a sample ID is; setting one already set moves it, as a new lot does. */
function ControlIdForm({ onSet }: { onSet: (controls: QcControlIdList, sampleId: QcControlId['sampleId']) => void }) {
  const { t } = useTranslation('quality');
  const id = useId();
  const names = useQcNames();
  const analyzers = useListAnalyzers();
  const materials = useListQcMaterials({ includeRetired: false });
  const [chosenAnalyzer, setChosenAnalyzer] = useState<string>();
  const [chosenMaterial, setChosenMaterial] = useState<string>();
  const [sampleId, setSampleId] = useState('');
  const [problems, setProblems] = useState<Problems>({});
  const save = useSetQcControlId({
    mutation: {
      onSuccess: (controls, { data }) => {
        setSampleId('');
        onSet(controls, data.sampleId);
      },
    },
  });
  const usable = (analyzers.data?.items ?? []).filter((analyzer) => analyzer.status !== 'retired');
  const analyzerId = chosenAnalyzer ?? usable[0]?.id;
  const materialId = chosenMaterial ?? materials.data?.items[0]?.id;
  if (analyzers.isError) return <ProblemAlert problem={analyzers.error} onRetry={() => void analyzers.refetch()} />;
  if (analyzerId === undefined) return null;
  return (
    <form
      noValidate
      aria-label={t('setup.controls.set')}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const kept = sampleId.trim();
        const found: Problems = {};
        if (kept === '') found.sampleId = t('setup.controls.problems.sampleId');
        if (materialId === undefined) found.material = t('setup.targets.problems.material');
        setProblems(found);
        if (kept === '' || materialId === undefined) return;
        save.mutate({ data: { analyzerId, sampleId: kept, materialId } });
      }}
    >
      {save.error === null ? null : <ProblemAlert problem={save.error} />}
      <div className="flex flex-wrap gap-4">
        <Field id={`${id}-analyzer`} label={t('setup.controls.analyzer')} className="w-64" required>
          {(control) => (
            <Select
              {...control}
              value={analyzerId}
              onChange={(event) => {
                setChosenAnalyzer(event.target.value);
              }}
            >
              {usable.map((analyzer) => (
                <option key={analyzer.id} value={analyzer.id}>
                  {analyzer.name}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <Field
          id={`${id}-sample`}
          label={t('setup.controls.sampleId')}
          hint={t('setup.controls.sampleIdHint')}
          error={problems.sampleId}
          className="w-64"
          required
        >
          {(control) => (
            <Input
              {...control}
              value={sampleId}
              maxLength={MAX_SAMPLE_ID}
              autoComplete="off"
              onChange={(event) => {
                setSampleId(event.target.value);
              }}
            />
          )}
        </Field>
        <Field
          id={`${id}-material`}
          label={t('setup.controls.material')}
          error={problems.material}
          className="w-80"
          required
        >
          {(control) => (
            <Select
              {...control}
              value={materialId ?? ''}
              onChange={(event) => {
                setChosenMaterial(event.target.value);
              }}
            >
              {(materials.data?.items ?? []).map((material) => (
                <option key={material.id} value={material.id}>
                  {names.material(material)}
                </option>
              ))}
            </Select>
          )}
        </Field>
      </div>
      <div>
        <Button type="submit" disabled={save.isPending}>
          {t('setup.controls.set')}
        </Button>
      </div>
    </form>
  );
}
