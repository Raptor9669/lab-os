import { zodResolver } from '@hookform/resolvers/zod';
import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  AgeInputUnit,
  ContactRelationship,
  getFindPatientMatchesQueryOptions,
  type PatientMatch,
  type PatientRegistration,
  Sex,
  useFindPatientMatches,
  useRegisterPatient,
} from '@labos/api-client/identity';
import { todayInIst } from '@labos/i18n';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
  ChoiceGroup,
  cn,
  Field,
  Input,
  Select,
  Textarea,
} from '@labos/ui';
import { keepPreviousData, useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate, useRouterState } from '@tanstack/react-router';
import { useEffect, useMemo, useState } from 'react';
import {
  type Control,
  Controller,
  type FieldErrors,
  useFieldArray,
  useForm,
  type UseFormRegister,
  useWatch,
} from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { registerOpeningField } from '../../app/forms';
import { useDebouncedValue, useDocumentTitle } from '../../app/hooks';
import { ScreenAccess } from '../../app/screen-access';
import { ProblemAlert } from '../../app/problem-alert';
import { useIncludes } from '../../app/session';
import { MatchesPanel } from './matches-panel';
import { PATIENTS_FEATURE, PatientPermissions } from './permissions';
import {
  type BirthMode,
  emptyRegistration,
  isValidationKey,
  type LabReferenceMode,
  limits,
  matchCandidate,
  registrationSchema,
  type RegistrationValues,
} from './registration-form';

/** How long typing must pause before the likely-duplicate check runs. */
const MATCH_DELAY_MS = 500;

/** How long the matches found for the same details hold. */
const MATCHES_STALE_MS = 60_000;

/** Another patient has the lab reference: shown at the field, with a way to open them. */
const LAB_REFERENCE_TAKEN = 'IDENTITY_LAB_REFERENCE_TAKEN';

export function RegisterPatientPage() {
  const { t } = useTranslation('identity');
  useDocumentTitle(t('register.title'));
  // Every plan registers patients: with the patient index, Lab OS gives them their ID; without
  // it, the lab's own LIS has (ADR-036).
  const indexIncluded = useIncludes(PATIENTS_FEATURE);
  return (
    <ScreenAccess permission={PatientPermissions.register}>
      <RegistrationForm labReferenceMode={indexIncluded ? 'none' : 'required'} />
    </ScreenAccess>
  );
}

/**
 * Registers a patient. With the patient index, it warns of likely duplicates as the details come
 * in, and checks again as they are sent: whoever the desk hasn't been shown yet is shown first, and
 * a second press registers. Without it, the patient's ID in the lab's own LIS keeps them apart. One idempotency key
 * covers the whole form, so a retry after a lost response can never register the patient twice.
 */
