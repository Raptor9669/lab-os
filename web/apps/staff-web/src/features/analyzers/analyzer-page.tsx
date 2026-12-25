import { useListTests } from '@labos/api-client/catalog';
import {
  type Analyzer,
  type AnalyzerDetails,
  getGetAnalyzerQueryKey,
  type TestMapping,
  useApproveInterfaceValidation,
  useApproveTestMapping,
  useGetAnalyzer,
  useRetireAnalyzer,
  useRetireTestMapping,
} from '@labos/api-client/instruments';
import { latestProblem, useOutcome } from '@labos/api-client/outcomes';
import { formatDateTime, formatUnit } from '@labos/i18n';
import {
  Alert,
  Badge,
  type BadgeProps,
  Button,
  Card,
  CardContent,
  CardHeader,
  Field,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
  Textarea,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useParams } from '@tanstack/react-router';
import { type ReactNode, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { AnalyzerForm } from './analyzer-form';
import { ANALYZER_TONES } from './analyzers-page';
import { AnalyzerMessages } from './analyzer-messages';
import { MappingForm } from './mapping-form';
import { ANALYZERS_FEATURE, AnalyzerPermissions } from './permissions';

/** The longest evidence the server takes (server: ManageAnalyzers.MAX_EVIDENCE). */
const EVIDENCE_LENGTH = 2000;

const MAPPING_TONES: Record<TestMapping['status'], NonNullable<BadgeProps['tone']>> = {
  draft: 'warning',
  approved: 'success',
  retired: 'neutral',
};

export function AnalyzerPage() {
  const { t } = useTranslation('instruments');
  useDocumentTitle(t('analyzer.title'));
  return (
    <ScreenAccess feature={ANALYZERS_FEATURE} permission={AnalyzerPermissions.view}>
      <AnalyzerScreen />
    </ScreenAccess>
  );
}

function AnalyzerScreen() {
  const { t } = useTranslation(['instruments', 'common']);
  const { analyzerId } = useParams({ from: '/analyzers/$analyzerId' });
  const details = useGetAnalyzer(analyzerId);
  const canViewMessages = useCan(AnalyzerPermissions.viewMessages);
  if (details.isError) return <ProblemAlert problem={details.error} onRetry={() => void details.refetch()} />;
  if (details.isPending)
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  return (
    <div className="flex flex-col gap-6">
      <AnalyzerCard details={details.data} />
      <MappingsCard details={details.data} />
      {canViewMessages ? <AnalyzerMessages analyzerId={analyzerId} /> : null}
    </div>
  );
}

/** Puts [changed] in the screen's copy of its analyzer, as the server answered. */
function useShowAnalyzer(analyzerId: string) {
  const queryClient = useQueryClient();
  return (change: (details: AnalyzerDetails) => AnalyzerDetails) => {
    queryClient.setQueryData<AnalyzerDetails>(getGetAnalyzerQueryKey(analyzerId), (details) =>
      details === undefined ? details : change(details),
    );
  };
}

/** The analyzer, how it is reached, and the admin's and the signatory's actions on it. */
function AnalyzerCard({ details }: { details: AnalyzerDetails }) {
  const { analyzer } = details;
  const { t } = useTranslation(['instruments', 'common']);
  const titleId = useId();
  const clock = useLabClock();
  const show = useShowAnalyzer(analyzer.id);
  const canManage = useCan(AnalyzerPermissions.manage);
  const canApprove = useCan(AnalyzerPermissions.approveInterfaces);
  const [changing, setChanging] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [done, setDone] = useOutcome();
  const changed = (next: Analyzer, message: string) => {
    show((before) => ({ ...before, analyzer: next }));
    setDone(message);
  };
  const retire = useRetireAnalyzer({
    mutation: {
      onSuccess: (retired) => {
        setConfirming(false);
        changed(retired, t('analyzer.retired', { name: retired.name }));
      },
    },
  });
  const active = analyzer.status !== 'retired';

  return (
    <Card aria-labelledby={titleId} className="max-w-5xl">
      <CardHeader className="flex flex-row flex-wrap items-center gap-3">
        <h1 id={titleId} className="text-xl font-semibold">
          {analyzer.name}
        </h1>
        <Badge tone={ANALYZER_TONES[analyzer.status]}>{t(`analyzers.status.${analyzer.status}`)}</Badge>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {analyzer.status === 'validating' ? <Alert tone="warning">{t('analyzer.validatingNote')}</Alert> : null}
        {retire.error === null || done !== undefined ? null : <ProblemAlert problem={retire.error} />}
        <dl className="grid gap-x-6 gap-y-4 sm:grid-cols-3">
          <Detail term={t('analyzer.details.model')}>{`${analyzer.make} ${analyzer.model}`}</Detail>
          <Detail term={t('analyzer.details.link')}>
            <span className="font-mono text-sm">
              {t(`analyzers.links.${analyzer.link.mode}`, {
                host: analyzer.link.host,
                port: analyzer.link.serial?.port ?? analyzer.link.port,
                baudRate: analyzer.link.serial?.baudRate,
              })}
            </span>
          </Detail>
          <Detail term={t('analyzer.details.dialect')}>{t(`analyzers.dialects.${analyzer.dialect}`)}</Detail>
          {analyzer.link.ordersPort === undefined ? null : (
            <Detail term={t('analyzer.details.ordersPort')}>
              <span className="font-mono text-sm tabular-nums">{analyzer.link.ordersPort}</span>
            </Detail>
          )}
          {analyzer.liveSince === undefined ? null : (
            <Detail term={t('analyzer.details.liveSince')}>{formatDateTime(analyzer.liveSince, clock)}</Detail>
          )}
        </dl>
        {canApprove && analyzer.status === 'validating' ? (
          <InterfaceApproval
            analyzer={analyzer}
            onApproved={(live) => {
              changed(live, t('analyzer.approved', { name: live.name }));
            }}
          />
        ) : null}
        {!canManage || !active ? null : changing ? (
          <AnalyzerForm
            analyzer={analyzer}
            onCancel={() => {
              setChanging(false);
            }}
            onSaved={(saved) => {
              setChanging(false);
              changed(saved, t('analyzer.saved', { name: saved.name }));
            }}
          />
        ) : confirming ? (
          <div role="group" aria-labelledby={`${titleId}-retire`} className="flex flex-col gap-3">
            <p id={`${titleId}-retire`} className="font-medium">
              {t('analyzer.retireQuestion', { name: analyzer.name })}
            </p>
            <div className="flex gap-3">
              <Button
                variant="danger"
                disabled={retire.isPending}
                onClick={() => {
                  retire.mutate({ analyzerId: analyzer.id, headers: { 'If-Match': `"${String(analyzer.version)}"` } });
                }}
              >
                {retire.isPending ? t('analyzer.retiring') : t('analyzer.retireConfirm')}
              </Button>
              <Button
                variant="secondary"
                disabled={retire.isPending}
                onClick={() => {
                  setConfirming(false);
                }}
              >
                {t('common:actions.cancel')}
              </Button>
            </div>
          </div>
        ) : (
          <div className="flex gap-3">
            <Button
              variant="secondary"
              onClick={() => {
                setDone(undefined);
                setChanging(true);
              }}
            >
              {t('analyzer.change')}
            </Button>
            <Button
              variant="ghost"
              className="text-danger"
              onClick={() => {
                setDone(undefined);
                setConfirming(true);
              }}
            >
              {t('analyzer.retire')}
            </Button>
          </div>
        )}
      </CardContent>
    </Card>
  );
}

/** The signatory's approval of the interface validation, with its evidence (plan §4.3): the analyzer goes live. */
function InterfaceApproval({ analyzer, onApproved }: { analyzer: Analyzer; onApproved: (live: Analyzer) => void }) {
  const { t } = useTranslation('instruments');
  const id = useId();
  const [evidence, setEvidence] = useState('');
  const [missing, setMissing] = useState(false);
  const approve = useApproveInterfaceValidation({ mutation: { onSuccess: onApproved } });
  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-3 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const text = evidence.trim();
        setMissing(text === '');
        if (text === '') return;
        approve.mutate({
          analyzerId: analyzer.id,
          data: { evidence: text },
          headers: { 'If-Match': `"${String(analyzer.version)}"` },
        });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('analyzer.approval.title')}
      </h2>
      <Field
        id={`${id}-evidence`}
        label={t('analyzer.approval.evidence')}
        hint={t('analyzer.approval.evidenceHint')}
        error={missing ? t('analyzer.approval.evidenceRequired') : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            value={evidence}
            rows={4}
            maxLength={EVIDENCE_LENGTH}
            onChange={(event) => {
              setEvidence(event.target.value);
            }}
          />
        )}
      </Field>
      {approve.error === null ? null : <ProblemAlert problem={approve.error} />}
      <Button type="submit" className="w-fit" disabled={approve.isPending}>
        {approve.isPending ? t('analyzer.approval.approving') : t('analyzer.approval.approve')}
      </Button>
    </form>
  );
}

