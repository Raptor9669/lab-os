/** The specimen module's permissions (server: SpecimenConfiguration). */
export const SamplePermissions = {
  view: 'specimen.sample.view',
  makeLabels: 'specimen.label.create',
  collect: 'specimen.sample.collect',
  receive: 'specimen.sample.receive',
  accept: 'specimen.sample.accept',
} as const;

/** The plan feature of samples (server: SpecimenFeatures). Every LIS plan includes it. */
export const SAMPLES_FEATURE = 'specimen.samples';
