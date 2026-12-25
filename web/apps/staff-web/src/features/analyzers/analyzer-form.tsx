import { type ApiProblem, newIdempotencyKey } from '@labos/api-client';
import { useListDevices } from '@labos/api-client/connect';
import {
  type Analyzer,
  type AnalyzerSettings,
  Dialect,
  LinkMode,
  SerialFlowControl,
  SerialParity,
  type SerialSettings,
  useAddAnalyzer,
  useChangeAnalyzer,
} from '@labos/api-client/instruments';
import { Button, ChoiceGroup, Field, Input, Select } from '@labos/ui';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** A host name or an IPv4 address, as the server takes it (server: AnalyzerSettings). */
const HOST =
  /^(?=.{1,253}$)[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$/;
/** Numbers and dots alone are an address, never a name, so each of its four parts is at most 255. */
const NUMERIC = /^[\d.]+$/;
const IPV4 = /^((25[0-5]|2[0-4]\d|1?\d?\d)(\.(?!$)|$)){4}$/;
/** The longest name, make and model the server takes (server: AnalyzerSettings). */
const TEXT_LENGTH = 80;
const LAST_PORT = 65535;
/** A serial port as the PC names it (server: AnalyzerSettings). */
const SERIAL_PORT =
  /^(COM[1-9]\d{0,2}|\/dev\/(tty|cu\.)[A-Za-z0-9._-]{1,80}|\/dev\/serial\/by-id\/[A-Za-z0-9._:-]{1,200})$/i;
const BAUD_RATES = [300, 600, 1200, 2400, 4800, 9600, 19200, 38400, 57600, 115200];
/** What most analyzers' serial ports are set to when they are delivered; the lab checks its own. */
const USUAL_LINE: SerialSettings = {
  port: '',
  baudRate: 9600,
  dataBits: 8,
  parity: SerialParity.none,
  stopBits: 1,
  flowControl: SerialFlowControl.none,
};

type Text = 'name' | 'make' | 'model';
type Problems = Partial<Record<Text | 'deviceId' | 'mode' | 'host' | 'port' | 'ordersPort' | 'serialPort', true>>;

function isHost(text: string): boolean {
  return HOST.test(text) && (!NUMERIC.test(text) || IPV4.test(text));
}

function isPort(text: string): boolean {
  const port = Number(text);
  return Number.isInteger(port) && port >= 1 && port <= LAST_PORT;
}

interface AnalyzerFormProps {
  /** The analyzer to change; absent to add one. */
  analyzer?: Analyzer;
  onSaved: (analyzer: Analyzer) => void;
  onCancel: () => void;
}

/**
 * The lab admin's settings of an analyzer (ADR-043): what it is, the Lab Connect PC that reaches it,
 * and how. A new analyzer starts in validation; one key covers the form, so a retry never adds it twice.
 */
export function AnalyzerForm({ analyzer, onSaved, onCancel }: AnalyzerFormProps) {
  const { t } = useTranslation(['instruments', 'common']);
  const id = useId();
  const nameInput = useRef<HTMLInputElement>(null);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const devices = useListDevices();
  const [text, setText] = useState<Record<Text, string>>({
    name: analyzer?.name ?? '',
    make: analyzer?.make ?? '',
    model: analyzer?.model ?? '',
  });
  const [deviceId, setDeviceId] = useState(analyzer?.deviceId ?? '');
  const [mode, setMode] = useState<LinkMode>(analyzer?.link.mode ?? LinkMode.connect);
  const [host, setHost] = useState(analyzer?.link.host ?? '');
  const [port, setPort] = useState(String(analyzer?.link.port ?? ''));
  const [ordersPort, setOrdersPort] = useState(String(analyzer?.link.ordersPort ?? ''));
  const [line, setLine] = useState<SerialSettings>(analyzer?.link.serial ?? USUAL_LINE);
  const [dialect, setDialect] = useState<Dialect>(analyzer?.dialect ?? Dialect['lis02-a2']);
  const [problems, setProblems] = useState<Problems>({});
  const onError = (error: ApiProblem) => {
    if (error.errors.length > 0) {
      setProblems(Object.fromEntries(error.errors.map((each) => [each.field, true])));
    }
  };
  const add = useAddAnalyzer({ mutation: { onSuccess: onSaved, onError } });
  const change = useChangeAnalyzer({ mutation: { onSuccess: onSaved, onError } });
  const error = analyzer === undefined ? add.error : change.error;
  const saving = add.isPending || change.isPending;
  const placed = (error?.errors.length ?? 0) > 0;
  // An analyzer of IHE's LAW profile connects to the PC, and is told its tests on a port of its own (ADR-134).
  const takesOrders = dialect === Dialect['ihe-law'];
  const choices = (devices.data?.items ?? []).filter((each) => each.status !== 'revoked');

  useEffect(() => {
    nameInput.current?.focus();
  }, []);

  const textField = (field: Text) => (
    <Field
      id={`${id}-${field}`}
      label={t(`analyzers.form.${field}`)}
      error={problems[field] === undefined ? undefined : t(`analyzers.form.problems.${field}`)}
      required
    >
      {(control) => (
        <Input
          {...control}
          ref={field === 'name' ? nameInput : undefined}
          value={text[field]}
          maxLength={TEXT_LENGTH}
          autoComplete="off"
          onChange={(event) => {
            setText((before) => ({ ...before, [field]: event.target.value }));
          }}
        />
      )}
    </Field>
  );

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex max-w-3xl flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const settings: AnalyzerSettings = {
          name: text.name.trim(),
          make: text.make.trim(),
          model: text.model.trim(),
          deviceId,
          link:
            mode === LinkMode.serial
              ? { mode, serial: { ...line, port: line.port.trim() } }
              : { mode, host: host.trim(), port: Number(port), ...(takesOrders && { ordersPort: Number(ordersPort) }) },
          dialect,
        };
        const found: Problems = {
          ...(settings.name === '' ? { name: true } : {}),
          ...(settings.make === '' ? { make: true } : {}),
          ...(settings.model === '' ? { model: true } : {}),
          ...(settings.deviceId === '' ? { deviceId: true } : {}),
          ...(mode === LinkMode.serial
            ? SERIAL_PORT.test(line.port.trim())
              ? {}
              : { serialPort: true }
            : {
                ...(isHost(host.trim()) ? {} : { host: true }),
                ...(isPort(port) ? {} : { port: true }),
                ...(takesOrders && !isPort(ordersPort) ? { ordersPort: true } : {}),
              }),
          ...(takesOrders && mode !== LinkMode.listen ? { mode: true } : {}),
        };
        setProblems(found);
        if (Object.keys(found).length > 0) return;
        if (analyzer === undefined) add.mutate({ data: settings, headers: { 'Idempotency-Key': idempotencyKey } });
        else
          change.mutate({
            analyzerId: analyzer.id,
            data: settings,
            headers: { 'If-Match': `"${String(analyzer.version)}"` },
          });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {analyzer === undefined
          ? t('analyzers.form.addTitle')
          : t('analyzers.form.changeTitle', { name: analyzer.name })}
      </h2>
      <div className="grid gap-4 sm:grid-cols-3">
        {textField('name')}
        {textField('make')}
        {textField('model')}
      </div>
      <Field
        id={`${id}-device`}
        label={t('analyzers.form.device')}
        hint={t('analyzers.form.deviceHint')}
        error={problems.deviceId === undefined ? undefined : t('analyzers.form.problems.deviceId')}
        required
      >
        {(control) => (
          <Select
            {...control}
            value={deviceId}
            className="max-w-sm"
            onChange={(event) => {
              setDeviceId(event.target.value);
            }}
          >
            <option value="">{t('analyzers.form.chooseDevice')}</option>
            {choices.map((device) => (
              <option key={device.id} value={device.id}>
                {t('analyzers.form.deviceAt', { name: device.name, site: device.site.name })}
              </option>
            ))}
          </Select>
        )}
      </Field>
      <ChoiceGroup
        name={`${id}-mode`}
        legend={t('analyzers.form.mode')}
        choices={Object.values(LinkMode).map((each) => ({ value: each, label: t(`analyzers.modes.${each}`) }))}
        value={mode}
        onChange={setMode}
        error={problems.mode === undefined ? undefined : t('analyzers.form.problems.mode')}
      />
      {mode === LinkMode.serial ? (
        <SerialFields line={line} wrongPort={problems.serialPort === true} onChange={setLine} />
      ) : (
        <div className="flex flex-wrap gap-4">
          <Field
            id={`${id}-host`}
            label={t('analyzers.form.host')}
            hint={t(`analyzers.form.hostHint.${mode}`)}
            error={problems.host === undefined ? undefined : t('analyzers.form.problems.host')}
            required
          >
            {(control) => (
              <Input
                {...control}
                value={host}
                autoComplete="off"
                spellCheck={false}
                className="max-w-64 font-mono"
                onChange={(event) => {
                  setHost(event.target.value);
                }}
              />
            )}
          </Field>
          <Field
            id={`${id}-port`}
            label={t('analyzers.form.port')}
            error={problems.port === undefined ? undefined : t('analyzers.form.problems.port')}
            required
          >
            {(control) => (
              <Input
                {...control}
                value={port}
                inputMode="numeric"
                autoComplete="off"
                className="max-w-28 font-mono tabular-nums"
                onChange={(event) => {
                  setPort(event.target.value);
                }}
              />
            )}
          </Field>
          {takesOrders ? (
            <Field
              id={`${id}-orders-port`}
              label={t('analyzers.form.ordersPort')}
              hint={t('analyzers.form.ordersPortHint')}
              error={problems.ordersPort === undefined ? undefined : t('analyzers.form.problems.port')}
              required
            >
              {(control) => (
                <Input
                  {...control}
                  value={ordersPort}
                  inputMode="numeric"
                  autoComplete="off"
                  className="max-w-28 font-mono tabular-nums"
                  onChange={(event) => {
                    setOrdersPort(event.target.value);
                  }}
                />
              )}
            </Field>
          ) : null}
        </div>
      )}
      <Field
        id={`${id}-dialect`}
        label={t('analyzers.form.dialect')}
        hint={t(`analyzers.form.dialectHint.${dialect}`)}
        required
      >
        {(control) => (
          <Select
            {...control}
            value={dialect}
            className="max-w-md"
            onChange={(event) => {
              const chosen = Object.values(Dialect).find((each) => each === event.target.value);
              if (chosen !== undefined) setDialect(chosen);
            }}
          >
            {Object.values(Dialect).map((each) => (
              <option key={each} value={each}>
                {t(`analyzers.dialects.${each}`)}
              </option>
            ))}
          </Select>
        )}
      </Field>
      {error === null || placed ? null : <ProblemAlert problem={error} />}
      <div className="flex gap-3">
        <Button type="submit" disabled={saving}>
          {saving
            ? t('analyzers.form.saving')
            : analyzer === undefined
              ? t('analyzers.form.add')
              : t('analyzers.form.save')}
        </Button>
        <Button variant="secondary" disabled={saving} onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}

interface SerialFieldsProps {
  line: SerialSettings;
  wrongPort: boolean;
  onChange: (line: SerialSettings) => void;
}

/** The PC's serial port, and its line as the analyzer's own settings have it (REQ-INST-014). */
function SerialFields({ line, wrongPort, onChange }: SerialFieldsProps) {
  const { t } = useTranslation('instruments');
  const id = useId();
  const choice = <Value extends string | number>(
    field: 'baudRate' | 'dataBits' | 'parity' | 'stopBits' | 'flowControl',
    values: readonly Value[],
    label: (value: Value) => string,
    changed: (value: Value) => SerialSettings,
  ) => (
    <Field id={`${id}-${field}`} label={t(`analyzers.form.serial.${field}`)} required>
      {(control) => (
        <Select
          {...control}
          value={line[field]}
          onChange={(event) => {
            const chosen = values.find((value) => String(value) === event.target.value);
            if (chosen !== undefined) onChange(changed(chosen));
          }}
        >
          {values.map((value) => (
            <option key={value} value={value}>
              {label(value)}
            </option>
          ))}
        </Select>
      )}
    </Field>
  );
  return (
    <fieldset className="flex flex-col gap-4">
      <legend className="sr-only">{t('analyzers.form.serial.legend')}</legend>
      <p className="text-sm text-muted-foreground">{t('analyzers.form.serial.hint')}</p>
      <div className="flex flex-wrap gap-4">
        <Field
          id={`${id}-port`}
          label={t('analyzers.form.serial.port')}
          hint={t('analyzers.form.serial.portHint')}
          error={wrongPort ? t('analyzers.form.problems.serialPort') : undefined}
          required
        >
          {(control) => (
            <Input
              {...control}
              value={line.port}
              autoComplete="off"
              spellCheck={false}
              className="max-w-64 font-mono"
              onChange={(event) => {
                onChange({ ...line, port: event.target.value });
              }}
            />
          )}
        </Field>
        {choice('baudRate', BAUD_RATES, String, (baudRate) => ({ ...line, baudRate }))}
        {choice('dataBits', [7, 8], String, (dataBits) => ({ ...line, dataBits }))}
        {choice(
          'parity',
          Object.values(SerialParity),
          (parity) => t(`analyzers.form.serial.parities.${parity}`),
          (parity) => ({ ...line, parity }),
        )}
        {choice('stopBits', [1, 2], String, (stopBits) => ({ ...line, stopBits }))}
        {choice(
          'flowControl',
          Object.values(SerialFlowControl),
          (flowControl) => t(`analyzers.form.serial.flowControls.${flowControl}`),
          (flowControl) => ({ ...line, flowControl }),
        )}
      </div>
    </fieldset>
  );
}
