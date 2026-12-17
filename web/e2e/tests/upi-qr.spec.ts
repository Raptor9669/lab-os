import { createHmac, randomUUID } from 'node:crypto';

import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { makeWalkInVisit } from './support/visits';

/*
 * The lab admin connects the gateway simulator with a secret of the run's own, and the journey signs
 * the simulator's webhook with it, as the gateway would once the patient pays. A gateway the demo
 * lab didn't have before is disconnected again at the end.
 */
test.describe('UPI QR', () => {
  test("[REQ-INTG-003] [REQ-BILL-015] the desk shows a UPI QR for the bill, and the gateway's notice marks it paid", async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Blood count ${code}`);
    await priceWalkIn(browser, code, '450');

    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    const deskBrowser = await browser.newContext();
    const secret = `e2e-webhook-secret-${randomUUID()}`;
    let connectedBefore = true;
    try {
      await signIn(admin, 'admin', '/');
      await admin.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Payment gateway' }).click();
      await expect(admin.getByRole('heading', { level: 1, name: 'Payment gateway' })).toBeVisible();
      connectedBefore = await admin.getByRole('heading', { name: 'Replace the gateway' }).isVisible();
      await admin.getByRole('textbox', { name: "Lab's UPI ID" }).fill('demolab@okaxis');
      await admin.getByRole('textbox', { name: 'Name patients see' }).fill('Demo Diagnostics');
      await admin.getByLabel('Webhook secret').fill(secret);
      await admin.getByRole('button', { name: 'Connect' }).click();
      await expect(admin.getByText('The payment gateway is connected.')).toBeVisible();
      const webhook = (await admin.getByText(/\/webhooks\/payments\//).textContent()) ?? '';
      await expectAccessible(admin);

      const desk = await deskBrowser.newPage();
      await signIn(desk, 'desk', '/');
      await makeWalkInVisit(desk, code);
      await desk.getByRole('region', { name: 'Bill' }).getByRole('button', { name: 'Make bill' }).click();
      await expect(desk.getByRole('row', { name: 'Due ₹450' })).toBeVisible();

      await desk.getByRole('button', { name: 'Show UPI QR' }).click();
      await expect(desk.getByRole('img', { name: 'UPI QR for ₹450 to Demo Diagnostics' })).toBeVisible();
      await expect(desk.getByText('Pay ₹450 to Demo Diagnostics (demolab@okaxis)')).toBeVisible();
      await expect(desk.getByRole('button', { name: 'Record payment' })).toBeHidden();
      await expectAccessible(desk);

      // The patient pays: the gateway tells Lab OS, signing its notice.
      const billId = new URL(desk.url()).pathname.split('/').pop() ?? '';
      const bill = (await (await desk.request.get(`/api/v1/billing/bills/${billId}`)).json()) as {
        upiWaiting: { upiUri: string };
      };
      const orderId = new URL(bill.upiWaiting.upiUri.replace('upi://', 'https://')).searchParams.get('tr') ?? '';
      const body = JSON.stringify({
        eventId: `evt-${randomUUID()}`,
        orderId,
        status: 'paid',
        amountPaise: 45000,
        utr: `UTR${String(Date.now()).slice(-9)}`,
        paidAt: new Date().toISOString(),
      });
      const signature = createHmac('sha256', secret).update(body).digest('hex');
      const notice = await desk.request.post(webhook, {
        data: body,
        headers: { 'Content-Type': 'application/json', 'X-Simulator-Signature': `sha256=${signature}` },
      });
      expect(notice.status()).toBe(204);

      await expect(desk.getByText('₹450 received by UPI through the gateway.')).toBeVisible({ timeout: 15_000 });
      await expect(desk.getByText('Paid in full')).toBeVisible();
      await expect(desk.getByRole('row', { name: /UPI \(gateway\) UTR\d{9} Deepak Desk ₹450/ })).toBeVisible();
    } finally {
      if (!connectedBefore) {
        await admin.getByRole('button', { name: 'Disconnect' }).click();
        await admin.getByRole('button', { name: 'Disconnect the gateway' }).click();
        await expect(admin.getByText('The payment gateway is disconnected.')).toBeVisible();
      }
      await deskBrowser.close();
      await adminBrowser.close();
    }
  });
});
