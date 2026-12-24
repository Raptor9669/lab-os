import type { BaseTest, Test, TestMapping, TestMappingPage, TestSummary, TestVersion } from '@labos/api-client/catalog';
import type { Device, EnrolmentCode, Printer, PrintJob, SigningHelper } from '@labos/api-client/connect';
import type {
  Breach,
  BreachNotice,
  ConsentCapture,
  Invitation,
  MobileCheck,
  Notice,
  NoticeDetails,
  NoticeTemplate,
  NoticeText,
  NoticeVersion,
  PatientConsents,
  PatientRightsRequests,
  ProcessingRecord,
  PurposeConsent,
  RetentionReason,
  RightsRequest,
  Withdrawal,
} from '@labos/api-client/consent';
import type { Patient, PatientMatch, PatientSummary, Practitioner } from '@labos/api-client/identity';
import type {
  Advance,
  Bill,
  DayClose,
  DayTakings,
  Discount,
  Due,
  Refund,
  UnmatchedPayment,
} from '@labos/api-client/billing';
import type { Prescription, ReferenceLab, SendOut, Visit } from '@labos/api-client/orders';
import type { Site, SiteDetails, SiteRules, StaffMember, StaffSession } from '@labos/api-client/platform';
import type {
  CoSignatory,
  CoSigning,
  ReportDetails,
  ReportSigning,
  ReportSummary,
  ReportTest,
  SignBatch,
} from '@labos/api-client/reporting';
import type { PackageRateItem, RateCardDetails, RateCardSummary, RateItem } from '@labos/api-client/pricing';
import type { Mis, TatBoard } from '@labos/api-client/analytics';
import type {
  Accreditation,
  LisVerification,
  LisVerificationValue,
  LeveyJennings,
  ParallelRun,
  ParallelRunDifference,
  QcMaterial,
  QcRuleCode,
  QcResultsAtRisk,
  QcRun,
  QcTarget,
  QcViolation,
} from '@labos/api-client/quality';
import type { PlanEntitlements } from '@labos/api-client/saas';
import type { LabelPrint, Rack, Specimen, SpecimenStatus } from '@labos/api-client/specimen';
import type {
  Analyzer,
  AnalyzerDetails,
  TestMapping as AnalyzerMapping,
  UnmatchedResult,
} from '@labos/api-client/instruments';
import type {
  CriticalAlert,
  CriticalCall,
  CriticalValue,
  Flag,
  ParameterResult,
  RangeUsed,
  ReflexOrder,
  Revision,
  TestResultDetails,
  TestResultSummary,
} from '@labos/api-client/results';
import { json, problem } from './fake-api';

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
  permissions: [
    'billing.bill.create',
    'billing.bill.view',
    'billing.discount.request',
    'billing.payment.create',
    'billing.refund.request',
    'connect.printer.view',
    'consent.breach.report',
    'consent.notice.view',
    'consent.record.capture',
    'consent.record.view',
    'consent.rights.open',
    'identity.patient.correct',
    'identity.patient.register',
    'identity.patient.view',
    'identity.practitioner.register',
    'identity.practitioner.view',
    'orders.prescription.attach',
    'orders.visit.create',
    'orders.visit.view',
    'platform.site.view',
    'pricing.quote.view',
    'pricing.rate.view',
    'specimen.label.create',
    'specimen.sample.collect',
    'specimen.sample.send',
    'specimen.sample.view',
  ],
};

export const ENTITLEMENTS_PATH = '/api/v1/saas/entitlements';

/** What a lab on an LIS plan may use. */
export const lisEntitlements: PlanEntitlements = {
  features: [
    'analytics.mis',
    'analytics.tat',
    'billing.bills',
    'catalog.tests',
    'connect.devices',
    'identity.patients',
    'instruments.analyzers',
    'orders.visits',
    'pricing.rates',
    'quality.accreditation',
    'quality.lis-verification',
    'quality.qc',
    'reporting.reports',
    'results.results',
    'specimen.samples',
  ],
  limits: [{ key: 'platform.users', value: 10 }],
};

/** The fake API's replies for someone signed in as [session], working for a lab with [entitlements]. */
export function signedIn(session: StaffSession = deskSession, entitlements: PlanEntitlements = lisEntitlements) {
  return {
    [`GET ${SESSION_PATH}`]: json(session),
    [`GET ${ENTITLEMENTS_PATH}`]: json(entitlements),
    ...notSharedPc(),
    ...noCoSignatories(),
  };
}

export const CO_SIGNATORIES_PATH = '/api/v1/reporting/co-signatories';

/** The lab has no other signatory to co-sign a report (ADR-106), as a lab with one pathologist hasn't. */
export function noCoSignatories() {
  return { [`GET ${CO_SIGNATORIES_PATH}`]: json({ items: [] }) };
}

export const THIS_DEVICE_PATH = '/api/v1/platform/this-device';

/** This browser isn't one of the lab's shared PCs (ADR-060), as most aren't. */
export function notSharedPc() {
  return { [`GET ${THIS_DEVICE_PATH}`]: problem(401, 'PLATFORM_DEVICE_NOT_ENROLLED') };
}

/** Nobody is signed in, on a browser that isn't a shared PC. */
export function signedOut() {
  return { [`GET ${SESSION_PATH}`]: problem(401, 'PLATFORM_NOT_SIGNED_IN'), ...notSharedPc() };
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

/** The plan of a lab that keeps its own LIS: the privacy kit, and no patient index (ADR-036). */
export const complyEntitlements: PlanEntitlements = { features: [], limits: [{ key: 'platform.users' }] };

/** A patient the lab's own LIS knows as LAB/2027/0451. */
export const complyPatient: Patient = { ...patient, labReference: 'LAB/2027/0451' };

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
    ...(of.labReference === undefined ? {} : { labReference: of.labReference }),
    ...overrides,
  };
}

export const likelyMatch: PatientMatch = {
  patient: summaryOf(patient, { id: '5d6e7f80-9a1b-4c2d-8e3f-405162738495', patientNumber: 'P00000042' }),
  score: 0.92,
  strength: 'likely',
  reasons: ['similar_name', 'same_birth_date', 'shared_mobile'],
};

// The test catalogue: invented lab tests; the base tests' codes are LOINC's, not reviewed data.

/** A lab admin, who imports the test list and proposes mappings. */
export const adminSession: StaffSession = {
  ...deskSession,
  displayName: 'Admin Tester',
  permissions: [
    'analytics.mis.view',
    'analytics.tat.view',
    'billing.bill.create',
    'billing.bill.view',
    'billing.close.view',
    'billing.close.manage',
    'billing.discount.approve',
    'billing.discount.request',
    'billing.payer-receipt.manage',
    'billing.payment.create',
    'billing.prefix.manage',
    'billing.refund.approve',
    'billing.refund.request',
    'billing.register.view',
    'billing.wording.manage',
    'catalog.mapping.import',
    'catalog.mapping.propose',
    'catalog.mapping.view',
    'catalog.package.manage',
    'catalog.panel.manage',
    'catalog.test.edit',
    'catalog.test.view',
    'connect.device.enrol',
    'connect.device.revoke',
    'connect.device.view',
    'connect.offline-alert.manage',
    'connect.printer.manage',
    'connect.printer.view',
    'consent.breach.manage',
    'consent.breach.report',
    'consent.coverage.view',
    'consent.notice.publish',
    'consent.notice.view',
    'consent.processing.manage',
    'consent.record.capture',
    'consent.record.view',
    'consent.rights.manage',
    'consent.rights.open',
    'identity.patient.correct',
    'identity.patient.import',
    'identity.patient.merge',
    'identity.patient.view',
    'identity.practitioner.register',
    'identity.practitioner.view',
    'instruments.analyzer.manage',
    'instruments.analyzer.view',
    'instruments.message.view',
    'integration.payment-gateway.manage',
    'orders.back-entry.review',
    'orders.prescription.attach',
    'orders.reference-lab.manage',
    'orders.send-out.manage',
    'orders.visit.back-enter',
    'orders.visit.create',
    'orders.visit.view',
    'platform.device.manage',
    'platform.emergency-access.open',
    'platform.emergency-access.review',
    'platform.retention.manage',
    'platform.site.manage',
    'platform.site.view',
    'platform.staff.manage',
    'platform.staff.view',
    'pricing.quote.view',
    'pricing.rate.manage',
    'pricing.rate.view',
    'quality.accreditation.manage',
    'quality.accreditation.view',
    'quality.lis-verification.run',
    'quality.lis-verification.view',
    'quality.parallel-run.explain',
    'quality.parallel-run.run',
    'reporting.report.draw-evidence',
    'reporting.report.view',
    'results.critical-call.log',
    'results.critical-policy.manage',
    'results.history.import',
    'results.result.view',
    'saas.export.manage',
    'saas.support-session.approve',
    'specimen.downtime.manage',
    'specimen.label.create',
    'specimen.rack.manage',
    'specimen.sample.accept',
    'specimen.sample.aliquot',
    'specimen.sample.back-enter',
    'specimen.sample.collect',
    'specimen.sample.send',
    'specimen.sample.dispose',
    'specimen.sample.receive',
    'specimen.sample.store',
    'specimen.sample.view',
  ],
};

/** The lab's pathologist, who approves mappings and tests. */
export const pathologistSession: StaffSession = {
  ...deskSession,
  displayName: 'Pathologist Tester',
  permissions: [
    'analytics.tat.view',
    'catalog.mapping.approve',
    'catalog.mapping.propose',
    'catalog.mapping.view',
    'catalog.test.approve',
    'catalog.test.edit',
    'catalog.test.view',
    'connect.signing-helper.pair',
    'consent.notice.view',
    'consent.record.view',
    'instruments.analyzer.view',
    'instruments.interface.approve',
    'instruments.mapping.approve',
    'instruments.message.view',
    'instruments.result.resolve',
    'orders.visit.view',
    'pricing.rate.view',
    'quality.accreditation.view',
    'quality.lis-verification.view',
    'quality.parallel-run.explain',
    'quality.qc.configure',
    'quality.qc.record',
    'quality.qc.view',
    'quality.violation.resolve',
    'reporting.report.authorise',
    'reporting.report.view',
    'results.critical-call.log',
    'results.range-correction.approve',
    'results.reflex-order.decide',
    'results.result.record',
    'results.result.validate',
    'results.result.view',
  ],
};

