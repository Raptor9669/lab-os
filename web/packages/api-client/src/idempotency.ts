/**
 * A new Idempotency-Key for one user action. Create it when the action starts, such as when a
 * form opens, and send the same key with every retry of that action, so the server does the work
 * once however often the request is sent (guide §7.3).
 */
export function newIdempotencyKey(): string {
  return crypto.randomUUID();
}
