import { newIdempotencyKey } from '@labos/api-client';
import { useOutcome } from '@labos/api-client/outcomes';
import { useListSites } from '@labos/api-client/platform';
import {
  getGetRetentionQueryKey,
  getListRacksQueryKey,
  type Rack,
  RackTemperature,
  type Retention,
  type Tube,
  useCreateRack,
  useGetRetention,
  useListRacks,
  useRetireRack,
  useSetRetention,
} from '@labos/api-client/specimen';
import { formatNumber } from '@labos/i18n';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
  ChoiceGroup,
  Field,
  Input,
  Select,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { SAMPLES_FEATURE, SamplePermissions } from './permissions';
import { RackGrid } from './rack-grid';

const TEMPERATURES = Object.values(RackTemperature);
/** A day count as typed: digits only; the server checks the range. */
const DAYS = /^[0-9]{1,4}$/;

export function RacksPage() {
  const { t } = useTranslation('specimen');
  const canManage = useCan(SamplePermissions.manageRacks);
  useDocumentTitle(t('racks.title'));
  return (
    <ScreenAccess feature={SAMPLES_FEATURE} permission={SamplePermissions.view}>
      <div className="flex max-w-5xl flex-col gap-6">
        <Racks canManage={canManage} />
        {canManage ? <AddRack /> : null}
        <RetentionSettings canManage={canManage} />
      </div>
    </ScreenAccess>
  );
}

/** The racks in use at the staff member's sites (REQ-SPEC-009, ADR-064), each opened to show its positions. */
function Racks({ canManage }: { canManage: boolean }) {
  const { t } = useTranslation(['specimen', 'common']);
  const queryClient = useQueryClient();
  const racks = useListRacks();
  const [open, setOpen] = useState<string>();
  const [done, setDone] = useOutcome();
  const retire = useRetireRack({
    mutation: {
      onSuccess: (retired) => {
        void queryClient.invalidateQueries({ queryKey: getListRacksQueryKey() });
        if (open === retired.id) setOpen(undefined);
        setDone(t('racks.retired', { name: retired.name }));
      },
    },
  });
  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('racks.title')}</h1>
        <p className="max-w-prose text-muted-foreground">{t('racks.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {retire.error === null ? null : <ProblemAlert problem={retire.error} />}
        {racks.isError ? (
          <ProblemAlert problem={racks.error} onRetry={() => void racks.refetch()} />
        ) : racks.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : racks.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('racks.empty')}</p>
        ) : (
          <RackTable
            racks={racks.data.items}
            onOpen={(rack) => {
              setOpen(rack.id);
            }}
            onRetire={
              canManage
                ? (rack) => {
                    setDone(undefined);
                    retire.mutate({ rackId: rack.id });
                  }
                : undefined
            }
            busy={retire.isPending}
          />
        )}
        {open === undefined ? null : <RackGrid rackId={open} />}
      </CardContent>
    </Card>
  );
}

interface RackTableProps {
  racks: Rack[];
  onOpen: (rack: Rack) => void;
  /** Retires an empty rack; absent for staff who don't manage racks. */
  onRetire: ((rack: Rack) => void) | undefined;
  busy: boolean;
}