export const fastingGlucose: BaseTest = {
  code: 'GLU-F',
  name: 'Glucose fasting',
  loinc: '1558-6',
  unit: 'mg/dL',
  specimen: 'Plasma specimen',
};

export const randomGlucose: BaseTest = {
  code: 'GLU-R',
  name: 'Glucose random',
  loinc: '2345-7',
  unit: 'mg/dL',
  specimen: 'Plasma specimen',
};

export const suggestedMapping: TestMapping = {
  id: '3c1d2e4f-5a6b-4c7d-8e9f-0a1b2c3d4e5f',
  labCode: 'FBS01',
  labName: 'Glucose fasting',
  status: 'proposed',
  baseTest: fastingGlucose,
  suggested: true,
  version: 1,
};

export const unmappedTest: TestMapping = {
  id: '4d2e3f50-6b7c-4d8e-9fa0-1b2c3d4e5f60',
  labCode: 'SUG02',
  labName: 'Sugar (PP)',
  status: 'unmapped',
  suggested: false,
  version: 1,
};

export const MAPPINGS_PATH = '/api/v1/catalog/test-mappings';

/** A page of [items], with the lab's counts in each status. */
export function mappingPage(items: TestMapping[], counts: Partial<TestMappingPage['counts']> = {}): TestMappingPage {
  return { items, counts: { unmapped: 0, proposed: 0, approved: 0, rejected: 0, ...counts } };
}

// The lab's tests: an invented CBC whose ranges and sources are placeholders, not reviewed data.

export const TESTS_PATH = '/api/v1/catalog/tests';

export const haemoglobin: BaseTest = {
  code: 'HB',
  name: 'Haemoglobin',
  loinc: '718-7',
  unit: 'g/dL',
  specimen: 'Blood specimen',
};

export const bloodGroup: BaseTest = {
  code: 'ABO',
  name: 'ABO blood group',
  loinc: '883-9',
  specimen: 'Blood specimen',
};

/** What both versions of the CBC say, without their number, status or review. */
const cbcContent = {
  sensitive: false,
  name: 'Complete blood count',
  department: 'haematology',
  method: 'Automated cell counter',
  tube: 'edta',
  turnaroundHours: { routine: 6, urgent: 2 },
  parameters: [
    {
      code: 'HB',
      name: 'Haemoglobin',
      baseTest: haemoglobin,
      decimals: 1,
      ranges: [
        { sex: 'female', ageFromDays: 6575, low: 12, high: 15.5, source: 'Placeholder source' },
        { sex: 'male', ageFromDays: 6575, low: 13, high: 17, source: 'Placeholder source' },
        { sex: 'any', ageFromDays: 0, ageToDays: 183, low: 9.5, source: 'Placeholder source' },
      ],
    },
    { code: 'ABO', name: 'Blood group', baseTest: bloodGroup, ranges: [] },
  ],
} satisfies Partial<TestVersion>;

export const approvedCbc: TestVersion = {
  ...cbcContent,
  number: 1,
  status: 'approved',
  updatedAt: '2026-12-10T04:30:00Z',
  approvedAt: '2026-12-10T05:00:00Z',
  approvedBy: 'Pathologist Tester',
};

export const draftCbc: TestVersion = {
  ...cbcContent,
  number: 2,
  status: 'draft',
  name: 'CBC with haemoglobin',
  updatedAt: '2026-12-12T06:00:00Z',
};

/** The CBC with version 1 active and, given a [draft], version 2 open. */
export function cbcTest(draft?: TestVersion): Test {
  return {
    id: '7a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d',
    code: 'CBC',
    version: draft === undefined ? 2 : 3,
    active: approvedCbc,
    ...(draft === undefined ? {} : { draft }),
    versions: [
      ...(draft === undefined ? [] : [{ number: draft.number, status: draft.status }]),
      { number: 1, status: 'approved', approvedAt: '2026-12-10T05:00:00Z' },
    ],
  };
}

// The walk-in rate card: invented prices.

export const RATES_PATH = '/api/v1/pricing/walk-in-rates';

/** The CBC at ₹450 since the start of December. */
export const cbcRate: RateItem = {
  testId: '7a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d',
  code: 'CBC',
  name: 'Complete blood count',
  current: { amountPaise: 45000, effectiveFrom: '2026-12-01T04:30:00Z' },
};

/** The blood group, with no price yet. */
export const aboRate: RateItem = {
  testId: '8b2c3d4e-5f60-4b7c-9d8e-0f1a2b3c4d5e',
  code: 'ABO',
  name: 'Blood group',
};

/** An invented health check of the CBC and the blood group, at ₹500 at the walk-in rate (ADR-052). */
export const hcPackageRate: PackageRateItem = {
  packageId: '5e6f7a8b-9c0d-4e1f-8a2b-3c4d5e6f7a8b',
  code: 'HC',
  name: 'Fixture health check',
  tests: [
    { testId: cbcRate.testId, code: 'CBC', name: 'Complete blood count' },
    { testId: aboRate.testId, code: 'ABO', name: 'Blood group' },
  ],
  current: { amountPaise: 50000, effectiveFrom: '2026-12-01T04:30:00Z' },
};

// Rate cards (ADR-051): an invented scheme card and company card.

export const RATE_CARDS_PATH = '/api/v1/pricing/rate-cards';
export const ORDERABLE_PANELS_PATH = '/api/v1/orders/panels';

/** A scheme card asking for the beneficiary's card number, with the CBC at ₹300 and nothing else. */
export const schemeCard: RateCardDetails = {
  id: 'c1d2e3f4-a5b6-4c7d-8e9f-0a1b2c3d4e5f',
  kind: 'scheme',
  name: 'Fixture Scheme',
  status: 'active',
  referenceLabel: 'Scheme card number',
  unlistedTests: 'refused',
  onCredit: false,
  version: 0,
  items: [
    { ...cbcRate, current: { amountPaise: 30000, effectiveFrom: '2026-12-01T04:30:00Z' } },
    { testId: aboRate.testId, code: aboRate.code, name: aboRate.name },
  ],
  packages: [{ ...hcPackageRate, current: undefined }],
};

/** A company card that charges a test it doesn't list at its walk-in price, with the CBC at ₹350. */
export const companyCard: RateCardDetails = {
  id: 'd2e3f4a5-b6c7-4d8e-9f0a-1b2c3d4e5f60',
  kind: 'corporate',
  name: 'Fixture Company',
  status: 'active',
  unlistedTests: 'walk_in',
  onCredit: false,
  version: 3,
  items: [
    { ...cbcRate, current: { amountPaise: 35000, effectiveFrom: '2026-12-01T04:30:00Z' } },
    { testId: aboRate.testId, code: aboRate.code, name: aboRate.name },
  ],
  packages: [{ ...hcPackageRate, current: undefined }],
};

export function cardSummaryOf(card: RateCardDetails): RateCardSummary {
  return {
    id: card.id,
    kind: card.kind,
    name: card.name,
    status: card.status,
    unlistedTests: card.unlistedTests,
    onCredit: card.onCredit,
    version: card.version,
    ...(card.referenceLabel === undefined ? {} : { referenceLabel: card.referenceLabel }),
  };
}

export function testSummaryOf(test: Test): TestSummary {
  return {
    id: test.id,
    code: test.code,
    name: (test.active ?? test.draft)?.name ?? '',
    ...(test.active === undefined ? {} : { activeVersion: test.active.number }),
    ...(test.draft === undefined ? {} : { draftStatus: test.draft.status }),
  };
}

// The privacy notice: an invented lab's details, and test text that counsel has not approved.

export const NOTICE_PATH = '/api/v1/consent/notices/patient';

export const noticeTemplate: NoticeTemplate = {
  template: 'patient',
  version: 2,
  languages: ['en', 'hi'],
  purposes: ['testing-and-reporting', 'report-by-sms'],
  approval: { approvedBy: 'Nobody: test text', approvedOn: '2026-12-14', reference: 'None' },
};

export const noticeDetails: NoticeDetails = {
  fiduciaryName: 'Demo Diagnostics',
  fiduciaryAddress: '12 Fixture Road, Pune',
  contactEmail: 'privacy@demo.example',
  contactPhone: '+91 20 5550 0100',
};

/** The test notice in English and Hindi, with [details] filled in. */
export function noticeTexts(details: NoticeDetails = noticeDetails): NoticeText[] {
  const { fiduciaryName, contactEmail, contactPhone } = details;
  return [
    {
      language: 'en',
      title: 'Privacy notice',
      introduction: [`${fiduciaryName} uses your personal data as this notice describes.`],
      purposes: [
        {
          code: 'testing-and-reporting',
          title: 'Testing and reporting',
          description: ['To test your samples and report the results.'],
          data: ['Your name, age and sex', 'Your test results'],
        },
        {
          code: 'report-by-sms',
          title: 'Reports by SMS',
          description: ['To tell you by SMS when your report is ready.'],
          data: ['Your mobile number'],
        },
      ],
      sections: [
        { heading: 'Withdrawing your consent', paragraphs: [`Write to ${contactEmail} or call ${contactPhone}.`] },
      ],
    },
    {
      language: 'hi',
      title: 'गोपनीयता सूचना',
      introduction: [`${fiduciaryName} आपके व्यक्तिगत डेटा का उपयोग इस सूचना के अनुसार करता है।`],
      purposes: [
        {
          code: 'testing-and-reporting',
          title: 'जाँच और रिपोर्ट',
          description: ['आपके नमूनों की जाँच और परिणामों की रिपोर्ट।'],
          data: ['आपका नाम, आयु और लिंग', 'आपकी जाँच के परिणाम'],
        },
        {
          code: 'report-by-sms',
          title: 'एसएमएस से रिपोर्ट',
          description: ['रिपोर्ट तैयार होने पर एसएमएस से सूचना।'],
          data: ['आपका मोबाइल नंबर'],
        },
      ],
      sections: [
        { heading: 'अपनी सहमति वापस लेना', paragraphs: [`${contactEmail} पर लिखें या ${contactPhone} पर फ़ोन करें।`] },
      ],
    },
  ];
}

