import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';

/**
 * Automated WCAG 2.2 A/AA checks with axe-core on the page as it is now. Serious and critical problems fail the test;
 * the rest are attached to the report. Automated checks find only part of what matters, so keyboard and screen-reader
 * checks by hand are still needed (see docs/testing/test-report.md).
 */
export async function audit(page: Page, name: string, { soft = false }: { soft?: boolean } = {}) {
  // Wait until loading placeholders are gone; "network idle" never comes on pages that refresh in the background.
  await page.waitForLoadState('load');
  await expect(page.locator('[aria-busy="true"], .animate-shimmer')).toHaveCount(0);
  const results = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']).analyze();
  await test.info().attach(`axe-${name}.json`, {
    body: JSON.stringify(results.violations, null, 2),
    contentType: 'application/json',
  });
  const blocking = results.violations
    .filter((v) => v.impact === 'serious' || v.impact === 'critical')
    .map((v) => {
      const nodes = v.nodes
        .slice(0, 4)
        .map(
          (n) => `\n    ${n.target.join(' ')}: ${n.html.slice(0, 200)}\n      ${(n.failureSummary ?? '').replace(/\n/g, ' ')}`,
        );
      return `${v.id} (${v.impact}): ${v.help}${nodes.join('')}`;
    });
  // soft: the test goes on to its other pages and fails at the end, so one run lists every page's problems
  (soft ? expect.soft : expect)(blocking, `${name}: accessibility problems`).toEqual([]);
}
