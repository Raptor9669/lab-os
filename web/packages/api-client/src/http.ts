import { ApiProblem } from './problem';

/**
 * The error every generated hook reports. orval reads this from the mutator, in place of the
 * problem bodies the contract lists, because [apiFetch] throws them as an [ApiProblem].
 */
// eslint-disable-next-line @typescript-eslint/no-unused-vars -- orval passes the contract's error bodies.
export type ErrorType<_Body> = ApiProblem;

/** The cookie the server keeps the CSRF token in, and the header every change must echo it in. */
export const CSRF_COOKIE = 'XSRF-TOKEN';
export const CSRF_HEADER = 'X-XSRF-TOKEN';

const SAFE_METHODS = new Set(['GET', 'HEAD', 'OPTIONS']);

/** The value of a cookie scripts can read, if the browser has it. */
export function readCookie(name: string): string | undefined {
  const prefix = `${name}=`;
  const cookie = document.cookie.split('; ').find((entry) => entry.startsWith(prefix));
  return cookie === undefined ? undefined : decodeURIComponent(cookie.slice(prefix.length));
}

/** The headers a same-origin change needs: the CSRF token, when the browser has one. */
export function csrfHeaders(): Record<string, string> {
  const token = readCookie(CSRF_COOKIE);
  return token === undefined ? {} : { [CSRF_HEADER]: token };
}

/**
 * Sends every generated API call (orval.config.ts). The session cookie goes along, changes echo
 * the CSRF token, and anything but a success throws an [ApiProblem], so callers handle successes
 * only. A cancelled request rethrows the AbortError for TanStack Query to recognise.
 */
export const apiFetch = async <T>(url: string, init: RequestInit): Promise<T> => {
  const method = (init.method ?? 'GET').toUpperCase();
  const headers = new Headers(init.headers);
  headers.set('Accept', 'application/json, application/problem+json');
  if (!SAFE_METHODS.has(method)) {
    for (const [name, value] of Object.entries(csrfHeaders())) headers.set(name, value);
  }

  let response: Response;
  try {
    response = await fetch(url, { ...init, method, headers, credentials: 'same-origin' });
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') throw error;
    throw ApiProblem.unreachable();
  }

  if (!response.ok) throw await ApiProblem.fromResponse(response);
  if (response.status === 204 || response.headers.get('Content-Length') === '0') return undefined as T;
  return (await response.json()) as T;
};