export function noticeVersion(number: number, details: NoticeDetails = noticeDetails): NoticeVersion {
  return {
    template: 'patient',
    number,
    templateVersion: 2,
    approval: noticeTemplate.approval,
    details,
    texts: noticeTexts(details),
    contentHash: String(number).repeat(64),
    publishedAt: `2026-12-${String(10 + number)}T04:30:00Z`,
  };
}

/** The lab's notice with these versions published, newest first. */
export function notice(...numbers: number[]): Notice {
  const versions = [...numbers].sort((a, b) => b - a);
  return {
    template: 'patient',
    version: versions[0] ?? 0,
    versions: versions.map((number) => {
      const { templateVersion, publishedAt } = noticeVersion(number);
      return { number, templateVersion, publishedAt };
    }),
  };
}

/** The fake API's replies for the lab's notice, with versions 1 to [latest] published. */
export function publishedNotice(latest = 1) {
  return {
    [`GET ${NOTICE_PATH}`]: json(notice(...Array.from({ length: latest }, (_, index) => index + 1))),
    [`GET ${NOTICE_PATH}/versions/${String(latest)}`]: json(noticeVersion(latest)),
  };
}

export const CONSENTS_PATH = '/api/v1/consent/patients';

/** What [of] chose: nothing asked yet, unless [purposes] say otherwise. */
export function patientConsents(
  of: Patient,
  purposes: PurposeConsent[] = noticeTemplate.purposes.map((purpose) => ({
    purpose,
    status: 'not_asked',
    onOtherRecord: false,
  })),
  lastCapture?: ConsentCapture,
): PatientConsents {
  return { patientId: of.id, child: false, purposes, ...(lastCapture === undefined ? {} : { lastCapture }) };
}

/** The test patient as a ten-year-old, with their own number on the record and [whose]. */
export function childPatient(whose?: 'parent' | 'guardian'): Patient {
  return {
    ...patient,
    birthDate: { date: '2016-01-01', precision: 'exact' },
    age: { years: 10, months: 11, days: 13 },
    contacts: [
      ...patient.contacts,
      ...(whose === undefined ? [] : [{ mobile: '9876500001', relationship: whose } as const]),
    ],
  };
}

/** The fake API's replies for [of]'s record, with its privacy choices under notice version 1, and its rights requests. */
export function patientRecord(
  of: Patient = patient,
  consents: PatientConsents = patientConsents(of),
  requests: PatientRightsRequests = { items: [] },
  visits: Visit[] = [],
) {
  return {
    [`GET /api/v1/identity/patients/${of.id}`]: json(of),
    [`GET /api/v1/identity/patients/${of.id}/merges`]: json({ items: [] }),
    [`GET ${CONSENTS_PATH}/${of.id}`]: json(consents),
    [`GET ${CONSENTS_PATH}/${of.id}/rights-requests`]: json(requests),
    // Every patient's visits come from one path; the query names the patient.
    [`GET ${VISITS_PATH}`]: json({ items: visits }),
    [`GET ${ADVANCES_PATH}`]: json({ items: [], leftPaise: 0 }),
    [`GET ${DUES_PATH}`]: json({ items: [], count: 0, totalDuePaise: 0 }),
    ...publishedNotice(),
  };
}

/** A code sent by SMS to the test patient's own number. */
export const mobileCheck: MobileCheck = {
  id: '5c6d7e8f-9a0b-4c1d-8e2f-3a4b5c6d7e8f',
  channel: 'sms',
  mobileLastFour: '3210',
  expiresAt: '2026-12-14T08:15:00Z',
};

/** [of]'s choices at the desk under notice version 1, agreeing to the [given] purposes only. */
export function consentCapture(given: string[], of: Patient = patient): ConsentCapture {
  return {
    id: '6d7e8f9a-0b1c-4d2e-8f3a-4b5c6d7e8f9a',
    patientId: of.id,
    noticeVersion: 1,
    language: 'en',
    channel: 'desk',
    mobileLastFour: mobileCheck.mobileLastFour,
    capturedAt: '2026-12-14T08:05:00Z',
    choices: noticeTemplate.purposes.map((purpose) => ({ purpose, given: given.includes(purpose) })),
  };
}

/** An invitation to choose by QR code, open for its thirty minutes. */
export const qrInvitation: Invitation = {
  id: '7e8f9a0b-1c2d-4e3f-8a4b-5c6d7e8f9a0b',
  channel: 'qr',
  status: 'open',
  issuedAt: '2026-12-14T08:05:00Z',
  expiresAt: '2026-12-14T08:35:00Z',
};

/** An invitation whose link went by SMS to the test patient's own number, open for its seven days. */
export const webInvitation: Invitation = {
  ...qrInvitation,
  channel: 'web',
  expiresAt: '2026-12-21T08:05:00Z',
  sentTo: { mobileLastFour: '3210', relationship: 'self', channel: 'sms' },
};

/** The test patient's withdrawal at the desk of their consent to reports by SMS. */
export const deskWithdrawal: Withdrawal = {
  id: '8f9a0b1c-2d3e-4f4a-8b5c-6d7e8f9a0b1c',
  patientId: patient.id,
  channel: 'desk',
  withdrawnAt: '2026-12-14T08:20:00Z',
  purposes: ['report-by-sms'],
};

export const RIGHTS_REQUESTS_PATH = '/api/v1/consent/rights-requests';

/** An erasure the test patient asked for at the desk, its identity checked by their Aadhaar card, due in thirty days. */
export const erasureRequest: RightsRequest = {
  id: '9a0b1c2d-3e4f-4a5b-8c6d-7e8f9a0b1c2d',
  patientId: patient.id,
  patientInitials: 'A. V.',
  type: 'erasure',
  channel: 'desk',
  status: 'in_progress',
  timer: 'on_time',
  receivedAt: '2026-12-14T08:30:00Z',
  language: 'en',
  details: 'Please erase what you hold about me.',
  dueAt: '2027-01-13T08:30:00Z',
  identity: { method: 'document', document: 'aadhaar', checkedAt: '2026-12-14T08:30:00Z' },
};

/** The retention schedule's entries about patients, as the server gives them; counsel hasn't confirmed them. */
export const retentionReasons: RetentionReason[] = [
  {
    key: 'reports',
    confirmed: false,
    record: { en: 'Signed reports and result data', hi: 'हस्ताक्षरित रिपोर्ट और जाँच के नतीजे' },
    period: { en: 'for 10 years', hi: '10 साल तक' },
    basis: { en: 'NABL 112A', hi: 'NABL 112A' },
  },
  {
    key: 'requisitions',
    confirmed: false,
    record: { en: 'Requisitions, prescriptions and consent records', hi: 'जाँच के अनुरोध, पर्चे और सहमति के रिकॉर्ड' },
    period: { en: 'as long as the report', hi: 'जितने समय तक रिपोर्ट रखी जाती है' },
    basis: { en: 'the evidence behind the report', hi: 'रिपोर्ट का आधार' },
  },
];

export const BREACHES_PATH = '/api/v1/consent/breaches';

/** A desk laptop left on a train, reported at 10:30 AM, the lab aware of it since 10:00 AM: nothing done yet. */
export const reportedBreach: Breach = {
  id: '5c6d7e8f-9a0b-4c1d-8e2f-3a4b5c6d7e8f',
  summary: 'A laptop was left on a train',
  description: 'The desk laptop was left on the 08:10 train. It was locked.',
  awareAt: '2026-12-14T04:30:00Z',
  reportedAt: '2026-12-14T05:00:00Z',
  drill: false,
  state: 'open',
  obligations: [
    { type: 'cert_in', status: 'due', dueAt: '2026-12-14T10:30:00Z' },
    { type: 'board_intimation', status: 'due' },
    { type: 'patients', status: 'due' },
    { type: 'board_report', status: 'due', dueAt: '2026-12-17T04:30:00Z' },
  ],
  patients: { total: 0, told: 0, toldOtherwise: 0, waiting: 0, unreachable: 0, held: 0 },
  timeline: [{ at: '2026-12-14T05:00:00Z', kind: 'reported' }],
};

/** The same incident assessed: a personal data breach that CERT-In needn't hear of. */
export const assessedBreach: Breach = {
  ...reportedBreach,
  assessment: {
    version: 1,
    assessedAt: '2026-12-14T06:00:00Z',
    personalData: true,
    certIn: false,
    kind: 'lost_device',
    data: ['identity', 'contact'],
    affectedEstimate: 40,
    consequences: ['unwanted_contact'],
    measures: ['access_revoked'],
    steps: ['beware_calls'],
    impact: 'Patients could get unwanted calls.',
  },
  obligations: [
    { type: 'cert_in', status: 'not_required', dueAt: '2026-12-14T10:30:00Z' },
    { type: 'board_intimation', status: 'due' },
    { type: 'patients', status: 'due' },
    { type: 'board_report', status: 'due', dueAt: '2026-12-17T04:30:00Z' },
  ],
  timeline: [...reportedBreach.timeline, { at: '2026-12-14T06:00:00Z', kind: 'assessed', version: 1 }],
};

/** The Board's intimation of [assessedBreach], as it would be made now. */
export const boardIntimation: BreachNotice = {
  notice: 'board_intimation',
  language: 'en',
  languages: ['en'],
  drill: false,
  sent: false,
  templateVersion: 1,
  title: 'Intimation of a personal data breach',
  sections: [
    { paragraphs: ['Demo Diagnostics intimates the Board of a personal data breach.'], items: [] },
    { heading: 'Extent', paragraphs: ['About 40 Data Principals may be affected.'], items: ['Name, age and sex'] },
  ],
  text: 'Intimation of a personal data breach\n\nDemo Diagnostics intimates the Board of a personal data breach.',
};

export const PROCESSING_RECORD_PATH = '/api/v1/consent/processing-record';
export const PROCESSING_REVIEWS_PATH = '/api/v1/consent/processing-reviews';

