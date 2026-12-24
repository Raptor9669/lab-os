/** One request the app sent to the fake API. */
export interface SentRequest {
  method: string;
  path: string;
  /** The query string's parameters, which routes ignore. */
  query: URLSearchParams;
  headers: Headers;
  body: unknown;
}

type Reply = Response | (() => Response) | ((request: SentRequest) => Response | Promise<Response>);

/** What every screen's header asks (ADR-150): nothing waits, unless a test says otherwise. */
const EVERY_SCREEN: Record<string, Reply | Reply[]> = {
  'GET /api/v1/platform/attention': () => json({ items: [] }),
};

/**
 * Stands in for the server: answers `METHOD /path` with a reply, records every request, and
 * answers anything unexpected with 501 so a test sees it in [unexpected].
 */
export function fakeApi(replies: Record<string, Reply | Reply[]>) {
  const sent: SentRequest[] = [];
  const unexpected: string[] = [];
  const queues = new Map(
    Object.entries({ ...EVERY_SCREEN, ...replies }).map(([route, reply]) => [
      route,
      Array.isArray(reply) ? [...reply] : reply,
    ]),
  );

  const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(input instanceof Request ? input.url : String(input), window.location.origin);
    const method = (init?.method ?? 'GET').toUpperCase();
    // JSON is parsed; a form, such as an upload, is kept as sent.
    const body: unknown =
      typeof init?.body === 'string' ? JSON.parse(init.body) : init?.body instanceof FormData ? init.body : undefined;
    const request: SentRequest = {
      method,
      path: url.pathname,
      query: url.searchParams,
      headers: new Headers(init?.headers),
      body,
    };
    sent.push(request);

    const route = `${method} ${url.pathname}`;
    const queued = queues.get(route);
    const reply = Array.isArray(queued) ? (queued.length > 1 ? queued.shift() : queued[0]) : queued;
    if (reply === undefined) {
      unexpected.push(route);
      return problem(501, 'TEST_UNEXPECTED_REQUEST');
    }
    return reply instanceof Response ? reply.clone() : await reply(request);
  });
  vi.stubGlobal('fetch', fetchMock);

  return {
    sent,
    unexpected,
    /** The requests sent to [route], such as `POST /api/v1/identity/patients`. */
    sentTo: (route: string) => sent.filter((request) => `${request.method} ${request.path}` === route),
  };
}

export function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

/** A problem-details reply, with each [errors] field that failed and why. */
export function problem(status: number, code: string, errors?: { field: string; code: string }[]): Response {
  const body = {
    type: `urn:labos:problem:${code}`,
    title: code,
    status,
    code,
    i18nKey: `errors.${code}`,
    requestId: 'test-request-1',
    ...(errors === undefined ? {} : { errors }),
  };
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/problem+json' } });
}

/** A request that never reached the server. */
export function unreachable(): () => Response {
  return () => {
    throw new TypeError('Failed to fetch');
  };
}
