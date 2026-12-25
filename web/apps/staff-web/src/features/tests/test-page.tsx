import { ApiProblem } from '@labos/api-client';
import {
  getGetTestQueryKey,
  getListTestsQueryKey,
  type Test,
  type TestVersion,
  TestReviewDecision,
  useGetTest,
  useReviewTestDraft,
  useSetTestRetirement,
} from '@labos/api-client/catalog';
import { useOutcome } from '@labos/api-client/outcomes';
import { formatDateTime } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader, CardTitle, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useRouterState } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { testRoute } from '../../app/router';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { TESTS_FEATURE } from '../catalogue/permissions';
import { ResultPermissions } from '../results/permissions';
import { TestPermissions } from './permissions';
import { StatusBadge, VersionView } from './version-view';

const MAX_NOTE_LENGTH = 500;
const STALE_VERSION = 'PLATFORM_STALE_VERSION';

export function TestPage() {
  return (
    <ScreenAccess feature={TESTS_FEATURE} readable permission={TestPermissions.view}>
      <TestDetails />
    </ScreenAccess>
  );
}

/**
 * One test: its draft, if one is open, for the pathologist to review against the active version
 * shown below it, and every version it has had (ADR-037).
 */
function TestDetails() {
  const { t } = useTranslation(['catalog', 'common']);
  const { testId } = testRoute.useParams();
  const saved = useRouterState({ select: (state) => state.location.state.testSaved });
  const test = useGetTest(testId);
  const canEdit = useCan(TestPermissions.edit);
  const canCorrectRanges = useCan(ResultPermissions.correctRanges);
  const clock = useLabClock();
  const [notice, setNotice] = useOutcome();
  const current = test.data;
  useDocumentTitle(current?.code ?? t('tests.title'));

  if (test.isError) return <ProblemAlert problem={test.error} onRetry={() => void test.refetch()} />;
  if (current === undefined) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  const name = (current.active ?? current.draft)?.name ?? '';
  return (
    <div className="flex max-w-5xl flex-col gap-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-xl font-semibold">
          {current.code} · {name}
        </h1>
        <div className="flex flex-wrap gap-2">
          {canCorrectRanges && current.active !== undefined ? (
            <Button asChild variant="secondary">
              <Link to="/tests/$testId/range-corrections" params={{ testId: current.id }}>
                {t('tests.page.rangeCorrections')}
              </Link>
            </Button>
          ) : null}
          {canEdit ? (
            <Button asChild variant="secondary">
              <Link to="/tests/$testId/draft" params={{ testId: current.id }}>
                {current.draft === undefined ? t('tests.page.change') : t('tests.page.editDraft')}
              </Link>
            </Button>
          ) : null}
        </div>
      </header>
      {notice === undefined && saved !== undefined ? (
        <Alert tone="success">
          {saved === 'created' ? t('tests.done.created', { code: current.code }) : t('tests.done.saved')}
        </Alert>
      ) : null}
      {notice === undefined ? null : <Alert tone="success">{notice}</Alert>}
      {current.draft === undefined ? null : (
        <Draft test={current} draft={current.draft} onReviewed={setNotice} onReload={() => void test.refetch()} />
      )}
      {current.retiredAt === undefined ? null : (
        <Alert tone="warning">
          {t('tests.retirement.retired', { date: formatDateTime(current.retiredAt, clock) })}
        </Alert>
      )}
      <VersionCard title={t('tests.page.active')} version={current.active} />
      {canEdit ? <Retirement test={current} onDone={setNotice} onReload={() => void test.refetch()} /> : null}
      <History test={current} />
    </div>
  );
}

interface RetirementProps {
  test: Test;
  onDone: (notice: string) => void;
  onReload: () => void;
}