/** The lab's records of processing, as generated from its first notice; counsel hasn't confirmed them. */
export const processingRecord: ProcessingRecord = {
  generatedAt: '2026-12-14T08:30:00Z',
  confirmed: false,
  fiduciary: {
    name: 'Demo Diagnostics Private Limited',
    address: '12 Fixture Road, Pune',
    contactEmail: 'privacy@demo.example',
    contactPhone: '+91 20 5550 0100',
  },
  notice: { template: 'patient', version: 1, publishedAt: '2026-12-14T04:30:00Z' },
  purposes: [
    {
      code: 'testing-and-reporting',
      title: 'Testing your samples and reporting the results',
      description: ['To run the tests your doctor asked for.'],
      data: ['Your name, age and sex'],
      basis: 'Consent, given for each purpose separately.',
    },
  ],
  principals: ['Patients whose samples the lab tests'],
  processors: [{ name: 'Amazon Web Services', service: 'Cloud hosting', location: 'Mumbai, India' }],
  safeguards: ['Data encrypted in transit and at rest'],
  storage: 'In India.',
  retention: [
    { key: 'reports', record: 'Signed reports', period: 'for 10 years', basis: 'NABL 112A', confirmed: false },
  ],
  rights: [
    { type: 'access', days: 30 },
    { type: 'grievance', days: 30 },
  ],
};

export const STAFF_PATH = '/api/v1/platform/staff';
export const SITES_PATH = '/api/v1/platform/sites';

export const mainSite: Site = {
  id: '4c5d6e7f-8091-4a2b-9c3d-5e6f70819203',
  code: 'MAIN',
  name: 'Demo Diagnostics, Main Road',
  stateCode: 'IN-MH',
  pincode: '411001',
  status: 'active',
};

export const collectionCentre: Site = {
  id: '5d6e7f80-91a2-4b3c-8d4e-6f708192a304',
  code: 'KOTH',
  name: 'Demo Diagnostics, Kothrud',
  stateCode: 'IN-MH',
  pincode: '411038',
  status: 'active',
};

/** The signed-in admin's own account, for checks that nobody deactivates themselves. */
export const adminAccount: StaffMember = {
  id: deskSession.current?.userId ?? '',
  displayName: 'Admin Tester',
  email: 'admin@demo.example',
  status: 'active',
  roles: [{ role: 'lab_admin' }],
  addedAt: '2026-12-01T04:30:00Z',
  version: 1,
};

export const deskMember: StaffMember = {
  id: '6e7f8091-a2b3-4c4d-9e5f-708192a3b405',
  displayName: 'Farah Desk',
  email: 'farah@demo.example',
  status: 'active',
  roles: [{ role: 'front_desk' }],
  addedAt: '2026-12-10T05:30:00Z',
  version: 3,
};

/** A signatory the lab admin hasn't registered yet (ADR-047). */
export const signatoryMember: StaffMember = {
  id: '7f8091a2-b3c4-4d5e-8f60-8192a3b4c5d6',
  displayName: 'Dr Invented Signatory',
  email: 'signatory@demo.example',
  status: 'active',
  roles: [{ role: 'signatory' }],
  addedAt: '2026-12-10T05:30:00Z',
  version: 2,
};

/** [signatoryMember] registered: an MD in pathology with an invented council registration. */
export const registeredSignatory: StaffMember = {
  ...signatoryMember,
  version: 3,
  profile: {
    registeredName: 'Dr Invented Signatory',
    qualifications: [{ degree: 'md', subject: 'pathology' }],
    councilRegistration: { council: 'Invented Medical Council', number: 'IMC/2011/0451', validUntil: '2030-03-31' },
  },
};

// Visits: an invented visit of the invented patient.

export const VISITS_PATH = '/api/v1/orders/visits';

/** The patient's CBC at the main site, made by the desk at 10:00 AM on 14 December 2026. */
export const cbcVisit: Visit = {
  id: '9c0d1e2f-3a4b-4c5d-8e6f-7a8b9c0d1e2f',
  number: 'MAIN-261214-0001',
  site: { id: '4c5d6e7f-8091-4a2b-9c3d-5e6f70819203', code: 'MAIN', name: 'Demo Diagnostics, Main Road' },
  patient: {
    id: patient.id,
    number: patient.patientNumber,
    fullName: patient.fullName,
    sex: patient.sex,
    birthDate: patient.birthDate.date,
    birthDateApproximate: false,
  },
  priority: 'routine',
  items: [
    {
      id: 'a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d',
      line: 1,
      testId: cbcRate.testId,
      testCode: 'CBC',
      testName: 'Complete blood count',
      amountPaise: 45000,
      status: 'ordered',
    },
  ],
  packages: [],
  totalPaise: 45000,
  createdAt: '2026-12-14T04:30:00Z',
  createdBy: 'Desk Tester',
};

/** The patient's TSH on its own and the health check package, made like [cbcVisit] (ADR-052). */
export const hcVisit: Visit = {
  ...cbcVisit,
  items: [
    {
      id: 'b2c3d4e5-f6a7-4b8c-9d0e-1f2a3b4c5d6e',
      line: 1,
      testId: 'c3d4e5f6-a7b8-4c9d-8e0f-2a3b4c5d6e7f',
      testCode: 'TSH',
      testName: 'Thyroid stimulating hormone',
      amountPaise: 30000,
      status: 'ordered',
    },
    {
      id: 'c3d4e5f6-a7b8-4c9d-8e0f-3a4b5c6d7e8f',
      line: 2,
      testId: cbcRate.testId,
      testCode: 'CBC',
      testName: 'Complete blood count',
      packageLine: 1,
      status: 'ordered',
    },
    {
      id: 'd4e5f6a7-b8c9-4d0e-9f1a-4b5c6d7e8f90',
      line: 3,
      testId: aboRate.testId,
      testCode: 'ABO',
      testName: 'Blood group',
      packageLine: 1,
      status: 'ordered',
    },
  ],
  packages: [{ line: 1, packageId: hcPackageRate.packageId, code: 'HC', name: hcPackageRate.name, amountPaise: 50000 }],
  totalPaise: 80000,
};

// Bills: an invented bill of the invented visit.

export const BILLS_PATH = '/api/v1/billing/bills';
export const DISCOUNTS_PATH = '/api/v1/billing/discounts';
export const ADVANCES_PATH = '/api/v1/billing/advances';
export const DUES_PATH = '/api/v1/billing/dues';
export const REFUNDS_PATH = '/api/v1/billing/refunds';
export const DAY_CLOSE_PATH = '/api/v1/billing/day-close';
export const PRACTITIONERS_PATH = '/api/v1/identity/practitioners';

/** Where visit [visitId]'s prescriptions are listed and attached. */
export function prescriptionsPath(visitId: string): string {
  return `${VISITS_PATH}/${visitId}/prescriptions`;
}

/** A photo of the slip, as the desk attached it; no picture of anyone. */
export const slipPhoto: Prescription = {
  id: 'b1c2d3e4-f5a6-4b7c-8d9e-0f1a2b3c4d01',
  visitId: '9c0d1e2f-3a4b-4c5d-8e6f-7a8b9c0d1e2f',
  contentType: 'image/jpeg',
  sizeBytes: 482_113,
  attachedAt: '2026-12-14T04:31:00Z',
  attachedByName: 'Desk Tester',
};

/** An invented doctor on Maharashtra's medical register. */
export const fixtureDoctor: Practitioner = {
  id: 'a7b8c9d0-e1f2-4a3b-8c4d-5e6f7a8b9c03',
  fullName: 'Anil Fixturemehta',
  qualification: 'MBBS, MD',
  registerKind: 'medical',
  registerState: 'IN-MH',
  registrationNumber: 'MMC-4321',
};
export const DAY_CLOSES_PATH = '/api/v1/billing/day-closes';

/** The desk's day at the main site: ₹300 cash and ₹50.50 UPI taken, ₹50 cash given back, one bill. */
export const deskTakings: DayTakings = {
  cashInPaise: 30000,
  cashOutPaise: 5000,
  upiInPaise: 5050,
  upiOutPaise: 0,
  expectedCashPaise: 25000,
  expectedUpiPaise: 5050,
  cardInPaise: 0,
  cardOutPaise: 0,
  bankInPaise: 0,
  bankOutPaise: 0,
  expectedCardPaise: 0,
  billsCount: 1,
  billedPaise: 45000,
  discountsPaise: 0,
  duesPaise: 10000,
  fromAdvancesPaise: 0,
  refundsCount: 1,
};

/** The desk's close of [deskTakings] at 7:30 PM on 14 December 2026, ₹10 short in cash. */
export const deskClose: DayClose = {
  id: 'd1a2b3c4-e5f6-4a7b-8c9d-0e1f2a3b4c5d',
  site: { id: cbcVisit.site.id, code: 'MAIN', name: cbcVisit.site.name },
  date: '2026-12-14',
  closedAt: '2026-12-14T14:00:00Z',
  closedBy: 'Desk Tester',
  takings: deskTakings,
  countedCashPaise: 24000,
  countedUpiPaise: 5050,
  countedCardPaise: 0,
  cashDifferencePaise: -1000,
  upiDifferencePaise: 0,
  cardDifferencePaise: 0,
  reason: 'Change given short',
};

/** The CBC visit's Bill of Supply, issued at 10:05 AM on 14 December 2026 and not yet paid. */
export const cbcBill: Bill = {
  id: 'b1c2d3e4-f5a6-4b7c-8d9e-0f1a2b3c4d5e',
  number: 'MAIN/2627/000001',
  status: 'issued',
  issuedAt: '2026-12-14T04:35:00Z',
  issuedBy: 'Desk Tester',
  supplier: { legalName: 'Demo Diagnostics Private Limited' },
  site: { id: cbcVisit.site.id, code: 'MAIN', name: cbcVisit.site.name },
  visit: { id: cbcVisit.id, number: cbcVisit.number },
  patient: { id: patient.id, number: patient.patientNumber, fullName: patient.fullName },
  lines: [{ line: 1, testCode: 'CBC', testName: 'Complete blood count', amountPaise: 45000 }],
  packages: [],
  subtotalPaise: 45000,
  totalPaise: 45000,
  paidPaise: 0,
  refundedPaise: 0,
  creditedPaise: 0,
  duePaise: 45000,
  payments: [],
  upiQrAvailable: true,
};

/** A 10% discount on the CBC visit, asked for by the desk at 10:02 AM, above its limit and waiting. */
export const pendingDiscount: Discount = {
  id: 'e5f6a7b8-c9d0-4e1f-8a2b-3c4d5e6f7a81',
  visit: { id: cbcVisit.id, number: cbcVisit.number },
  status: 'pending',
  subtotalPaise: 45000,
  amountPaise: 4500,
  percent: 10,
  reason: 'Senior citizen',
  requestedAt: '2026-12-14T04:32:00Z',
  requestedBy: 'Desk Tester',
  approvable: true,
  version: 1,
};

