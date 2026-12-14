import type { Age } from '@labos/api-client/identity';

const DAY_MS = 86_400_000;

function daysIn(year: number, month: number): number {
  return new Date(Date.UTC(year, month, 0)).getUTCDate();
}

/**
 * The age on [day] of someone born on [birthDate], both ISO dates, in whole years, months and days,
 * as the server works it out (Java's `Period.between`): the months first, then the days from the
 * birth date moved on by them.
 */
export function ageOn(birthDate: string, day: string): Age {
  const [birthYear, birthMonth, birthDay] = birthDate.split('-').map(Number) as [number, number, number];
  const [year, month, date] = day.split('-').map(Number) as [number, number, number];
  let months = (year - birthYear) * 12 + (month - birthMonth);
  let days = date - birthDay;
  if (months > 0 && days < 0) {
    months -= 1;
    const anchorYear = birthYear + Math.floor((birthMonth - 1 + months) / 12);
    const anchorMonth = ((birthMonth - 1 + months) % 12) + 1;
    const anchor = Date.UTC(anchorYear, anchorMonth - 1, Math.min(birthDay, daysIn(anchorYear, anchorMonth)));
    days = Math.round((Date.UTC(year, month - 1, date) - anchor) / DAY_MS);
  }
  return { years: Math.floor(months / 12), months: months % 12, days };
}

const SITE_KEY = 'labos.visit-site';

/** The site this device last made a visit at, for the next visit to start from. */
export function rememberedSite(): string | null {
  return localStorage.getItem(SITE_KEY);
}

export function rememberSite(siteId: string): void {
  localStorage.setItem(SITE_KEY, siteId);
}
