import { expect, type Page } from '@playwright/test';

/**
 * Chooses [option] in the radio group named [group] by clicking its label, as a person would:
 * the design system draws the label and hides the radio itself.
 */
export async function choose(page: Page, group: string, option: string): Promise<void> {
  const choices = page.getByRole('group', { name: group, exact: true });
  await choices.getByText(option, { exact: true }).click();
  await expect(choices.getByRole('radio', { name: option, exact: true })).toBeChecked();
}
