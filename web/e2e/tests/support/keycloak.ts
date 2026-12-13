import { expect, request } from '@playwright/test';

/** The local Keycloak from `./dev up`, and its development-only admin account (tools/dev/compose.yaml). */
const KEYCLOAK_URL = process.env['LABOS_E2E_KEYCLOAK_URL'] ?? 'http://localhost:8081';
const ADMIN_USERNAME = process.env['LABOS_E2E_KEYCLOAK_ADMIN'] ?? 'admin';
const ADMIN_PASSWORD = process.env['LABOS_E2E_KEYCLOAK_ADMIN_PASSWORD'] ?? 'admin';
const REALM = 'staff';

/** Removes a staff member's authenticators, so their next sign-in sets one up, as on their first day. */
export async function removeAuthenticators(username: string): Promise<void> {
  const keycloak = await request.newContext({ baseURL: KEYCLOAK_URL });
  try {
    const token = await keycloak.post('/realms/master/protocol/openid-connect/token', {
      form: { grant_type: 'password', client_id: 'admin-cli', username: ADMIN_USERNAME, password: ADMIN_PASSWORD },
    });
    await expect(token).toBeOK();
    const { access_token: accessToken } = (await token.json()) as { access_token: string };
    const headers = { Authorization: `Bearer ${accessToken}` };

    const users = await keycloak.get(`/admin/realms/${REALM}/users`, { params: { username, exact: true }, headers });
    await expect(users).toBeOK();
    const [user] = (await users.json()) as { id: string }[];
    if (user === undefined) throw new Error(`The ${REALM} realm has no user ${username}`);

    const credentials = await keycloak.get(`/admin/realms/${REALM}/users/${user.id}/credentials`, { headers });
    await expect(credentials).toBeOK();
    for (const credential of (await credentials.json()) as { id: string; type: string }[]) {
      if (credential.type !== 'otp') continue;
      await expect(
        await keycloak.delete(`/admin/realms/${REALM}/users/${user.id}/credentials/${credential.id}`, { headers }),
      ).toBeOK();
    }
  } finally {
    await keycloak.dispose();
  }
}