/** [pendingDiscount], approved by the admin at 10:04 AM. */
export const approvedDiscount: Discount = {
  ...pendingDiscount,
  status: 'approved',
  decidedAt: '2026-12-14T04:34:00Z',
  decidedBy: 'Admin Tester',
  approvable: false,
  version: 2,
};

/** An advance of ₹500 the test patient paid in cash at the main site at 9:50 AM, ₹200 of it spent. */
export const cashAdvance: Advance = {
  id: 'f6a7b8c9-d0e1-4f2a-8b3c-4d5e6f7a8b92',
  number: 'MAIN/2627/A00001',
  receivedAt: '2026-12-14T04:20:00Z',
  receivedBy: 'Desk Tester',
  supplier: { legalName: 'Demo Diagnostics Private Limited' },
  site: { id: cbcVisit.site.id, code: 'MAIN', name: cbcVisit.site.name },
  patient: { id: patient.id, number: patient.patientNumber, fullName: patient.fullName },
  method: 'cash',
  amountPaise: 50000,
  spentPaise: 20000,
  refundedPaise: 0,
  leftPaise: 30000,
};

/** The desk's request at 11:00 AM to cancel [cbcBill], paid ₹100 in cash, giving it back in cash; waiting. */
export const pendingCancellation: Refund = {
  id: 'a7b8c9d0-e1f2-4a3b-8c4d-5e6f7a8b9ca3',
  supplier: cbcBill.supplier,
  site: cbcBill.site,
  patient: cbcBill.patient,
  bill: { id: cbcBill.id, number: cbcBill.number },
  kind: 'cancellation',
  tests: ['Complete blood count'],
  method: 'cash',
  amountPaise: 10000,
  reason: 'Visit called off',
  status: 'pending',
  requestedAt: '2026-12-14T05:30:00Z',
  requestedBy: 'Desk Tester',
  approvable: true,
  version: 1,
};

/** [pendingCancellation], approved by the admin at 11:05 AM, with its receipt number. */
export const issuedCancellation: Refund = {
  ...pendingCancellation,
  number: 'MAIN/2627/R00001',
  status: 'issued',
  decidedAt: '2026-12-14T05:35:00Z',
  decidedBy: 'Admin Tester',
  approvable: false,
  version: 2,
};

/** ₹450 the gateway took for [cbcBill] after the desk had taken it in cash. */
export const unmatchedPayment: UnmatchedPayment = {
  id: 'a7b8c9d0-e1f2-4a3b-8c4d-5e6f7a8b9ca4',
  bill: { id: cbcBill.id, number: cbcBill.number },
  site: cbcBill.site,
  patient: cbcBill.patient,
  amountPaise: 45000,
  upiReference: 'UTR4500001234',
  paidAt: '2026-12-14T05:30:00Z',
  reason: 'more-than-due',
  version: 1,
};

/** [cbcBill] with ₹50 paid, as the dues list it. */
export const cbcDue: Due = {
  billId: cbcBill.id,
  number: cbcBill.number,
  issuedAt: cbcBill.issuedAt,
  site: cbcBill.site,
  patient: cbcBill.patient,
  totalPaise: 45000,
  paidPaise: 5000,
  duePaise: 40000,
};

/** [bill] with [amountPaise] taken against it, as the server answers a payment. */
export function paidBill(
  bill: Bill,
  amountPaise: number,
  method: 'cash' | 'upi' | 'upi-gateway' | 'card' | 'bank-transfer',
  reference?: string,
): Bill {
  return {
    ...bill,
    paidPaise: bill.paidPaise + amountPaise,
    duePaise: bill.duePaise - amountPaise,
    payments: [
      ...bill.payments,
      {
        id: 'c2d3e4f5-a6b7-4c8d-9e0f-1a2b3c4d5e6f',
        method,
        amountPaise,
        ...(reference === undefined ? {} : { reference }),
        receivedAt: '2026-12-14T04:40:00Z',
        receivedBy: 'Desk Tester',
      },
    ],
  };
}

// Samples: invented tubes of the invented visit.

export const SPECIMENS_PATH = '/api/v1/specimen/specimens';

/** A technologist at the bench, who receives and accepts samples. */
export const technologistSession: StaffSession = {
  ...deskSession,
  displayName: 'Bench Tester',
  permissions: [
    'analytics.tat.view',
    'catalog.test.view',
    'connect.printer.view',
    'consent.notice.view',
    'consent.record.view',
    'identity.patient.view',
    'instruments.analyzer.view',
    'instruments.message.view',
    'instruments.result.resolve',
    'orders.send-out.manage',
    'orders.visit.view',
    'platform.site.view',
    'quality.qc.record',
    'quality.qc.view',
    'reporting.report.view',
    'results.critical-call.log',
    'results.result.record',
    'results.result.validate',
    'results.result.view',
    'specimen.sample.accept',
    'specimen.sample.aliquot',
    'specimen.sample.dispose',
    'specimen.sample.receive',
    'specimen.sample.store',
    'specimen.sample.view',
  ],
};

/** The CBC visit's EDTA tube, labelled at 10:06 AM on 14 December 2026. */
export const cbcSample: Specimen = {
  id: 'd3e4f5a6-b7c8-4d9e-8f0a-1b2c3d4e5f60',
  siteId: mainSite.id,
  sampleId: '0000000013',
  tube: 'edta',
  status: 'labelled',
  visit: { id: cbcVisit.id, number: cbcVisit.number },
  patient: cbcVisit.patient,
  tests: [{ orderItemId: cbcVisit.items[0]?.id ?? '', code: 'CBC', name: 'Complete blood count' }],
  labelled: { at: '2026-12-14T04:36:00Z', by: 'Desk Tester' },
  aliquots: [],
  entryMode: 'live',
};

/** [sample] once it has reached [status], each step a minute after the one before, as the server answers. */
export function sampleAt(sample: Specimen, status: SpecimenStatus): Specimen {
  const steps = ['collected', 'received', 'accepted'] as const;
  const reached = steps.slice(0, steps.indexOf(status as (typeof steps)[number]) + 1);
  return {
    ...sample,
    status,
    ...Object.fromEntries(
      reached.map((step, index) => [step, { at: `2026-12-14T04:${37 + index}:00Z`, by: 'Bench Tester' }]),
    ),
  };
}

export const RECOLLECTIONS_PATH = '/api/v1/specimen/recollections';
export const REJECTION_SUMMARY_PATH = '/api/v1/specimen/rejection-summary';

/** [sample], received and then rejected as haemolysed at 10:10 AM, its recollection task open. */
export function rejectedSample(sample: Specimen): Specimen {
  return {
    ...sampleAt(sample, 'received'),
    status: 'rejected',
    rejection: {
      reason: 'haemolysed',
      note: 'Pink serum',
      at: '2026-12-14T04:40:00Z',
      by: 'Bench Tester',
      recollection: { status: 'open' },
    },
  };
}

/** The sample labelled at 10:15 AM to recollect the rejected CBC tube. */
export const recollectedSample: Specimen = {
  ...cbcSample,
  id: 'e4f5a6b7-c8d9-4e0f-8a1b-2c3d4e5f6071',
  sampleId: '0000000021',
  labelled: { at: '2026-12-14T04:45:00Z', by: 'Desk Tester' },
  recollectionOf: { specimenId: cbcSample.id, sampleId: cbcSample.sampleId },
};

export const RACKS_PATH = '/api/v1/specimen/racks';
export const RETENTION_PATH = '/api/v1/specimen/retention';
export const DISPOSALS_PATH = '/api/v1/specimen/disposals';
export const DISPOSALS_DUE_PATH = '/api/v1/specimen/disposals-due';

/** An invented fridge rack of 2 rows by 3 columns at the main site, empty. */
export const fridgeRack: Rack = {
  id: 'f5a6b7c8-d9e0-4f1a-8b2c-3d4e5f607182',
  siteId: mainSite.id,
  siteName: mainSite.name,
  name: 'Fridge 1',
  rows: 2,
  columns: 3,
  temperature: 'fridge',
  occupied: 0,
  createdAt: '2026-12-01T04:30:00Z',
};

/** [sample], accepted and then stored in the fridge rack at [position] at 10:20 AM. */
export function storedSample(sample: Specimen, position: string): Specimen {
  return {
    ...sampleAt(sample, 'accepted'),
    status: 'stored',
    storage: {
      rack: { id: fridgeRack.id, name: fridgeRack.name },
      position,
      at: '2026-12-14T04:50:00Z',
      by: 'Bench Tester',
    },
  };
}

// Lab Connect: an invented PC at the main site and its label printer, on a private network.

export const DEVICES_PATH = '/api/v1/connect/devices';
export const ENROLMENT_CODES_PATH = '/api/v1/connect/enrolment-codes';
export const PRINTERS_PATH = '/api/v1/connect/printers';
export const PRINT_JOBS_PATH = '/api/v1/connect/print-jobs';
export const LABEL_PRINTS_PATH = '/api/v1/specimen/label-prints';

/** The front desk's label printer, on the desk PC. */
export const deskPrinter: Printer = {
  id: 'e4f5a6b7-c8d9-4e0f-9a1b-2c3d4e5f6071',
  deviceId: 'f5a6b7c8-d9e0-4f1a-8b2c-3d4e5f607182',
  name: 'Desk label printer',
  kind: 'label',
  language: 'zpl',
  host: '192.168.1.50',
  port: 9100,
  status: 'active',
  online: true,
};

/** The front desk's report printer, a print queue on the desk PC taking paper from its second tray (ADR-082). */
export const deskReportPrinter: Printer = {
  id: 'a1c2e3f4-b5d6-4e7f-8a9b-0c1d2e3f4a5b',
  deviceId: deskPrinter.deviceId,
  name: 'Reception laser',
  kind: 'report',
  queue: 'Reception laser',
  tray: 'Tray 2',
  status: 'active',
  online: true,
};

/** The PC at the main site's front desk, online with Lab Connect 0.1.0, its clock right. */
export const deskPc: Device = {
  id: deskPrinter.deviceId,
  name: 'Front desk PC',
  site: { id: mainSite.id, code: mainSite.code, name: mainSite.name },
  status: 'online',
  agentVersion: '0.1.0',
  lastSeenAt: '2026-12-15T04:30:00Z',
  certificateExpiresAt: '2027-03-15T04:00:00Z',
  enrolledAt: '2026-12-14T04:00:00Z',
  printers: [deskPrinter],
};

