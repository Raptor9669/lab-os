import type { ComponentProps } from 'react';
import { cn } from '../cn';
import { focusRing } from '../focus';

/**
 * A box whose content scrolls sideways when it is wider than the page. Only then does the keyboard
 * reach it, so its hidden part can be scrolled into view with the arrow keys (WCAG 2.1.1), and a box
 * that fits adds no stop to the way through the page.
 */
export function ScrollBox({ className, ...props }: ComponentProps<'div'>) {
  return <div ref={focusableWhileWider} className={cn('relative overflow-x-auto', focusRing, className)} {...props} />;
}

/** Keeps [box] a tab stop while its content is wider than it is, as either changes size. */
function focusableWhileWider(box: HTMLDivElement) {
  const sizes = new ResizeObserver(() => {
    if (box.scrollWidth > box.clientWidth) box.tabIndex = 0;
    else box.removeAttribute('tabindex');
  });
  // Each is measured as it is first watched, too.
  sizes.observe(box);
  for (const content of box.children) sizes.observe(content);
  return () => {
    sizes.disconnect();
  };
}
