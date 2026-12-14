import { type Breach, type BreachNotice, BreachNoticeKind, useGetBreachNotice } from '@labos/api-client/consent';
import { Badge, Button, Card, CardContent, CardHeader, ChoiceGroup } from '@labos/ui';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { languageName } from '../privacy-notice/notice-document';

/**
 * The incident's notices (DPDP Rule 7; ADR-034): the patients', in each of their languages, and
 * the Board's intimation and report, to copy into the Board's form. Each is made from the latest
 * assessment until it is sent, and shown as it was sent after.
 */
export function BreachNotices({ breach }: { breach: Breach }) {
  const { t } = useTranslation('consent');
  const titleId = useId();
  const [kind, setKind] = useState<BreachNoticeKind>(BreachNoticeKind.patients);
  const [language, setLanguage] = useState<string>();
  const assessed = breach.assessment?.personalData === true;
  const notice = useGetBreachNotice(
    breach.id,
    kind,
    kind === BreachNoticeKind.patients && language !== undefined ? { language } : undefined,
    {
      query: { enabled: assessed },
    },
  );

  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('breaches.notices.title')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {!assessed ? (
          <p className="text-muted-foreground">
            {breach.assessment === undefined ? t('breaches.notices.notAssessed') : t('breaches.notices.notPersonal')}
          </p>
        ) : (
          <>
            <ChoiceGroup
              name="notice"
              legend={t('breaches.notices.which')}
              choices={Object.values(BreachNoticeKind).map((value) => ({
                value,
                label: t(`breaches.notices.kinds.${value}`),
              }))}
              value={kind}
              onChange={setKind}
            />
            {notice.isError ? (
              <ProblemAlert problem={notice.error} />
            ) : notice.isPending ? (
              <p aria-busy className="text-muted-foreground">
                {t('breaches.notices.loading')}
              </p>
            ) : (
              <NoticeView notice={notice.data} onLanguage={setLanguage} />
            )}
          </>
        )}
      </CardContent>
    </Card>
  );
}

function NoticeView({ notice, onLanguage }: { notice: BreachNotice; onLanguage: (language: string) => void }) {
  const { t } = useTranslation('consent');
  const [copied, setCopied] = useState(false);
  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center gap-2">
        <Badge tone={notice.sent ? 'success' : 'warning'}>
          {notice.sent ? t('breaches.notices.sent') : t('breaches.notices.draft')}
        </Badge>
        {notice.drill ? <Badge tone="info">{t('breaches.drill')}</Badge> : null}
        <span className="text-sm text-muted-foreground">
          {t('breaches.notices.template', { version: notice.templateVersion })}
        </span>
      </div>
      {notice.languages.length > 1 ? (
        <ChoiceGroup
          name="language"
          legend={t('breaches.notices.language')}
          choices={notice.languages.map((value) => ({ value, label: languageName(value) }))}
          value={notice.language}
          onChange={onLanguage}
        />
      ) : null}
      <article lang={notice.language} className="flex flex-col gap-3 rounded-md border border-border p-4">
        <h3 className="text-lg font-semibold">{notice.title}</h3>
        {notice.sections.map((section) => (
          // A section is told apart by its heading, or, for the opening ones without, by its first paragraph.
          <section key={section.heading ?? section.paragraphs[0]} className="flex flex-col gap-1">
            {section.heading === undefined ? null : <h4 className="font-medium">{section.heading}</h4>}
            {section.paragraphs.map((paragraph) => (
              <p key={paragraph}>{paragraph}</p>
            ))}
            {section.items.length === 0 ? null : (
              <ul className="list-disc pl-5">
                {section.items.map((item) => (
                  <li key={item}>{item}</li>
                ))}
              </ul>
            )}
          </section>
        ))}
      </article>
      <div className="flex items-center gap-3">
        <Button
          variant="secondary"
          className="w-fit"
          onClick={() => {
            void navigator.clipboard.writeText(notice.text).then(() => {
              setCopied(true);
            });
          }}
        >
          {t('breaches.notices.copy')}
        </Button>
        <p role="status" className="text-sm text-muted-foreground">
          {copied ? t('breaches.notices.copied') : ''}
        </p>
      </div>
    </div>
  );
}