function RegistrationForm({ labReferenceMode }: { labReferenceMode: LabReferenceMode }) {
  const { t } = useTranslation(['identity', 'common']);
  const navigate = useNavigate();
  const [today] = useState(todayInIst);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const matching = labReferenceMode === 'none';
  // The lookup screen hands over the ID it didn't find.
  const handedOver = useRouterState({ select: (state) => state.location.state.labReference });
  const schema = useMemo(() => registrationSchema(today, labReferenceMode), [today, labReferenceMode]);
  const form = useForm<RegistrationValues, unknown, PatientRegistration>({
    resolver: zodResolver(schema),
    defaultValues: emptyRegistration(matching ? '' : (handedOver ?? '')),
    mode: 'onTouched',
  });
  const { errors } = form.formState;
  const message = useValidationMessage(today, useWatch({ control: form.control, name: 'ageUnit' }));

  const registration = useRegisterPatient({
    mutation: {
      onSuccess: (patient) =>
        void navigate({
          to: '/patients/$patientId',
          params: { patientId: patient.id },
          state: { registeredNumber: patient.patientNumber },
        }),
      onError: (problem) => {
        if (problem instanceof ApiProblem && problem.code === LAB_REFERENCE_TAKEN) {
          form.setError('labReference', { message: 'labReferenceTaken' }, { shouldFocus: true });
        }
      },
    },
  });
  const takenReference = errors.labReference?.message === 'labReferenceTaken';
  const problem =
    registration.error instanceof ApiProblem && registration.error.code === LAB_REFERENCE_TAKEN
      ? null
      : registration.error;

  const typed = useWatch({ control: form.control, compute: (values) => matchCandidate(values, today) });
  const candidate = useDebouncedValue(typed, MATCH_DELAY_MS);
  const matches = useFindPatientMatches(candidate ?? emptyCandidate, {
    // Keeps showing the last matches while newer details are checked.
    query: {
      enabled: matching && candidate !== undefined,
      placeholderData: keepPreviousData,
      staleTime: MATCHES_STALE_MS,
    },
  });

  const queryClient = useQueryClient();
  // What the panel shows: the matches of the details as last sent, or else as last typed. Those for
  // details since made invalid would mislead, so they go at once.
  const [held, setHeld] = useState<{ details: string; matches: PatientMatch[] }>();
  const holding = typed !== undefined && held?.details === JSON.stringify(typed);
  const shown = typed === undefined ? [] : holding ? held.matches : (matches.data?.items ?? []);
  const [checkProblem, setCheckProblem] = useState<ApiProblem>();

  const opening = matching || handedOver !== undefined ? 'fullName' : 'labReference';
  const register = (name: 'fullName' | 'labReference') =>
    name === opening ? registerOpeningField(form, name) : form.register(name);
  useEffect(() => {
    form.setFocus(opening);
  }, [form, opening]);

  /** Whether the desk has seen everyone who may be this patient; if not, shows them (REQ-IDEN-005). */
  const seenAll = async (): Promise<boolean> => {
    const details = matchCandidate(form.getValues(), today);
    if (!matching || details === undefined) return true;
    const found = await queryClient.query({
      ...getFindPatientMatchesQueryOptions(details),
      staleTime: MATCHES_STALE_MS,
    });
    const seen = new Set(shown.map((match) => match.patient.id));
    if (found.items.every((match) => seen.has(match.patient.id))) return true;
    setHeld({ details: JSON.stringify(details), matches: found.items });
    return false;
  };

  const submit = form.handleSubmit(async (data) => {
    setCheckProblem(undefined);
    try {
      if (!(await seenAll())) return;
    } catch (error) {
      if (!(error instanceof ApiProblem)) throw error;
      setCheckProblem(error);
      return;
    }
    registration.mutate({ data, headers: { 'Idempotency-Key': idempotencyKey } });
  });
  const checking = form.formState.isSubmitting;

  return (
    <div className={cn('grid items-start gap-6', matching && 'lg:grid-cols-[minmax(0,1fr)_24rem]')}>
      <Card>
        <CardHeader>
          <h1 className="text-xl font-semibold">{t('register.title')}</h1>
        </CardHeader>
        <CardContent>
          <form noValidate className="flex flex-col gap-6" onSubmit={(event) => void submit(event)}>
            {problem === null ? null : <ProblemAlert problem={problem} />}
            {checkProblem === undefined ? null : <ProblemAlert problem={checkProblem} />}

            {matching ? null : (
              <div className="flex flex-col gap-2">
                <Field
                  id="labReference"
                  label={t('register.labReference')}
                  hint={t('register.labReferenceHint')}
                  error={message(errors.labReference?.message)}
                  className="max-w-sm"
                  required
                >
                  {(control) => (
                    <Input
                      {...control}
                      {...register('labReference')}
                      autoComplete="off"
                      spellCheck={false}
                      maxLength={40}
                      className="font-mono uppercase"
                    />
                  )}
                </Field>
                {takenReference ? (
                  <Link
                    to="/patients"
                    state={{ labReference: form.getValues('labReference').trim() }}
                    className="w-fit text-sm font-medium text-primary hover:underline"
                  >
                    {t('register.openLabReference')}
                  </Link>
                ) : null}
              </div>
            )}

            <Field
              id="fullName"
              label={t('register.fullName')}
              hint={t('register.fullNameHint')}
              error={message(errors.fullName?.message)}
              required
            >
              {(control) => (
                <Input
                  {...control}
                  {...register('fullName')}
                  autoComplete="off"
                  spellCheck={false}
                  maxLength={limits.nameLength}
                />
              )}
            </Field>

            <Controller
              control={form.control}
              name="sex"
              render={({ field, fieldState }) => (
                <ChoiceGroup
                  name={field.name}
                  legend={t('register.sex')}
                  choices={Object.values(Sex).map((sex) => ({ value: sex, label: t(`sex.${sex}`) }))}
                  value={field.value === '' ? undefined : field.value}
                  onChange={field.onChange}
                  error={message(fieldState.error?.message)}
                  inputRef={field.ref}
                  required
                />
              )}
            />

            <BirthFields control={form.control} register={form.register} errors={errors} message={message} />

            <ContactFields control={form.control} register={form.register} errors={errors} message={message} />

            <fieldset className="flex flex-col gap-4">
              <legend className="mb-2 text-sm font-semibold">{t('register.address')}</legend>
              <Field id="addressLine" label={t('register.addressLine')} error={message(errors.addressLine?.message)}>
                {(control) => <Textarea {...control} {...form.register('addressLine')} autoComplete="off" rows={2} />}
              </Field>
              <Field
                id="pincode"
                label={t('register.pincode')}
                error={message(errors.pincode?.message)}
                className="max-w-40"
              >
                {(control) => (
                  <Input
                    {...control}
                    {...form.register('pincode')}
                    inputMode="numeric"
                    autoComplete="off"
                    maxLength={6}
                  />
                )}
              </Field>
            </fieldset>

            <Field
              id="email"
              label={t('register.email')}
              hint={t('register.emailHint')}
              error={message(errors.email?.message)}
              className="max-w-md"
            >
              {(control) => (
                <Input {...control} {...form.register('email')} type="email" inputMode="email" autoComplete="off" />
              )}
            </Field>

            <div className="grid gap-4 sm:grid-cols-2">
              <Field
                id="abhaNumber"
                label={t('register.abhaNumber')}
                hint={t('register.abhaHint')}
                error={message(errors.abhaNumber?.message)}
              >
                {(control) => (
                  <Input
                    {...control}
                    {...form.register('abhaNumber')}
                    inputMode="numeric"
                    autoComplete="off"
                    maxLength={20}
                  />
                )}
              </Field>
              <Field id="abhaAddress" label={t('register.abhaAddress')} error={message(errors.abhaAddress?.message)}>
                {(control) => (
                  <Input {...control} {...form.register('abhaAddress')} autoComplete="off" maxLength={60} />
                )}
              </Field>
            </div>

            {holding ? <Alert tone="warning">{t('matches.hold')}</Alert> : null}
            <div className="flex items-center gap-3">
              <Button type="submit" size="lg" disabled={checking || registration.isPending}>
                {registration.isPending
                  ? t('register.submitting')
                  : checking
                    ? t('register.checking')
                    : t('register.submit')}
              </Button>
              <Button asChild variant="ghost">
                <Link to="/patients">{t('common:actions.cancel')}</Link>
              </Button>
            </div>
          </form>
        </CardContent>
      </Card>
      {matching ? (
        <aside aria-label={t('matches.title')} aria-live="polite">
          <MatchesPanel matches={shown} checking={typed !== undefined && matches.isFetching} />
        </aside>
      ) : null}
    </div>
  );
}