export const SIGNING_HELPERS_PATH = '/api/v1/connect/signing-helpers';

/** The pathologist's signing helper on the reporting room PC, paired on 14 December 2026 and online (ADR-049). */
export const roomHelper: SigningHelper = {
  id: '5d6e7f80-91a2-4b3c-8d4e-5f6071829304',
  name: 'Pathology room PC',
  signatory: { id: '6e7f8091-a2b3-4c4d-9e5f-607182930415', name: 'Pathologist Tester' },
  status: 'online',
  helperVersion: '0.1.0',
  lastSeenAt: '2026-12-15T04:30:00Z',
  pairedAt: '2026-12-14T04:00:00Z',
};

/** A code for a PC in the collection room, made at 10:00 AM on 15 December 2026. */
export const enrolmentCode: EnrolmentCode = {
  id: '06a7b8c9-d0e1-4f2a-9b3c-4d5e6f708193',
  lab: 'demo',
  code: 'K7QM-2XPA-9F4D',
  deviceName: 'Collection room PC',
  site: deskPc.site,
  expiresAt: '2026-12-15T05:00:00Z',
};

/** Printing the CBC visit's labels on the desk printer. */
export const cbcLabelPrint: LabelPrint = {
  printJobId: '17b8c9d0-e1f2-4a3b-8c4d-5e6f708192a4',
  printer: { id: deskPrinter.id, name: deskPrinter.name },
  sampleIds: ['0000000013'],
};

/** The print job of [cbcLabelPrint], at [status]. */
export function cbcPrintJob(status: PrintJob['status'], reason?: string): PrintJob {
  return {
    id: cbcLabelPrint.printJobId,
    printer: cbcLabelPrint.printer,
    status,
    ...(reason === undefined ? {} : { reason }),
    createdAt: '2026-12-15T04:40:00Z',
    ...(status === 'waiting' ? {} : { completedAt: '2026-12-15T04:40:02Z' }),
  };
}

// Results: the CBC sample's blood count, with placeholder ranges, as the bench sees it (ADR-044).

export const TEST_RESULTS_PATH = '/api/v1/results/test-results';
export const VALIDATIONS_PATH = '/api/v1/results/validations';

export const haemoglobinResult: ParameterResult = { code: 'HB', name: 'Haemoglobin', unit: 'g/dL', revisions: [] };
export const leucocyteResult: ParameterResult = {
  code: 'TLC',
  name: 'Total leucocyte count',
  unit: '10*3/uL',
  revisions: [],
};

/** The placeholder ranges the server used for the invented patient (catalogue fixtures, not clinical ranges). */
export const HB_RANGE: RangeUsed = { low: '12.0', high: '15.5' };
export const TLC_RANGE: RangeUsed = { low: '4.00', high: '11.00' };

/** The CBC sample's blood count, accepted at 10:09 AM on 14 December 2026, with no values yet. */
export const cbcResult: TestResultDetails = {
  id: '28a9b0c1-d2e3-4f4a-8b5c-6d7e8f90a1b2',
  version: 1,
  status: 'in-process',
  sampleId: cbcSample.sampleId,
  visitId: cbcVisit.id,
  visitNumber: cbcVisit.number,
  patientName: cbcVisit.patient.fullName,
  patientNumber: cbcVisit.patient.number,
  patientSex: 'female',
  patientAgeDays: 13_462,
  testCode: 'CBC',
  testName: 'Complete blood count',
  collectedAt: '2026-12-14T04:37:00Z',
  acceptedAt: '2026-12-14T04:39:00Z',
  parameters: 2,
  values: 0,
  flagged: 0,
  reviewNeeded: false,
  sensitive: false,
  qcHeld: false,
  results: [haemoglobinResult, leucocyteResult],
};

/** A value the bench entered at 10:30 AM on 14 December 2026, as revision [number], flagged [flag] against [range]. */
export function enteredValue(value: string, flag: Flag, range?: RangeUsed, number = 1, reason?: string): Revision {
  return {
    number,
    value,
    reportedValue: value,
    flag,
    ...(range === undefined ? {} : { range }),
    source: 'manual',
    ...(reason === undefined ? {} : { reason }),
    recordedAt: '2026-12-14T05:00:00Z',
    recordedBy: technologistSession.current?.userId ?? '',
  };
}

/** [parameter] with [revisions], the last of them its value. */
export function withValues(parameter: ParameterResult, ...revisions: Revision[]): ParameterResult {
  const value = revisions.at(-1);
  return { ...parameter, ...(value === undefined ? {} : { value }), revisions };
}

/** [cbcResult] with HB [hb] and TLC 7.50 entered, at version 3: to validate, flagged as [flag] says. */
export function cbcWithValues(hb: string, flag: 'normal' | 'low'): TestResultDetails {
  return {
    ...cbcResult,
    version: 3,
    status: 'to-validate',
    values: 2,
    flagged: flag === 'normal' ? 0 : 1,
    reviewNeeded: flag !== 'normal',
    results: [
      withValues(haemoglobinResult, enteredValue(hb, flag, HB_RANGE)),
      withValues(leucocyteResult, enteredValue('7.50', 'normal', TLC_RANGE)),
    ],
  };
}

export const CRITICAL_ALERTS_PATH = '/api/v1/results/critical-alerts';
export const CRITICAL_POLICY_PATH = '/api/v1/results/critical-policy';

/** The CBC's haemoglobin at 6.1 g/dL, below its placeholder critical low of 7.0, recorded at 10:30 AM on 14 December 2026. */
export const criticalHaemoglobin: CriticalValue = {
  parameterCode: 'HB',
  parameterName: 'Haemoglobin',
  reportedValue: '6.1',
  unit: 'g/dL',
  flag: 'critical-low',
  range: { low: '12.0', high: '15.5', criticalLow: '7.0', criticalHigh: '20.0' },
};

/** The alert the critical haemoglobin opened, due 30 minutes later, with no calls yet. */
export function criticalAlertOf(status: CriticalAlert['status'] = 'open', calls: CriticalCall[] = []): CriticalAlert {
  return {
    id: '4ab1c2d3-e4f5-4a6b-8c7d-8e9fa0b1c2d3',
    status,
    openedAt: '2026-12-14T05:00:00Z',
    dueAt: '2026-12-14T05:30:00Z',
    ...(status === 'called' || status === 'replaced' ? { closedAt: '2026-12-14T05:12:00Z' } : {}),
    test: resultSummaryOf(cbcResult),
    criticalValues: status === 'replaced' ? [] : [criticalHaemoglobin],
    calls,
    escalations: [],
  };
}

export const REFLEX_ORDERS_PATH = '/api/v1/results/reflex-orders';

/** Free T4, called for by the CBC's low haemoglobin at 10:40 AM: an invented rule, not clinical content. */
export const proposedReflex: ReflexOrder = {
  id: '5bc2d3e4-f5a6-4b7c-9d8e-0f1a2b3c4d5e',
  version: 1,
  status: 'proposed',
  proposedAt: '2026-12-14T05:10:00Z',
  source: resultSummaryOf({ ...cbcResult, status: 'validated' }),
  parameterName: 'Haemoglobin',
  value: { reportedValue: '9.8', unit: 'g/dL', flag: 'low', range: HB_RANGE },
  ruleSource: 'Placeholder protocol',
  test: { id: '6a7b8c9d-0e1f-4a2b-8c3d-4e5f60718293', code: 'FT4', name: 'Free T4' },
  keepsUntil: '2026-12-15T04:50:00Z',
};

/** A call the bench logged at 10:42 AM to an invented doctor, reached or not. */
export function criticalCall(reached: boolean): CriticalCall {
  return {
    id: reached ? '5bc2d3e4-f5a6-4b7c-9d8e-9fa0b1c2d3e4' : '6cd3e4f5-a6b7-4c8d-8e9f-a0b1c2d3e4f5',
    calledAt: '2026-12-14T05:12:00Z',
    calledBy: technologistSession.current?.userId ?? '',
    person: 'Dr Invented',
    relation: 'doctor',
    phone: '+91 99999 00001',
    reached,
    ...(reached ? { readBack: 'Haemoglobin 6.1, critical low' } : {}),
  };
}

/** A test result as the worklist lists it. */
export function resultSummaryOf(details: TestResultDetails): TestResultSummary {
  return {
    id: details.id,
    version: details.version,
    status: details.status,
    sampleId: details.sampleId,
    visitId: details.visitId,
    visitNumber: details.visitNumber,
    patientName: details.patientName,
    patientNumber: details.patientNumber,
    patientSex: details.patientSex,
    patientAgeDays: details.patientAgeDays,
    testCode: details.testCode,
    testName: details.testName,
    collectedAt: details.collectedAt,
    acceptedAt: details.acceptedAt,
    parameters: details.parameters,
    values: details.values,
    flagged: details.flagged,
    reviewNeeded: details.reviewNeeded,
    sensitive: details.sensitive,
    qcHeld: details.qcHeld,
  };
}

// Analyzers: an invented haematology analyzer on the desk PC's network.

export const ANALYZERS_PATH = '/api/v1/instruments/analyzers';
export const ANALYZER_MAPPINGS_PATH = '/api/v1/instruments/test-mappings';
export const UNMATCHED_PATH = '/api/v1/instruments/unmatched-results';

export const haematologyAnalyzer: Analyzer = {
  id: '39b0c1d2-e3f4-4a5b-9c6d-7e8f90a1b2c3',
  siteId: mainSite.id,
  name: 'Haematology 1',
  make: 'Synthetic',
  model: 'H-100',
  deviceId: deskPc.id,
  link: { mode: 'connect', host: '192.168.1.60', port: 5000 },
  dialect: 'lis02-a2',
  status: 'validating',
  version: 1,
};

export const hgbMapping: AnalyzerMapping = {
  id: '4ac1d2e3-f4a5-4b6c-8d7e-8f90a1b2c3d4',
  analyzerId: haematologyAnalyzer.id,
  code: 'HGB',
  testId: '5bd2e3f4-a5b6-4c7d-9e8f-90a1b2c3d4e5',
  parameterCode: 'HB',
  status: 'draft',
  createdAt: '2026-12-15T04:00:00Z',
  version: 1,
};

