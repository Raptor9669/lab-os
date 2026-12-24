import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { signIn } from './support/staff';

/* What waits depends on the runs before, so the journey checks that the link and the page say the same. */
test.describe('Needs attention', () => {
  test('[REQ-PLAT-032] the admin opens what needs attention, each with the screen to do it on', async ({ page }) => {
    await signIn(page, 'admin', '/attention');
    await expect(page.getByRole('heading', { level: 1, name: 'Needs attention' })).toBeVisible();
    const main = page.getByRole('main');
    const nothing = main.getByText('Nothing needs your attention.');
    const items = main.getByRole('listitem');
    await expect(nothing.or(items.first())).toBeVisible();
    await expectAccessible(page);

    const count = await items.count();
    const link = page.getByRole('link', { name: /^\d+ things? needs? attention$/ });
    if (count === 0) {
      await expect(link).toBeHidden();
      return;
    }
    await expect(link).toHaveText(new RegExp(`^${String(count)} things? needs? attention$`));
    await items.first().getByRole('link').click();
    await expect(page.getByRole('heading', { level: 1, name: 'Needs attention' })).toBeHidden();
  });
});
