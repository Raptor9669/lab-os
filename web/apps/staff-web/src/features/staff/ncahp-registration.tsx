import { ApiProblem } from '@labos/api-client';
import {
  getGetStaffMemberQueryKey,
  getListStaffRegistrationsQueryKey,
  type StaffMember,
  useChangeNcahpRegistration,
} from '@labos/api-client/platform';
import { formatDate } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader, CardTitle, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { type SyntheticEvent, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** As the server allows. */
const MAX_NUMBER = 40;

interface NcahpRegistrationCardProps {
  member: StaffMember;
  canManage: boolean;
  /** Loads the account again, after someone else changed it. */
  onReload: () => void;
}

/** A technologist's registration with the allied and healthcare council (ADR-117), which the lab admin records. */
export function NcahpRegistrationCard({ member, canManage, onReload }: NcahpRegistrationCardProps) {
  const { t } = useTranslation('platform');
  const headingId = useId();
  // Which version the registration was saved as, so the form, started afresh from it, can say so.
  const [savedAs, setSavedAs] = useState<number>();
  const registration = member.ncahpRegistration;
  return (
    <Card aria-labelledby={headingId}>
      <CardHeader className="flex flex-col gap-2">
        <CardTitle id={headingId}>{t('ncahp.title')}</CardTitle>
        <p className="text-sm text-muted-foreground">{t('ncahp.intro')}</p>
      </CardHeader>
      <CardContent>
        {canManage ? (
          <RegistrationForm
            key={member.version}
            member={member}
            saved={savedAs === member.version}
            onSaved={setSavedAs}
            onReload={onReload}
          />
        ) : registration === undefined ? (
          <p>{t('ncahp.none')}</p>
        ) : (
          <p>{t('ncahp.recorded', { number: registration.number, date: formatDate(registration.validUntil) })}</p>
        )}
      </CardContent>
    </Card>
  );
}

interface RegistrationFormProps {
  member: StaffMember;
  /** Whether the registration was just saved as this version. */
  saved: boolean;
  onSaved: (version: number) => void;
  onReload: () => void;
}

function RegistrationForm({ member, saved, onSaved, onReload }: RegistrationFormProps) {
  const { t } = useTranslation('platform');
  const id = useId();
  const queryClient = useQueryClient();
  const [number, setNumber] = useState(member.ncahpRegistration?.number ?? '');
  const [validUntil, setValidUntil] = useState(member.ncahpRegistration?.validUntil ?? '');
  const save = useChangeNcahpRegistration({
    mutation: {
      onSuccess: (updated) => {
        onSaved(updated.version);
        queryClient.setQueryData(getGetStaffMemberQueryKey(updated.id), updated);
        void queryClient.invalidateQueries({ queryKey: getListStaffRegistrationsQueryKey() });
      },
    },
  });
  const stale = save.error instanceof ApiProblem && save.error.code === 'PLATFORM_STALE_VERSION';
  const badNumber =
    save.error instanceof ApiProblem && save.error.errors.some((error) => error.field === 'number')
      ? t('ncahp.numberInvalid')
      : undefined;

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    save.mutate({
      userId: member.id,
      data: { number: number.trim(), validUntil },
      headers: { 'If-Match': `"${String(member.version)}"` },
    });
  };

  return (
    <form aria-label={t('ncahp.title')} className="flex flex-col gap-4" onSubmit={submit}>
      {/* Saved unchanged, the account keeps its version, and the form isn't started afresh. */}
      {saved && (save.isIdle || save.isSuccess) ? <Alert tone="success">{t('ncahp.saved')}</Alert> : null}
      {save.error === null || badNumber !== undefined ? null : (
        <ProblemAlert problem={save.error} {...(stale ? { onRetry: onReload } : {})} />
      )}
      <div className="grid gap-4 sm:grid-cols-2">
        <Field id={`${id}-number`} label={t('ncahp.number')} error={badNumber} required>
          {(control) => (
            <Input
              {...control}
              value={number}
              maxLength={MAX_NUMBER}
              autoComplete="off"
              className="font-mono"
              onChange={(event) => {
                setNumber(event.target.value);
              }}
            />
          )}
        </Field>
        <Field id={`${id}-valid-until`} label={t('ncahp.validUntil')} required>
          {(control) => (
            <Input
              {...control}
              type="date"
              value={validUntil}
              onChange={(event) => {
                setValidUntil(event.target.value);
              }}
            />
          )}
        </Field>
      </div>
      <Button type="submit" className="w-fit" disabled={number.trim() === '' || validUntil === '' || save.isPending}>
        {t('ncahp.save')}
      </Button>
    </form>
  );
}
