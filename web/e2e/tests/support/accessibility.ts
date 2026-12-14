import AxeBuilder from '@axe-core/playwright';
import { expect, type Page } from '@playwright/test';

/** The WCAG 2.1 AA rules the staff and patient screens meet (implementation guide §9.3). */
const WCAG_21_AA = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa'];

/** Checks the page as it stands with axe, and lists any violations by rule and element. */
export async function expectAccessible(page: Page): Promise<void> {
  await transitionsFinished(page);
  const { violations } = await new AxeBuilder({ page }).withTags(WCAG_21_AA).analyze();
  const found = violations.flatMap((violation) =>
    violation.nodes.map((node) => `${violation.id}: ${violation.help} at ${node.target.join(' ')}`),
  );
  expect(found).toEqual([]);
}

/**
 * Waits for the page's running transitions, such as a button's colour change after a click, so
 * contrast is measured on the colours they end on, not halfway. Endless animations aren't waited for.
 */
async function transitionsFinished(page: Page): Promise<void> {
  await page.evaluate(async () => {
    const finite = document
      .getAnimations()
      .filter((animation) => animation.effect?.getTiming().iterations !== Infinity);
    await Promise.all(finite.map((animation) => animation.finished.catch(() => undefined)));
  });
}
