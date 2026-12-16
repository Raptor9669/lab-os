import { type ApiProblem, newIdempotencyKey } from '@labos/api-client';
import { useListDevices } from '@labos/api-client/connect';
import {
  type Analyzer,
  type AnalyzerSettings,
  Dialect,
  LinkMode,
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
/** The longest name, make and model the server takes (server: AnalyzerSettings). */
const TEXT_LENGTH = 80;
const LAST_PORT = 65535;

type Text = 'name' | 'make' | 'model';
type Problems = Partial<Record<Text | 'deviceId' | 'host' | 'port', true>>;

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
  const [port, setPort] = useState(analyzer === undefined ? '' : String(analyzer.link.port));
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
          link: { mode, host: host.trim(), port: Number(port) },
          dialect: Dialect['lis02-a2'],
        };
        const found: Problems = {
          ...(settings.name === '' ? { name: true } : {}),
          ...(settings.make === '' ? { make: true } : {}),
          ...(settings.model === '' ? { model: true } : {}),
          ...(settings.deviceId === '' ? { deviceId: true } : {}),
          ...(HOST.test(settings.link.host) ? {} : { host: true }),
          ...(Number.isInteger(settings.link.port) && settings.link.port >= 1 && settings.link.port <= LAST_PORT
            ? {}
            : { port: true }),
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
      />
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
      </div>
      <p className="text-sm text-muted-foreground">{t('analyzers.form.dialect')}</p>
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
