import type { ApiProblem } from '@labos/api-client';
import type { PrescriptionType } from '@labos/api-client/orders';

/** The most a prescription's file may be (server: PrescriptionTerms, ADR-058). */
export const MAX_PRESCRIPTION_BYTES = 10 * 1024 * 1024;

/** What the file input offers. The server knows a file's type from its bytes, whatever it is called. */
export const PRESCRIPTION_ACCEPT = 'image/jpeg,image/png,application/pdf';

const ACCEPTED = new Set(PRESCRIPTION_ACCEPT.split(','));

/** Why the desk can't attach [file], before it is sent; undefined when it may go. */
export type FileRefusal = 'Empty' | 'Size' | 'Type';

export function refusalOf(file: File): FileRefusal | undefined {
  if (file.size === 0) return 'Empty';
  if (file.size > MAX_PRESCRIPTION_BYTES) return 'Size';
  // A browser that can't tell leaves the type empty: the server decides then.
  if (file.type !== '' && !ACCEPTED.has(file.type)) return 'Type';
  return undefined;
}

/**
 * The server's reason the file was refused, when it named one: by default for a prescription, or
 * for another kept file, such as a reference lab's report, by its problem's [code].
 */
export function serverRefusal(problem: ApiProblem, code = 'ORDERS_PRESCRIPTION_INVALID'): FileRefusal | undefined {
  if (problem.code !== code) return undefined;
  const reason = problem.errors.find((error) => error.field === 'file')?.code;
  return reason === 'Empty' || reason === 'Size' || reason === 'Type' ? reason : undefined;
}

export function isImage(type: PrescriptionType): boolean {
  return type !== 'application/pdf';
}

/** A file's size as the desk reads it: KB under a megabyte, MB above. */
export function sizeText(bytes: number, language: string): string {
  const format = new Intl.NumberFormat(`${language}-IN`, { maximumFractionDigits: 1 });
  return bytes < 1024 * 1024
    ? `${format.format(Math.max(1, Math.round(bytes / 1024)))} KB`
    : `${format.format(bytes / 1024 / 1024)} MB`;
}