/** Stops ordering a test the lab no longer does, or orders it again (ADR-148). It asks once before stopping. */
function Retirement({ test, onDone, onReload }: RetirementProps) {
  const { t } = useTranslation(['catalog', 'common']);
  const queryClient = useQueryClient();
  const [asking, setAsking] = useState(false);
  const retired = test.retiredAt !== undefined;
  const change = useSetTestRetirement({
    mutation: {
      onSuccess: (updated) => {
        queryClient.setQueryData(getGetTestQueryKey(updated.id), updated);
        void queryClient.invalidateQueries({ queryKey: getListTestsQueryKey() });
        setAsking(false);
        onDone(
          t(updated.retiredAt === undefined ? 'tests.retirement.restoredNotice' : 'tests.retirement.retiredNotice', {
            code: updated.code,
          }),
        );
      },
    },
  });
  const save = () => {
    change.mutate({
      testId: test.id,
      data: { retired: !retired },
      headers: { 'If-Match': `"${String(test.version)}"` },
    });
  };
  return (
    <div className="flex flex-col items-start gap-3">
      {change.error === null ? null : (
        <ProblemAlert problem={change.error} {...(change.error.code === STALE_VERSION ? { onRetry: onReload } : {})} />
      )}
      {asking ? (
        <>
          <p className="max-w-prose">{t('tests.retirement.ask', { code: test.code })}</p>
          <div className="flex gap-2">
            <Button variant="danger" disabled={change.isPending} onClick={save}>
              {t('tests.retirement.confirm')}
            </Button>
            <Button
              variant="ghost"
              disabled={change.isPending}
              onClick={() => {
                setAsking(false);
              }}
            >
              {t('common:actions.cancel')}
            </Button>
          </div>
        </>
      ) : (
        <Button
          variant="secondary"
          disabled={change.isPending}
          onClick={() => {
            if (retired) save();
            else setAsking(true);
          }}
        >
          {t(retired ? 'tests.retirement.restore' : 'tests.retirement.retire')}
        </Button>
      )}
    </div>
  );
}

interface DraftProps {
  test: Test;
  draft: TestVersion;
  onReviewed: (notice: string) => void;
  onReload: () => void;
}

function Draft({ test, draft, onReviewed, onReload }: DraftProps) {
  const { t } = useTranslation('catalog');
  const headingId = useId();
  const canApprove = useCan(TestPermissions.approve);
  return (
    <Card aria-labelledby={headingId}>
      <CardHeader className="flex flex-row flex-wrap items-center gap-3">
        <CardTitle id={headingId}>{t('tests.page.draft', { number: draft.number })}</CardTitle>
        <StatusBadge status={draft.status} />
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <VersionView version={draft} />
        {canApprove && draft.status === 'draft' ? (
          <Review test={test} draft={draft} onReviewed={onReviewed} onReload={onReload} />
        ) : null}
        {canApprove && draft.status === 'rejected' ? (
          <p className="text-sm text-muted-foreground">{t('tests.review.rejectedFirst')}</p>
        ) : null}
      </CardContent>
    </Card>
  );
}

