import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';

/** Names the browser tab after the screen, so each screen has a distinct title (WCAG 2.4.2). */
export function useDocumentTitle(title: string): void {
  const { t } = useTranslation('ops');
  const appName = t('app.name');
  useEffect(() => {
    document.title = `${title} · ${appName}`;
  }, [title, appName]);
}
