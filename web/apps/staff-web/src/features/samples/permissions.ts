/** The specimen module's permissions (server: SpecimenConfiguration). */
export const SamplePermissions = {
  view: 'specimen.sample.view',
  makeLabels: 'specimen.label.create',
  collect: 'specimen.sample.collect',
  receive: 'specimen.sample.receive',
  /** Also rejects a received sample (ADR-063). */
  accept: 'specimen.sample.accept',
  aliquot: 'specimen.sample.aliquot',
  store: 'specimen.sample.store',
  dispose: 'specimen.sample.dispose',
  manageRacks: 'specimen.rack.manage',
} as const;

/** The plan feature of samples (server: SpecimenFeatures). Every LIS plan includes it. */
export const SAMPLES_FEATURE = 'specimen.samples';
