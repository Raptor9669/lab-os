import { test as setup } from '@playwright/test';

import { buildAgent } from './support/lab-connect';

/* Builds the Lab Connect agent once, before any journey starts, so the build never slows one down. */
setup('the Lab Connect agent is built from this checkout', () => {
  setup.setTimeout(300_000);
  buildAgent();
});
