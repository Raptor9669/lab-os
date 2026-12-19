import type { OperatorSession } from '@labos/api-client/platform';
import type { Lab, LabPage, PlanList } from '@labos/api-client/saas';
import { json } from './fake-api';

// Invented labs and plans only. The plans aren't the catalogue's: screens never depend on which
// plans there are (ADR-008).

export const OPERATOR_SESSION_PATH = '/ops/v1/platform/session';
export const LABS_PATH = '/ops/v1/saas/labs';
export const PLANS_PATH = '/ops/v1/saas/plans';

export const operatorSession: OperatorSession = {
  displayName: 'Omkar Operator',
  permissions: ['saas.lab.set-up', 'saas.lab.view', 'saas.plan.change', 'saas.support-session.request'],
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
