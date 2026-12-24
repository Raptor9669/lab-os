import { type CsvValue, plainRupees } from './csv';
import { zipOf } from './zip';

/** The type a browser saves an Excel workbook as. */
export const XLSX_TYPE = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';

/** Characters XML 1.0 can't hold, which a pasted name may carry. */
// eslint-disable-next-line no-control-regex
const NOT_XML = /[\u0000-\u0008\u000B\u000C\u000E-\u001F\uFFFE\uFFFF]/g;
const DECLARATION = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>';
const PACKAGE = 'http://schemas.openxmlformats.org/package/2006';
const OFFICE = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships';
const SHEET = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main';

/** The cell styles below, by their place in `cellXfs`. */
const STYLE = { text: 0, heading: 1, amount: 2 } as const;

/**
 * [rows] under [header] as an Excel workbook of one sheet: text as text, never run as a formula, and
 * amounts in paise as numbers of rupees that add up. Written here, so no name leaves the computer.
 */
export function xlsxOf(header: readonly string[], rows: readonly (readonly CsvValue[])[]): Uint8Array<ArrayBuffer> {
  return zipOf([
    {
      name: '[Content_Types].xml',
      text:
        `${DECLARATION}<Types xmlns="${PACKAGE}/content-types">` +
        '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>' +
        `<Override PartName="/xl/workbook.xml" ContentType="${XLSX_TYPE}.main+xml"/>` +
        '<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>' +
        '<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>' +
        '</Types>',
    },
    { name: '_rels/.rels', text: relationships([['officeDocument', 'xl/workbook.xml']]) },
    {
      name: 'xl/workbook.xml',
      text:
        `${DECLARATION}<workbook xmlns="${SHEET}" xmlns:r="${OFFICE}">` +
        '<sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets></workbook>',
    },
    {
      name: 'xl/_rels/workbook.xml.rels',
      text: relationships([
        ['worksheet', 'worksheets/sheet1.xml'],
        ['styles', 'styles.xml'],
      ]),
    },
    {
      name: 'xl/styles.xml',
      text:
        `${DECLARATION}<styleSheet xmlns="${SHEET}">` +
        '<fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts>' +
        '<fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>' +
        '<borders count="1"><border/></borders><cellStyleXfs count="1"><xf/></cellStyleXfs>' +
        '<cellXfs count="3"><xf/><xf fontId="1" applyFont="1"/><xf numFmtId="4" applyNumberFormat="1"/></cellXfs>' +
        '</styleSheet>',
    },
    {
      name: 'xl/worksheets/sheet1.xml',
      text:
        `${DECLARATION}<worksheet xmlns="${SHEET}"><sheetData>` +
        `<row>${header.map((heading) => textCell(heading, STYLE.heading)).join('')}</row>` +
        rows.map((row) => `<row>${row.map(cell).join('')}</row>`).join('') +
        '</sheetData></worksheet>',
    },
  ]);
}

function relationships(targets: readonly (readonly [type: string, target: string])[]): string {
  const each = targets.map(
    ([type, target], index) =>
      `<Relationship Id="rId${String(index + 1)}" Type="${OFFICE}/${type}" Target="${target}"/>`,
  );
  return `${DECLARATION}<Relationships xmlns="${PACKAGE}/relationships">${each.join('')}</Relationships>`;
}

function cell(value: CsvValue): string {
  return typeof value === 'number'
    ? `<c s="${String(STYLE.amount)}"><v>${plainRupees(value)}</v></c>`
    : textCell(value, STYLE.text);
}

function textCell(value: string, style: number): string {
  const text = value.replace(NOT_XML, '').replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;');
  return `<c s="${String(style)}" t="inlineStr"><is><t xml:space="preserve">${text}</t></is></c>`;
}
