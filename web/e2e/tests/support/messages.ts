import { type APIRequestContext, expect } from '@playwright/test';

/**
 * The local Mailpit, where the server's fake SMS and WhatsApp sender leaves each message it sends
 * (labos.integration.messaging.fake in server/src/main/resources/application-dev.yaml), and where
 * the local Keycloak sends its emails.
 */
const MAILPIT = process.env['LABOS_E2E_MAILPIT_URL'] ?? 'http://localhost:8025';

/** How long a message may take: it is sent after the request's transaction commits. */
const DELIVERY_TIMEOUT_MS = 15_000;

interface SearchResult {
  messages: { ID: string }[];
}

/** The text of the newest message from [template] sent to [mobile] by [channel], once it arrives. */
export async function messageTo(
  request: APIRequestContext,
  mobile: string,
  template: string,
  channel = 'sms',
): Promise<string> {
  return newestText(
    request,
    `to:"${mobile}@${channel}.labos.invalid" subject:"${template} to"`,
    `a ${template} message to ${mobile}`,
  );
}

/** The text of the newest email to [address], once it arrives. */
export async function emailTo(request: APIRequestContext, address: string): Promise<string> {
  return newestText(request, `to:"${address}"`, `an email to ${address}`);
}

async function newestText(request: APIRequestContext, query: string, description: string): Promise<string> {
  let id: string | undefined;
  await expect
    .poll(
      async () => {
        const found = (await (
          await request.get(`${MAILPIT}/api/v1/search`, { params: { query } })
        ).json()) as SearchResult;
        id = found.messages[0]?.ID;
        return id;
      },
      { message: description, timeout: DELIVERY_TIMEOUT_MS },
    )
    .toBeDefined();
  const message = (await (await request.get(`${MAILPIT}/api/v1/message/${id ?? ''}`)).json()) as { Text: string };
  return message.Text;
}
