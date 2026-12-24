import { useTimingText, type CollectionTiming } from '../../app/collection-timing';

interface PreparationProps {
  test: { preparation?: string; timing?: CollectionTiming };
}

/** Whether the patient has to do something before [test]'s sample is taken, or come at a certain time. */
export const needsPreparation = ({ preparation, timing }: PreparationProps['test']) =>
  preparation !== undefined || timing !== undefined;

/** What the patient does before a test's sample is taken, and when it is taken, as the catalogue says (ADR-148). */
export function Preparation({ test }: PreparationProps) {
  const timingText = useTimingText();
  const parts = [test.timing === undefined ? undefined : timingText(test.timing), test.preparation];
  return <>{parts.filter((part) => part !== undefined).join('. ')}</>;
}
