import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { fillNewTest, WHY_RANGE_GAPS } from './support/tests';

/* Each run adds a test with a code of its own; support/tests.ts says what it is made of. */
test.describe("The lab's tests", () => {
  test('[REQ-CATL-004] [REQ-CATL-005] [REQ-CATL-017] the admin drafts a test with its ranges; the pathologist sees whom they leave out, and approves it with the reason', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    const name = `Blood count ${code}`;

    // Each person in a browser of their own.
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/tests');
    await admin.getByRole('link', { name: 'New test' }).click();
    await fillNewTest(admin, code, name);
    await expectAccessible(admin);
    await admin.getByRole('button', { name: 'Save draft' }).click();

    await expect(
      admin.getByText(`${code} added. Its first version waits for the pathologist's approval.`),
    ).toBeVisible();
    await expect(admin.getByRole('heading', { name: 'Draft: version 1' })).toBeVisible();
    await expect(admin.getByRole('button', { name: 'Approve' })).toHaveCount(0);
    await expectAccessible(admin);
    await adminBrowser.close();

    const pathologistBrowser = await browser.newContext();
    const pathologist = await pathologistBrowser.newPage();
    await signIn(pathologist, 'signatory', '/tests');
    const row = pathologist.getByRole('row', { name: code });
    await expect(row.getByText('Awaiting approval')).toBeVisible();
    await row.getByRole('link', { name: code }).click();
    const draft = pathologist.getByRole('region', { name: 'Draft: version 1' });
    await expect(draft.getByText('Female, 18 years and over: 12.0 – 15.5 g/dL')).toBeVisible();
    await expectAccessible(pathologist);
    await draft.getByRole('button', { name: 'Approve' }).click();
    await draft.getByRole('textbox', { name: 'Note (optional)' }).fill('Checked for the demo');
    // Men and children have no range, so it isn't approved until the pathologist says why.
    await expect(draft.getByText('No range for:')).toBeVisible();
    await draft.getByRole('button', { name: 'Approve version 1' }).click();
    const why = draft.getByRole('textbox', { name: WHY_RANGE_GAPS });
    await expect(why).toHaveAttribute('aria-invalid', 'true');
    await expectAccessible(pathologist);
    await why.fill('Placeholder range, not reviewed');
    await draft.getByRole('button', { name: 'Approve version 1' }).click();

    await expect(pathologist.getByText('Version 1 approved. It is active from now.')).toBeVisible();
    const active = pathologist.getByRole('region', { name: 'Active version' });
    await expect(active.getByText(name)).toBeVisible();
    await expect(active.getByText("Pathologist's note: Checked for the demo")).toBeVisible();
    await expect(active.getByText('Without a range for some patients: Placeholder range, not reviewed')).toBeVisible();
    await pathologistBrowser.close();
  });
});
