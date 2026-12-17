import { expect, type Page } from '@playwright/test';

/**
 * Chooses [option] in the radio group named [group] by clicking it, as a person would: the design
 * system draws each choice, and its radio covers the whole choice unseen.
 */
export async function choose(page: Page, group: string, option: string): Promise<void> {
  const choices = page.getByRole('radiogroup', { name: group, exact: true });
  const choice = choices.getByRole('radio', { name: option, exact: true });
  await choice.click();
  await expect(choice).toBeChecked();
}
