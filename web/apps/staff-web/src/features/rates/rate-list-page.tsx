import { type Site, useListSites } from '@labos/api-client/platform';
import { type PackageRateItem, type RateItem, useGetWalkInRates } from '@labos/api-client/pricing';
import { formatDate, formatRupees, todayInIst } from '@labos/i18n';
import { Button, Field, Select, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { browser } from '../../app/browser';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useSession } from '../../app/session';
import { RATES_FEATURE, RatePermissions } from './permissions';

export function RateListPage() {
  const { t } = useTranslation('pricing');
  useDocumentTitle(t('list.title'));
  return (
    <ScreenAccess feature={RATES_FEATURE} permission={RatePermissions.view}>
      <RateList />
    </ScreenAccess>
  );
}

/**
 * A site's rate list, to print and display where patients can see it (REQ-PRIC-003, Clinical
 * Establishments Rules rule 9(i)): every test with a walk-in price, as the card has it now.
 */
function RateList() {
  const { t } = useTranslation(['pricing', 'common']);
  const id = useId();
  const session = useSession();
  const sites = useListSites();
  const rates = useGetWalkInRates();
  const [chosen, setChosen] = useState<string>();
  const [today] = useState(todayInIst);
  const active = sites.data?.items.filter((site) => site.status === 'active') ?? [];
  const site = active.find((each) => each.id === chosen) ?? active[0];

  return (
    <div className="flex flex-col gap-6">
      <div className="flex flex-col gap-4 print:hidden">
        <header className="flex max-w-3xl flex-col gap-1">
          <h1 className="text-xl font-semibold">{t('list.title')}</h1>
          <p className="text-muted-foreground">{t('list.intro')}</p>
          <Link to="/rates" className="text-sm text-primary underline-offset-4 hover:underline">
            {t('list.back')}
          </Link>
        </header>
        {active.length > 1 ? (
          <Field id={`${id}-site`} label={t('list.site')} className="max-w-sm">
            {(control) => (
              <Select
                {...control}
                value={site?.id}
                onChange={(event) => {
                  setChosen(event.target.value);
                }}
              >
                {active.map((each) => (
                  <option key={each.id} value={each.id}>
                    {each.name}
                  </option>
                ))}
              </Select>
            )}
          </Field>
        ) : null}
        <div>
          <Button
            disabled={site === undefined || rates.data === undefined}
            onClick={() => {
              browser.print();
            }}
          >
            {t('list.print')}
          </Button>
        </div>
      </div>
      {sites.isError ? (
        <ProblemAlert problem={sites.error} onRetry={() => void sites.refetch()} />
      ) : rates.isError ? (
        <ProblemAlert problem={rates.error} onRetry={() => void rates.refetch()} />
      ) : sites.isPending || rates.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : site === undefined ? (
        <p className="text-muted-foreground">{t('list.noSites')}</p>
      ) : (
        <RateSheet
          lab={session.tenant.tenantName}
          site={site}
          date={formatDate(today)}
          items={rates.data.items.filter((item) => item.current !== undefined)}
          packages={rates.data.packages.filter((item) => item.current !== undefined)}
        />
      )}
    </div>
  );
}

interface RateSheetProps {
  lab: string;
  site: Site;
  date: string;
  items: readonly RateItem[];
  packages: readonly PackageRateItem[];
}

/** The printed list, its headings and note in English and Hindi whatever the screen's language. */
function RateSheet({ lab, site, date, items, packages }: RateSheetProps) {
  const { i18n } = useTranslation();
  const id = useId();
  const english = i18n.getFixedT('en', 'pricing');
  const hindi = i18n.getFixedT('hi', 'pricing');
  const both = (
    key:
      'sheet.title' | 'sheet.code' | 'sheet.test' | 'sheet.price' | 'sheet.empty' | 'sheet.packages' | 'sheet.package',
  ) => `${english(key)} / ${hindi(key)}`;

  return (
    <article
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 rounded-md border border-border bg-surface p-6 print:border-0 print:p-0"
    >
      <header className="flex flex-col items-center gap-1 text-center">
        <p className="text-lg font-semibold">{lab}</p>
        <p>{site.name}</p>
        <h2 id={`${id}-title`} className="text-xl font-semibold">
          {both('sheet.title')}
        </h2>
        <p className="text-sm text-muted-foreground">
          {english('sheet.asOn', { date })} / {hindi('sheet.asOn', { date })}
        </p>
      </header>
      {items.length === 0 ? (
        <p className="text-center">{both('sheet.empty')}</p>
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{both('sheet.code')}</TableHeader>
              <TableHeader>{both('sheet.test')}</TableHeader>
              <TableHeader className="text-right">{both('sheet.price')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {items.map((item) => (
              <TableRow key={item.testId}>
                <TableCell>{item.code}</TableCell>
                <TableCell>{item.name}</TableCell>
                <TableCell className="text-right tabular-nums">
                  {item.current === undefined ? null : formatRupees(item.current.amountPaise)}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
      {packages.length === 0 ? null : (
        <section aria-labelledby={`${id}-packages`} className="flex flex-col gap-2">
          <h3 id={`${id}-packages`} className="font-semibold">
            {both('sheet.packages')}
          </h3>
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{both('sheet.code')}</TableHeader>
                <TableHeader>{both('sheet.package')}</TableHeader>
                <TableHeader className="text-right">{both('sheet.price')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {packages.map((item) => (
                <TableRow key={item.packageId}>
                  <TableCell>{item.code}</TableCell>
                  <TableCell>
                    <span className="flex flex-col">
                      <span>{item.name}</span>{' '}
                      <span className="text-xs">{item.tests.map((test) => test.name).join(', ')}</span>
                    </span>
                  </TableCell>
                  <TableCell className="text-right tabular-nums">
                    {item.current === undefined ? null : formatRupees(item.current.amountPaise)}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </section>
      )}
      <p className="text-sm">
        {english('sheet.note')}
        <br />
        {hindi('sheet.note')}
      </p>
    </article>
  );
}
