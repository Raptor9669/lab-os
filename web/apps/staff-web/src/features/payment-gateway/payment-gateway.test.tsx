import type { PaymentGatewaySettings } from '@labos/api-client/integration';
import { screen } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { adminSession, deskSession, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const GATEWAY = '/api/v1/integration/payment-gateway';
const WEBHOOK = '/webhooks/payments/AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8';

const none: PaymentGatewaySettings = { providers: ['simulator'] };
const connected: PaymentGatewaySettings = {
  providers: ['simulator'],
  connected: {
    provider: 'simulator',
    payeeVpa: 'demolab@okaxis',
    payeeName: 'Demo Diagnostics',
    connectedAt: '2026-12-14T04:40:00Z',
    connectedBy: 'Admin Tester',
    webhookPath: WEBHOOK,
  },
};

describe('the payment gateway', () => {
  it('is connected by the lab admin, its secret sent once and never shown', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${GATEWAY}`]: json(none),
      [`PUT ${GATEWAY}`]: [
        problem(400, 'INTEGRATION_PAYMENT_GATEWAY_INVALID', [{ field: 'payeeVpa', code: 'Format' }]),
        json(connected),
      ],
    });
    const { user } = renderApp('/payment-gateway');

    expect(await screen.findByText(/No payment gateway is connected/)).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: "Lab's UPI ID" }), 'demolab');
    await user.type(screen.getByRole('textbox', { name: 'Name patients see' }), ' Demo Diagnostics ');
    await user.type(screen.getByLabelText(/Webhook secret/), 'webhook-secret-for-tests');
    await user.click(screen.getByRole('button', { name: 'Connect' }));
    expect(await screen.findByText('Enter a UPI ID, such as citylab@okaxis.')).toBeInTheDocument();

    await user.type(screen.getByRole('textbox', { name: "Lab's UPI ID" }), '@okaxis');
    await user.click(screen.getByRole('button', { name: 'Connect' }));

    expect(await screen.findByText('The payment gateway is connected.')).toBeInTheDocument();
    expect(screen.getByText('demolab@okaxis')).toBeInTheDocument();
    expect(screen.getByText(new RegExp(`${WEBHOOK}$`))).toBeInTheDocument();
    expect(screen.getByLabelText(/Webhook secret/)).toHaveValue('');
    expect(api.sentTo(`PUT ${GATEWAY}`)[1]?.body).toEqual({
      provider: 'simulator',
      payeeVpa: 'demolab@okaxis',
      payeeName: 'Demo Diagnostics',
      secrets: { webhookSecret: 'webhook-secret-for-tests' },
    });
    expect(screen.getByRole('heading', { name: 'Replace the gateway' })).toBeInTheDocument();
  });

  it('is disconnected with a second press', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${GATEWAY}`]: [json(connected), json(none)],
      [`DELETE ${GATEWAY}`]: new Response(null, { status: 204 }),
    });
    const { user } = renderApp('/payment-gateway');

    await user.click(await screen.findByRole('button', { name: 'Disconnect' }));
    expect(api.sentTo(`DELETE ${GATEWAY}`)).toHaveLength(0);
    await user.click(screen.getByRole('button', { name: 'Disconnect the gateway' }));

    expect(await screen.findByText('The payment gateway is disconnected.')).toBeInTheDocument();
    expect(await screen.findByText(/No payment gateway is connected/)).toBeInTheDocument();
    expect(api.sentTo(`DELETE ${GATEWAY}`)).toHaveLength(1);
  });

  it('is not in the desk’s menu', async () => {
    fakeApi(signedIn(deskSession));
    renderApp('/payment-gateway');

    expect(await screen.findByRole('navigation')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Payment gateway' })).not.toBeInTheDocument();
  });
});
