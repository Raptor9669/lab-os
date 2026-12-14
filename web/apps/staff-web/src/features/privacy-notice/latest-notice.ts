import type { ApiProblem } from '@labos/api-client';
import { type NoticeText, type NoticeVersion, useGetNotice, useGetNoticeVersion } from '@labos/api-client/consent';
import { PATIENT_NOTICE } from './permissions';

export type LatestNotice =
  | { status: 'loading' }
  | { status: 'failed'; problem: ApiProblem }
  | { status: 'unpublished' }
  | { status: 'published'; version: NoticeVersion };

/** The latest version of the notice patients are shown, which they consent under. */
export function useLatestNotice(): LatestNotice {
  const notice = useGetNotice(PATIENT_NOTICE);
  const number = notice.data?.version ?? 0;
  const version = useGetNoticeVersion(PATIENT_NOTICE, number, { query: { enabled: number > 0 } });
  if (notice.isError) return { status: 'failed', problem: notice.error };
  if (notice.isPending) return { status: 'loading' };
  if (number === 0) return { status: 'unpublished' };
  if (version.isError) return { status: 'failed', problem: version.error };
  if (version.isPending) return { status: 'loading' };
  return { status: 'published', version: version.data };
}

/** The notice's text in [language], or in its first language when it isn't in [language]. */
export function textIn(version: NoticeVersion, language: string | undefined): NoticeText | undefined {
  return version.texts.find((text) => text.language === language) ?? version.texts[0];
}

/** Each purpose's title in [language], by purpose code. */
export function purposeTitles(version: NoticeVersion | undefined, language: string | undefined): Map<string, string> {
  const text = version === undefined ? undefined : textIn(version, language);
  return new Map(text?.purposes.map((purpose) => [purpose.code, purpose.title]));
}
