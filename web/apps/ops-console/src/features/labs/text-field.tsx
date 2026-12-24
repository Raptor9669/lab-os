import { Field, Input } from '@labos/ui';

interface TextFieldProps {
  id: string;
  label: string;
  hint?: string | undefined;
  error?: string | undefined;
  value: string;
  onChange: (value: string) => void;
  maxLength: number;
  mono?: boolean;
  type?: 'text' | 'email';
  inputMode?: 'numeric';
}

/** One required line of text, as an operator types it. */
export function TextField({
  id,
  label,
  hint,
  error,
  value,
  onChange,
  maxLength,
  mono = false,
  type = 'text',
  inputMode,
}: TextFieldProps) {
  return (
    <Field id={id} label={label} hint={hint} error={error} required>
      {(control) => (
        <Input
          {...control}
          type={type}
          value={value}
          maxLength={maxLength}
          spellCheck={false}
          autoComplete="off"
          className={mono ? 'font-mono' : undefined}
          {...(inputMode === undefined ? {} : { inputMode })}
          onChange={(event) => {
            onChange(event.target.value);
          }}
        />
      )}
    </Field>
  );
}
