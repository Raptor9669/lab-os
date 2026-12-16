import { ApiProblem } from '@labos/api-client';
import {
  Degree,
  getGetStaffMemberQueryKey,
  type StaffMember,
  type StaffProfile,
  Subject,
  useChangeStaffProfile,
} from '@labos/api-client/platform';
import { formatDate } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader, CardTitle, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** A profile as the server takes it (server: StaffProfileRules). */
const MAX_NAME = 100;
const MIN_COUNCIL = 2;
const MAX_COUNCIL = 100;
const COUNCIL_NUMBER = /^[A-Za-z0-9][A-Za-z0-9 ./-]{0,39}$/;
const MAX_COUNCIL_NUMBER = 40;

/** Every qualification the registry records: each degree in each subject, in that order. */
const QUALIFICATIONS = Object.values(Subject).flatMap((subject) =>
  Object.values(Degree).map((degree) => ({ degree, subject, key: `${degree}:${subject}` })),
);

type ProblemField = 'registeredName' | 'qualifications' | 'council' | 'number';
type Problems = Partial<Record<ProblemField, ProblemField>>;

interface StaffProfileCardProps {
  member: StaffMember;
  canManage: boolean;
  /** Loads the account again, after someone else changed it. */
  onReload: () => void;
}

/**
 * What the staff registry holds of a staff member (ADR-047): the name their council registers them
 * under, their postgraduate qualifications and their council registration. The signatory engine
 * reads it to decide which reports they may sign. The lab admin records it; others only see it.
 */
export function StaffProfileCard({ member, canManage, onReload }: StaffProfileCardProps) {
  const { t } = useTranslation('platform');
  const headingId = useId();
  // Which version the profile was saved as, so the form, started afresh from it, can say so.
  const [savedAs, setSavedAs] = useState<number>();
  return (
    <Card aria-labelledby={headingId}>
      <CardHeader className="flex flex-col gap-2">
        <CardTitle id={headingId}>{t('profile.title')}</CardTitle>
        <p className="text-sm text-muted-foreground">{t('profile.intro')}</p>
      </CardHeader>
      <CardContent>
        {canManage ? (
          // The form starts from the version loaded, so a change made meanwhile starts it afresh.
          <ProfileForm
            key={member.version}
            member={member}
            saved={savedAs === member.version}
            onSaved={setSavedAs}
            onReload={onReload}
          />
        ) : (
          <ProfileView profile={member.profile} />
        )}
      </CardContent>
    </Card>
  );
}

function ProfileView({ profile }: { profile: StaffProfile | undefined }) {
  const { t } = useTranslation('platform');
  if (profile === undefined) return <p>{t('profile.none')}</p>;
  const registration = profile.councilRegistration;
  return (
    <dl className="grid grid-cols-[max-content_1fr] gap-x-6 gap-y-2 text-sm">
      <dt className="text-muted-foreground">{t('profile.registeredName')}</dt>
      <dd>{profile.registeredName}</dd>
      <dt className="text-muted-foreground">{t('profile.qualifications')}</dt>
      <dd>
        {profile.qualifications.length === 0
          ? t('profile.noQualifications')
          : profile.qualifications.map((it) => t(`profile.qualification.${it.degree}.${it.subject}`)).join(', ')}
      </dd>
      <dt className="text-muted-foreground">{t('profile.councilRegistration')}</dt>
      <dd>
        {registration === undefined
          ? t('profile.noRegistration')
          : registration.validUntil === undefined
            ? t('profile.registration', { council: registration.council, number: registration.number })
            : t('profile.registrationUntil', {
                council: registration.council,
                number: registration.number,
                date: formatDate(registration.validUntil),
              })}
      </dd>
    </dl>
  );
}

interface ProfileFormProps {
  member: StaffMember;
  /** Whether the profile was just saved as this version. */
  saved: boolean;
  onSaved: (version: number) => void;
  onReload: () => void;
}

