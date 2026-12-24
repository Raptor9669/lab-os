import { ApiProblem } from '@labos/api-client';
import {
  getGetStaffMemberQueryKey,
  getListStaffQueryKey,
  type StaffMember,
  useRenameStaffMember,
} from '@labos/api-client/platform';
import { Alert, Button, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { type SyntheticEvent, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** As the server allows. */
const MAX_NAME = 100;

interface StaffNameFormProps {
  member: StaffMember;
  /** Whether the name was just saved as this version. */
  saved: boolean;
  onSaved: (version: number) => void;
  /** Loads the account again, after someone else changed it. */
  onReload: () => void;
}

/** Corrects the name the lab knows a staff member by (ADR-151). Their email, which they sign in with, can't be changed. */
export function StaffNameForm({ member, saved, onSaved, onReload }: StaffNameFormProps) {
  const { t } = useTranslation('platform');
  const id = useId();
  const queryClient = useQueryClient();
  const [name, setName] = useState(member.displayName);
  const save = useRenameStaffMember({
    mutation: {
      onSuccess: (updated) => {
        onSaved(updated.version);
        queryClient.setQueryData(getGetStaffMemberQueryKey(updated.id), updated);
        void queryClient.invalidateQueries({ queryKey: getListStaffQueryKey() });
      },
    },
  });
  const stale = save.error instanceof ApiProblem && save.error.code === 'PLATFORM_STALE_VERSION';
  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    save.mutate({
      userId: member.id,
      data: { displayName: name.trim() },
      headers: { 'If-Match': `"${String(member.version)}"` },
    });
  };
  return (
    <form aria-label={t('member.name')} className="flex flex-col gap-3" onSubmit={submit}>
      {saved && save.isIdle ? <Alert tone="success">{t('member.nameSaved')}</Alert> : null}
      {save.error === null ? null : <ProblemAlert problem={save.error} {...(stale ? { onRetry: onReload } : {})} />}
      <Field id={`${id}-name`} label={t('member.name')} hint={t('member.nameHint')} required>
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
      <Button
        type="submit"
        variant="secondary"
        className="w-fit"
        disabled={name.trim() === '' || name.trim() === member.displayName || save.isPending}
      >
        {save.isPending ? t('member.nameSaving') : t('member.nameSave')}
      </Button>
    </form>
  );
}
