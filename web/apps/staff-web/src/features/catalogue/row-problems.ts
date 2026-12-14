import type { FieldProblem } from '@labos/api-client';
import { useTranslation } from 'react-i18next';

/** A problem in a row of the file: `rows[3].code`, counting the header as row 1. */
const ROW_FIELD = /^rows\[(\d+)\]\.(\w+)$/;

/** Says what is wrong with an imported test list, for each problem the server found in it. */
export function useRowProblemText(): (problem: FieldProblem) => string {
  const { t } = useTranslation('catalog');
  return ({ field, code }) => {
    const inRow = ROW_FIELD.exec(field);
    if (inRow !== null) {
      const [, row = '', column = ''] = inRow;
      if (column === 'code' && code === 'Size') return t('import.problems.codeSize', { row });
      if (column === 'name' && code === 'Size') return t('import.problems.nameSize', { row });
      if (column === 'code' && code === 'Duplicate') return t('import.problems.codeDuplicate', { row });
      return t('import.problems.other', { row, column });
    }
    if (field === 'rows') return t('import.problems.noRows');
    if (field === 'file') return t('import.problems.unreadable');
    return t('import.problems.columnRequired', { column: field });
  };
}
