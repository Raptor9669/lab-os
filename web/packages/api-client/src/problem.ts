/** One invalid field and the constraint it broke, never the submitted value. */
export interface FieldProblem {
  readonly field: string;
  readonly code: string;
}

interface ProblemBody {
  readonly status: number;
  readonly code: string;
  readonly title: string;
  readonly i18nKey: string;
  readonly requestId?: string | undefined;
  readonly errors?: readonly FieldProblem[] | undefined;
}

/** The code for a request that never reached the server, such as when the network is down. */
export const NETWORK_UNREACHABLE = 'CLIENT_NETWORK_UNREACHABLE';

/**
 * An RFC 9457 problem from the API (contracts/openapi/common/schemas.yaml#/Problem), or one that
 * stands in for a response that wasn't one. Screens show the translation of `i18nKey` and quote
 * `requestId`; `code` is what code branches on.
 */
export class ApiProblem extends Error {
  override readonly name = 'ApiProblem';
  readonly status: number;
  readonly code: string;
  readonly i18nKey: string;
  readonly requestId: string | undefined;
  readonly errors: readonly FieldProblem[];

  constructor(body: ProblemBody) {
    super(body.title);
    this.status = body.status;
    this.code = body.code;
    this.i18nKey = body.i18nKey;
    this.requestId = body.requestId;
    this.errors = body.errors ?? [];
  }

  /** Whether the user must sign in (again) before anything else works. */
  get needsSignIn(): boolean {
    return this.status === 401;
  }

  /** The reason [field] failed, if it did. */
  errorFor(field: string): string | undefined {
    return this.errors.find((error) => error.field === field)?.code;
  }

  static async fromResponse(response: Response): Promise<ApiProblem> {
    const requestId = response.headers.get('X-Request-Id') ?? undefined;
    const body: unknown = isProblemResponse(response) ? await response.json().catch(() => undefined) : undefined;
    if (isProblemBody(body)) {
      return new ApiProblem({ ...body, requestId: body.requestId ?? requestId });
    }
    const code = substituteCode(response.status);
    return new ApiProblem({
      status: response.status,
      code,
      title: response.statusText || code,
      i18nKey: `errors.${code}`,
      requestId,
    });
  }

  static unreachable(): ApiProblem {
    return new ApiProblem({
      status: 0,
      code: NETWORK_UNREACHABLE,
      title: 'The server could not be reached',
      i18nKey: `errors.${NETWORK_UNREACHABLE}`,
    });
  }
}

function isProblemResponse(response: Response): boolean {
  return response.headers.get('Content-Type')?.toLowerCase().startsWith('application/problem+json') ?? false;
}

function isProblemBody(body: unknown): body is ProblemBody {
  if (typeof body !== 'object' || body === null) return false;
  const { status, code, title, i18nKey, errors } = body as Record<string, unknown>;
  return (
    typeof status === 'number' &&
    typeof code === 'string' &&
    typeof title === 'string' &&
    typeof i18nKey === 'string' &&
    (errors === undefined || (Array.isArray(errors) && errors.every(isFieldProblem)))
  );
}

function isFieldProblem(error: unknown): error is FieldProblem {
  if (typeof error !== 'object' || error === null) return false;
  const { field, code } = error as Record<string, unknown>;
  return typeof field === 'string' && typeof code === 'string';
}

/** A code for a response that wasn't a problem, such as a load balancer's error page. */
function substituteCode(status: number): string {
  if (status === 502 || status === 503 || status === 504) return 'PLATFORM_UNAVAILABLE';
  if (status >= 500) return 'PLATFORM_INTERNAL_ERROR';
  if (status === 404) return 'PLATFORM_NOT_FOUND';
  return 'PLATFORM_INVALID_REQUEST';
}