/** The pathologist's approval, with an optional note, or rejection, with its reason. */
function Review({ test, draft, onReviewed, onReload }: DraftProps) {
  const { t } = useTranslation(['catalog', 'common']);
  const noteId = useId();
  const gapsId = useId();
  const queryClient = useQueryClient();
  const [decision, setDecision] = useState<TestReviewDecision>();
  const [note, setNote] = useState('');
  const [reasonMissing, setReasonMissing] = useState(false);
  const [gapsReason, setGapsReason] = useState('');
  const [gapsReasonMissing, setGapsReasonMissing] = useState(false);
  const review = useReviewTestDraft({
    mutation: {
      onSuccess: (updated, { data }) => {
        queryClient.setQueryData(getGetTestQueryKey(updated.id), updated);
        void queryClient.invalidateQueries({ queryKey: getListTestsQueryKey() });
        onReviewed(
          data.decision === TestReviewDecision.approve
            ? t('tests.done.approved', { number: draft.number })
            : t('tests.done.rejected'),
        );
      },
    },
  });
  const problem = review.error;

  if (decision === undefined) {
    return (
      <div className="flex flex-wrap gap-2">
        <Button
          onClick={() => {
            setDecision(TestReviewDecision.approve);
          }}
        >
          {t('tests.review.approve')}
        </Button>
        <Button
          variant="secondary"
          onClick={() => {
            setDecision(TestReviewDecision.reject);
          }}
        >
          {t('tests.review.reject')}
        </Button>
      </div>
    );
  }
  const rejecting = decision === TestReviewDecision.reject;
  // Whoever a range leaves out gets a value with no flag, so the pathologist says why that is right (ADR-129).
  const gaps = !rejecting && draft.parameters.some((parameter) => parameter.rangeGaps !== undefined);
  return (
    <form
      noValidate
      className="flex flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        const text = note.trim();
        if (rejecting && text === '') {
          setReasonMissing(true);
          return;
        }
        const whyGaps = gapsReason.trim();
        if (gaps && whyGaps === '') {
          setGapsReasonMissing(true);
          return;
        }
        review.mutate({
          testId: test.id,
          data: {
            decision,
            ...(text === '' ? {} : { note: text }),
            ...(gaps ? { rangeGapsReason: whyGaps } : {}),
          },
          headers: { 'If-Match': `"${String(test.version)}"` },
        });
      }}
    >
      {problem instanceof ApiProblem ? (
        <ProblemAlert problem={problem} {...(problem.code === STALE_VERSION ? { onRetry: onReload } : {})} />
      ) : null}
      {gaps ? (
        <Field
          id={gapsId}
          label={t('tests.review.rangeGaps')}
          hint={t('tests.review.rangeGapsHint')}
          {...(gapsReasonMissing ? { error: t('tests.review.reasonRequired') } : {})}
          required
        >
          {(control) => (
            <Textarea
              {...control}
              value={gapsReason}
              rows={2}
              maxLength={MAX_NOTE_LENGTH}
              onChange={(event) => {
                setGapsReason(event.target.value);
                setGapsReasonMissing(false);
              }}
            />
          )}
        </Field>
      ) : null}
      <Field
        id={noteId}
        label={rejecting ? t('tests.review.reason') : t('tests.review.note')}
        hint={rejecting ? t('tests.review.reasonHint') : t('tests.review.noteHint')}
        {...(reasonMissing && rejecting ? { error: t('tests.review.reasonRequired') } : {})}
        required={rejecting}
      >
        {(control) => (
          <Textarea
            {...control}
            value={note}
            rows={2}
            maxLength={MAX_NOTE_LENGTH}
            onChange={(event) => {
              setNote(event.target.value);
              setReasonMissing(false);
            }}
          />
        )}
      </Field>
      <div className="flex flex-wrap gap-2">
        <Button type="submit" variant={rejecting ? 'danger' : 'primary'} disabled={review.isPending}>
          {rejecting ? t('tests.review.confirmReject') : t('tests.review.confirmApprove', { number: draft.number })}
        </Button>
        <Button
          variant="ghost"
          disabled={review.isPending}
          onClick={() => {
            setDecision(undefined);
            setReasonMissing(false);
          }}
        >
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}

function VersionCard({ title, version }: { title: string; version: TestVersion | undefined }) {
  const { t } = useTranslation('catalog');
  const headingId = useId();
  return (
    <Card aria-labelledby={headingId}>
      <CardHeader className="flex flex-row flex-wrap items-center gap-3">
        <CardTitle id={headingId}>{title}</CardTitle>
        {version === undefined ? null : (
          <span className="text-sm text-muted-foreground">{t('tests.versionNumber', { number: version.number })}</span>
        )}
      </CardHeader>
      <CardContent>
        {version === undefined ? (
          <p className="text-muted-foreground">{t('tests.page.noActive')}</p>
        ) : (
          <VersionView version={version} />
        )}
      </CardContent>
    </Card>
  );
}

function History({ test }: { test: Test }) {
  const { t } = useTranslation('catalog');
  const headingId = useId();
  const clock = useLabClock();
  return (
    <Card aria-labelledby={headingId}>
      <CardHeader>
        <CardTitle id={headingId}>{t('tests.page.versions')}</CardTitle>
      </CardHeader>
      <CardContent>
        <ul className="flex flex-col divide-y divide-border">
          {test.versions.map((version) => (
            <li key={version.number} className="flex flex-wrap items-center gap-3 py-2">
              <Link
                to="/tests/$testId/versions/$versionNumber"
                params={{ testId: test.id, versionNumber: String(version.number) }}
                className="font-medium text-primary underline-offset-4 hover:underline"
              >
                {t('tests.versionNumber', { number: version.number })}
              </Link>
              <StatusBadge status={version.status} />
              {version.approvedAt === undefined ? null : (
                <span className="text-sm text-muted-foreground">
                  {t('tests.page.approvedOn', { date: formatDateTime(version.approvedAt, clock) })}
                </span>
              )}
            </li>
          ))}
        </ul>
      </CardContent>
    </Card>
  );
}
