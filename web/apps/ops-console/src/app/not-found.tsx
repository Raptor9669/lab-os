import { Button } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from './hooks';

export function NotFound() {
  const { t } = useTranslation(['common', 'ops']);
  useDocumentTitle(t('notFound.title'));
  return (
    <div className="flex flex-col items-start gap-3">
      <h1 className="text-xl font-semibold">{t('notFound.title')}</h1>
      <p className="text-muted-foreground">{t('notFound.body')}</p>
      <Button asChild variant="secondary">
        <Link to="/labs">{t('ops:notFound.action')}</Link>
      </Button>
    </div>
  );
}
