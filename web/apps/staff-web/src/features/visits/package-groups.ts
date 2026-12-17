/** A package of a visit or a bill with the tests it covers (ADR-052). */
export interface PackageGroup<I, P> {
  pkg: P;
  items: I[];
}

/**
 * Splits [items] into the tests ordered on their own and each package's tests, in the package's
 * order. A visit and its bill list the tests on their own first, then each package at its price
 * with its tests beneath it.
 */
export function groupByPackage<I extends { packageLine?: number }, P extends { line: number }>(
  items: readonly I[],
  packages: readonly P[],
): { singles: I[]; groups: PackageGroup<I, P>[] } {
  return {
    singles: items.filter((item) => item.packageLine === undefined),
    groups: packages.map((pkg) => ({ pkg, items: items.filter((item) => item.packageLine === pkg.line) })),
  };
}
