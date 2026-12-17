/**
 * The payment gateway's permission (server: PaymentsConfiguration). Every plan has it, so its
 * screen has no plan feature.
 */
export const PaymentGatewayPermissions = {
  manage: 'integration.payment-gateway.manage',
} as const;
