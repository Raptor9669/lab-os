import { test as setup } from '@playwright/test';

import { buildAgent } from './support/lab-connect';

/*
 * Builds the Lab Connect agent and the test signing helper once, before any journey starts, so the
 * build never slows one down.
 */
setup('the Lab Connect agent and signing helper are built from this checkout', () => {
  setup.setTimeout(300_000);
  buildAgent();
});
