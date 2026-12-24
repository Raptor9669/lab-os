import { crc32 } from './zip';
import { xlsxOf } from './xlsx';

/** The workbook's bytes as text: its files are stored as they are, so their XML reads as written. */
const textOf = (workbook: Uint8Array) => new TextDecoder().decode(workbook);

describe('an Excel workbook', () => {
  it('holds text as text and amounts as numbers of rupees', () => {
    const workbook = textOf(xlsxOf(['बिल', 'Name', 'Due'], [['1', 'Fixture & <One>', -45_050]]));

    expect(workbook.startsWith('PK')).toBe(true);
    expect(workbook).toContain('<c s="1" t="inlineStr"><is><t xml:space="preserve">बिल</t></is></c>');
    expect(workbook).toContain('Fixture &amp; &lt;One&gt;');
    expect(workbook).toContain('<c s="2"><v>-450.50</v></c>');
  });

  it.each(['=1+1', '@SUM(A1)', '-2+3'])('never runs %s as a formula', (text) => {
    const workbook = textOf(xlsxOf(['Reason'], [[text]]));

    expect(workbook).toContain(`<t xml:space="preserve">${text}</t>`);
    expect(workbook).not.toContain('<f>');
  });

  it('leaves out characters XML cannot hold', () => {
    expect(textOf(xlsxOf(['Name'], [['Fix\u0001ture']]))).toContain('>Fixture<');
  });

  it('checks each file with the CRC-32 every unzipper computes', () => {
    expect(crc32(new TextEncoder().encode('123456789'))).toBe(0xcbf43926);
  });
});
