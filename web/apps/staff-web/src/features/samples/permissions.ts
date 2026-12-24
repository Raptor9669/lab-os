/** The specimen module's permissions (server: SpecimenConfiguration). */
export const SamplePermissions = {
  view: 'specimen.sample.view',
  makeLabels: 'specimen.label.create',
  collect: 'specimen.sample.collect',
  send: 'specimen.sample.send',
  receive: 'specimen.sample.receive',
  /** Also rejects a received sample (ADR-063). */
  accept: 'specimen.sample.accept',
  aliquot: 'specimen.sample.aliquot',
  store: 'specimen.sample.store',
  dispose: 'specimen.sample.dispose',
  manageRacks: 'specimen.rack.manage',
  /** Held by the lab admin: reserving and printing downtime labels (ADR-092). */
  manageDowntime: 'specimen.downtime.manage',
  /** Held by the desk and the lab admin: entering a back-entered visit's samples (ADR-092). */
  backEnter: 'specimen.sample.back-enter',
} as const;

/** The plan feature of samples (server: SpecimenFeatures). Every LIS plan includes it. */
export const SAMPLES_FEATURE = 'specimen.samples';
