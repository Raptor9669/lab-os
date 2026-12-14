import { zodResolver } from '@hookform/resolvers/zod';
import { newIdempotencyKey } from '@labos/api-client';
import { getGetTestQueryKey, getListTestsQueryKey, type NewTest, useCreateTest } from '@labos/api-client/catalog';
import { Button, Card, CardContent, CardHeader, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate } from '@tanstack/react-router';
import { useEffect, useId, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { TESTS_FEATURE } from '../catalogue/permissions';
import { TestPermissions } from './permissions';
import { VersionFields } from './version-editor';
import { emptyVersion, isValidationKey, limits, newTestSchema, type VersionValues } from './version-form';

export function NewTestPage() {
  const { t } = useTranslation('catalog');
  useDocumentTitle(t('tests.editor.newTitle'));
  return (
    <ScreenAccess feature={TESTS_FEATURE} permission={TestPermissions.edit}>
      <NewTestForm />
    </ScreenAccess>
  );
}

/**
 * Adds a test with its first version, a draft for the pathologist to approve. One idempotency key
 * covers the form, so a retry after a lost response never adds the test twice.
 */
function NewTestForm() {
  const { t } = useTranslation(['catalog', 'common']);
  const id = useId();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [idempotencyKey] = useState(newIdempotencyKey);
  const form = useForm<VersionValues, unknown, NewTest>({
    resolver: zodResolver(newTestSchema),
    defaultValues: emptyVersion(),
    mode: 'onTouched',
  });
  const create = useCreateTest({
    mutation: {
      onSuccess: (test) => {
        queryClient.setQueryData(getGetTestQueryKey(test.id), test);
        void queryClient.invalidateQueries({ queryKey: getListTestsQueryKey() });
        void navigate({ to: '/tests/$testId', params: { testId: test.id }, state: { testSaved: 'created' } });
      },
    },
  });
  const codeError = form.formState.errors.code?.message;

  useEffect(() => {
    form.setFocus('code');
  }, [form]);

  const submit = form.handleSubmit((data) => {
    create.mutate({ data, headers: { 'Idempotency-Key': idempotencyKey } });
  });

  return (
    <Card className="max-w-4xl">
      <CardHeader>
        <h1 className="text-xl font-semibold">{t('tests.editor.newTitle')}</h1>
      </CardHeader>
      <CardContent>
        <form noValidate className="flex flex-col gap-6" onSubmit={(event) => void submit(event)}>
          {create.error === null ? null : <ProblemAlert problem={create.error} />}
          <Field
            id={`${id}-code`}
            label={t('tests.editor.code')}
            hint={t('tests.editor.codeHint')}
            error={
              codeError === undefined
                ? undefined
                : isValidationKey(codeError)
                  ? t(`tests.validation.${codeError}`)
                  : t('common:errors.fallback')
            }
            className="max-w-xs"
            required
          >
            {(control) => (
              <Input
                {...control}
                {...form.register('code')}
                maxLength={limits.code}
                autoComplete="off"
                spellCheck={false}
                className="uppercase"
              />
            )}
          </Field>
          <VersionFields form={form} problem={create.error} disabled={create.isPending} />
          <div className="flex flex-wrap gap-3">
            <Button type="submit" disabled={create.isPending}>
              {create.isPending ? t('tests.editor.saving') : t('tests.editor.save')}
            </Button>
            <Button asChild variant="ghost">
              <Link to="/tests">{t('common:actions.cancel')}</Link>
            </Button>
          </div>
        </form>
      </CardContent>
    </Card>
  );
}
