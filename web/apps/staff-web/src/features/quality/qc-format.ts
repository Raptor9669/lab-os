import type { QcMaterial, QcRuleCode, QcRunStatus, QcTarget, QcTest } from '@labos/api-client/quality';
import type { BadgeProps } from '@labos/ui';
import { useTranslation } from 'react-i18next';

/** How each run's outcome shows (ADR-083): a warning lets results through, a rejection holds them. */
export const RUN_TONES: Record<QcRunStatus, NonNullable<BadgeProps['tone']>> = {
  accepted: 'success',
  warning: 'warning',
  rejected: 'danger',
};

/** The rules a test may choose to reject on, in Westgard's order (server: QcRule.REJECTION). */
export const REJECTION_RULES = ['1-3s', '2-2s', 'R-4s', '4-1s', '10x'] as const satisfies readonly QcRuleCode[];

/** A number as the server takes it (server: ManageQcSetup.fits): digits, perhaps a minus and a point. */
export const DECIMAL = /^-?\d{1,12}(\.\d{1,6})?$/;

/** SDs from the mean with their sign, such as +2.50 or −3.10. The minus is a true minus sign. */
export function formatSds(z: number): string {
  const sign = z > 0 ? '+' : z < 0 ? '−' : '';
  return `${sign}${Math.abs(z).toFixed(2)}`;
}

/** Rule codes as the Westgard literature writes them, joined for a sentence. */
export function formatRules(rules: readonly QcRuleCode[]): string {
  return rules.join(', ');
}

/** The rules any of [readings] failed, each once, in Westgard's order. */
export function rulesFailed(readings: readonly { rules: readonly QcRuleCode[] }[]): QcRuleCode[] {
  const failed = new Set(readings.flatMap((reading) => reading.rules));
  return (['1-2s', ...REJECTION_RULES] as const).filter((rule) => failed.has(rule));
}

/** The words for a control material, a test and a target's parameter, as QC screens show them. */
export function useQcNames() {
  const { t } = useTranslation('quality');
  return {
    material: (material: QcMaterial) =>
      t('material', { name: material.name, lot: material.lot, level: material.level }),
    test: (test: QcTest) => test.name ?? test.code ?? test.id,
    parameter: (target: Pick<QcTarget, 'parameterCode' | 'parameterName'>) =>
      target.parameterName ?? target.parameterCode,
  };
}

/** Targets in the order a run's form and the chart's list show them: by parameter, then material level. */
export function byParameterAndLevel(a: QcTarget, b: QcTarget): number {
  return (
    a.parameterCode.localeCompare(b.parameterCode) ||
    a.material.level - b.material.level ||
    a.material.name.localeCompare(b.material.name)
  );
}
