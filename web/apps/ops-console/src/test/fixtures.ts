import type { OperatorSession } from '@labos/api-client/platform';
import type { Lab, LabEntitlements, LabPage, LabSite, PlanList } from '@labos/api-client/saas';
import { json } from './fake-api';

// Invented labs and plans only. The plans aren't the catalogue's: screens never depend on which
// plans there are (ADR-008).

export const OPERATOR_SESSION_PATH = '/ops/v1/platform/session';
export const LABS_PATH = '/ops/v1/saas/labs';
export const PLANS_PATH = '/ops/v1/saas/plans';

export const operatorSession: OperatorSession = {
  displayName: 'Omkar Operator',
  permissions: [
    'connect.device.oversee',
    'integration.failed-message.view',
    'platform.undelivered-event.recover',
    'saas.lab.set-up',
    'saas.lab.view',
    'saas.plan.change',
    'saas.site.manage',
    'saas.support-session.request',
  ],
};

export const signedIn = () => json(operatorSession);

export const sharmaDiagnostics: Lab = {
  id: '5c0e8a41-7b2d-4f6e-9a13-2d4c6e8f0a12',
  slug: 'sharma-diagnostics',
  legalName: 'Sharma Diagnostics Private Limited',
  displayName: 'Sharma Diagnostics',
  status: 'active',
  createdAt: '2026-12-14T05:30:00Z',
  plan: { plan: 'starter', version: 1, effectiveFrom: '2026-12-14T05:30:00Z', renewsOn: '2027-12-14' },
};

export const verma: Lab = {
  id: '6d1f9b52-8c3e-4a7f-8b24-3e5d7f9a1b23',
  slug: 'verma-labs',
  legalName: 'Verma Labs LLP',
  displayName: 'Verma Labs',
  status: 'suspended',
  createdAt: '2026-12-01T05:30:00Z',
};

export const firstPage: LabPage = { items: [sharmaDiagnostics], nextCursor: sharmaDiagnostics.slug };
export const lastPage: LabPage = { items: [verma] };

export const plans: PlanList = {
  items: [
    { plan: 'starter', version: 1, tier: 1, features: [], limits: [] },
    {
      plan: 'growth',
      version: 3,
      tier: 2,
      features: ['identity.patients'],
      limits: [{ key: 'platform.users', value: 3 }],
    },
  ],
};

export const mainSite: LabSite = {
  id: '7e2a0c63-9d4f-4b80-9c35-4f6e8a0b2c34',
  code: 'MAIN',
  name: 'Sharma Diagnostics, Main Road',
  stateCode: 'IN-MH',
  pincode: '411001',
  status: 'active',
  rules: 'Invented state rules',
  version: 1,
};

/** What a lab has by its plan alone: an add-on it may buy, a compliance feature and a limit. */
export const planOnly: LabEntitlements = {
  features: [
    { key: 'analytics.mis', description: 'Basic MIS', included: false, compliance: false },
    { key: 'quality.qc', description: 'Internal QC', included: false, compliance: true },
  ],
  limits: [{ key: 'platform.users', description: 'Active staff accounts', value: 3 }],
  overrides: [],
};

/** A lab with one site, nothing beyond its plan, no support sessions, no Lab Connect PCs and no failed messages. */
export function quietLab(labId: string) {
  return {
    [`GET ${LABS_PATH}/${labId}/sites`]: json({ items: [mainSite] }),
    [`GET ${LABS_PATH}/${labId}/entitlements`]: json(planOnly),
    [`GET ${LABS_PATH}/${labId}/support-sessions`]: json({ items: [] }),
    [`GET /ops/v1/connect/labs/${labId}/devices`]: json({ items: [] }),
    [`GET /ops/v1/integration/labs/${labId}/failed-messages`]: json({ items: [] }),
  };
}