function RackTable({ racks, onOpen, onRetire, busy }: RackTableProps) {
  const { t } = useTranslation('specimen');
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('racks.columns.name')}</TableHeader>
          <TableHeader>{t('racks.columns.site')}</TableHeader>
          <TableHeader>{t('racks.columns.positions')}</TableHeader>
          <TableHeader>{t('racks.columns.temperature')}</TableHeader>
          <TableHeader>{t('racks.columns.occupied')}</TableHeader>
          <TableHeader>
            <span className="sr-only">{t('racks.columns.actions')}</span>
          </TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {racks.map((rack) => (
          <TableRow key={rack.id}>
            <TableCell>{rack.name}</TableCell>
            <TableCell>{rack.siteName}</TableCell>
            <TableCell className="tabular-nums">
              {t('racks.size', { rows: rack.rows, columns: rack.columns })}
            </TableCell>
            <TableCell>{t(`temperatures.${rack.temperature}`)}</TableCell>
            <TableCell className="tabular-nums">
              {t('racks.occupied', {
                occupied: formatNumber(rack.occupied),
                size: formatNumber(rack.rows * rack.columns),
              })}
            </TableCell>
            <TableCell>
              <div className="flex justify-end gap-2">
                <Button
                  size="sm"
                  variant="secondary"
                  aria-label={t('racks.openLabel', { name: rack.name })}
                  onClick={() => {
                    onOpen(rack);
                  }}
                >
                  {t('racks.open')}
                </Button>
                {onRetire === undefined || rack.occupied > 0 ? null : (
                  <Button
                    size="sm"
                    variant="ghost"
                    disabled={busy}
                    aria-label={t('racks.retireLabel', { name: rack.name })}
                    onClick={() => {
                      onRetire(rack);
                    }}
                  >
                    {t('racks.retire')}
                  </Button>
                )}
              </div>
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

type RackField = 'siteId' | 'name' | 'rows' | 'columns';

/** The lab admin's form for a site's new rack. Each rack has its own idempotency key, so a retry never adds it twice. */
function AddRack() {
  const { t } = useTranslation(['specimen', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const sites = useListSites();
  const open = sites.data?.items.filter((site) => site.status === 'active') ?? [];
  const [key, setKey] = useState(newIdempotencyKey);
  const [site, setSite] = useState('');
  const [name, setName] = useState('');
  const [rows, setRows] = useState('10');
  const [columns, setColumns] = useState('10');
  const [temperature, setTemperature] = useState<RackTemperature>('fridge');
  const [done, setDone] = useOutcome();
  const siteId = site === '' ? (open[0]?.id ?? '') : site;
  const create = useCreateRack({
    mutation: {
      onSuccess: (rack) => {
        void queryClient.invalidateQueries({ queryKey: getListRacksQueryKey() });
        setKey(newIdempotencyKey());
        setName('');
        setDone(t('racks.add.added', { name: rack.name }));
      },
    },
  });
  // The field errors the server gives for a new rack, each with its message.
  const messages: Record<string, string> = {
    'siteId.Unknown': t('racks.errors.siteId.Unknown'),
    'name.Required': t('racks.errors.name.Required'),
    'name.Size': t('racks.errors.name.Size'),
    'name.Taken': t('racks.errors.name.Taken'),
    'rows.Range': t('racks.errors.rows.Range'),
    'columns.Range': t('racks.errors.columns.Range'),
  };
  const fieldError = (field: RackField): string | undefined => {
    const code = create.error?.errorFor(field);
    return code === undefined ? undefined : (messages[`${field}.${code}`] ?? t('common:errors.fallback'));
  };
  const placed = create.error !== null && create.error.errors.length > 0;

  return (
    <Card aria-labelledby={`${id}-title`}>
      <CardHeader>
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('racks.add.title')}
        </h2>
      </CardHeader>
      <CardContent>
        <form
          noValidate
          className="flex flex-col gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            setDone(undefined);
            create.mutate({
              data: { siteId, name, rows: Number(rows), columns: Number(columns), temperature },
              headers: { 'Idempotency-Key': key },
            });
          }}
        >
          {done === undefined ? null : <Alert tone="success">{done}</Alert>}
          {create.error === null || placed ? null : <ProblemAlert problem={create.error} />}
          <div className="flex flex-wrap gap-4">
            {open.length > 1 ? (
              <Field id={`${id}-site`} label={t('racks.add.site')} error={fieldError('siteId')} className="w-64">
                {(control) => (
                  <Select
                    {...control}
                    value={siteId}
                    onChange={(event) => {
                      setSite(event.target.value);
                    }}
                  >
                    {open.map((each) => (
                      <option key={each.id} value={each.id}>
                        {each.name}
                      </option>
                    ))}
                  </Select>
                )}
              </Field>
            ) : null}
            <Field
              id={`${id}-name`}
              label={t('racks.add.name')}
              hint={t('racks.add.nameHint')}
              error={fieldError('name')}
              required
              className="w-72"
            >
              {(control) => (
                <Input
                  {...control}
                  value={name}
                  maxLength={40}
                  onChange={(event) => {
                    setName(event.target.value);
                  }}
                />
              )}
            </Field>
            <Field
              id={`${id}-rows`}
              label={t('racks.add.rows')}
              hint={t('racks.add.rowsHint')}
              error={fieldError('rows')}
            >
              {(control) => (
                <Input
                  {...control}
                  value={rows}
                  inputMode="numeric"
                  className="max-w-24"
                  onChange={(event) => {
                    setRows(event.target.value);
                  }}
                />
              )}
            </Field>
            <Field
              id={`${id}-columns`}
              label={t('racks.add.columns')}
              hint={t('racks.add.columnsHint')}
              error={fieldError('columns')}
            >
              {(control) => (
                <Input
                  {...control}
                  value={columns}
                  inputMode="numeric"
                  className="max-w-24"
                  onChange={(event) => {
                    setColumns(event.target.value);
                  }}
                />
              )}
            </Field>
          </div>
          <ChoiceGroup<RackTemperature>
            name={`${id}-temperature`}
            legend={t('racks.add.temperature')}
            choices={TEMPERATURES.map((value) => ({ value, label: t(`temperatures.${value}`) }))}
            value={temperature}
            onChange={setTemperature}
          />
          <Button type="submit" className="w-fit" disabled={create.isPending || siteId === ''}>
            {create.isPending ? t('racks.add.submitting') : t('racks.add.submit')}
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}

/** How many days each tube type is kept before it is due for disposal (REQ-SPEC-011); the lab admin sets them. */
function RetentionSettings({ canManage }: { canManage: boolean }) {
  const { t } = useTranslation(['specimen', 'common']);
  const id = useId();
  const retention = useGetRetention();
  return (
    <Card aria-labelledby={`${id}-title`}>
      <CardHeader className="flex flex-col gap-2">
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('retention.title')}
        </h2>
        <p className="max-w-prose text-muted-foreground">{t('retention.intro')}</p>
      </CardHeader>
      <CardContent>
        {retention.isError ? (
          <ProblemAlert problem={retention.error} onRetry={() => void retention.refetch()} />
        ) : retention.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : canManage ? (
          <RetentionForm retention={retention.data} />
        ) : (
          <RetentionTable retention={retention.data} />
        )}
      </CardContent>
    </Card>
  );
}

function RetentionTable({ retention }: { retention: Retention }) {
  const { t } = useTranslation('specimen');
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('retention.columns.tube')}</TableHeader>
          <TableHeader>{t('retention.columns.days')}</TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {retention.items.map((item) => (
          <TableRow key={item.tube}>
            <TableCell>{t(`tubes.${item.tube}`)}</TableCell>
            <TableCell>
              {item.days === undefined ? t('retention.untilDisposed') : t('retention.kept', { count: item.days })}
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

function RetentionForm({ retention }: { retention: Retention }) {
  const { t } = useTranslation('specimen');
  const id = useId();
  const queryClient = useQueryClient();
  const [typed, setTyped] = useState<Partial<Record<Tube, string>>>(() =>
    Object.fromEntries(retention.items.map((item) => [item.tube, item.days === undefined ? '' : String(item.days)])),
  );
  const [invalid, setInvalid] = useState<Tube[]>([]);
  const [saved, setSaved] = useState(false);
  const save = useSetRetention({
    mutation: {
      onSuccess: (set) => {
        queryClient.setQueryData(getGetRetentionQueryKey(), set);
        setSaved(true);
      },
    },
  });
  return (
    <form
      noValidate
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        setSaved(false);
        const wrong = retention.items
          .map((item) => item.tube)
          .filter((tube) => {
            const value = (typed[tube] ?? '').trim();
            return value !== '' && (!DAYS.test(value) || Number(value) < 1 || Number(value) > 3650);
          });
        setInvalid(wrong);
        if (wrong.length > 0) return;
        save.mutate({
          data: {
            items: retention.items.map((item) => {
              const value = (typed[item.tube] ?? '').trim();
              return value === '' ? { tube: item.tube } : { tube: item.tube, days: Number(value) };
            }),
          },
        });
      }}
    >
      {saved ? <Alert tone="success">{t('retention.saved')}</Alert> : null}
      {save.error === null ? null : <ProblemAlert problem={save.error} />}
      <div className="grid gap-4 sm:grid-cols-2">
        {retention.items.map((item) => (
          <Field
            key={item.tube}
            id={`${id}-${item.tube}`}
            label={`${t(`tubes.${item.tube}`)}: ${t('retention.days')}`}
            error={invalid.includes(item.tube) ? t('retention.invalid') : undefined}
          >
            {(control) => (
              <Input
                {...control}
                value={typed[item.tube] ?? ''}
                inputMode="numeric"
                maxLength={4}
                className="max-w-24"
                onChange={(event) => {
                  setTyped((current) => ({ ...current, [item.tube]: event.target.value }));
                }}
              />
            )}
          </Field>
        ))}
      </div>
      <Button type="submit" className="w-fit" disabled={save.isPending}>
        {save.isPending ? t('retention.submitting') : t('retention.submit')}
      </Button>
    </form>
  );
}
