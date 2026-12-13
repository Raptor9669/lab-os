import { apiFetch, CSRF_HEADER } from './http';
import { ApiProblem, NETWORK_UNREACHABLE } from './problem';
import { signOut } from './session';

const fetchMock = vi.fn<typeof fetch>();

beforeEach(() => {
  vi.stubGlobal('fetch', fetchMock);
  document.cookie = 'XSRF-TOKEN=token%2Fvalue';
});

afterEach(() => {
  document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT';
});

function json(body: unknown, status = 200, contentType = 'application/json'): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': contentType, 'X-Request-Id': 'req-12345678' },
  });
}

function sentHeaders(): Headers {
  const init = fetchMock.mock.calls[0]?.[1];
  return new Headers(init?.headers);
}

describe('apiFetch', () => {
  it('sends the session cookie and resolves to the body', async () => {
    fetchMock.mockResolvedValue(json({ id: 'p1' }));

    await expect(apiFetch('/api/v1/identity/patients/p1', { method: 'GET' })).resolves.toEqual({ id: 'p1' });

    expect(fetchMock.mock.calls[0]?.[1]?.credentials).toBe('same-origin');
    expect(sentHeaders().has(CSRF_HEADER)).toBe(false);
  });

  it('echoes the CSRF cookie on changes', async () => {
    fetchMock.mockResolvedValue(json({ id: 'p1' }, 201));

    await apiFetch('/api/v1/identity/patients', { method: 'POST', body: '{}' });

    expect(sentHeaders().get(CSRF_HEADER)).toBe('token/value');
  });

  it('resolves to nothing when there is no content', async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 204 }));

    await expect(apiFetch('/api/v1/platform/session/tenant', { method: 'PUT' })).resolves.toBeUndefined();
  });

  it('throws the problem the server returned', async () => {
    const body = {
      type: 'urn:labos:problem:IDENTITY_MOBILE_INVALID',
      title: 'The mobile number is invalid',
      status: 400,
      code: 'IDENTITY_MOBILE_INVALID',
      i18nKey: 'errors.IDENTITY_MOBILE_INVALID',
      errors: [{ field: 'contacts[0].mobile', code: 'Pattern' }],
    };
    fetchMock.mockResolvedValue(json(body, 400, 'application/problem+json'));

    const problem = await apiFetch('/api/v1/identity/patients', { method: 'POST' }).catch((error: unknown) => error);

    expect(problem).toBeInstanceOf(ApiProblem);
    expect(problem).toMatchObject({ status: 400, code: 'IDENTITY_MOBILE_INVALID', requestId: 'req-12345678' });
    expect((problem as ApiProblem).errorFor('contacts[0].mobile')).toBe('Pattern');
  });

  it('stands in a problem for a response that is not one', async () => {
    fetchMock.mockResolvedValue(new Response('<html>Bad gateway</html>', { status: 502, statusText: 'Bad Gateway' }));

    await expect(apiFetch('/api/v1/platform/session', { method: 'GET' })).rejects.toMatchObject({
      status: 502,
      code: 'PLATFORM_UNAVAILABLE',
      i18nKey: 'errors.PLATFORM_UNAVAILABLE',
    });
  });

  it('says when the server could not be reached', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));

    await expect(apiFetch('/api/v1/platform/session', { method: 'GET' })).rejects.toMatchObject({
      status: 0,
      code: NETWORK_UNREACHABLE,
    });
  });

  it('lets a cancelled request stay cancelled', async () => {
    fetchMock.mockRejectedValue(new DOMException('The operation was aborted', 'AbortError'));

    await expect(apiFetch('/api/v1/platform/session', { method: 'GET' })).rejects.toMatchObject({ name: 'AbortError' });
  });

  it('marks a missing session as needing sign-in', async () => {
    const body = {
      title: 'Sign in first',
      status: 401,
      code: 'PLATFORM_NOT_SIGNED_IN',
      i18nKey: 'errors.PLATFORM_NOT_SIGNED_IN',
    };
    fetchMock.mockResolvedValue(json(body, 401, 'application/problem+json'));

    const problem = (await apiFetch('/api/v1/platform/session', { method: 'GET' }).catch(
      (error: unknown) => error,
    )) as ApiProblem;

    expect(problem.needsSignIn).toBe(true);
  });
});

describe('signOut', () => {
  it('asks for JSON, echoes the CSRF cookie and resolves to where to go next', async () => {
    const keycloak = 'https://auth.example.in/realms/staff/protocol/openid-connect/logout?id_token_hint=x';
    fetchMock.mockResolvedValue(json({ redirectUrl: keycloak }));

    await expect(signOut()).resolves.toBe(keycloak);

    expect(fetchMock.mock.calls[0]?.[0]).toBe('/logout');
    expect(sentHeaders().get('Accept')).toBe('application/json');
    expect(sentHeaders().get(CSRF_HEADER)).toBe('token/value');
  });
});
