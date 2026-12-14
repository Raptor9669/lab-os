import { zodResolver } from '@hookform/resolvers/zod';
import { ApiProblem } from '@labos/api-client';
import {
  getGetTestQueryKey,
  getListTestsQueryKey,
  type Test,
  type TestVersionForm,
  useGetTest,
  useSaveTestDraft,
} from '@labos/api-client/catalog';
import { Button, Card, CardContent, CardHeader } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate } from '@tanstack/react-router';
import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { testDraftRoute } from '../../app/router';
import { ScreenAccess } from '../../app/screen-access';
import { TESTS_FEATURE } from '../catalogue/permissions';
import { TestPermissions } from './permissions';
import { VersionFields } from './version-editor';
import { valuesOf, versionSchema, type VersionValues } from './version-form';

const STALE_VERSION = 'PLATFORM_STALE_VERSION';

export function TestDraftPage() {
  return (
    <ScreenAccess feature={TESTS_FEATURE} permission={TestPermissions.edit}>
      <DraftEditor />
    </ScreenAccess>
  );
}

function DraftEditor() {
  const { t } = useTranslation(['catalog', 'common']);
  const { testId } = testDraftRoute.useParams();
  const test = useGetTest(testId);
  // Each load of the test starts the form afresh; a refetch in the background never does.
  const [load, setLoad] = useState(0);
  useDocumentTitle(test.data?.code ?? t('tests.title'));

  if (test.isError) return <ProblemAlert problem={test.error} onRetry={() => void test.refetch()} />;
  if (test.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  return (
    <DraftForm
      key={load}
      test={test.data}
      onReload={() => {
        void test.refetch().then(() => {
          setLoad((count) => count + 1);
        });
      }}
    />
  );
}

/**
 * The draft of a test, or with none open, a new draft started from the active version. It saves
 * against the version of the test it was loaded from, so a change made meanwhile is never lost.
 */
function DraftForm({ test: loaded, onReload }: { test: Test; onReload: () => void }) {
  const { t } = useTranslation(['catalog', 'common']);
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [test] = useState(loaded);
  const base = test.draft ?? test.active;
  const form = useForm<VersionValues, unknown, TestVersionForm>({
    resolver: zodResolver(versionSchema),
    ...(base === undefined ? {} : { defaultValues: valuesOf(test.code, base) }),
    mode: 'onTouched',
  });
  const save = useSaveTestDraft({
    mutation: {
      onSuccess: (saved) => {
        queryClient.setQueryData(getGetTestQueryKey(saved.id), saved);
        void queryClient.invalidateQueries({ queryKey: getListTestsQueryKey() });
        void navigate({ to: '/tests/$testId', params: { testId: saved.id }, state: { testSaved: 'saved' } });
      },
    },
  });
  const problem = save.error;
  const latest = test.versions[0]?.number ?? 0;

  const submit = form.handleSubmit((data) => {
    save.mutate({ testId: test.id, data, headers: { 'If-Match': `"${String(test.version)}"` } });
  });

  return (
    <Card className="max-w-4xl">
      <CardHeader className="flex flex-col gap-1">
        <h1 className="text-xl font-semibold">
          {test.draft === undefined
            ? t('tests.editor.changeTitle', { code: test.code })
            : t('tests.editor.draftTitle', { code: test.code })}
        </h1>
        {test.draft === undefined && test.active !== undefined ? (
          <p className="text-muted-foreground">
            {t('tests.editor.changeIntro', { number: latest + 1, active: test.active.number })}
          </p>
        ) : null}
      </CardHeader>
      <CardContent>
        <form noValidate className="flex flex-col gap-6" onSubmit={(event) => void submit(event)}>
          {problem instanceof ApiProblem ? (
            <ProblemAlert problem={problem} {...(problem.code === STALE_VERSION ? { onRetry: onReload } : {})} />
          ) : null}
          <VersionFields form={form} problem={problem} disabled={save.isPending} />
          <div className="flex flex-wrap gap-3">
            <Button type="submit" disabled={save.isPending}>
              {save.isPending ? t('tests.editor.saving') : t('tests.editor.save')}
            </Button>
            <Button asChild variant="ghost">
              <Link to="/tests/$testId" params={{ testId: test.id }}>
                {t('common:actions.cancel')}
              </Link>
            </Button>
          </div>
        </form>
      </CardContent>
    </Card>
  );
}
