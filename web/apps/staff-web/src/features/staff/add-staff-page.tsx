import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import { getListStaffQueryKey, type NewStaffMember, useAddStaffMember, useListSites } from '@labos/api-client/platform';
import { Alert, Button, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { StaffPermissions } from './permissions';
import { type GrantKey, grantsOf } from './roles';
import { RolesField } from './roles-field';

export function AddStaffPage() {
  return (
    <ScreenAccess permission={StaffPermissions.manage}>
      <AddStaff />
    </ScreenAccess>
  );
}

const MAX_NAME = 100;
const MAX_EMAIL = 254;
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

/** Problems the server reports at a field, rather than above the button. */
const AT_EMAIL = 'PLATFORM_STAFF_MEMBER_EXISTS';
const LIMIT_REACHED = 'PLATFORM_PLAN_LIMIT_REACHED';

interface AddProblems {
  name?: string;
  email?: string;
  roles?: string;
}

/**
 * Adding someone to the lab's staff with the roles they need (guide §8.1, §22.3). Sent again after a
 * lost reply, the same person is added once.
 */
function AddStaff() {
  const { t } = useTranslation(['platform', 'common']);
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const sites = useListSites();
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [roles, setRoles] = useState<ReadonlySet<GrantKey>>(new Set());
  const [problems, setProblems] = useState<AddProblems>({});
  const nameRef = useRef<HTMLInputElement>(null);
  const emailRef = useRef<HTMLInputElement>(null);
  const rolesRef = useRef<HTMLInputElement>(null);
  const attempt = useRef<{ body: string; key: string }>(undefined);
  const add = useAddStaffMember({
    mutation: {
      onSuccess: (member) => {
        void queryClient.invalidateQueries({ queryKey: getListStaffQueryKey() });
        void navigate({ to: '/staff/$userId', params: { userId: member.id }, state: { justAdded: true } });
      },
      onError: (problem) => {
        if (problem instanceof ApiProblem && problem.code === AT_EMAIL) {
          setProblems({ email: t(`common:errors.${AT_EMAIL}`) });
          emailRef.current?.focus();
        }
      },
    },
  });
  useDocumentTitle(t('add.title'));

  const submit = () => {
    const found: AddProblems = {
      ...(name.trim() === '' ? { name: t('add.problems.required') } : {}),
      ...(email.trim() === ''
        ? { email: t('add.problems.required') }
        : EMAIL.test(email.trim())
          ? {}
          : { email: t('add.problems.email') }),
      ...(roles.size === 0 ? { roles: t('rolesField.required') } : {}),
    };
    setProblems(found);
    const first = [
      [found.name, nameRef],
      [found.email, emailRef],
      [found.roles, rolesRef],
    ].find(([problem]) => problem !== undefined)?.[1];
    if (first !== undefined) {
      (first as typeof nameRef).current?.focus();
      return;
    }
    const data: NewStaffMember = {
      displayName: name.trim(),
      email: email.trim().toLowerCase(),
      roles: grantsOf(roles),
    };
    // The same person sent again, after a lost reply, is added once; a changed form is a new request.
    const body = JSON.stringify(data);
    if (attempt.current?.body !== body) attempt.current = { body, key: newIdempotencyKey() };
    add.mutate({ data, headers: { 'Idempotency-Key': attempt.current.key } });
  };

  const error = add.error instanceof ApiProblem && add.error.code !== AT_EMAIL ? add.error : undefined;
  return (
    <div className="flex max-w-2xl flex-col gap-6">
      <header className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('add.title')}</h1>
        <p className="text-muted-foreground">{t('add.intro')}</p>
      </header>
      <form
        noValidate
        className="flex flex-col gap-5"
        onSubmit={(event) => {
          event.preventDefault();
          submit();
        }}
      >
        <Field id="name" label={t('add.name')} hint={t('add.nameHint')} error={problems.name} required>
          {(control) => (
            <Input
              {...control}
              ref={nameRef}
              value={name}
              maxLength={MAX_NAME}
              autoComplete="off"
              onChange={(event) => {
                setName(event.target.value);
              }}
            />
          )}
        </Field>
        <Field id="email" label={t('add.email')} hint={t('add.emailHint')} error={problems.email} required>
          {(control) => (
            <Input
              {...control}
              ref={emailRef}
              type="email"
              value={email}
              maxLength={MAX_EMAIL}
              autoComplete="off"
              spellCheck={false}
              onChange={(event) => {
                setEmail(event.target.value);
              }}
            />
          )}
        </Field>
        {sites.isError ? <ProblemAlert problem={sites.error} onRetry={() => void sites.refetch()} /> : null}
        <RolesField
          sites={sites.data?.items ?? []}
          value={roles}
          onChange={setRoles}
          error={problems.roles}
          inputRef={rolesRef}
          disabled={sites.isPending}
        />
        {error === undefined ? null : error.code === LIMIT_REACHED ? (
          <Alert tone="danger">{t('add.problems.limit')}</Alert>
        ) : (
          <ProblemAlert problem={error} />
        )}
        <Button type="submit" className="w-fit" disabled={add.isPending}>
          {add.isPending ? t('add.submitting') : t('add.submit')}
        </Button>
      </form>
    </div>
  );
}
