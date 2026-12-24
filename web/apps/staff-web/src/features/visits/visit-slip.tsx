import type { Visit } from '@labos/api-client/orders';
import { formatDateTime } from '@labos/i18n';
import { Button } from '@labos/ui';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { needsPreparation, Preparation } from './preparation';

/**
 * The slip the patient takes away: their visit's number, its tests, and what to do before each sample is taken
 * (plan §3, REQ-ORDR-025). It shows only on paper; the button prints the page.
 */
export function VisitSlip({ visit }: { visit: Visit }) {
  const { t } = useTranslation('orders');
  const clock = useLabClock();
  const tests = visit.items.filter((item) => item.status !== 'cancelled');
  if (tests.length === 0) return null;
  return (
    <>
      <Button
        variant="secondary"
        className="w-fit print:hidden"
        onClick={() => {
          window.print();
        }}
      >
        {t('slip.print')}
      </Button>
      <section aria-hidden className="hidden text-black print:block">
        <h1 className="text-xl font-semibold">{visit.site.name}</h1>
        <h2 className="font-medium">{t('slip.title')}</h2>
        <p className="mb-4">
          {t('slip.visit', { number: visit.number, madeAt: formatDateTime(visit.createdAt, clock) })}
          <br />
          {visit.patient.fullName} · {visit.patient.number}
        </p>
        <ul className="flex flex-col gap-2">
          {tests.map((item) => (
            <li key={item.id}>
              <span className="font-medium">{item.testName}</span>
              {needsPreparation(item) ? (
                <span className="block">
                  <Preparation test={item} />
                </span>
              ) : null}
            </li>
          ))}
        </ul>
        <p className="mt-4 text-sm">{t('slip.medicines')}</p>
      </section>
    </>
  );
}
