import { SIGN_IN_PATH, SIGN_IN_PROBLEM_PARAMETER, SIGN_IN_PROBLEMS, type SignInProblem } from '@labos/api-client';
import { browser } from './browser';

const RETURN_PATH_KEY = 'labos.returnPath';

/** Why the server sent the browser back from signing in without a session, if it did. */
export function signInProblem(): SignInProblem | undefined {
  const value = new URLSearchParams(window.location.search).get(SIGN_IN_PROBLEM_PARAMETER);
  return SIGN_IN_PROBLEMS.find((problem) => problem === value);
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
