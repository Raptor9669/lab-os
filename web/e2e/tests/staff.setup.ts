import { test as setup } from '@playwright/test';

import { REMEMBERED_STAFF, rememberedSignIn, signInThroughKeycloak } from './support/staff';

/*
 * Signs in each remembered staff member once, through every form and with a one-time code, and
 * keeps the browser's cookies. Journeys then start signed in, as people do later in a shift,
 * without entering a code each time: Keycloak takes each code only once.
 */
for (const username of REMEMBERED_STAFF) {
  setup(`${username} signs in at the start of the shift`, async ({ page }) => {
    await signInThroughKeycloak(page, username);
    await page.context().storageState({ path: rememberedSignIn(username) });
  });
}
