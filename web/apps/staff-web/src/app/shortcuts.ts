import { useEffect, useEffectEvent } from 'react';

/**
 * A key that triggers an action from anywhere on a screen (guide §9.3). None is a key the browser
 * reserves. A printable key works only outside text fields, where it would otherwise type.
 */
export interface Shortcut {
  /** As KeyboardEvent.key gives it. */
  readonly key: string;
  /** As shown on screen and in aria-keyshortcuts. */
  readonly label: string;
  readonly printable: boolean;
}

export const shortcuts = {
  findPatient: { key: '/', label: '/', printable: true },
  newPatient: { key: 'F2', label: 'F2', printable: false },
} as const satisfies Record<string, Shortcut>;

function isTextEntry(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false;
  return target.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName);
}

/** Calls [action] when [shortcut] is pressed with no modifier, while [enabled]. */
export function useShortcut(shortcut: Shortcut, action: () => void, enabled = true): void {
  const onShortcut = useEffectEvent(action);
  useEffect(() => {
    if (!enabled) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== shortcut.key || event.repeat || event.defaultPrevented) return;
      if (event.altKey || event.ctrlKey || event.metaKey) return;
      if (shortcut.printable && isTextEntry(event.target)) return;
      event.preventDefault();
      onShortcut();
    };
    window.addEventListener('keydown', onKeyDown);
    return () => {
      window.removeEventListener('keydown', onKeyDown);
    };
  }, [shortcut, enabled]);
}
