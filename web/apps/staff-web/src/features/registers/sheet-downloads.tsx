import { Button } from '@labos/ui';
import { useTranslation } from 'react-i18next';
import { browser } from '../../app/browser';
import { type CsvValue, csvOf } from './csv';
import { XLSX_TYPE, xlsxOf } from './xlsx';

/** What a download holds: its file's name without the ending, its headings, and its rows. */
export interface Sheet {
  name: string;
  header: readonly string[];
  rows: readonly (readonly CsvValue[])[];
}

/** Saves what a screen lists as a file for a spreadsheet, as CSV or for Excel; [sheet] is made when one is asked for. */
export function SheetDownloads({ sheet }: { sheet: () => Sheet }) {
  const { t } = useTranslation('billing');
  return (
    <div className="flex flex-wrap gap-3 print:hidden">
      <Button
        variant="secondary"
        onClick={() => {
          const { name, header, rows } = sheet();
          browser.download(`${name}.csv`, csvOf(header, rows), 'text/csv;charset=utf-8');
        }}
      >
        {t('registers.download')}
      </Button>
      <Button
        variant="secondary"
        onClick={() => {
          const { name, header, rows } = sheet();
          browser.download(`${name}.xlsx`, xlsxOf(header, rows), XLSX_TYPE);
        }}
      >
        {t('registers.downloadExcel')}
      </Button>
    </div>
  );
}
