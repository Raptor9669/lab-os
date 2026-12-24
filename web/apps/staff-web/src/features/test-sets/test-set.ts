/** A package of the lab's tests, ordered at one price (ADR-052), or a panel, reported under one heading (ADR-113). */
export type TestSetKind = 'package' | 'panel';

export const TestSetStatus = { active: 'active', retired: 'retired' } as const;
export type TestSetStatus = (typeof TestSetStatus)[keyof typeof TestSetStatus];

/** What a package and a panel have in common. */
export interface TestSet {
  id: string;
  code: string;
  name: string;
  status: TestSetStatus;
  tests: { testId: string; code: string; name?: string }[];
  /** In use, with every test approved. */
  orderable: boolean;
  version: number;
}

export interface TestSetSettings {
  name: string;
  testIds: string[];
}
