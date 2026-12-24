import { expect, type Page, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { approveFirstVersion, priceWalkIn } from './support/tests';
import { acceptAndOpenResult, labelAndCollect, makeWalkInVisit } from './support/visits';

/*
 * Each run adds a test with a code of its own, on the demo base catalogue's blood group (no unit):
 * a rapid card read from an answer list, and the reader's notes as a narrative. The answers, and
 * which one is marked abnormal, are invented for the run: not clinical content.
 */
test.describe('Manual results', () => {
  test('[REQ-CATL-008] [REQ-RSLT-008] the admin drafts a test read from an answer list, with one answer marked abnormal, and notes as a narrative; the bench chooses an answer, writes the notes over two lines and validates', async ({
    browser,
  }) => {
    // Four people and a test made for the run: three times a journey's usual time.
    test.slow();
    const code = inventedLabCode();
    const name = `Rapid card ${code}`;

    // The admin drafts the test: a card read from two answers, and the reader's notes.
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/tests/new');
    await admin.getByRole('textbox', { name: 'Test code' }).fill(code);
    await admin.locator('input[name="name"]').fill(name);
    await admin.getByRole('combobox', { name: 'Department' }).selectOption({ label: 'Haematology' });
    await admin.getByRole('combobox', { name: 'Tube' }).selectOption({ label: 'EDTA (lavender top)' });
    await admin.getByRole('textbox', { name: 'Routine turnaround, in hours' }).fill('1');
    await useBloodGroup(admin, 1);
    const card = admin.getByRole('group', { name: 'Parameter 1' });
    await card.getByRole('textbox', { name: 'Code' }).fill('CARD');
    await card.getByRole('textbox', { name: 'Name' }).fill('Card');
    await card.getByRole('radio', { name: 'From an answer list' }).click();
    await card.getByRole('textbox', { name: 'Answer 1' }).fill('Line seen');
    await card.getByRole('checkbox', { name: 'Abnormal: answer 1' }).check();
    await card.getByRole('textbox', { name: 'Answer 2' }).fill('No line');
    await admin.getByRole('button', { name: 'Add parameter' }).click();
    await useBloodGroup(admin, 2);
    const notes = admin.getByRole('group', { name: 'Parameter 2' });
    await notes.getByRole('textbox', { name: 'Code' }).fill('NOTES');
    await notes.getByRole('textbox', { name: 'Name' }).fill('Notes');
    await notes.getByRole('radio', { name: 'Narrative' }).click();
    await expectAccessible(admin);
    await admin.getByRole('button', { name: 'Save draft' }).click();
    await expect(admin.getByRole('heading', { name: 'Draft: version 1' })).toBeVisible();
    const draft = admin.getByRole('region', { name: 'Draft: version 1' });
    await expect(draft.getByRole('list', { name: 'Answers' }).getByRole('listitem')).toHaveText([
      'Line seen (abnormal)',
      'No line',
    ]);
    await expect(draft.getByText('Narrative, over several lines')).toBeVisible();
    await adminBrowser.close();

    await approveFirstVersion(browser, code, { rangeGaps: false });
    await priceWalkIn(browser, code, '300');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    const sampleId = await labelAndCollect(desk);
    await deskBrowser.close();

    // The bench chooses the abnormal answer and writes the notes over two lines.
    const benchBrowser = await browser.newContext();
    const bench = await benchBrowser.newPage();
    await signIn(bench, 'technologist', '/');
    await acceptAndOpenResult(bench, sampleId, name);
    const result = bench.getByRole('region', { name: `${name} ${code}` });
    await result.getByRole('button', { name: 'Enter Card' }).click();
    await result.getByRole('combobox', { name: 'Answer' }).selectOption('Line seen');
    await expectAccessible(bench);
    await result.getByRole('button', { name: 'Save the value' }).click();
    await expect(result.getByText('Card recorded.')).toBeVisible();
    await expect(result.getByRole('row', { name: /^Card CARD Line seen — — Abnormal/ })).toBeVisible();
    await result.getByRole('button', { name: 'Enter Notes' }).click();
    await result.getByRole('textbox', { name: 'Value' }).fill('Invented first line\nInvented second line');
    await result.getByRole('button', { name: 'Save the value' }).click();
    await expect(result.getByText('Notes recorded.')).toBeVisible();
    await result.getByRole('button', { name: 'Validate', exact: true }).click();
    await expect(result.getByText('Test validated.')).toBeVisible();
    await benchBrowser.close();
  });
});

/** Picks the demo base catalogue's ABO blood group, which has no unit, for parameter [number]. */
async function useBloodGroup(admin: Page, number: number): Promise<void> {
  const parameter = admin.getByRole('group', { name: `Parameter ${String(number)}` });
  await parameter.getByRole('button', { name: `Choose base test: Parameter ${String(number)}` }).click();
  await admin.getByRole('searchbox', { name: `Search the base catalogue for Parameter ${String(number)}` }).fill('ABO');
  await admin.getByRole('button', { name: `Use ABO blood group for Parameter ${String(number)}` }).click();
}
