import { expect, type Page } from '@playwright/test';

import { inventedFamilyName } from './demo-tenant';
import { choose } from './forms';

/**
 * The desk, signed in on [desk], registers an invented patient and makes their walk-in visit for
 * [code] at the demo lab's main site, ending on the visit's screen.
 */
export async function makeWalkInVisit(desk: Page, code: string): Promise<void> {
  await desk.goto('/patients/new');
  const fullName = `Meena ${inventedFamilyName()}`;
  await desk.getByLabel('Full name').fill(fullName);
  await choose(desk, 'Sex', 'Female');
  await choose(desk, 'Date of birth or age', 'Age');
  await desk.getByRole('textbox', { name: 'Age' }).fill('41');
  await desk.getByRole('button', { name: 'Register patient' }).click();
  await expect(desk.getByRole('heading', { level: 1, name: fullName })).toBeVisible();

  await desk.getByRole('region', { name: 'Visits' }).getByRole('link', { name: 'New visit' }).click();
  const finder = desk.getByRole('searchbox', { name: 'Find a test' });
  await finder.fill(code);
  await finder.press('Enter');
  await desk.getByRole('combobox', { name: 'Site' }).selectOption({ label: 'Demo Diagnostics, Sector 14' });
  await desk.getByRole('button', { name: 'Make visit' }).click();
  await expect(desk.getByText(/^Visit MAIN-\d{6}-\d{4,} made\. Call it out to the patient\.$/)).toBeVisible();
}