function ProfileForm({ member, saved, onSaved, onReload }: ProfileFormProps) {
  const { t } = useTranslation('platform');
  const id = useId();
  const queryClient = useQueryClient();
  const profile = member.profile;
  const [name, setName] = useState(profile?.registeredName ?? '');
  const [qualifications, setQualifications] = useState<ReadonlySet<string>>(
    new Set(profile?.qualifications.map((it) => `${it.degree}:${it.subject}`)),
  );
  const [council, setCouncil] = useState(profile?.councilRegistration?.council ?? '');
  const [number, setNumber] = useState(profile?.councilRegistration?.number ?? '');
  const [validUntil, setValidUntil] = useState(profile?.councilRegistration?.validUntil ?? '');
  const [problems, setProblems] = useState<Problems>({});
  // Set once the form is sent again, so the word that it was saved goes until the next save says so.
  const [sending, setSending] = useState(false);
  const save = useChangeStaffProfile({
    mutation: {
      // A change starts the form afresh from the new version, as the server keeps it: trimmed, with
      // runs of spaces made one. A save that changed nothing keeps the version and this form.
      onSuccess: (updated) => {
        onSaved(updated.version);
        setSending(false);
        queryClient.setQueryData(getGetStaffMemberQueryKey(updated.id), updated);
      },
      onError: (error) => {
        if (error instanceof ApiProblem) setProblems(fromServer(error));
      },
    },
  });
  const placed = save.error instanceof ApiProblem && save.error.errors.length > 0;
  const stale = save.error instanceof ApiProblem && save.error.code === STALE_VERSION;
  const problem = (field: ProblemField) => (problems[field] === undefined ? undefined : t(`profile.problems.${field}`));

  return (
    <form
      noValidate
      aria-label={t('profile.title')}
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        setSending(true);
        const found = check(name, council, number);
        setProblems(found);
        if (Object.keys(found).length > 0) return;
        const typedCouncil = council.trim();
        save.mutate({
          userId: member.id,
          data: {
            registeredName: name,
            qualifications: QUALIFICATIONS.filter((it) => qualifications.has(it.key)).map(({ degree, subject }) => ({
              degree,
              subject,
            })),
            ...(typedCouncil === ''
              ? {}
              : {
                  councilRegistration: {
                    council: typedCouncil,
                    number: number.trim(),
                    ...(validUntil === '' ? {} : { validUntil }),
                  },
                }),
          },
          headers: { 'If-Match': `"${String(member.version)}"` },
        });
      }}
    >
      {saved && !sending ? <Alert tone="success">{t('profile.saved')}</Alert> : null}
      {save.error === null || placed ? null : (
        <ProblemAlert problem={save.error} {...(stale ? { onRetry: onReload } : {})} />
      )}
      <Field
        id={`${id}-name`}
        label={t('profile.registeredName')}
        hint={t('profile.registeredNameHint')}
        error={problem('registeredName')}
        required
      >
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
      <fieldset className="flex flex-col gap-2" aria-describedby={`${id}-qualifications-hint`}>
        <legend className="mb-1 text-sm font-medium">{t('profile.qualifications')}</legend>
        <p id={`${id}-qualifications-hint`} className="text-xs text-muted-foreground">
          {t('profile.qualificationsHint')}
        </p>
        {problem('qualifications') === undefined ? null : (
          <p className="text-sm font-medium text-danger">{problem('qualifications')}</p>
        )}
        <div className="grid gap-2 sm:grid-cols-2">
          {QUALIFICATIONS.map(({ degree, subject, key }) => (
            <div key={key} className="flex items-center gap-3 rounded-md bg-muted px-3 py-2">
              <input
                id={`${id}-${key}`}
                type="checkbox"
                className="size-5 shrink-0 accent-primary"
                checked={qualifications.has(key)}
                onChange={(event) => {
                  const next = new Set(qualifications);
                  if (event.target.checked) next.add(key);
                  else next.delete(key);
                  setQualifications(next);
                }}
              />
              <label htmlFor={`${id}-${key}`} className="cursor-pointer">
                {t(`profile.qualification.${degree}.${subject}`)}
              </label>
            </div>
          ))}
        </div>
      </fieldset>
      <fieldset className="flex flex-col gap-4">
        <legend className="mb-1 text-sm font-medium">{t('profile.councilRegistration')}</legend>
        <div className="grid gap-4 sm:grid-cols-2">
          <Field
            id={`${id}-council`}
            label={t('profile.council')}
            hint={t('profile.councilHint')}
            error={problem('council')}
          >
            {(control) => (
              <Input
                {...control}
                value={council}
                maxLength={MAX_COUNCIL}
                autoComplete="off"
                onChange={(event) => {
                  setCouncil(event.target.value);
                }}
              />
            )}
          </Field>
          <Field id={`${id}-number`} label={t('profile.number')} error={problem('number')}>
            {(control) => (
              <Input
                {...control}
                value={number}
                maxLength={MAX_COUNCIL_NUMBER}
                autoComplete="off"
                className="font-mono"
                onChange={(event) => {
                  setNumber(event.target.value);
                }}
              />
            )}
          </Field>
          <Field id={`${id}-valid-until`} label={t('profile.validUntil')} hint={t('profile.validUntilHint')}>
            {(control) => (
              <Input
                {...control}
                type="date"
                value={validUntil}
                className="max-w-xs"
                onChange={(event) => {
                  setValidUntil(event.target.value);
                }}
              />
            )}
          </Field>
        </div>
      </fieldset>
      <Button type="submit" className="w-fit" disabled={save.isPending}>
        {save.isPending ? t('profile.saving') : t('profile.save')}
      </Button>
    </form>
  );
}

/** What the server would refuse, so the form says so before sending: the same rules as StaffProfileRules. */
function check(name: string, council: string, number: string): Problems {
  const typedName = name.trim().replace(/\s+/g, ' ');
  const typedCouncil = council.trim().replace(/\s+/g, ' ');
  const typedNumber = number.trim().replace(/\s+/g, ' ');
  const registering = typedCouncil !== '' || typedNumber !== '';
  return {
    ...(typedName === '' || typedName.length > MAX_NAME ? { registeredName: 'registeredName' } : {}),
    ...(registering && (typedCouncil.length < MIN_COUNCIL || typedCouncil.length > MAX_COUNCIL)
      ? { council: 'council' }
      : {}),
    ...(registering && !COUNCIL_NUMBER.test(typedNumber) ? { number: 'number' } : {}),
  };
}

/** The fields the server refused, each with what to tell the user. */
function fromServer(problem: ApiProblem): Problems {
  const found: Problems = {};
  for (const error of problem.errors) {
    if (error.field === 'registeredName') found.registeredName = 'registeredName';
    if (error.field.startsWith('qualifications')) found.qualifications = 'qualifications';
    if (error.field === 'councilRegistration.council') found.council = 'council';
    if (error.field === 'councilRegistration.number') found.number = 'number';
  }
  return found;
}

const STALE_VERSION = 'PLATFORM_STALE_VERSION';
