import { csrfHeaders } from './http';
import { ApiProblem } from './problem';

/** Where staff sign in: the server starts the Keycloak sign-in there (guide §8.2). */
export const SIGN_IN_PATH = '/oauth2/authorization/staff';

/**
 * Signing in again after a failed attempt: Keycloak asks for every factor afresh instead of
 * reusing its own session, which may lack the second factor or belong to the wrong account.
 */
export const SIGN_IN_AFRESH_PATH = `${SIGN_IN_PATH}?prompt=login`;

/** Where our own team signs in to the ops console, through the ops realm (ADR-035). */
export const OPS_SIGN_IN_PATH = '/oauth2/authorization/ops';

/** Signing in to the ops console again, with every factor afresh. */
export const OPS_SIGN_IN_AFRESH_PATH = `${OPS_SIGN_IN_PATH}?prompt=login`;

/** The query parameter the server adds when a sign-in failed, on its way back to the app. */
export const SIGN_IN_PROBLEM_PARAMETER = 'sign-in';

/**
 * Why the server sent the browser back without a session: `second-factor` when the sign-in had no
 * one-time code or passkey (including the one that set up an authenticator), `failed` otherwise.
 */
export const SIGN_IN_PROBLEMS = ['second-factor', 'failed'] as const;
export type SignInProblem = (typeof SIGN_IN_PROBLEMS)[number];

/**
 * Ends the session here and at Keycloak, and resolves to the address to navigate to next:
 * Keycloak's sign-out, which returns to the app. The server answers a script with that address
 * instead of a redirect it couldn't follow.
 */
export async function signOut(): Promise<string> {
  let response: Response;
  try {
    response = await fetch('/logout', {
      method: 'POST',
      headers: { Accept: 'application/json', ...csrfHeaders() },
      credentials: 'same-origin',
    });
  } catch {
    throw ApiProblem.unreachable();
  }
  if (!response.ok) throw await ApiProblem.fromResponse(response);
  const body: unknown = await response.json();
  const redirectUrl = (body as { redirectUrl?: unknown } | null)?.redirectUrl;
  if (typeof redirectUrl !== 'string') throw new Error('Signing out returned no address to go to');
  return redirectUrl;
}
