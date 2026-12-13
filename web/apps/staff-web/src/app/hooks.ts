import { useEffect, useEffectEvent, useState } from 'react';
import { useTranslation } from 'react-i18next';

/** [value], once it has stopped changing for [delayMs]. Values are compared by their JSON. */
export function useDebouncedValue<T>(value: T, delayMs: number): T {
  const [settled, setSettled] = useState(value);
  const key = JSON.stringify(value);
  const settle = useEffectEvent(() => {
    setSettled(value);
  });
  useEffect(() => {
    const timer = window.setTimeout(settle, delayMs);
    return () => {
      window.clearTimeout(timer);
    };
  }, [key, delayMs]);
  return settled;
}

/** Names the browser tab after the screen, so each screen has a distinct title (WCAG 2.4.2). */
export function useDocumentTitle(title: string): void {
  const { t } = useTranslation();
  const appName = t('app.name');
  useEffect(() => {
    document.title = `${title} · ${appName}`;
  }, [title, appName]);
}
