import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode, inventedRrn, inventedUpiReference } from './support/demo-tenant';
import { choose } from './support/forms';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { makeWalkInVisit } from './support/visits';

/* Each run bills a visit of its own invented patient, for a test with a code of its own. */
test.describe('Bills', () => {
  test('[REQ-BILL-001] [REQ-BILL-003] the desk bills a visit, then takes cash and UPI until it is paid', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Blood count ${code}`);
    await priceWalkIn(browser, code, '450');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    const visit = desk.url();
    await desk.getByRole('region', { name: 'Bill' }).getByRole('button', { name: 'Make bill' }).click();

    await expect(desk.getByText(/^Bill MAIN\/\d{4}\/\d{6} issued\.$/)).toBeVisible();
    await expect(desk.getByRole('heading', { level: 1, name: 'Bill of Supply' })).toBeVisible();
    await expect(desk.getByRole('row', { name: `1 ${code} Blood count ${code} ₹450` })).toBeVisible();
    await expect(desk.getByRole('row', { name: 'Due ₹450' })).toBeVisible();
    await expectAccessible(desk);

    await desk.getByRole('textbox', { name: 'Amount (₹)' }).fill('200');
    await desk.getByRole('button', { name: 'Record payment' }).click();
    await expect(desk.getByText('₹200 received in cash.')).toBeVisible();
    await expect(desk.getByRole('row', { name: 'Due ₹250' })).toBeVisible();

    await choose(desk, 'Paid by', 'UPI');
    await desk.getByRole('textbox', { name: 'Amount (₹)' }).fill('250');
    await desk.getByRole('textbox', { name: 'UPI reference' }).fill(inventedUpiReference());
    await desk.getByRole('button', { name: 'Record payment' }).click();
    await expect(desk.getByText('₹250 received by UPI.')).toBeVisible();
    await expect(desk.getByText('Paid in full')).toBeVisible();
    await expect(desk.getByRole('button', { name: 'Record payment' })).toBeHidden();
    await expectAccessible(desk);

    await desk.goto(visit);
    await expect(desk.getByRole('region', { name: 'Bill' }).getByText('Paid in full')).toBeVisible();
    await deskBrowser.close();
  });

  test("[REQ-BILL-018] the desk takes a card and a bank transfer, each with its reference, and never the card's own number", async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Blood count ${code}`);
    await priceWalkIn(browser, code, '450');
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    await desk.getByRole('region', { name: 'Bill' }).getByRole('button', { name: 'Make bill' }).click();

    await choose(desk, 'Paid by', 'Card');
    await desk.getByRole('textbox', { name: 'Amount (₹)' }).fill('200');
    const slip = desk.getByRole('textbox', { name: 'RRN on the charge slip' });
    await slip.fill('4111111111111111');
    await desk.getByRole('button', { name: 'Record payment' }).click();
    await expect(desk.getByText(/^That doesn't look like this reference\./)).toBeVisible();
    await expectAccessible(desk);
    await slip.fill(inventedRrn());
    await desk.getByRole('button', { name: 'Record payment' }).click();
    await expect(desk.getByText('₹200 received by card.')).toBeVisible();

    await choose(desk, 'Paid by', 'Bank transfer');
    await desk.getByRole('textbox', { name: 'Amount (₹)' }).fill('250');
    await desk.getByRole('textbox', { name: 'UTR' }).fill(`DEMO${inventedRrn()}`);
    await desk.getByRole('button', { name: 'Record payment' }).click();
    await expect(desk.getByText('Paid in full')).toBeVisible();
    await expectAccessible(desk);
    await deskBrowser.close();
  });

  test('[REQ-ORDR-026] [REQ-BILL-024] a bill at a wrong price is cancelled, the visit priced again, and billed again with its tests kept', async ({
    browser,
  }) => {
    test.slow();
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Blood count ${code}`);
    await priceWalkIn(browser, code, '450');
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/');
    await makeWalkInVisit(admin, code);
    const visit = admin.url();
    await admin.getByRole('region', { name: 'Bill' }).getByRole('button', { name: 'Make bill' }).click();
    await expect(admin.getByRole('row', { name: 'Due ₹450' })).toBeVisible();
    const bill = admin.url();
    await priceWalkIn(browser, code, '400');

    // A bill never changes, so the visit isn't priced again under it.
    await admin.goto(visit);
    await admin.getByRole('button', { name: 'Correct the rate card' }).click();
    const correction = admin.getByRole('form', { name: 'Correct the rate card' });
    await correction.getByRole('textbox', { name: 'Why it is corrected' }).fill('The price was set wrong');
    await correction.getByRole('button', { name: 'Save the correction' }).click();
    await expect(correction.getByText(/^The visit has a bill at the old prices\./)).toBeVisible();
    await expectAccessible(admin);

    await admin.goto(bill);
    const refunds = admin.getByRole('region', { name: 'Refunds' });
    await refunds.getByRole('button', { name: 'Cancel and bill again' }).click();
    const form = refunds.getByRole('form', { name: /^Cancel bill .+ and bill again$/ });
    await form.getByRole('textbox', { name: 'Reason' }).fill('The price was set wrong');
    await expectAccessible(admin);
    await form.getByRole('button', { name: 'Ask to cancel and bill again' }).click();
    await expect(
      refunds.getByText('Bill cancelled. Its tests stay ordered; bill them again from the visit.'),
    ).toBeVisible();

    await admin.goto(visit);
    await admin.getByRole('button', { name: 'Correct the rate card' }).click();
    await correction.getByRole('textbox', { name: 'Why it is corrected' }).fill('The price was set wrong');
    await correction.getByRole('button', { name: 'Save the correction' }).click();
    await expect(admin.getByText(/^Corrected from .+ \(₹450\) to .+ \(₹400\)$/)).toBeVisible();
    await admin.getByRole('region', { name: 'Bill' }).getByRole('button', { name: 'Make bill' }).click();
    await expect(admin.getByRole('row', { name: 'Due ₹400' })).toBeVisible();
    await expect(admin.getByText(/^In place of bill .+, which was cancelled\.$/)).toBeVisible();
    await adminBrowser.close();
  });

  test("[REQ-BILL-005] the admin sees how each site's bills are numbered", async ({ page }) => {
    await signIn(page, 'admin', '/');
    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Bill numbering' }).click();

    await expect(page.getByRole('heading', { level: 1, name: 'Bill numbering' })).toBeVisible();
    await expect(page.getByRole('row', { name: /Sector 14 MAIN MAIN MAIN\/\d{4}\/\d{6}/ })).toBeVisible();
    await expectAccessible(page);
  });

  test("[REQ-BILL-019] the admin sets the accounting code and closing words of a site's bills, and the next bill says them", async ({
    browser,
  }) => {
    // Three people, a test and a bill made for the run: three times a journey's usual time.
    test.slow();
    const code = inventedLabCode();
    const closing = `Invented closing words ${code}`;
    await addOrderableTest(browser, code, `Blood count ${code}`);
    await priceWalkIn(browser, code, '450');

    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/');
    await admin.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Bill numbering' }).click();
    const wording = admin.getByRole('region', { name: 'What bills say of the lab' });
    await wording.getByRole('button', { name: "Change what Demo Diagnostics, Sector 14's bills say" }).click();
    // 9993 is a placeholder: the lab's accountant gives the code.
    await wording.getByRole('textbox', { name: 'SAC code' }).fill('9993');
    await wording.getByRole('textbox', { name: 'Closing words' }).fill(closing);
    await expectAccessible(admin);
    await wording.getByRole('button', { name: 'Save' }).click();
    await expect(wording.getByText("Demo Diagnostics, Sector 14's bills issued from now on say this.")).toBeVisible();
    await adminBrowser.close();

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    await desk.getByRole('region', { name: 'Bill' }).getByRole('button', { name: 'Make bill' }).click();
    await expect(desk.getByText(/^Bill MAIN\/\d{4}\/\d{6} issued\.$/)).toBeVisible();
    await expect(desk.getByText(closing)).toBeVisible();
    await expect(desk.getByText('9993')).toBeVisible();
    await expectAccessible(desk);
    await deskBrowser.close();
  });
});
