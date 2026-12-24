/** What is wrong with a group of fields, under it; a single field says it itself. */
export function FieldMessage({ text }: { text: string | undefined }) {
  if (text === undefined) return null;
  return <p className="text-sm font-medium text-danger">{text}</p>;
}
