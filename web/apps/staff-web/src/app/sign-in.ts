import { SIGN_IN_FAILED_PARAMETER, SIGN_IN_PATH } from '@labos/api-client';
import { browser } from './browser';

const RETURN_PATH_KEY = 'labos.returnPath';

/** Whether the server sent the browser back because signing in failed. */
export function signInFailed(): boolean {
  return new URLSearchParams(window.location.search).get(SIGN_IN_FAILED_PARAMETER) === 'failed';
}

/**
 * Sends the browser to sign in, remembering the screen to come back to. Only the path is kept,
 * never the query string, which could hold what someone typed.
 */
export function startSignIn(): void {
  const path = window.location.pathname;
  if (path !== '/') sessionStorage.setItem(RETURN_PATH_KEY, path);
  browser.leaveFor(SIGN_IN_PATH);
}

/** The screen to return to after signing in, given once. */
export function takeReturnPath(): string | undefined {
  const path = sessionStorage.getItem(RETURN_PATH_KEY);
  sessionStorage.removeItem(RETURN_PATH_KEY);
  return path?.startsWith('/') === true && !path.startsWith('//') ? path : undefined;
}
