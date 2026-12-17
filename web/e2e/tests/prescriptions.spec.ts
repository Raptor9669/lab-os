import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { makeWalkInVisit } from './support/visits';

/** A one-pixel PNG: a file of the right kind, picturing nobody. */
const SLIP = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
  'base64',
);

test.describe('Prescriptions', () => {
  test('[REQ-ORDR-007] the desk attaches a photo of the slip to the visit, refused anything else, and the technologist opens it as attached', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Thyroid profile ${code}`);
    await priceWalkIn(browser, code, '550');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    const visit = desk.url();

    const prescription = desk.getByRole('region', { name: 'Prescription' });
    await expect(prescription.getByText('No prescription is attached.')).toBeVisible();
    const input = prescription.getByLabel('Attach a photo or PDF of the prescription');
    await input.setInputFiles({
      name: 'slip.png',
      mimeType: 'image/png',
      buffer: Buffer.from('<html>not a photo</html>'),
    });
    await expect(prescription.getByText('Only a JPEG or PNG photo, or a PDF, can be attached.')).toBeVisible();
    await input.setInputFiles({ name: 'slip.png', mimeType: 'image/png', buffer: SLIP });
    await expect(prescription.getByText('Prescription attached.')).toBeVisible();
    await expect(prescription.getByRole('link', { name: 'Open Photo 1' })).toBeVisible();
    await expectAccessible(desk);
    await deskBrowser.close();

    const technologistBrowser = await browser.newContext();
    const technologist = await technologistBrowser.newPage();
    await signIn(technologist, 'technologist', visit);
    const opened = technologist
      .getByRole('region', { name: 'Prescription' })
      .getByRole('link', { name: 'Open Photo 1' });
    await expect(opened).toBeVisible();
    await expect(technologist.getByLabel('Attach a photo or PDF of the prescription')).toHaveCount(0);
    const file = await technologist.request.get((await opened.getAttribute('href')) ?? '');
    expect(file.status()).toBe(200);
    expect(file.headers()['content-type']).toBe('image/png');
    expect(file.headers()['content-security-policy']).toContain('sandbox');
    expect(Buffer.compare(await file.body(), SLIP)).toBe(0);
    await technologistBrowser.close();
  });
});
