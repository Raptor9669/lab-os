import { newIdempotencyKey } from '@labos/api-client';
import { type Patient, type Practitioner, useGetPatient } from '@labos/api-client/identity';
import {
  getListPatientVisitsQueryKey,
  getGetVisitQueryKey,
  type OrderablePanel,
  type Priority,
  useCreateVisit,
  useListOrderablePanels,
  useListPatientVisits,
} from '@labos/api-client/orders';
import { type Site, useListSites } from '@labos/api-client/platform';
import {
  type PackageRateItem,
  type RateCard,
  type RateCardSummary,
  type RateItem,
  useGetQuote,
  useGetWalkInRates,
  useListRateCards,
} from '@labos/api-client/pricing';
import { formatRupees, todayInIst } from '@labos/i18n';
import {
  Alert,
  Badge,
  Button,
  Card,
  CardContent,
  CardHeader,
  ChoiceGroup,
  Field,
  Input,
  Select,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { usePatientFormat } from '../patients/format';
import { PractitionerPermissions } from '../practitioners/permissions';
import { ReferringDoctorPicker } from '../practitioners/referring-doctor-picker';
import { VISITS_FEATURE, VisitPermissions } from './permissions';
import { checkPregnancy, notAsked, PregnancyFields } from './pregnancy-fields';
import { BackEntryFields, type BackEntryProblem, checkBackEntry, emptyBackEntry } from './back-entry-fields';
import { type CardPrice, RATE_CARD_REFERENCE, useCardPrices } from './card-prices';
import { needsPreparation, Preparation } from './preparation';
import { RateCardFields } from './rate-card-fields';
import { rememberedSite, rememberSite } from './visit-format';

export function NewVisitPage() {
  const { t } = useTranslation('orders');
  const { patientId } = useParams({ from: '/patients/$patientId/visits/new' });
  useDocumentTitle(t('newVisit.title'));
  return (
    <ScreenAccess feature={VISITS_FEATURE} permission={VisitPermissions.create}>
      <NewVisit patientId={patientId} />
    </ScreenAccess>
  );
}

function NewVisit({ patientId }: { patientId: string }) {
  const { t } = useTranslation(['orders', 'common']);
  const patient = useGetPatient(patientId);
  const sites = useListSites();
  const rates = useGetWalkInRates();
  const cards = useListRateCards({ status: 'active' });
  const panels = useListOrderablePanels();

  if (patient.isError) return <ProblemAlert problem={patient.error} onRetry={() => void patient.refetch()} />;
  if (sites.isError) return <ProblemAlert problem={sites.error} onRetry={() => void sites.refetch()} />;
  if (rates.isError) return <ProblemAlert problem={rates.error} onRetry={() => void rates.refetch()} />;
  if (cards.isError) return <ProblemAlert problem={cards.error} onRetry={() => void cards.refetch()} />;
  if (panels.isError) return <ProblemAlert problem={panels.error} onRetry={() => void panels.refetch()} />;
  if (patient.isPending || sites.isPending || rates.isPending || cards.isPending || panels.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  return (
    <VisitForm
      patient={patient.data}
      sites={sites.data.items.filter((site) => site.status === 'active')}
      walkIn={rates.data}
      cards={cards.data.items}
      panels={panels.data.items}
    />
  );
}

/** The most matches the test finder lists at once. */
const MATCHES = 8;

/** What the finder offers: a test, a panel, which adds its tests (ADR-113), or a package of tests (ADR-052). */
type Match =
  | { kind: 'test'; item: RateItem }
  | { kind: 'panel'; item: OrderablePanel }
  | { kind: 'package'; item: PackageRateItem };

interface VisitFormProps {
  patient: Patient;
  sites: readonly Site[];
  /** Every test and package the lab can order, by code, with its walk-in price if it has one. */
  walkIn: RateCard;
  /** The rate cards in use, by name (ADR-051). */
  cards: readonly RateCardSummary[];
  /** The panels in use, by code. */
  panels: readonly OrderablePanel[];
}

/**
 * The desk picks the patient's tests and packages by code or name, sees what they cost at the
 * walk-in rate or on the rate card chosen, and makes the visit at a site. A panel adds those of its
 * tests not chosen yet, each at its own price. A package replaces the tests of it already chosen,
 * and the finder never offers a test twice. One idempotency key covers
 * the form, so a retry never makes two.
 */
function VisitForm({ patient, sites, walkIn, cards, panels }: VisitFormProps) {
  const { t } = useTranslation(['orders', 'common']);
  const id = useId();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const format = usePatientFormat();
  const finder = useRef<HTMLInputElement>(null);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [chosen, setChosen] = useState<string[]>([]);
  const [chosenPackages, setChosenPackages] = useState<string[]>([]);
  const [query, setQuery] = useState('');
  const [siteId, setSiteId] = useState(() => {
    const remembered = rememberedSite();
    return sites.find((site) => site.id === remembered)?.id ?? sites[0]?.id;
  });
  const [priority, setPriority] = useState<Priority>('routine');
  const [pregnancy, setPregnancy] = useState(notAsked);
  const [weeksProblem, setWeeksProblem] = useState(false);
  const [missingTests, setMissingTests] = useState(false);
  const [cardId, setCardId] = useState('');
  const [reference, setReference] = useState('');
  const [referenceProblem, setReferenceProblem] = useState<'required' | 'format'>();
  const [referring, setReferring] = useState<Practitioner>();
  const canFindDoctors = useCan(PractitionerPermissions.view);
  const canBackEnter = useCan(VisitPermissions.backEnter);
  const [backEntry, setBackEntry] = useState(emptyBackEntry);
  const [backEntryProblem, setBackEntryProblem] = useState<BackEntryProblem>();
  const prices = useCardPrices(cardId === '' ? undefined : cardId, walkIn);
  const tests = useMemo(() => walkIn.items.filter((test) => prices.of(test.testId) !== undefined), [walkIn, prices]);
  const packages = useMemo(
    () => walkIn.packages.filter((pkg) => prices.ofPackage(pkg.packageId) !== undefined),
    [walkIn, prices],
  );
  const byId = useMemo(() => new Map(walkIn.items.map((test) => [test.testId, test])), [walkIn]);
  const packageById = useMemo(() => new Map(walkIn.packages.map((pkg) => [pkg.packageId, pkg])), [walkIn]);
  const inPackages = useMemo(
    () => new Set(chosenPackages.flatMap((each) => packageById.get(each)?.tests.map((test) => test.testId) ?? [])),
    [chosenPackages, packageById],
  );
  /** The tests of a package chosen that an earlier one also has: done once, there (ADR-148). */
  const sharedBefore = (packageId: string) => {
    const earlier = chosenPackages
      .slice(0, chosenPackages.indexOf(packageId))
      .flatMap((each) => packageById.get(each)?.tests ?? []);
    return (packageById.get(packageId)?.tests ?? []).filter((test) =>
      earlier.some(({ testId }) => testId === test.testId),
    );
  };
  const prepared = [...chosen, ...inPackages]
    .map((testId) => byId.get(testId))
    .filter((test) => test !== undefined)
    .filter(needsPreparation);
  const label = prices.card?.referenceLabel;
  const matches = useMemo((): Match[] => {
    const words = query.trim().toLowerCase();
    if (words === '') return [];
    const fits = (each: { code: string; name: string }) =>
      each.code.toLowerCase().includes(words) || each.name.toLowerCase().includes(words);
    const packageMatches = packages
      .filter((pkg) => !chosenPackages.includes(pkg.packageId) && fits(pkg))
      .filter((pkg) => pkg.tests.some((test) => !inPackages.has(test.testId)))
      .map((item): Match => ({ kind: 'package', item }));
    const panelMatches = panels
      .filter((panel) => fits(panel) && panel.tests.every((test) => prices.of(test.testId) !== undefined))
      .filter((panel) => panel.tests.some((test) => !chosen.includes(test.testId) && !inPackages.has(test.testId)))
      .map((item): Match => ({ kind: 'panel', item }));
    const testMatches = tests
      .filter((test) => !chosen.includes(test.testId) && !inPackages.has(test.testId) && fits(test))
      .map((item): Match => ({ kind: 'test', item }));
    return [...packageMatches, ...panelMatches, ...testMatches].slice(0, MATCHES);
  }, [query, tests, packages, panels, prices, chosen, chosenPackages, inPackages]);
  const nothingChosen = chosen.length === 0 && chosenPackages.length === 0;
  const quote = useGetQuote(
    { testId: chosen, packageId: chosenPackages, ...(cardId === '' ? {} : { rateCardId: cardId }) },
    { query: { enabled: !nothingChosen } },
  );

  const create = useCreateVisit({
    mutation: {
      onSuccess: (visit) => {
        queryClient.setQueryData(getGetVisitQueryKey(visit.id), visit);
        void queryClient.invalidateQueries({ queryKey: getListPatientVisitsQueryKey({ patientId: patient.id }) });
        rememberSite(visit.site.id);
        void navigate({ to: '/visits/$visitId', params: { visitId: visit.id }, state: { visitMade: true } });
      },
    },
  });

  useEffect(() => {
    finder.current?.focus();
  }, []);

  const add = (match: Match) => {
    if (match.kind === 'test') {
      setChosen((current) => [...current, match.item.testId]);
    } else if (match.kind === 'panel') {
      const added = match.item.tests.map((test) => test.testId).filter((testId) => !inPackages.has(testId));
      setChosen((current) => [...current, ...added.filter((testId) => !current.includes(testId))]);
    } else {
      const covered = new Set(match.item.tests.map((test) => test.testId));
      setChosenPackages((current) => [...current, match.item.packageId]);
      setChosen((current) => current.filter((each) => !covered.has(each)));
    }
    setMissingTests(false);
    setQuery('');
    finder.current?.focus();
  };

  const submit = () => {
    if (nothingChosen) {
      setMissingTests(true);
      finder.current?.focus();
      return;
    }
    if (siteId === undefined) return;
    const typed = reference.trim();
    const problem =
      label === undefined
        ? undefined
        : typed === ''
          ? 'required'
          : RATE_CARD_REFERENCE.test(typed)
            ? undefined
            : 'format';
    setReferenceProblem(problem);
    if (problem !== undefined) return;
    const answer = checkPregnancy(pregnancy);
    setWeeksProblem(answer === undefined);
    if (answer === undefined) return;
    const checked = backEntry.on ? checkBackEntry(backEntry) : undefined;
    setBackEntryProblem(checked?.ok === false ? checked.problem : undefined);
    if (checked?.ok === false) return;
    create.mutate({
      data: {
        siteId,
        patientId: patient.id,
        priority,
        testIds: chosen,
        ...(chosenPackages.length === 0 ? {} : { packageIds: chosenPackages }),
        ...answer,
        ...(cardId === '' ? {} : { rateCardId: cardId }),
        ...(label === undefined ? {} : { rateCardReference: typed }),
        ...(referring === undefined ? {} : { referringPractitionerId: referring.id }),
        ...(checked?.ok === true ? { backEntry: checked.value } : {}),
      },
      headers: { 'Idempotency-Key': idempotencyKey },
    });
  };

  return (
    <Card className="max-w-4xl">
      <CardHeader>
        <h1 className="text-xl font-semibold">{t('newVisit.title')}</h1>
        <p className="text-muted-foreground">
          {t('newVisit.patient', { name: patient.fullName, number: patient.patientNumber })} ·{' '}
          {format.sexAndAge(patient.sex, patient.age)}
        </p>
      </CardHeader>
      <CardContent>
        <form
          noValidate
          className="flex flex-col gap-6"
          onSubmit={(event) => {
            event.preventDefault();
            submit();
          }}
        >
          {create.error === null ? null : <ProblemAlert problem={create.error} />}
          <VisitsToday patientId={patient.id} />
          {sites.length > 1 ? (
            <Field id={`${id}-site`} label={t('newVisit.site')} className="max-w-sm">
              {(control) => (
                <Select
                  {...control}
                  value={siteId}
                  onChange={(event) => {
                    setSiteId(event.target.value);
                  }}
                >
                  {sites.map((site) => (
                    <option key={site.id} value={site.id}>
                      {site.name}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
          ) : null}
          {cards.length === 0 ? null : (
            <RateCardFields
              cards={cards}
              cardId={cardId}
              reference={reference}
              problem={referenceProblem}
              onChange={(chosen, typedReference) => {
                if (chosen !== cardId) setReferenceProblem(undefined);
                setCardId(chosen);
                setReference(typedReference);
              }}
            />
          )}
          {canFindDoctors ? <ReferringDoctorPicker value={referring} onChange={setReferring} /> : null}
          {canBackEnter ? (
            <BackEntryFields
              draft={backEntry}
              onChange={setBackEntry}
              problem={backEntryProblem}
              error={create.error}
            />
          ) : null}
          {prices.error === null ? null : <ProblemAlert problem={prices.error} />}
          {prices.loading ? (
            <p aria-busy className="text-muted-foreground">
              {t('common:status.loading')}
            </p>
          ) : tests.length === 0 && packages.length === 0 ? (
            <p className="text-muted-foreground">{t('newVisit.noPricedTests')}</p>
          ) : (
            <div className="flex flex-col gap-2">
              <Field
                id={`${id}-find`}
                label={t('newVisit.find')}
                hint={t('newVisit.findHint')}
                error={missingTests ? t('newVisit.testsRequired') : undefined}
              >
                {(control) => (
                  <Input
                    {...control}
                    ref={finder}
                    type="search"
                    autoComplete="off"
                    className="max-w-md"
                    value={query}
                    onChange={(event) => {
                      setQuery(event.target.value);
                    }}
                    onKeyDown={(event) => {
                      const first = matches[0];
                      if (event.key === 'Enter' && first !== undefined) {
                        event.preventDefault();
                        add(first);
                      }
                    }}
                  />
                )}
              </Field>
              {query.trim() === '' ? null : matches.length === 0 ? (
                <p className="text-sm text-muted-foreground">{t('newVisit.noMatch')}</p>
              ) : (
                <ul className="flex flex-col gap-1" aria-label={t('newVisit.find')}>
                  {matches.map((match) => (
                    <li key={`${match.kind}-${match.item.code}`}>
                      <Button
                        variant="ghost"
                        className="h-auto min-h-10 w-full max-w-md justify-between"
                        aria-label={t('newVisit.add', { code: match.item.code })}
                        onClick={() => {
                          add(match);
                        }}
                      >
                        <span className="flex flex-col items-start text-left">
                          <span>
                            <span className="font-medium">{match.item.code}</span> {match.item.name}
                            {match.kind === 'test' ? null : (
                              <>
                                {' '}
                                <Badge tone="info">{t(`newVisit.${match.kind}`)}</Badge>
                              </>
                            )}
                          </span>{' '}
                          {match.kind === 'test' ? null : (
                            <span className="text-xs text-muted-foreground">{testCodes(match.item)}</span>
                          )}
                        </span>
                        {match.kind === 'panel' ? null : (
                          <PriceText
                            price={
                              match.kind === 'test'
                                ? prices.of(match.item.testId)
                                : prices.ofPackage(match.item.packageId)
                            }
                          />
                        )}
                      </Button>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          )}
          <section aria-labelledby={`${id}-tests`} className="flex flex-col gap-2">
            <h2 id={`${id}-tests`} className="font-medium">
              {t('newVisit.tests')}
            </h2>
            {nothingChosen ? (
              <p className="text-sm text-muted-foreground">{t('newVisit.noTests')}</p>
            ) : (
              <Table>
                <TableHead>
                  <tr>
                    <TableHeader>{t('visit.columns.code')}</TableHeader>
                    <TableHeader>{t('visit.columns.name')}</TableHeader>
                    <TableHeader className="text-right">{t('visit.columns.price')}</TableHeader>
                    <TableHeader>
                      <span className="sr-only">{t('newVisit.actions')}</span>
                    </TableHeader>
                  </tr>
                </TableHead>
                <TableBody>
                  {chosen.map((testId) => {
                    const test = byId.get(testId);
                    return test === undefined ? null : (
                      <TableRow key={testId}>
                        <TableCell className="font-medium">{test.code}</TableCell>
                        <TableCell>{test.name}</TableCell>
                        <TableCell className="text-right">
                          <PriceText price={prices.of(testId)} />
                        </TableCell>
                        <TableCell className="w-1 text-right">
                          <Button
                            variant="ghost"
                            size="sm"
                            aria-label={t('newVisit.remove', { code: test.code })}
                            onClick={() => {
                              setChosen((current) => current.filter((each) => each !== testId));
                            }}
                          >
                            ×
                          </Button>
                        </TableCell>
                      </TableRow>
                    );
                  })}
                  {chosenPackages.map((packageId) => {
                    const pkg = packageById.get(packageId);
                    return pkg === undefined ? null : (
                      <TableRow key={packageId}>
                        <TableCell className="font-medium">{pkg.code}</TableCell>
                        <TableCell>
                          <span className="flex flex-col">
                            <span>
                              {pkg.name} <Badge tone="info">{t('newVisit.package')}</Badge>
                            </span>{' '}
                            <span className="text-xs text-muted-foreground">{testCodes(pkg)}</span>
                            {sharedBefore(packageId).length === 0 ? null : (
                              <span className="text-xs text-warning">
                                {t('newVisit.sharedTests', {
                                  codes: sharedBefore(packageId)
                                    .map((test) => test.code)
                                    .join(', '),
                                })}
                              </span>
                            )}
                          </span>
                        </TableCell>
                        <TableCell className="text-right">
                          <PriceText price={prices.ofPackage(packageId)} />
                        </TableCell>
                        <TableCell className="w-1 text-right">
                          <Button
                            variant="ghost"
                            size="sm"
                            aria-label={t('newVisit.remove', { code: pkg.code })}
                            onClick={() => {
                              setChosenPackages((current) => current.filter((each) => each !== packageId));
                            }}
                          >
                            ×
                          </Button>
                        </TableCell>
                      </TableRow>
                    );
                  })}
                </TableBody>
              </Table>
            )}
            {nothingChosen ? null : quote.isError ? (
              <ProblemAlert problem={quote.error} onRetry={() => void quote.refetch()} />
            ) : (
              <p className="flex justify-between border-t border-border pt-2 font-medium" aria-live="polite">
                <span>{t('newVisit.total')}</span>
                <span className="tabular-nums">
                  {quote.data === undefined ? t('common:status.loading') : formatRupees(quote.data.totalPaise)}
                </span>
              </p>
            )}
          </section>
          {prepared.length === 0 ? null : (
            <Alert tone="info">
              <p className="font-medium">{t('newVisit.preparation')}</p>
              <ul>
                {prepared.map((test) => (
                  <li key={test.testId}>
                    {test.name}: <Preparation test={test} />
                  </li>
                ))}
              </ul>
            </Alert>
          )}
          <ChoiceGroup<Priority>
            name={`${id}-priority`}
            legend={t('newVisit.priority')}
            choices={[
              { value: 'routine', label: t('priority.routine') },
              { value: 'urgent', label: t('priority.urgent') },
            ]}
            value={priority}
            onChange={setPriority}
          />
          {patient.sex === 'male' ? null : (
            <PregnancyFields value={pregnancy} weeksProblem={weeksProblem} onChange={setPregnancy} />
          )}
          <div className="flex flex-wrap gap-3">
            <Button type="submit" disabled={create.isPending || siteId === undefined}>
              {create.isPending ? t('newVisit.submitting') : t('newVisit.submit')}
            </Button>
            <Button asChild variant="ghost">
              <Link to="/patients/$patientId" params={{ patientId: patient.id }}>
                {t('newVisit.back')}
              </Link>
            </Button>
          </div>
        </form>
      </CardContent>
    </Card>
  );
}

/** Says that the patient already has a visit today, with its tests, so nobody registers it twice (ADR-148). */
function VisitsToday({ patientId }: { patientId: string }) {
  const { t } = useTranslation('orders');
  const visits = useListPatientVisits({ patientId });
  const today = todayInIst();
  const made = (visits.data?.items ?? [])
    .map((visit) => ({ ...visit, items: visit.items.filter((item) => item.status !== 'cancelled') }))
    .filter((visit) => visit.items.length > 0 && todayInIst(new Date(visit.createdAt)) === today);
  if (made.length === 0) return null;
  return (
    <Alert tone="warning">
      <p>{t('newVisit.today')}</p>
      <ul>
        {made.map((visit) => (
          <li key={visit.id}>
            <Link
              to="/visits/$visitId"
              params={{ visitId: visit.id }}
              className="font-mono font-medium underline underline-offset-4"
            >
              {visit.number}
            </Link>{' '}
            {visit.items.map((item) => item.testCode).join(', ')}
          </li>
        ))}
      </ul>
    </Alert>
  );
}

function testCodes(set: PackageRateItem | OrderablePanel): string {
  return set.tests.map((test) => test.code).join(', ');
}

/** A test's or a package's price on the card chosen, marked when it is the walk-in price or the card has none. */
function PriceText({ price }: { price: CardPrice | undefined }) {
  const { t } = useTranslation('orders');
  if (price === undefined) return <span className="text-muted-foreground">{t('newVisit.notOnCard')}</span>;
  return (
    <span className="flex flex-col items-end">
      <span className="tabular-nums">{formatRupees(price.amountPaise)}</span>{' '}
      {price.atWalkInRate ? <span className="text-xs text-muted-foreground">{t('newVisit.atWalkInRate')}</span> : null}
    </span>
  );
}
