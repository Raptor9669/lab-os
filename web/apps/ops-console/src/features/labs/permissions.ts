/** What operators may do with labs (ADR-035). Every operator holds all three for now. */
export const LabPermissions = {
  view: 'saas.lab.view',
  setUp: 'saas.lab.set-up',
  changePlan: 'saas.plan.change',
} as const;
