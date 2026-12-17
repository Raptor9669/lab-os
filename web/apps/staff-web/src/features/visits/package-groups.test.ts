import { describe, expect, it } from 'vitest';
import { groupByPackage } from './package-groups';

describe('groupByPackage', () => {
  it('lists the tests on their own, then each package with its tests in order', () => {
    const items = [
      { code: 'TSH' },
      { code: 'CBC', packageLine: 1 },
      { code: 'ABO', packageLine: 1 },
      { code: 'LFT', packageLine: 2 },
    ];
    const packages = [
      { line: 1, code: 'HC' },
      { line: 2, code: 'LIV' },
    ];

    const grouped = groupByPackage(items, packages);

    expect(grouped.singles.map((item) => item.code)).toEqual(['TSH']);
    expect(grouped.groups.map((group) => [group.pkg.code, group.items.map((item) => item.code)])).toEqual([
      ['HC', ['CBC', 'ABO']],
      ['LIV', ['LFT']],
    ]);
  });
});
