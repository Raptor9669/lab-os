import type { BillSupplier } from '@labos/api-client/billing';
import { useTranslation } from 'react-i18next';

/** Who issued a bill or a receipt, at its head: the lab, its site, and the site's address and registrations (ADR-135). */
export function SupplierHeader({ supplier, siteName }: { supplier: BillSupplier; siteName: string }) {
  const { t } = useTranslation('billing');
  return (
    <>
      <p className="text-lg font-semibold">{supplier.legalName}</p>
      <p className="text-muted-foreground">{siteName}</p>
      {supplier.address === undefined ? null : (
        <p className="text-sm whitespace-pre-line text-muted-foreground">{supplier.address}</p>
      )}
      {supplier.gstin === undefined ? null : (
        <p className="text-sm text-muted-foreground">
          {t('supplier.gstin')} <span className="font-mono">{supplier.gstin}</span>
        </p>
      )}
      {supplier.registration === undefined ? null : (
        <p className="text-sm text-muted-foreground">
          {supplier.registration.label} <span className="font-mono">{supplier.registration.number}</span>
        </p>
      )}
    </>
  );
}

/** The lab's closing words on a bill, with room above them for whoever signs it. */
export function SupplierStatement({ supplier }: { supplier: BillSupplier }) {
  if (supplier.statement === undefined) return null;
  return <p className="mt-8 text-sm whitespace-pre-line print:mt-16">{supplier.statement}</p>;
}
