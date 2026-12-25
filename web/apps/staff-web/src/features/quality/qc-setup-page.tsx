import { newIdempotencyKey } from '@labos/api-client';
import { type TestSummary, useListTests } from '@labos/api-client/catalog';
import { useGetAnalyzer, useListAnalyzers } from '@labos/api-client/instruments';
import { useOutcome } from '@labos/api-client/outcomes';
import {
  getGetQcRuleSetQueryKey,
  getListQcMaterialsQueryKey,
  getListQcTargetsQueryKey,
  type QcMaterial,
  type QcRuleCode,
  type QcTarget,
  useAddQcMaterial,
  useGetQcRuleSet,
  useListQcMaterials,
  useListQcTargets,
  useRetireQcMaterial,
  useSetQcRuleSet,
  useSetQcTarget,
} from '@labos/api-client/quality';
import { formatDate, formatDateTime, formatUnit, parseDate, todayInIst } from '@labos/i18n';
import {
  Alert,
  Badge,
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
  Textarea,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { QUALITY_FEATURE, QualityPermissions } from './permissions';
import { ControlIds } from './qc-control-ids';
import { QcRequirementCard } from './qc-requirement-card';
import { byParameterAndLevel, DECIMAL, REJECTION_RULES, useQcNames } from './qc-format';

/** A material's levels (server: QcMaterial.LEVELS). */
const LEVELS = [1, 2, 3, 4, 5, 6] as const;
const MAX_NAME = 100;
const MAX_LOT = 40;
const MAX_SOURCE = 500;

/**
 * QC set-up (ADR-083), for signatories and the quality manager: the control materials the lab
 * runs, its own targets for each parameter an analyzer measures, and the rules each test uses.
 */
export function QcSetupPage() {
  const { t } = useTranslation('quality');
  useDocumentTitle(t('setup.title'));
  return (
    <ScreenAccess feature={QUALITY_FEATURE} permission={QualityPermissions.configure}>
      <div className="flex max-w-5xl flex-col gap-6">
        <header className="flex flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('setup.title')}</h1>
          <p className="max-w-prose text-muted-foreground">{t('setup.intro')}</p>
        </header>
        <Materials />
        <Targets />
        <ControlIds />
        <Rules />
        <QcRequirementCard />
      </div>
    </ScreenAccess>
  );
}

function Materials() {
  const { t } = useTranslation(['quality', 'common']);
  const id = useId();
  const names = useQcNames();
  const queryClient = useQueryClient();
  const [includeRetired, setIncludeRetired] = useState(false);
  const [done, setDone] = useOutcome();
  const list = useListQcMaterials({ includeRetired });
  const retire = useRetireQcMaterial({
    mutation: {
      onSuccess: (retired) => {
        void queryClient.invalidateQueries({ queryKey: getListQcMaterialsQueryKey().slice(0, 1) });
        setDone(t('setup.materials.retiredDone', { material: names.material(retired) }));
      },
    },
  });
  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h2 className="text-lg font-semibold">{t('setup.materials.title')}</h2>
        <label htmlFor={`${id}-retired`} className="flex items-center gap-2 text-sm">
          <input
            id={`${id}-retired`}
            type="checkbox"
            className="size-4 accent-primary"
            checked={includeRetired}
            onChange={(event) => {
              setIncludeRetired(event.target.checked);
            }}
          />
          {t('setup.materials.showRetired')}
        </label>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {retire.error === null || done !== undefined ? null : <ProblemAlert problem={retire.error} />}
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : list.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('setup.materials.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <TableRow>
                <TableHeader>{t('setup.materials.name')}</TableHeader>
                <TableHeader>{t('setup.materials.lot')}</TableHeader>
                <TableHeader>{t('setup.materials.level')}</TableHeader>
                <TableHeader>{t('setup.materials.expiresOn')}</TableHeader>
                <TableHeader>{t('setup.materials.status')}</TableHeader>
                <TableHeader>
                  <span className="sr-only">{t('setup.materials.actions')}</span>
                </TableHeader>
              </TableRow>
            </TableHead>
            <TableBody>
              {list.data.items.map((material) => (
                <TableRow key={material.id}>
                  <TableCell>{material.name}</TableCell>
                  <TableCell className="font-mono">{material.lot}</TableCell>
                  <TableCell className="tabular-nums">{material.level}</TableCell>
                  <TableCell className="tabular-nums">{formatDate(material.expiresOn)}</TableCell>
                  <TableCell>
                    <Badge tone={material.retired ? 'neutral' : 'success'}>
                      {material.retired ? t('setup.materials.retired') : t('setup.materials.inUse')}
                    </Badge>
                  </TableCell>
                  <TableCell>
                    {material.retired ? null : (
                      <Button
                        size="sm"
                        variant="secondary"
                        disabled={retire.isPending}
                        aria-label={t('setup.materials.retire', { material: names.material(material) })}
                        onClick={() => {
                          setDone(undefined);
                          retire.mutate({
                            materialId: material.id,
                            headers: { 'If-Match': `"${String(material.version)}"` },
                          });
                        }}
                      >
                        {t('setup.materials.retireShort')}
                      </Button>
                    )}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
        <MaterialForm
          onAdded={(material) => {
            setDone(t('setup.materials.added', { material: names.material(material) }));
          }}
        />
      </CardContent>
    </Card>
  );
}

type MaterialField = 'name' | 'lot' | 'expiresOn';

/** Adds a control material (REQ-QUAL-001): its name, lot, level and expiry, which isn't past. */
function MaterialForm({ onAdded }: { onAdded: (material: QcMaterial) => void }) {
  const { t } = useTranslation(['quality', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [key, setKey] = useState(newIdempotencyKey);
  const [name, setName] = useState('');
  const [lot, setLot] = useState('');
  const [level, setLevel] = useState('1');
  const [expiresOn, setExpiresOn] = useState('');
  const [problems, setProblems] = useState<Partial<Record<MaterialField, string>>>({});
  const add = useAddQcMaterial({
    mutation: {
      onSuccess: (material) => {
        void queryClient.invalidateQueries({ queryKey: getListQcMaterialsQueryKey().slice(0, 1) });
        setName('');
        setLot('');
        setExpiresOn('');
        setKey(newIdempotencyKey());
        onAdded(material);
      },
    },
  });
  return (
    <form
      noValidate
      aria-label={t('setup.materials.add')}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const expiry = parseDate(expiresOn);
        const found: Partial<Record<MaterialField, string>> = {};
        if (name.trim() === '') found.name = t('setup.materials.problems.name');
        if (lot.trim() === '') found.lot = t('setup.materials.problems.lot');
        if (expiry === undefined || expiry < todayInIst()) found.expiresOn = t('setup.materials.problems.expiresOn');
        setProblems(found);
        if (Object.keys(found).length > 0 || expiry === undefined) return;
        add.mutate({
          data: { name: name.trim(), lot: lot.trim(), level: Number(level), expiresOn: expiry },
          headers: { 'Idempotency-Key': key },
        });
      }}
    >
      {add.error === null ? null : <ProblemAlert problem={add.error} />}
      <div className="flex flex-wrap gap-4">
        <Field id={`${id}-name`} label={t('setup.materials.name')} error={problems.name} className="w-64" required>
          {(control) => (
            <Input
              {...control}
              value={name}
              maxLength={MAX_NAME}
              autoComplete="off"
              onChange={(event) => {
                setName(event.target.value);
              }}
            />
          )}
        </Field>
        <Field id={`${id}-lot`} label={t('setup.materials.lot')} error={problems.lot} className="w-40" required>
          {(control) => (
            <Input
              {...control}
              value={lot}
              maxLength={MAX_LOT}
              autoComplete="off"
              onChange={(event) => {
                setLot(event.target.value);
              }}
            />
          )}
        </Field>
        <Field id={`${id}-level`} label={t('setup.materials.level')} className="w-28" required>
          {(control) => (
            <Select
              {...control}
              value={level}
              onChange={(event) => {
                setLevel(event.target.value);
              }}
            >
              {LEVELS.map((each) => (
                <option key={each} value={each}>
                  {each}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <Field
          id={`${id}-expires`}
          label={t('setup.materials.expiresOn')}
          hint={t('common:period.dateHint')}
          error={problems.expiresOn}
          className="w-44"
          required
        >
          {(control) => (
            <Input
              {...control}
              value={expiresOn}
              inputMode="numeric"
              autoComplete="off"
              onChange={(event) => {
                setExpiresOn(event.target.value);
              }}
            />
          )}
        </Field>
      </div>
      <div>
        <Button type="submit" disabled={add.isPending}>
          {add.isPending ? t('setup.materials.adding') : t('setup.materials.add')}
        </Button>
      </div>
    </form>
  );
}

function Targets() {
  const { t } = useTranslation(['quality', 'common']);
  const clock = useLabClock();
  const names = useQcNames();
  const list = useListQcTargets();
  const [done, setDone] = useOutcome();
  const targets = [...(list.data?.items ?? [])].sort(
    (a, b) => a.analyzer.name.localeCompare(b.analyzer.name) || byParameterAndLevel(a, b),
  );
  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h2 className="text-lg font-semibold">{t('setup.targets.title')}</h2>
        <p className="max-w-prose text-muted-foreground">{t('setup.targets.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : targets.length === 0 ? (
          <p className="text-muted-foreground">{t('setup.targets.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <TableRow>
                <TableHeader>{t('setup.targets.columns.analyzer')}</TableHeader>
                <TableHeader>{t('setup.targets.columns.test')}</TableHeader>
                <TableHeader>{t('setup.targets.columns.parameter')}</TableHeader>
                <TableHeader>{t('setup.targets.columns.material')}</TableHeader>
                <TableHeader>{t('setup.targets.columns.target')}</TableHeader>
                <TableHeader>{t('setup.targets.columns.source')}</TableHeader>
                <TableHeader>{t('setup.targets.columns.setAt')}</TableHeader>
              </TableRow>
            </TableHead>
            <TableBody>
              {targets.map((target) => (
                <TableRow key={target.id}>
                  <TableCell>{target.analyzer.name}</TableCell>
                  <TableCell>{names.test(target.test)}</TableCell>
                  <TableCell>{names.parameter(target)}</TableCell>
                  <TableCell>{names.material(target.material)}</TableCell>
                  <TableCell className="tabular-nums">
                    {t('target', { mean: target.mean, sd: target.sd, unit: formatUnit(target.unit) })}
                  </TableCell>
                  <TableCell className="max-w-xs">{target.source}</TableCell>
                  <TableCell>{formatDateTime(target.setAt, clock)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
        <TargetForm
          onSet={() => {
            setDone(t('setup.targets.saved'));
          }}
        />
      </CardContent>
    </Card>
  );
}

type TargetField = 'parameter' | 'material' | 'mean' | 'sd' | 'source';

/**
 * Sets a target (REQ-QUAL-002): the lab's own mean and SD of a parameter an analyzer measures by an
 * approved mapping, for one control material. The server checks the parameter is numeric.
 */
function TargetForm({ onSet }: { onSet: (target: QcTarget) => void }) {
  const { t } = useTranslation(['quality', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const analyzers = useListAnalyzers();
  const tests = useListTests();
  const materials = useListQcMaterials();
  const usable = (analyzers.data?.items ?? []).filter((each) => each.status !== 'retired');
  const [key, setKey] = useState(newIdempotencyKey);
  const [analyzerId, setAnalyzerId] = useState('');
  const [mapping, setMapping] = useState('');
  const [materialId, setMaterialId] = useState('');
  const [mean, setMean] = useState('');
  const [sd, setSd] = useState('');
  const [source, setSource] = useState('');
  const [problems, setProblems] = useState<Partial<Record<TargetField, string>>>({});
  const chosenAnalyzer = analyzerId === '' ? usable[0]?.id : analyzerId;
  const details = useGetAnalyzer(chosenAnalyzer ?? '', { query: { enabled: chosenAnalyzer !== undefined } });
  const set = useSetQcTarget({
    mutation: {
      onSuccess: (target) => {
        void queryClient.invalidateQueries({ queryKey: getListQcTargetsQueryKey().slice(0, 1) });
        setMean('');
        setSd('');
        setSource('');
        setKey(newIdempotencyKey());
        onSet(target);
      },
    },
  });
  if (usable.length === 0) return null;

  const testOf = (testId: string): TestSummary | undefined => tests.data?.items.find((each) => each.id === testId);
  const parameters = (details.data?.mappings ?? [])
    .filter((each) => each.status === 'approved')
    .map((each) => ({ key: `${each.testId}/${each.parameterCode}`, testId: each.testId, code: each.parameterCode }))
    .filter((each, index, all) => all.findIndex((other) => other.key === each.key) === index);
  const parameter = parameters.find((each) => each.key === mapping) ?? parameters[0];
  const material = (materials.data?.items ?? []).find((each) => each.id === materialId) ?? materials.data?.items[0];

  return (
    <form
      noValidate
      aria-label={t('setup.targets.set')}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const found: Partial<Record<TargetField, string>> = {};
        if (parameter === undefined) found.parameter = t('setup.targets.noParameters');
        if (material === undefined) found.material = t('setup.targets.problems.material');
        if (!DECIMAL.test(mean.trim())) found.mean = t('setup.targets.problems.mean');
        if (!DECIMAL.test(sd.trim()) || Number(sd.trim()) <= 0) found.sd = t('setup.targets.problems.sd');
        if (source.trim() === '') found.source = t('setup.targets.problems.source');
        setProblems(found);
        if (Object.keys(found).length > 0 || parameter === undefined || material === undefined) return;
        set.mutate({
          data: {
            analyzerId: chosenAnalyzer ?? '',
            testId: parameter.testId,
            parameterCode: parameter.code,
            materialId: material.id,
            mean: Number(mean.trim()),
            sd: Number(sd.trim()),
            source: source.trim(),
          },
          headers: { 'Idempotency-Key': key },
        });
      }}
    >
      {set.error === null ? null : <ProblemAlert problem={set.error} />}
      <div className="flex flex-wrap gap-4">
        <Field id={`${id}-analyzer`} label={t('setup.targets.analyzer')} className="w-56" required>
          {(control) => (
            <Select
              {...control}
              value={chosenAnalyzer}
              onChange={(event) => {
                setAnalyzerId(event.target.value);
                setMapping('');
              }}
            >
              {usable.map((each) => (
                <option key={each.id} value={each.id}>
                  {each.name}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <Field
          id={`${id}-parameter`}
          label={t('setup.targets.parameter')}
          error={problems.parameter}
          className="w-64"
          required
        >
          {(control) => (
            <Select
              {...control}
              value={parameter?.key ?? ''}
              disabled={parameters.length === 0}
              onChange={(event) => {
                setMapping(event.target.value);
              }}
            >
              {parameters.map((each) => (
                <option key={each.key} value={each.key}>
                  {t('setup.targets.parameterOption', {
                    test: testOf(each.testId)?.code ?? each.testId,
                    parameter: each.code,
                  })}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <Field
          id={`${id}-material`}
          label={t('setup.targets.material')}
          error={problems.material}
          className="w-72"
          required
        >
          {(control) => (
            <Select
              {...control}
              value={material?.id ?? ''}
              disabled={material === undefined}
              onChange={(event) => {
                setMaterialId(event.target.value);
              }}
            >
              {(materials.data?.items ?? []).map((each) => (
                <option key={each.id} value={each.id}>
                  {t('material', { name: each.name, lot: each.lot, level: each.level })}
                </option>
              ))}
            </Select>
          )}
        </Field>
      </div>
      {details.isSuccess && parameters.length === 0 ? (
        <p className="text-muted-foreground">{t('setup.targets.noParameters')}</p>
      ) : null}
      <div className="flex flex-wrap gap-4">
        <Field id={`${id}-mean`} label={t('setup.targets.mean')} error={problems.mean} className="w-36" required>
          {(control) => (
            <Input
              {...control}
              value={mean}
              inputMode="decimal"
              maxLength={20}
              autoComplete="off"
              onChange={(event) => {
                setMean(event.target.value);
              }}
            />
          )}
        </Field>
        <Field id={`${id}-sd`} label={t('setup.targets.sd')} error={problems.sd} className="w-36" required>
          {(control) => (
            <Input
              {...control}
              value={sd}
              inputMode="decimal"
              maxLength={20}
              autoComplete="off"
              onChange={(event) => {
                setSd(event.target.value);
              }}
            />
          )}
        </Field>
      </div>
      <Field
        id={`${id}-source`}
        label={t('setup.targets.source')}
        hint={t('setup.targets.sourceHint')}
        error={problems.source}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            value={source}
            rows={2}
            maxLength={MAX_SOURCE}
            onChange={(event) => {
              setSource(event.target.value);
            }}
          />
        )}
      </Field>
      <div>
        <Button type="submit" disabled={set.isPending}>
          {set.isPending ? t('setup.targets.setting') : t('setup.targets.set')}
        </Button>
      </div>
    </form>
  );
}

/** The rejection rules each test uses (REQ-QUAL-004), for the tests with targets. */
function Rules() {
  const { t } = useTranslation('quality');
  const id = useId();
  const names = useQcNames();
  const list = useListQcTargets();
  const tests = [...new Map((list.data?.items ?? []).map((target) => [target.test.id, target.test])).values()].sort(
    (a, b) => names.test(a).localeCompare(names.test(b)),
  );
  const [chosen, setChosen] = useState('');
  const test = tests.find((each) => each.id === chosen) ?? tests[0];
  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h2 className="text-lg font-semibold">{t('setup.rules.title')}</h2>
        <p className="max-w-prose text-muted-foreground">{t('setup.rules.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {test === undefined ? (
          <p className="text-muted-foreground">{t('setup.targets.empty')}</p>
        ) : (
          <>
            <Field id={`${id}-test`} label={t('setup.rules.test')} className="w-72">
              {(control) => (
                <Select
                  {...control}
                  value={test.id}
                  onChange={(event) => {
                    setChosen(event.target.value);
                  }}
                >
                  {tests.map((each) => (
                    <option key={each.id} value={each.id}>
                      {names.test(each)}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
            <RuleForm key={test.id} testId={test.id} testName={names.test(test)} />
          </>
        )}
      </CardContent>
    </Card>
  );
}

function RuleForm({ testId, testName }: { testId: string; testName: string }) {
  const { t } = useTranslation(['quality', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const current = useGetQcRuleSet(testId);
  const [picked, setPicked] = useState<Set<QcRuleCode>>();
  const [problem, setProblem] = useState<string>();
  const [done, setDone] = useOutcome();
  const save = useSetQcRuleSet({
    mutation: {
      onSuccess: (saved) => {
        queryClient.setQueryData(getGetQcRuleSetQueryKey(testId), saved);
        setPicked(undefined);
        setDone(t('setup.rules.saved', { test: testName }));
      },
    },
  });
  if (current.isError) return <ProblemAlert problem={current.error} onRetry={() => void current.refetch()} />;
  if (current.isPending) return <p className="text-muted-foreground">{t('common:status.loading')}</p>;
  const rules = picked ?? new Set(current.data.rules);
  return (
    <form
      noValidate
      aria-label={t('setup.rules.title')}
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        setDone(undefined);
        if (rules.size === 0) {
          setProblem(t('setup.rules.noneChosen'));
          return;
        }
        setProblem(undefined);
        save.mutate({ testId, data: { rules: REJECTION_RULES.filter((rule) => rules.has(rule)) } });
      }}
    >
      {done === undefined ? null : <Alert tone="success">{done}</Alert>}
      {save.error === null ? null : <ProblemAlert problem={save.error} />}
      {current.data.chosen ? null : <p className="text-muted-foreground">{t('setup.rules.byDefault')}</p>}
      <fieldset aria-describedby={problem === undefined ? undefined : `${id}-error`} className="flex flex-col gap-2">
        <legend className="mb-2 font-medium">{t('setup.rules.legend')}</legend>
        {REJECTION_RULES.map((rule) => (
          <label key={rule} htmlFor={`${id}-${rule}`} className="flex items-center gap-2">
            <input
              id={`${id}-${rule}`}
              type="checkbox"
              className="size-4 accent-primary"
              checked={rules.has(rule)}
              onChange={(event) => {
                const next = new Set(rules);
                if (event.target.checked) next.add(rule);
                else next.delete(rule);
                setPicked(next);
              }}
            />
            {t(`setup.rules.describe.${rule}`)}
          </label>
        ))}
        {problem === undefined ? null : (
          <p id={`${id}-error`} className="text-sm text-danger">
            {problem}
          </p>
        )}
      </fieldset>
      <div>
        <Button type="submit" disabled={save.isPending}>
          {save.isPending ? t('setup.rules.saving') : t('setup.rules.save')}
        </Button>
      </div>
    </form>
  );
}
