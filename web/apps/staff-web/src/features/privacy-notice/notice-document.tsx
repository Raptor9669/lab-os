import type { NoticePurpose, NoticeText } from '@labos/api-client/consent';
import { Button } from '@labos/ui';
import { type ReactNode, useState } from 'react';
import { useTranslation } from 'react-i18next';

/** A language's own name for itself, such as हिन्दी for `hi`, so anyone can find theirs. */
export function languageName(code: string): string {
  return new Intl.DisplayNames([code], { type: 'language' }).of(code) ?? code;
}

type HeadingLevel = 2 | 3 | 4;
const headings = { 2: ['h2', 'h3'], 3: ['h3', 'h4'], 4: ['h4', 'h5'] } as const;

interface NoticeDocumentProps {
  /** The notice in each language, in the order it is offered; the first is shown first. */
  texts: NoticeText[];
  /** The level of the notice's title in the page's outline; its parts are one below. */
  headingLevel?: HeadingLevel;
  /** The language shown, for a caller that needs to know it; otherwise the document keeps its own. */
  language?: string;
  onLanguageChange?: (language: string) => void;
  /** What follows each purpose, such as the patient's choice, in the language shown. */
  purposeEnd?: (purpose: NoticePurpose, language: string) => ReactNode;
}

/** A notice as patients read it, in one of its languages at a time. */
export function NoticeDocument({
  texts,
  headingLevel = 2,
  language: chosen,
  onLanguageChange,
  purposeEnd,
}: NoticeDocumentProps) {
  const { t } = useTranslation('consent');
  const [own, setOwn] = useState(texts[0]?.language);
  const language = chosen ?? own;
  const text = texts.find((each) => each.language === language) ?? texts[0];
  if (text === undefined) return null;
  const [Title, Part] = headings[headingLevel];

  return (
    <div className="flex flex-col gap-4">
      {texts.length > 1 ? (
        <div role="group" aria-label={t('notice.language')} className="flex flex-wrap gap-2">
          {texts.map((each) => (
            <Button
              key={each.language}
              size="sm"
              variant={each.language === text.language ? 'primary' : 'secondary'}
              aria-pressed={each.language === text.language}
              lang={each.language}
              onClick={() => {
                setOwn(each.language);
                onLanguageChange?.(each.language);
              }}
            >
              {languageName(each.language)}
            </Button>
          ))}
        </div>
      ) : null}
      <article lang={text.language} className="flex max-w-prose flex-col gap-4">
        <Title className="text-lg font-semibold">{text.title}</Title>
        {text.introduction.map((paragraph) => (
          <p key={paragraph}>{paragraph}</p>
        ))}
        <ol className="flex flex-col gap-4">
          {text.purposes.map((purpose) => (
            <li key={purpose.code} className="flex flex-col gap-2 rounded-md border border-border p-4">
              <Part className="font-semibold">{purpose.title}</Part>
              {purpose.description.map((paragraph) => (
                <p key={paragraph}>{paragraph}</p>
              ))}
              <p className="text-sm font-medium">{t('notice.dataUsed', { lng: text.language })}</p>
              <ul className="list-disc pl-5 text-sm">
                {purpose.data.map((item) => (
                  <li key={item}>{item}</li>
                ))}
              </ul>
              {purposeEnd?.(purpose, text.language)}
            </li>
          ))}
        </ol>
        {text.sections.map((section) => (
          <section key={section.heading} className="flex flex-col gap-2">
            <Part className="font-semibold">{section.heading}</Part>
            {section.paragraphs.map((paragraph) => (
              <p key={paragraph}>{paragraph}</p>
            ))}
          </section>
        ))}
      </article>
    </div>
  );
}
