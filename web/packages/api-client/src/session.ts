import { csrfHeaders } from './http';
import { ApiProblem } from './problem';

/** Where staff sign in: the server starts the Keycloak sign-in there (guide §8.2). */
export const SIGN_IN_PATH = '/oauth2/authorization/staff';

/** The query parameter the server adds when a sign-in failed, on its way back to the app. */
export const SIGN_IN_FAILED_PARAMETER = 'sign-in';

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