export function analyzerDetails(
  analyzer: Analyzer = haematologyAnalyzer,
  mappings: AnalyzerMapping[] = [hgbMapping],
): AnalyzerDetails {
  return { analyzer, mappings };
}

/** A haemoglobin the analyzer sent for a sample ID with a typo, at 11:00 AM on 15 December 2026. */
export const unmatchedHgb: UnmatchedResult = {
  result: {
    id: '6ce3f4a5-b6c7-4d8e-8f90-a1b2c3d4e5f6',
    record: 1,
    sampleId: '0000000031',
    code: 'HGB',
    value: '9.9',
    units: 'g/dL',
    referenceRange: '',
    flags: 'L',
    status: 'F',
    completedAt: '2026-12-15T05:30:00Z',
    instrument: '',
    qc: false,
    outcome: 'unmatched',
  },
  analyzerId: haematologyAnalyzer.id,
  analyzerName: haematologyAnalyzer.name,
  receivedAt: '2026-12-15T05:30:00Z',
};

// Sites: the rules the invented sites follow (ADR-045). The law and label are the shipped packs'.

/** What a site in a state without its own pack follows. */
export const nationalRules: SiteRules = { id: 'in-national', version: '2027.2', name: 'National rules' };

/** What a site in Haryana follows: its documents print a registration number. */
export const haryanaRules: SiteRules = {
  id: 'in-hr',
  version: '2027.2',
  name: 'Haryana',
  establishmentRegistration: {
    law: 'Clinical Establishments (Registration and Regulation) Act, 2010',
    label: 'CE Registration No.',
    showOn: ['report', 'bill'],
  },
};

/** The main site, in Maharashtra, with no address given yet. */
export const mainSiteDetails: SiteDetails = { ...mainSite, rules: nationalRules, version: 1 };

/** An invented site in Gurugram, whose documents print a registration number, with neither given yet. */
export const gurugramSite: SiteDetails = {
  id: '7f8091a2-b3c4-4d5e-8f60-8192a3b4c506',
  code: 'GGN',
  name: 'Demo Diagnostics, Sector 14',
  stateCode: 'IN-HR',
  pincode: '122001',
  status: 'active',
  rules: haryanaRules,
  version: 1,
};

// Reports: the CBC visit's report, with its blood count validated and a blood group still at the bench (ADR-046).

export const REPORTS_PATH = '/api/v1/reporting/reports';

const reportedCbc: ReportTest = {
  orderItemId: cbcVisit.items[0]?.id ?? '',
  testCode: 'CBC',
  name: 'Complete blood count',
  method: 'Fixture method',
  tube: 'edta',
  sample: 'Blood specimen (EDTA)',
  validated: true,
  testResultId: cbcResult.id,
  sampleId: cbcSample.sampleId,
  collectedAt: cbcResult.collectedAt,
  receivedAt: cbcResult.acceptedAt,
  validatedAt: '2026-12-14T05:10:00Z',
  values: [
    { parameterCode: 'HB', name: 'Haemoglobin', value: '9.0', unit: 'g/dL', flag: 'low', range: HB_RANGE },
    {
      parameterCode: 'TLC',
      name: 'Total leucocyte count',
      value: '7.50',
      unit: '10³/µL',
      flag: 'normal',
      range: TLC_RANGE,
    },
  ],
};

const pendingAbo: ReportTest = {
  orderItemId: 'b2c3d4e5-f6a7-4b8c-9d0e-1f2a3b4c5d6e',
  testCode: 'ABO',
  name: 'ABO blood group',
  tube: 'edta',
  sample: 'Blood specimen (EDTA)',
  validated: false,
  values: [],
};

/** The visit's report at the main site, a draft: the blood count validated, the blood group not yet, the address missing. */
export const draftReport: ReportDetails = {
  id: 'c3d4e5f6-a7b8-4c9d-8e0f-2a3b4c5d6e7f',
  visitId: cbcVisit.id,
  visitNumber: cbcVisit.number,
  siteId: mainSite.id,
  patientName: patient.fullName,
  patientNumber: patient.patientNumber,
  status: 'draft',
  testCount: 2,
  validatedCount: 1,
  flaggedCount: 1,
  updatedAt: '2026-12-14T05:10:00Z',
  patient: {
    name: patient.fullName,
    number: patient.patientNumber,
    sex: patient.sex,
    birthDate: patient.birthDate.date,
    birthDateApproximate: false,
  },
  lab: { name: 'Demo Diagnostics', legalName: 'Demo Diagnostics Private Limited', siteName: mainSite.name },
  tests: [reportedCbc, pendingAbo],
  missing: ['site_address'],
  sensitive: false,
  restricted: false,
};

/** [draftReport] once the blood group is validated too: ready for a signatory. */
export const readyReport: ReportDetails = {
  ...draftReport,
  status: 'ready',
  validatedCount: 2,
  updatedAt: '2026-12-14T05:40:00Z',
  readyAt: '2026-12-14T05:40:00Z',
  tests: [
    reportedCbc,
    {
      ...pendingAbo,
      validated: true,
      sampleId: cbcSample.sampleId,
      collectedAt: cbcResult.collectedAt,
      receivedAt: cbcResult.acceptedAt,
      validatedAt: '2026-12-14T05:40:00Z',
      values: [{ parameterCode: 'ABO', name: 'Blood group', value: 'B' }],
    },
  ],
};

export function reportSummaryOf(report: ReportDetails): ReportSummary {
  return {
    id: report.id,
    visitId: report.visitId,
    visitNumber: report.visitNumber,
    siteId: report.siteId,
    patientName: report.patientName,
    patientNumber: report.patientNumber,
    status: report.status,
    testCount: report.testCount,
    validatedCount: report.validatedCount,
    flaggedCount: report.flaggedCount,
    updatedAt: report.updatedAt,
    ...(report.readyAt === undefined ? {} : { readyAt: report.readyAt }),
  };
}

export const SIGN_BATCHES_PATH = '/api/v1/reporting/sign-batches';

/** A signatory ready to sign: eligible, their certificate registered, and their helper at the site (ADR-049). */
export const readyToSign: ReportSigning = {
  eligible: true,
  blocks: [],
  certificateRegistered: true,
  interimEligible: false,
  coSignatureFor: [],
  helper: { name: roomHelper.name, presenceRequired: true, presenceShown: true, presenceVia: deskPc.name },
};

/** A colleague a signatory may name to co-sign (ADR-106). An invented name. */
export const biochemist: CoSignatory = {
  id: 'a2b3c4d5-e6f7-4081-9203-a4b5c6d7e8f9',
  name: 'Dr Bina Chem',
  qualifications: 'MD (Biochemistry)',
};

/** A co-signing the biochemist started, waiting for the signed-in pathologist (ADR-106). */
export const coSigning: CoSigning = {
  mine: true,
  signatures: [
    { name: biochemist.name, departments: ['biochemistry'], signedAt: '2026-12-14T05:20:00Z' },
    { name: 'Dr Asha Path', departments: ['haematology'] },
  ],
};

/** The batch for the ready report, sent to the pathologist's helper and waiting for the PIN until 10:05 AM. */
export const openBatch: SignBatch = {
  id: '7f8091a2-b3c4-4d5e-8f60-718293041526',
  status: 'open',
  reportCount: 1,
  checksum: '3F9A-07C2-B1D4-E865',
  expiresAt: '2026-12-15T04:35:00Z',
  authorised: [],
  changed: [],
  awaitingCoSignature: [],
};

/** The bill of [hcVisit]: the TSH at its price, then the health check with its tests beneath. */
export const hcBill: Bill = {
  ...cbcBill,
  lines: [
    { line: 1, testCode: 'TSH', testName: 'Thyroid stimulating hormone', amountPaise: 30000 },
    { line: 2, testCode: 'CBC', testName: 'Complete blood count', packageLine: 1 },
    { line: 3, testCode: 'ABO', testName: 'Blood group', packageLine: 1 },
  ],
  packages: [{ line: 1, code: 'HC', name: hcPackageRate.name, amountPaise: 50000 }],
  subtotalPaise: 80000,
  totalPaise: 80000,
  duePaise: 80000,
};

export const REFERENCE_LABS_PATH = '/api/v1/orders/reference-labs';
export const SEND_OUTS_PATH = '/api/v1/orders/send-outs';

/** An invented reference lab the lab sends tests to (ADR-066). */
export const referenceLab: ReferenceLab = {
  id: 'e1f2a3b4-c5d6-4e7f-8a9b-0c1d2e3f4a5b',
  name: 'Invented Reference Laboratory',
  city: 'Pune',
  accreditation: 'MC-0000',
  createdAt: '2026-12-01T04:30:00Z',
};

/** [cbcVisit]'s CBC, sent to [referenceLab] at 11:00 AM on 14 December 2026. */
export const cbcSendOut: SendOut = {
  id: 'f2a3b4c5-d6e7-4f8a-9b0c-1d2e3f4a5b6c',
  orderItemId: cbcVisit.items[0]?.id ?? '',
  testCode: 'CBC',
  testName: 'Complete blood count',
  visit: { id: cbcVisit.id, number: cbcVisit.number, patientName: cbcVisit.patient.fullName },
  referenceLab,
  status: 'sent',
  note: 'Courier docket 0000',
  dispatchedAt: '2026-12-14T05:30:00Z',
  dispatchedBy: 'Bench Tester',
};

// Internal QC (ADR-083): invented control material, targets and runs on the haematology analyzer.

export const ACCREDITATIONS_PATH = '/api/v1/quality/accreditations';

/** The main site's NABL accreditation (ADR-084): an invented certificate, valid, with its symbol and the CBC in scope. */
export function accreditationOf(changes: Partial<Accreditation> = {}): Accreditation {
  return {
    id: '9a1b2c3d-4e5f-4a6b-8c7d-0e1f2a3b4c5d',
    site: { id: mainSite.id, name: mainSite.name },
    certificateNumber: 'MC-0001',
    validFrom: '2026-01-01',
    validUntil: '2027-12-31',
    status: 'valid',
    symbol: true,
    scope: [
      { test: { id: cbcRate.testId, code: 'CBC', name: 'Complete blood count' }, addedAt: '2026-01-02T04:30:00Z' },
    ],
    removed: [],
    updatedAt: '2026-01-02T04:30:00Z',
    version: 3,
    ...changes,
  };
}