/** Which of the analyzer's codes go to which parameter of which test: drafted by the admin, approved by the signatory. */
function MappingsCard({ details }: { details: AnalyzerDetails }) {
  const { analyzer, mappings } = details;
  const { t } = useTranslation('instruments');
  const titleId = useId();
  const show = useShowAnalyzer(analyzer.id);
  const tests = useListTests();
  const canManage = useCan(AnalyzerPermissions.manage);
  const canApprove = useCan(AnalyzerPermissions.approveMappings);
  const [drafting, setDrafting] = useState(false);
  const [done, setDone] = useOutcome();
  const replace = (mapping: TestMapping, message: string) => {
    show((before) => ({
      ...before,
      mappings: before.mappings.map((each) => (each.id === mapping.id ? mapping : each)),
    }));
    setDone(message);
  };
  const approve = useApproveTestMapping({
    mutation: {
      onSuccess: (approved) => {
        replace(approved, t('mappings.approved', { code: approved.code }));
      },
    },
  });
  const retire = useRetireTestMapping({
    mutation: {
      onSuccess: (retired) => {
        replace(retired, t('mappings.retired', { code: retired.code }));
      },
    },
  });
  const testOf = (testId: string) => tests.data?.items.find((each) => each.id === testId);
  const active = analyzer.status !== 'retired';
  const pending = approve.isPending || retire.isPending;
  const problem = latestProblem(approve, retire);

  return (
    <Card aria-labelledby={titleId} className="max-w-5xl">
      <CardHeader className="flex flex-col gap-1">
        <h2 id={titleId} className="text-lg font-semibold">
          {t('mappings.title')}
        </h2>
        <p className="text-muted-foreground">{t('mappings.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {problem === null ? null : <ProblemAlert problem={problem} />}
        {mappings.length === 0 ? (
          <p className="text-muted-foreground">{t('mappings.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('mappings.columns.code')}</TableHeader>
                <TableHeader>{t('mappings.columns.test')}</TableHeader>
                <TableHeader>{t('mappings.columns.parameter')}</TableHeader>
                <TableHeader>{t('mappings.columns.status')}</TableHeader>
                <TableHeader>
                  <span className="sr-only">{t('mappings.columns.actions')}</span>
                </TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {mappings.map((mapping) => {
                const test = testOf(mapping.testId);
                const ifMatch = { 'If-Match': `"${String(mapping.version)}"` };
                return (
                  <TableRow key={mapping.id}>
                    <TableCell className="font-mono">{mapping.code}</TableCell>
                    <TableCell>{test === undefined ? '—' : `${test.name} (${test.code})`}</TableCell>
                    <TableCell>
                      <span className="font-mono">{mapping.parameterCode}</span>
                      {mapping.unitWhenNone === undefined ? null : (
                        <span className="block text-sm text-muted-foreground">
                          {t('mappings.unitWhenNone', { unit: formatUnit(mapping.unitWhenNone) })}
                        </span>
                      )}
                      {mapping.unitSpellings === undefined ? null : (
                        <span className="block text-sm text-muted-foreground">
                          {t('mappings.unitSpellings', { spellings: mapping.unitSpellings.join(', ') })}
                        </span>
                      )}
                    </TableCell>
                    <TableCell>
                      <Badge tone={MAPPING_TONES[mapping.status]}>{t(`mappings.status.${mapping.status}`)}</Badge>
                    </TableCell>
                    <TableCell className="text-right">
                      {canApprove && mapping.status === 'draft' ? (
                        <Button
                          size="sm"
                          disabled={pending}
                          aria-label={t('mappings.approveLabel', { code: mapping.code })}
                          onClick={() => {
                            setDone(undefined);
                            approve.mutate({ mappingId: mapping.id, headers: ifMatch });
                          }}
                        >
                          {t('mappings.approve')}
                        </Button>
                      ) : null}{' '}
                      {canManage && mapping.status !== 'retired' ? (
                        <Button
                          variant="ghost"
                          size="sm"
                          disabled={pending}
                          aria-label={t('mappings.retireLabel', { code: mapping.code })}
                          onClick={() => {
                            setDone(undefined);
                            retire.mutate({ mappingId: mapping.id, headers: ifMatch });
                          }}
                        >
                          {t('mappings.retire')}
                        </Button>
                      ) : null}
                    </TableCell>
                  </TableRow>
                );
              })}
            </TableBody>
          </Table>
        )}
        {!canManage || !active ? null : drafting ? (
          <MappingForm
            analyzer={analyzer}
            tests={tests.data?.items ?? []}
            onCancel={() => {
              setDrafting(false);
            }}
            onDrafted={(drafted) => {
              show((before) => ({ ...before, mappings: [...before.mappings, drafted] }));
              setDrafting(false);
              setDone(t('mappings.drafted', { code: drafted.code }));
            }}
          />
        ) : (
          <Button
            variant="secondary"
            className="w-fit"
            onClick={() => {
              setDone(undefined);
              setDrafting(true);
            }}
          >
            {t('mappings.add')}
          </Button>
        )}
      </CardContent>
    </Card>
  );
}

function Detail({ term, children }: { term: string; children: ReactNode }) {
  return (
    <div className="flex flex-col gap-1">
      <dt className="text-sm text-muted-foreground">{term}</dt>
      <dd>{children}</dd>
    </div>
  );
}
