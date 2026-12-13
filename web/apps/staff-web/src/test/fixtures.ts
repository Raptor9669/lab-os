import type { Patient, PatientMatch, PatientSummary } from '@labos/api-client/identity';
import type { StaffSession } from '@labos/api-client/platform';
import type { PlanEntitlements } from '@labos/api-client/saas';
import { json } from './fake-api';

// Invented people and labs only: never real patient data (guide §23).

export const SESSION_PATH = '/api/v1/platform/session';

export const deskSession: StaffSession = {
  displayName: 'Desk Tester',
  memberships: [{ tenantId: '7a1f3c52-9d4e-4b8a-8c21-5e6f7a8b9c01', tenantName: 'Demo Diagnostics' }],
  current: {
    tenantId: '7a1f3c52-9d4e-4b8a-8c21-5e6f7a8b9c01',
    tenantName: 'Demo Diagnostics',
    userId: '2b3c4d5e-6f70-4812-9a3b-4c5d6e7f8091',
  },
  permissions: ['identity.patient.register', 'identity.patient.view'],
};

export const ENTITLEMENTS_PATH = '/api/v1/saas/entitlements';

/** What a lab on an LIS plan may use. */
export const lisEntitlements: PlanEntitlements = {
  features: ['identity.patients'],
  limits: [{ key: 'platform.users', value: 10 }],
};

/** The fake API's replies for someone signed in as [session], working for a lab with [entitlements]. */
export function signedIn(session: StaffSession = deskSession, entitlements: PlanEntitlements = lisEntitlements) {
  return { [`GET ${SESSION_PATH}`]: json(session), [`GET ${ENTITLEMENTS_PATH}`]: json(entitlements) };
}

export const patient: Patient = {
  id: '0b4f6c1e-3a52-4d8e-9a77-2f1d5c8e6b90',
  patientNumber: 'P00000043',
  fullName: 'Asha Verma',
  nameScript: 'Latn',
  sex: 'female',
  birthDate: { date: '1990-02-04', precision: 'exact' },
  age: { years: 36, months: 10, days: 10 },
  contacts: [{ mobile: '9876543210', relationship: 'self' }],
  address: { line: '12 Test Lane, Sample Nagar', pincode: '411001' },
  registeredAt: '2026-12-14T08:05:00Z',
  version: 0,
};

export function summaryOf(of: Patient, overrides: Partial<PatientSummary> = {}): PatientSummary {
  return {
    id: of.id,
    patientNumber: of.patientNumber,
    fullName: of.fullName,
    sex: of.sex,
    birthDate: of.birthDate,
    age: of.age,
    mobileEndings: of.contacts.map((contact) => contact.mobile.slice(-4)),
    ...(of.address?.pincode === undefined ? {} : { pincode: of.address.pincode }),
    ...overrides,
  };
}

export const likelyMatch: PatientMatch = {
  patient: summaryOf(patient, { id: '5d6e7f80-9a1b-4c2d-8e3f-405162738495', patientNumber: 'P00000042' }),
  score: 0.92,
  strength: 'likely',
  reasons: ['similar_name', 'same_birth_date', 'shared_mobile'],
};