export const TAT_BOARD_PATH = '/api/v1/analytics/tat-board';
export const MIS_PATH = '/api/v1/analytics/mis';

/** The main site's TAT board with one urgent test past due and one routine test in time (ADR-086): invented samples. */
export function tatBoardOf(changes: Partial<TatBoard> = {}): TatBoard {
  return {
    site: { id: mainSite.id, name: mainSite.name },
    at: '2026-12-18T06:00:00Z',
    total: 2,
    breached: 1,
    items: [
      {
        testResultId: '6a7b8c9d-0e1f-4a2b-8c3d-4e5f6a7b8c9d',
        sampleId: '2612180002',
        visitNumber: 'MAIN-261218-0002',
        test: { code: 'ESR', name: 'Erythrocyte sedimentation rate' },
        priority: 'urgent',
        stage: 'to-validate',
        receivedAt: '2026-12-18T04:00:00Z',
        dueAt: '2026-12-18T05:00:00Z',
        minutesLeft: -60,
      },
      {
        testResultId: '7b8c9d0e-1f2a-4b3c-9d4e-5f6a7b8c9d0e',
        sampleId: '2612180001',
        visitNumber: 'MAIN-261218-0001',
        test: { code: 'CBC', name: 'Complete blood count' },
        priority: 'routine',
        stage: 'in-process',
        receivedAt: '2026-12-18T04:30:00Z',
        dueAt: '2026-12-18T10:30:00Z',
        minutesLeft: 270,
      },
    ],
    ...changes,
  };
}

/** The main site's MIS for a week: invented figures. */
export function misOf(changes: Partial<Mis> = {}): Mis {
  return {
    site: { id: mainSite.id, name: mainSite.name },
    from: '2026-12-12',
    until: '2026-12-18',
    registrations: [
      { day: '2026-12-17', routine: 40, urgent: 3 },
      { day: '2026-12-18', routine: 35, urgent: 2 },
    ],
    collections: [
      { method: 'cash', takenPaise: 1_250_000, refundedPaise: 45_000 },
      { method: 'upi', takenPaise: 2_000_050, refundedPaise: 0 },
    ],
    pendingReports: { awaitingResults: 12, awaitingSignature: 4, beingAmended: 1 },
    turnaround: [
      {
        test: { code: 'CBC', name: 'Complete blood count' },
        priority: 'routine',
        authorised: 60,
        withinTarget: 57,
        medianLabMinutes: 150,
        p90LabMinutes: 330,
        medianTransportMinutes: 45,
      },
    ],
    patientTurnaround: [
      { priority: 'routine', registered: 75, delivered: 70, medianMinutes: 1500 },
      { priority: 'urgent', registered: 5, delivered: 0 },
    ],
    rejections: [{ reason: 'clotted', count: 2 }],
    criticalCalls: { opened: 3, calledInTime: 2, calledLate: 1, openPastDue: 0 },
    qcViolations: { raised: 1, resolved: 1 },
    ...changes,
  };
}

export const LIS_VERIFICATIONS_PATH = '/api/v1/quality/lis-verifications';

/** A LIS verification of the main site over six months, with too few test types and not yet reviewed (ADR-085). */
export function lisVerificationOf(changes: Partial<LisVerification> = {}): LisVerification {
  return {
    id: '5e6f7a8b-9c0d-4e1f-8a2b-3c4d5e6f7a8b',
    site: { id: mainSite.id, name: mainSite.name },
    from: '2026-06-18',
    until: '2026-12-18',
    outcome: 'too-few-tests',
    testTypes: 1,
    compared: 1,
    mismatched: 0,
    notPrinted: 0,
    createdAt: '2026-12-18T05:00:00Z',
    version: 1,
    ...changes,
  };
}

/** The haemoglobin of a CBC, followed from the analyzer to version 1 of its report: invented values. */
export function lisVerificationValueOf(changes: Partial<LisVerificationValue> = {}): LisVerificationValue {
  return {
    test: { id: cbcRate.testId, code: 'CBC', name: 'Complete blood count' },
    sampleId: '2612160001',
    validatedAt: '2026-12-16T05:00:00Z',
    parameterCode: 'HB',
    parameterName: 'Haemoglobin',
    analyzer: { id: haematologyAnalyzer.id, name: haematologyAnalyzer.name },
    analyzerValue: '9.8',
    analyzerUnits: 'g/dL',
    receivedAt: '2026-12-16T04:00:00Z',
    storedValue: '9.8',
    reportedValue: '9.8',
    storedUnit: 'g/dL',
    reportVersion: 1,
    signedAt: '2026-12-16T06:00:00Z',
    printedValue: '9.8',
    printedUnit: 'g/dL',
    outcome: 'match',
    ...changes,
  };
}

export const PARALLEL_RUNS_PATH = '/api/v1/quality/parallel-runs';

/** A parallel-run comparison of 3 rows from 2 samples, with 2 differences still to explain (ADR-094). */
export function parallelRunOf(changes: Partial<ParallelRun> = {}): ParallelRun {
  return {
    id: '6f7a8b9c-0d1e-4f2a-8b3c-4d5e6f7a8b9c',
    rows: 3,
    samples: 2,
    matched: 1,
    differences: 2,
    unexplained: 2,
    createdAt: '2026-12-16T05:00:00Z',
    createdBy: 'Quality Tester',
    ...changes,
  };
}

/** A difference in haemoglobin between the old LIS and Lab OS, not yet explained. */
export function parallelRunDifferenceOf(changes: Partial<ParallelRunDifference> = {}): ParallelRunDifference {
  return {
    id: '7a8b9c0d-1e2f-4a3b-8c4d-5e6f7a8b9c0d',
    sampleId: '2612160001',
    testCode: 'CBC',
    parameterCode: 'HB',
    kind: 'value',
    earlier: '9.9',
    labOs: '9.8',
    ...changes,
  };
}

export const QC_MATERIALS_PATH = '/api/v1/quality/qc-materials';
export const QC_TARGETS_PATH = '/api/v1/quality/qc-targets';
export const QC_RULE_SETS_PATH = '/api/v1/quality/qc-rule-sets';
export const QC_RUNS_PATH = '/api/v1/quality/qc-runs';
export const QC_READINGS_PATH = '/api/v1/quality/qc-readings';
export const QC_REQUIREMENT_PATH = '/api/v1/quality/qc-requirement';
export const QC_CONTROL_IDS_PATH = '/api/v1/quality/qc-control-ids';
export const QC_VIOLATIONS_PATH = '/api/v1/quality/qc-violations';
export const LEVEY_JENNINGS_PATH = '/api/v1/quality/levey-jennings';

/** Level 1 of an invented haematology control, expiring at the end of March 2027. */
export const qcLevel1: QcMaterial = {
  id: '1f2a3b4c-5d6e-4f7a-8b9c-0d1e2f3a4b5c',
  name: 'Haematology control',
  lot: 'LOT-1',
  level: 1,
  expiresOn: '2027-03-31',
  retired: false,
  version: 1,
};

/** The lab's own haemoglobin target for [qcLevel1] on the haematology analyzer: 13.0 ± 0.2 g/dL. */
export const hbTarget: QcTarget = {
  id: '2a3b4c5d-6e7f-4a8b-9c0d-1e2f3a4b5c6d',
  analyzer: { id: haematologyAnalyzer.id, name: haematologyAnalyzer.name },
  test: { id: hgbMapping.testId, code: 'CBC', name: 'Complete blood count' },
  parameterCode: 'HB',
  parameterName: 'Haemoglobin',
  material: qcLevel1,
  mean: 13,
  sd: 0.2,
  unit: 'g/dL',
  source: '20 runs from 1 to 20 December',
  setAt: '2026-12-14T03:00:00Z',
};

const QC_VIOLATION_ID = '4c5d6e7f-8a9b-4c0d-9e1f-3a4b5c6d7e8f';

/** A run of [hbTarget] at 9:00 AM on 15 December 2026 that read [value], [z] SD away, failing [rules]. */
export function qcRunOf(value: number, z: number, rules: QcRuleCode[] = []): QcRun {
  const rejected = rules.some((rule) => rule !== '1-2s');
  return {
    id: '3b4c5d6e-7f8a-4b9c-8d0e-2f3a4b5c6d7e',
    analyzer: hbTarget.analyzer,
    test: hbTarget.test,
    runAt: '2026-12-15T03:30:00Z',
    status: rejected ? 'rejected' : rules.length > 0 ? 'warning' : 'accepted',
    recordedAt: '2026-12-15T03:31:00Z',
    fromAnalyzer: false,
    readings: [
      {
        material: qcLevel1,
        parameterCode: 'HB',
        parameterName: 'Haemoglobin',
        value,
        mean: hbTarget.mean,
        sd: hbTarget.sd,
        unit: 'g/dL',
        z,
        rules,
      },
    ],
    ...(rejected ? { violationId: QC_VIOLATION_ID } : {}),
  };
}

/** The violation a 1-3s rejection of haemoglobin raised. */
export function qcViolation(): QcViolation {
  return {
    id: QC_VIOLATION_ID,
    analyzer: hbTarget.analyzer,
    test: hbTarget.test,
    rules: ['1-3s'],
    raisedAt: '2026-12-15T03:31:00Z',
    run: qcRunOf(14, 5, ['1-2s', '1-3s']),
    version: 1,
  };
}

/** What [qcViolation] puts in doubt since a run that passed the day before: [items]. */
export function qcResultsAtRisk(items: QcResultsAtRisk['items']): QcResultsAtRisk {
  return { lastGoodRunAt: '2026-12-14T03:30:00Z', from: '2026-12-14T03:30:00Z', items, more: false };
}

/** The Levey-Jennings chart of [hbTarget] over [points]' days. */
export function leveyJenningsOf(points: LeveyJennings['points']): LeveyJennings {
  return {
    analyzer: hbTarget.analyzer,
    test: hbTarget.test,
    parameterCode: 'HB',
    parameterName: 'Haemoglobin',
    material: qcLevel1,
    unit: 'g/dL',
    from: '2026-11-16',
    to: '2026-12-15',
    points,
  };
}
