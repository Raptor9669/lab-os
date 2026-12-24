import { IdentityDocument, type IdentityProof, type MobileCheck } from '@labos/api-client/consent';
import type { Patient } from '@labos/api-client/identity';
import { Alert, ChoiceGroup, Field, Select } from '@labos/ui';
import type { RefObject } from 'react';
import { useTranslation } from 'react-i18next';
import { CODE, CodeCheck } from '../consent/code-check';

/** How the patient's identity is checked: by a document the staff see, a code to their mobile, or later. */
export type IdentityMethod = 'document' | 'code' | 'later';

export interface IdentityChoice {
  method?: IdentityMethod;
  document?: IdentityDocument;
  /** The code the patient read out, once one is sent. */
  code: string;
}

export interface IdentityProblems {
  method?: string;
  document?: string;
  code?: string;
}

/** Finds what is missing from a choice before it can be sent, with the code sent last. */
export function useIdentityProblems(): (choice: IdentityChoice, check: MobileCheck | undefined) => IdentityProblems {
  const { t } = useTranslation('consent');
  return (choice, check) => {
    switch (choice.method) {
      case undefined:
        return { method: t('rights.identity.methodRequired') };
      case 'document':
        return choice.document === undefined ? { document: t('rights.identity.documentRequired') } : {};
      case 'code':
        if (check === undefined) return { method: t('rights.identity.sendFirst') };
        return CODE.test(choice.code) ? {} : { code: t('code.invalid') };
      case 'later':
        return {};
    }
  };
}

/** The proof [choice] gives, with the code sent last, [check]; none when the check is left for later. */
export function proofOf(choice: IdentityChoice, check: MobileCheck | undefined): IdentityProof | undefined {
  if (choice.method === 'document' && choice.document !== undefined)
    return { method: 'document', document: choice.document };
  if (choice.method === 'code' && check !== undefined)
    return { method: 'code', mobileCheckId: check.id, code: choice.code };
  return undefined;
}

interface IdentityFieldsProps {
  patient: Patient;
  /** The language the message with a code is written in. */
  language: string;
  /** Whether the check can be left for later: at the desk, yes; when the admin checks it, no. */
  allowLater: boolean;
  choice: IdentityChoice;
  onChange: (choice: IdentityChoice) => void;
  check: MobileCheck | undefined;
  onSent: (check: MobileCheck) => void;
  problems: IdentityProblems;
  methodInput: RefObject<HTMLInputElement | null>;
  documentInput: RefObject<HTMLSelectElement | null>;
  codeInput: RefObject<HTMLInputElement | null>;
}

/**
 * How the patient proves who they are for a rights request (ADR-033): a document the staff see,
 * of which only the kind is kept, or a code sent to a number on their record that they read out.
 */
export function IdentityFields({
  patient,
  language,
  allowLater,
  choice,
  onChange,
  check,
  onSent,
  problems,
  methodInput,
  documentInput,
  codeInput,
}: IdentityFieldsProps) {
  const { t } = useTranslation('consent');
  const methods: IdentityMethod[] = allowLater ? ['document', 'code', 'later'] : ['document', 'code'];

  return (
    <fieldset className="flex flex-col gap-4">
      <legend className="mb-2 font-semibold">{t('rights.identity.title')}</legend>
      <ChoiceGroup
        name="identity"
        legend={t('rights.identity.method')}
        choices={methods.map((value) => ({ value, label: t(`rights.identity.methods.${value}`) }))}
        value={choice.method}
        onChange={(method) => {
          onChange({ ...choice, method });
        }}
        error={problems.method}
        inputRef={methodInput}
      />
      {choice.method === 'document' ? (
        <Field
          id="identity-document"
          label={t('rights.identity.document')}
          hint={t('rights.identity.documentHint')}
          error={problems.document}
          required
          className="max-w-xs"
        >
          {(control) => (
            <Select
              {...control}
              ref={documentInput}
              value={choice.document ?? ''}
              onChange={(event) => {
                const kind = Object.values(IdentityDocument).find((value) => value === event.target.value);
                onChange({ ...choice, document: kind });
              }}
            >
              <option value="">{t('rights.identity.documentChoose')}</option>
              {Object.values(IdentityDocument).map((value) => (
                <option key={value} value={value}>
                  {t(`rights.documents.${value}`)}
                </option>
              ))}
            </Select>
          )}
        </Field>
      ) : null}
      {choice.method === 'code' ? (
        patient.contacts.length === 0 ? (
          <Alert tone="warning">{t('rights.identity.noMobile')}</Alert>
        ) : (
          <CodeCheck
            patient={patient}
            contacts={patient.contacts}
            language={language}
            check={check}
            onSent={onSent}
            code={choice.code}
            onCodeChange={(code) => {
              onChange({ ...choice, code });
            }}
            codeError={problems.code}
            codeInput={codeInput}
          />
        )
      ) : null}
      {choice.method === 'later' ? (
        <p className="text-sm text-muted-foreground">{t('rights.identity.laterHint')}</p>
      ) : null}
    </fieldset>
  );
}
