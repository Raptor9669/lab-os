import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import { type Device, type Printer, PrinterLanguage, useAddPrinter } from '@labos/api-client/connect';
import { Button, Field, Input, Select } from '@labos/ui';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** A host name or an IPv4 address, as the server takes it (server: ManagePrinters). */
const HOST =
  /^(?=.{1,253}$)[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$/;
/** The port label printers listen on for raw jobs, unless set otherwise. */
const RAW_PORT = 9100;
const LAST_PORT = 65535;
/** The longest name a printer may have (server: Printer). */
const NAME_LENGTH = 60;

interface PrinterFormProps {
  device: Device;
  onAdded: (printer: Printer) => void;
  onCancel: () => void;
}

interface Problems {
  name?: 'nameRequired';
  host?: 'hostFormat';
  port?: 'portRange';
}

/** Adds a label printer that [device] reaches on the lab's network. One key covers the form, so a retry never adds it twice. */
export function PrinterForm({ device, onAdded, onCancel }: PrinterFormProps) {
  const { t } = useTranslation(['connect', 'common']);
  const id = useId();
  const nameInput = useRef<HTMLInputElement>(null);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const [name, setName] = useState('');
  const [language, setLanguage] = useState<PrinterLanguage>(PrinterLanguage.zpl);
  const [host, setHost] = useState('');
  const [port, setPort] = useState(String(RAW_PORT));
  const [problems, setProblems] = useState<Problems>({});
  const add = useAddPrinter({
    mutation: {
      onSuccess: onAdded,
      onError: (error) => {
        if (error instanceof ApiProblem && error.errors.some((each) => each.field === 'host')) {
          setProblems({ host: 'hostFormat' });
        }
      },
    },
  });
  const placed = add.error instanceof ApiProblem && add.error.errors.some((each) => each.field === 'host');

  useEffect(() => {
    nameInput.current?.focus();
  }, []);

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const typed = { name: name.trim(), host: host.trim(), port: Number(port) };
        const found: Problems = {
          ...(typed.name === '' ? { name: 'nameRequired' as const } : {}),
          ...(HOST.test(typed.host) ? {} : { host: 'hostFormat' as const }),
          ...(Number.isInteger(typed.port) && typed.port >= 1 && typed.port <= LAST_PORT
            ? {}
            : { port: 'portRange' as const }),
        };
        setProblems(found);
        if (Object.keys(found).length > 0) return;
        add.mutate({
          deviceId: device.id,
          data: { ...typed, language },
          headers: { 'Idempotency-Key': idempotencyKey },
        });
      }}
    >
      <h3 id={`${id}-title`} className="font-medium">
        {t('printers.form.title', { device: device.name })}
      </h3>
      {add.error === null || placed ? null : <ProblemAlert problem={add.error} />}
      <Field
        id={`${id}-name`}
        label={t('printers.form.name')}
        hint={t('printers.form.nameHint')}
        error={problems.name === undefined ? undefined : t(`validation.${problems.name}`)}
        required
      >
        {(control) => (
          <Input
            {...control}
            ref={nameInput}
            className="max-w-md"
            autoComplete="off"
            maxLength={NAME_LENGTH}
            value={name}
            onChange={(event) => {
              setName(event.target.value);
            }}
          />
        )}
      </Field>
      <Field id={`${id}-language`} label={t('printers.form.language')} hint={t('printers.form.languageHint')} required>
        {(control) => (
          <Select
            {...control}
            className="max-w-48"
            value={language}
            onChange={(event) => {
              setLanguage(event.target.value as PrinterLanguage);
            }}
          >
            {Object.values(PrinterLanguage).map((each) => (
              <option key={each} value={each}>
                {t(`printers.languages.${each}`)}
              </option>
            ))}
          </Select>
        )}
      </Field>
      <div className="flex flex-wrap gap-4">
        <Field
          id={`${id}-host`}
          label={t('printers.form.host')}
          hint={t('printers.form.hostHint')}
          error={problems.host === undefined ? undefined : t(`validation.${problems.host}`)}
          className="min-w-64 flex-1"
          required
        >
          {(control) => (
            <Input
              {...control}
              autoComplete="off"
              spellCheck={false}
              value={host}
              onChange={(event) => {
                setHost(event.target.value);
              }}
            />
          )}
        </Field>
        <Field
          id={`${id}-port`}
          label={t('printers.form.port')}
          hint={t('printers.form.portHint')}
          error={problems.port === undefined ? undefined : t(`validation.${problems.port}`)}
          className="w-32"
          required
        >
          {(control) => (
            <Input
              {...control}
              inputMode="numeric"
              autoComplete="off"
              value={port}
              onChange={(event) => {
                setPort(event.target.value);
              }}
            />
          )}
        </Field>
      </div>
      <div className="flex gap-3">
        <Button type="submit" disabled={add.isPending}>
          {add.isPending ? t('printers.form.submitting') : t('printers.form.submit')}
        </Button>
        <Button variant="secondary" disabled={add.isPending} onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}
