import { createHmac } from 'node:crypto';
import { readFileSync } from 'node:fs';

/*
 * Time-based one-time codes (RFC 6238) as the staff realm's policy makes them: six digits from
 * HMAC-SHA1, a new one every 30 seconds (infra/keycloak/staff-realm.json). Only Node built-ins
 * and erasable TypeScript, so `./dev otp` can run it with Node alone.
 */

export const PERIOD_MS = 30_000;
const DIGITS = 6;
const BASE32 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';

/** The local staff realm, which gives every demo staff member but the newcomer one authenticator. */
const REALM_FILE = new URL('../../../../infra/keycloak/staff-realm.json', import.meta.url);

interface Realm {
  users: { credentials: { type: string; secretData: string }[] }[];
}

/** The key of the demo authenticator, read from the realm so that the realm alone holds it. */
export function demoAuthenticatorKey(): Buffer {
  const realm = JSON.parse(readFileSync(REALM_FILE, 'utf8')) as Realm;
  const credential = realm.users.flatMap((user) => user.credentials).find((candidate) => candidate.type === 'otp');
  if (credential === undefined) throw new Error(`${REALM_FILE.pathname} gives no demo staff member an authenticator`);
  const { value } = JSON.parse(credential.secretData) as { value: string };
  return decodeSecret(value);
}

/** The 30-second step [at] falls in. */
export function timeStep(at: number = Date.now()): number {
  return Math.floor(at / PERIOD_MS);
}

/** The code an authenticator holding [key] shows during [step]. */
export function oneTimeCode(key: Uint8Array, step: number): string {
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(step));
  const digest = createHmac('sha1', key).update(counter).digest();
  const offset = (digest.at(-1) ?? 0) & 0x0f;
  const truncated = digest.readUInt32BE(offset) & 0x7fffffff;
  return String(truncated % 10 ** DIGITS).padStart(DIGITS, '0');
}

/** An authenticator secret as people type it: base32, in any case, with spaces and padding ignored. */
export function decodeSecret(secret: string): Buffer {
  const bytes: number[] = [];
  let buffered = 0;
  let bits = 0;
  for (const character of secret.toUpperCase().replace(/[\s=]/g, '')) {
    const value = BASE32.indexOf(character);
    if (value < 0) throw new Error('An authenticator secret has only the letters A to Z and the digits 2 to 7');
    buffered = ((buffered << 5) | value) & 0xffff;
    bits += 5;
    if (bits >= 8) {
      bits -= 8;
      bytes.push((buffered >> bits) & 0xff);
    }
  }
  return Buffer.from(bytes);
}
