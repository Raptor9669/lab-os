import { newIdempotencyKey } from '@labos/api-client';
import { type Patient, useGetPatient } from '@labos/api-client/identity';
import {
  getListPatientVisitsQueryKey,
  getGetVisitQueryKey,
  type Priority,
  useCreateVisit,
} from '@labos/api-client/orders';
import { type Site, useListSites } from '@labos/api-client/platform';
import {
  type RateCardSummary,
  type RateItem,
  useGetQuote,
  useGetWalkInRates,
  useListRateCards,
} from '@labos/api-client/pricing';
import { formatRupees } from '@labos/i18n';
import {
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
import { usePatientFormat } from '../patients/format';
import { VISITS_FEATURE, VisitPermissions } from './permissions';
import { type CardPrice, RATE_CARD_REFERENCE, useCardPrices } from './card-prices';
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

  if (patient.isError) return <ProblemAlert problem={patient.error} onRetry={() => void patient.refetch()} />;
  if (sites.isError) return <ProblemAlert problem={sites.error} onRetry={() => void sites.refetch()} />;
  if (rates.isError) return <ProblemAlert problem={rates.error} onRetry={() => void rates.refetch()} />;
  if (cards.isError) return <ProblemAlert problem={cards.error} onRetry={() => void cards.refetch()} />;
  if (patient.isPending || sites.isPending || rates.isPending || cards.isPending) {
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
      walkIn={rates.data.items}
      cards={cards.data.items}
    />
  );
}

type Pregnancy = 'unknown' | 'no' | 'yes';

/** The most matches the test finder lists at once. */
const MATCHES = 8;

interface VisitFormProps {
  patient: Patient;
  sites: readonly Site[];
  /** Every test the lab can order, by code, with its walk-in price if it has one. */
  walkIn: readonly RateItem[];
  /** The rate cards in use, by name (ADR-051). */
  cards: readonly RateCardSummary[];
}

/**
 * The desk picks the patient's tests by code or name, sees what they cost at the walk-in rate or on
 * the rate card chosen, and makes the visit at a site. One idempotency key covers the form, so a
 * retry never makes two.
 */
function VisitForm({ patient, sites, walkIn, cards }: VisitFormProps) {
  const { t } = useTranslation(['orders', 'common']);
  const id = useId();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const format = usePatientFormat();
  const finder = useRef<HTMLInputElement>(null);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [chosen, setChosen] = useState<string[]>([]);
  const [query, setQuery] = useState('');
  const [siteId, setSiteId] = useState(() => {
    const remembered = rememberedSite();
    return sites.find((site) => site.id === remembered)?.id ?? sites[0]?.id;
  });
  const [priority, setPriority] = useState<Priority>('routine');
  const [pregnancy, setPregnancy] = useState<Pregnancy>('unknown');
  const [missingTests, setMissingTests] = useState(false);
  const [cardId, setCardId] = useState('');
  const [reference, setReference] = useState('');
  const [referenceProblem, setReferenceProblem] = useState<'required' | 'format'>();
  const prices = useCardPrices(cardId === '' ? undefined : cardId, walkIn);
  const tests = useMemo(() => walkIn.filter((test) => prices.of(test.testId) !== undefined), [walkIn, prices]);
  const byId = useMemo(() => new Map(walkIn.map((test) => [test.testId, test])), [walkIn]);
  const label = prices.card?.referenceLabel;
  const matches = useMemo(() => {
    const words = query.trim().toLowerCase();
    if (words === '') return [];
    return tests
      .filter((test) => !chosen.includes(test.testId))
      .filter((test) => test.code.toLowerCase().includes(words) || test.name.toLowerCase().includes(words))
      .slice(0, MATCHES);
  }, [query, tests, chosen]);
  const quote = useGetQuote(
    { testId: chosen, ...(cardId === '' ? {} : { rateCardId: cardId }) },
    { query: { enabled: chosen.length > 0 } },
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

  const add = (test: RateItem) => {
    setChosen((current) => [...current, test.testId]);
    setMissingTests(false);
    setQuery('');
    finder.current?.focus();
  };

  const submit = () => {
    if (chosen.length === 0) {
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
    create.mutate({
      data: {
        siteId,
        patientId: patient.id,
        priority,
        testIds: chosen,
        ...(pregnancy === 'unknown' ? {} : { pregnant: pregnancy === 'yes' }),
        ...(cardId === '' ? {} : { rateCardId: cardId }),
        ...(label === undefined ? {} : { rateCardReference: typed }),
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
            <div className="flex flex-wrap items-start gap-4">
              <Field
                id={`${id}-card`}
                label={t('newVisit.rateCard')}
                hint={t('newVisit.rateCardHint')}
                className="max-w-sm"
              >
                {(control) => (
                  <Select
                    {...control}
                    value={cardId}
                    onChange={(event) => {
                      setCardId(event.target.value);
                      setReference('');
                      setReferenceProblem(undefined);
                    }}
                  >
                    <option value="">{t('newVisit.walkIn')}</option>
                    {cards.map((card) => (
                      <option key={card.id} value={card.id}>
                        {card.name}
                      </option>
                    ))}
                  </Select>
                )}
              </Field>
              {label === undefined ? null : (
                <Field
                  id={`${id}-reference`}
                  label={label}
                  error={
                    referenceProblem === undefined ? undefined : t(`newVisit.reference.${referenceProblem}`, { label })
                  }
                  required
                  className="max-w-sm"
                >
                  {(control) => (
                    <Input
                      {...control}
                      value={reference}
                      autoComplete="off"
                      maxLength={60}
                      onChange={(event) => {
                        setReference(event.target.value);
                      }}
                    />
                  )}
                </Field>
              )}
            </div>
          )}
          {prices.error === null ? null : <ProblemAlert problem={prices.error} />}
          {prices.loading ? (
            <p aria-busy className="text-muted-foreground">
              {t('common:status.loading')}
            </p>
          ) : tests.length === 0 ? (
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
                  {matches.map((test) => (
                    <li key={test.testId}>
                      <Button
                        variant="ghost"
                        className="w-full max-w-md justify-between"
                        aria-label={t('newVisit.add', { code: test.code })}
                        onClick={() => {
                          add(test);
                        }}
                      >
                        <span>
                          <span className="font-medium">{test.code}</span> {test.name}
                        </span>
                        <PriceText price={prices.of(test.testId)} />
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
            {chosen.length === 0 ? (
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
                </TableBody>
              </Table>
            )}
            {chosen.length === 0 ? null : quote.isError ? (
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
            <ChoiceGroup<Pregnancy>
              name={`${id}-pregnancy`}
              legend={t('newVisit.pregnant')}
              choices={[
                { value: 'unknown', label: t('newVisit.pregnancy.unknown') },
                { value: 'no', label: t('newVisit.pregnancy.no') },
                { value: 'yes', label: t('newVisit.pregnancy.yes') },
              ]}
              value={pregnancy}
              onChange={setPregnancy}
            />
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

/** A test's price on the card chosen, marked when it is the walk-in price or the card has none. */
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