/** Never sent: it fills the matches query's argument while the check is off. */
const emptyCandidate: PatientRegistration = { fullName: '', sex: 'other', birth: {} };

type Message = (key: string | undefined) => string | undefined;

interface SectionProps {
  control: Control<RegistrationValues, unknown, PatientRegistration>;
  register: UseFormRegister<RegistrationValues>;
  errors: FieldErrors<RegistrationValues>;
  message: Message;
}

function BirthFields({ control, register, errors, message }: SectionProps) {
  const { t } = useTranslation('identity');
  const mode = useWatch({ control, name: 'birthMode' });
  const modes: BirthMode[] = ['date', 'year', 'age'];
  return (
    <div className="flex flex-col gap-3">
      <Controller
        control={control}
        name="birthMode"
        render={({ field }) => (
          <ChoiceGroup
            name={field.name}
            legend={t('register.birth')}
            choices={modes.map((value) => ({ value, label: t(`register.birthMode.${value}`) }))}
            value={field.value}
            onChange={field.onChange}
            required
          />
        )}
      />
      {mode === 'date' ? (
        <Field
          id="dateOfBirth"
          label={t('register.dateOfBirth')}
          hint={t('register.dateOfBirthHint')}
          error={message(errors.dateOfBirth?.message)}
          className="max-w-48"
          required
        >
          {(control) => (
            <Input
              {...control}
              {...register('dateOfBirth')}
              inputMode="numeric"
              placeholder="DD-MM-YYYY"
              autoComplete="off"
              maxLength={10}
            />
          )}
        </Field>
      ) : mode === 'year' ? (
        <Field
          id="birthYear"
          label={t('register.birthYear')}
          error={message(errors.birthYear?.message)}
          className="max-w-32"
          required
        >
          {(control) => (
            <Input {...control} {...register('birthYear')} inputMode="numeric" autoComplete="off" maxLength={4} />
          )}
        </Field>
      ) : (
        <div className="flex items-start gap-3">
          <Field
            id="ageValue"
            label={t('register.ageValue')}
            error={message(errors.ageValue?.message)}
            className="max-w-28"
            required
          >
            {(control) => (
              <Input {...control} {...register('ageValue')} inputMode="numeric" autoComplete="off" maxLength={5} />
            )}
          </Field>
          <Field id="ageUnit" label={t('register.ageUnit')} className="max-w-36">
            {(control) => (
              <Select {...control} {...register('ageUnit')}>
                {Object.values(AgeInputUnit).map((unit) => (
                  <option key={unit} value={unit}>
                    {t(`register.ageUnits.${unit}`)}
                  </option>
                ))}
              </Select>
            )}
          </Field>
        </div>
      )}
    </div>
  );
}

