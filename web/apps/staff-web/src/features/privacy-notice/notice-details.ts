import type { NoticeDetails } from '@labos/api-client/consent';
import type { resources } from '@labos/i18n';
import { z } from 'zod';

/**
 * The rules for the lab's details on its notice, the same as the server's (consent contract and
 * NoticeDetails). The server checks again; these let the admin fix mistakes before previewing.
 */

export type ValidationKey = keyof (typeof resources)['en']['consent']['publish']['validation'];

export const limits = { name: 200, address: 500, email: 254, phone: 20 } as const;

const EMAIL = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;
const PHONE = /^\+?\d[\d -]{4,18}\d$/;

const validationKeys = new Set<string>([
  'required',
  'nameLength',
  'addressLength',
  'email',
  'phone',
] satisfies ValidationKey[]);

export function isValidationKey(value: string): value is ValidationKey {
  return validationKeys.has(value);
}

/** A detail as the server keeps it: on one line, trimmed, with single spaces. */
export function oneLine(text: string): string {
  return text.trim().replace(/\s+/g, ' ');
}

const oneLineText = z.string().transform(oneLine);

/** Parsing gives the details to preview and publish. */
export const noticeDetailsSchema = z.object({
  fiduciaryName: oneLineText.pipe(z.string().min(1, { error: 'required' }).max(limits.name, { error: 'nameLength' })),
  fiduciaryAddress: oneLineText.pipe(
    z.string().min(1, { error: 'required' }).max(limits.address, { error: 'addressLength' }),
  ),
  contactEmail: oneLineText.pipe(
    z.string().min(1, { error: 'required' }).max(limits.email, { error: 'email' }).regex(EMAIL, { error: 'email' }),
  ),
  contactPhone: oneLineText.pipe(
    z.string().min(1, { error: 'required' }).max(limits.phone, { error: 'phone' }).regex(PHONE, { error: 'phone' }),
  ),
});

export type NoticeDetailsValues = z.input<typeof noticeDetailsSchema>;

/** The form's starting values: the latest version's details, or none before the first. */
export function initialDetails(latest: NoticeDetails | undefined): NoticeDetailsValues {
  return {
    fiduciaryName: latest?.fiduciaryName ?? '',
    fiduciaryAddress: latest?.fiduciaryAddress ?? '',
    contactEmail: latest?.contactEmail ?? '',
    contactPhone: latest?.contactPhone ?? '',
  };
}