function ContactFields({ control, register, errors, message }: SectionProps) {
  const { t } = useTranslation('identity');
  const contacts = useFieldArray({ control, name: 'contacts' });
  return (
    <fieldset className="flex flex-col gap-3">
      <legend className="mb-2 text-sm font-semibold">{t('register.contacts')}</legend>
      {contacts.fields.map((contact, index) => {
        const position = index + 1;
        return (
          <div key={contact.id} className="flex flex-wrap items-start gap-3">
            <Field
              id={`contacts.${String(index)}.mobile`}
              label={t('register.mobile', { position })}
              hint={index === 0 ? t('register.mobileHint') : undefined}
              error={message(errors.contacts?.[index]?.mobile?.message)}
              className="w-56"
            >
              {(field) => (
                <Input
                  {...field}
                  {...register(`contacts.${index}.mobile`)}
                  inputMode="tel"
                  autoComplete="off"
                  maxLength={16}
                />
              )}
            </Field>
            <Field id={`contacts.${String(index)}.relationship`} label={t('register.relationship')} className="w-48">
              {(field) => (
                <Select {...field} {...register(`contacts.${index}.relationship`)}>
                  {Object.values(ContactRelationship).map((relationship) => (
                    <option key={relationship} value={relationship}>
                      {t(`relationship.${relationship}`)}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
            {contacts.fields.length > 1 ? (
              <Button
                variant="ghost"
                size="sm"
                className="mt-7"
                onClick={() => {
                  contacts.remove(index);
                }}
              >
                {t('register.removeMobile', { position })}
              </Button>
            ) : null}
          </div>
        );
      })}
      {contacts.fields.length < limits.contacts ? (
        <Button
          variant="secondary"
          size="sm"
          className="w-fit"
          onClick={() => {
            contacts.append({ mobile: '', relationship: 'relative' });
          }}
        >
          {t('register.addMobile')}
        </Button>
      ) : null}
    </fieldset>
  );
}

/** The message for a validation key from the form's rules, with the limits it mentions. */
function useValidationMessage(today: string, ageUnit: AgeInputUnit): Message {
  const { t } = useTranslation(['identity', 'common']);
  const year = Number(today.slice(0, 4));
  return (key) => {
    if (key === undefined) return undefined;
    if (!isValidationKey(key)) return t('common:errors.fallback');
    switch (key) {
      case 'year':
        return t('register.validation.year', { min: year - limits.ageYears, max: year });
      case 'age':
        return t('register.validation.age', { max: limits.age[ageUnit] });
      case 'addressLength':
        return t('register.validation.addressLength', { max: limits.addressLength });
      default:
        return t(`register.validation.${key}`);
    }
  };
}
