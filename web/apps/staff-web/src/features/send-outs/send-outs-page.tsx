import { type ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  getGetSendOutReportUrl,
  getListSendOutsQueryKey,
  getVisit,
  type SendOut,
  type SendOutStatus,
  type Visit,
  useListReferenceLabs,
  useListSendOuts,
  useReceiveSendOut,
  useReturnSendOut,
  useSendOut,
} from '@labos/api-client/orders';
import { useOutcome } from '@labos/api-client/outcomes';
import { listSpecimens, type Specimen } from '@labos/api-client/specimen';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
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
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { type FileRefusal, PRESCRIPTION_ACCEPT, refusalOf, serverRefusal } from '../prescriptions/prescription-file';
import { VISITS_FEATURE } from '../visits/permissions';
import { SendOutPermissions } from './permissions';

/** A sample ID as a scanner or a person types it: 10 digits; the server checks the last one. */
const SAMPLE_ID = /^[0-9]{10}$/;

export function SendOutsPage() {
  const { t } = useTranslation('orders');
  useDocumentTitle(t('sendOuts.title'));
  return (
    <ScreenAccess feature={VISITS_FEATURE} permission={SendOutPermissions.manage}>
      <div className="flex max-w-5xl flex-col gap-6">
        <SendTestsOut />
        <OutstandingSendOuts />
        <ReceivedSendOuts />
        <ReturnedSendOuts />
      </div>
    </ScreenAccess>
  );
}

/** A scanned tube, with its visit, to choose the tests sent out. */
interface Found {
  sample: Specimen;
  visit: Visit;
}

/**
 * Sending out (REQ-ORDR-009, ADR-066): the bench scans the tube, usually the aliquot poured for
 * them, ticks the tests it carries that are in process, chooses the reference lab, and sends them.
 */
function SendTestsOut() {
  const { t } = useTranslation(['orders', 'common']);
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const [typed, setTyped] = useState('');
  const [invalid, setInvalid] = useState(false);
  const [notFound, setNotFound] = useState<string>();
  const [found, setFound] = useState<Found>();
  const [done, setDone] = useOutcome();

  const find = useMutation<Found | undefined, ApiProblem, string>({
    mutationFn: async (sampleId) => {
      const sample = (await listSpecimens({ sampleId })).items[0];
      if (sample === undefined) return undefined;
      return { sample, visit: await getVisit(sample.visit.id) };
    },
    onSuccess: (result, sampleId) => {
      setTyped('');
      setFound(result);
      setNotFound(result === undefined ? sampleId : undefined);
    },
  });

  // The screen is for scanning: the field is ready for the first scan as it opens.
  useEffect(() => {
    input.current?.focus();
  }, []);

  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('sendOuts.title')}</h1>
        <p className="max-w-prose text-muted-foreground">{t('sendOuts.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {notFound === undefined ? null : <Alert tone="warning">{t('sendOuts.notFound', { sampleId: notFound })}</Alert>}
        {find.error === null ? null : <ProblemAlert problem={find.error} />}
        <form
          noValidate
          className="flex flex-wrap items-end gap-3"
          onSubmit={(event) => {
            event.preventDefault();
            const sampleId = typed.trim();
            if (!SAMPLE_ID.test(sampleId)) {
              setInvalid(true);
              input.current?.focus();
              return;
            }
            setInvalid(false);
            setDone(undefined);
            setNotFound(undefined);
            find.mutate(sampleId);
          }}
        >
          <Field
            id={`${id}-sample`}
            label={t('sendOuts.scan')}
            hint={t('sendOuts.scanHint')}
            error={invalid ? t('sendOuts.scanInvalid') : undefined}
            className="w-72"
          >
            {(control) => (
              <Input
                {...control}
                ref={input}
                value={typed}
                inputMode="numeric"
                autoComplete="off"
                onChange={(event) => {
                  setTyped(event.target.value);
                }}
              />
            )}
          </Field>
          <Button type="submit" variant="secondary" disabled={find.isPending}>
            {t('sendOuts.find')}
          </Button>
        </form>
        {found === undefined ? null : (
          <SendOutForm
            key={found.sample.id}
            found={found}
            onSent={(count, lab) => {
              setFound(undefined);
              setDone(t('sendOuts.sent', { count, lab }));
              input.current?.focus();
            }}
            onCancel={() => {
              setFound(undefined);
              input.current?.focus();
            }}
          />
        )}
      </CardContent>
    </Card>
  );
}

interface SendOutFormProps {
  found: Found;
  onSent: (count: number, lab: string) => void;
  onCancel: () => void;
}

type SendOutField = 'orderItemIds' | 'referenceLabId' | 'note';

function SendOutForm({ found, onSent, onCancel }: SendOutFormProps) {
  const { t } = useTranslation(['orders', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const labs = useListReferenceLabs();
  const [key] = useState(newIdempotencyKey);
  const [chosen, setChosen] = useState<string[]>([]);
  const [missing, setMissing] = useState(false);
  const [lab, setLab] = useState('');
  const [note, setNote] = useState('');
  const items = new Map(found.visit.items.map((item) => [item.id, item]));
  const inUse = labs.data?.items ?? [];
  const labId = lab === '' ? (inUse[0]?.id ?? '') : lab;
  const send = useSendOut({
    mutation: {
      onSuccess: (sent) => {
        void queryClient.invalidateQueries({ queryKey: getListSendOutsQueryKey({ status: 'sent' }) });
        onSent(sent.items.length, sent.items[0]?.referenceLab.name ?? '');
      },
    },
  });
  // The field errors the server gives for a send-out, each with its message.
  const messages: Record<string, string> = {
    'orderItemIds.Visits': t('sendOuts.errors.orderItemIds.Visits'),
    'referenceLabId.Unknown': t('sendOuts.errors.referenceLabId.Unknown'),
    'note.Size': t('sendOuts.errors.note.Size'),
  };
  const fieldError = (field: SendOutField): string | undefined => {
    const code = send.error?.errorFor(field);
    return code === undefined ? undefined : (messages[`${field}.${code}`] ?? t('common:errors.fallback'));
  };
  const placed = send.error !== null && send.error.errors.length > 0;

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        if (chosen.length === 0) {
          setMissing(true);
          return;
        }
        const kept = note.trim();
        send.mutate({
          data: { orderItemIds: chosen, referenceLabId: labId, ...(kept === '' ? {} : { note: kept }) },
          headers: { 'Idempotency-Key': key },
        });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('sendOuts.form.title', {
          sampleId: found.sample.sampleId,
          visit: found.visit.number,
          patient: found.sample.patient.fullName,
        })}
      </h2>
      {send.error === null || placed ? null : <ProblemAlert problem={send.error} />}
      <fieldset className="flex flex-col gap-2" aria-describedby={missing ? `${id}-missing` : undefined}>
        <legend className="mb-1 font-medium">{t('sendOuts.form.tests')}</legend>
        {found.sample.tests.map((test) => {
          const item = items.get(test.orderItemId);
          const ready = item?.status === 'in_process';
          return (
            <label key={test.orderItemId} className="flex items-center gap-2">
              <input
                type="checkbox"
                className="size-5 shrink-0 accent-primary"
                disabled={!ready}
                checked={chosen.includes(test.orderItemId)}
                onChange={(event) => {
                  setMissing(false);
                  const ticked = event.target.checked;
                  setChosen((list) =>
                    ticked ? [...list, test.orderItemId] : list.filter((each) => each !== test.orderItemId),
                  );
                }}
              />
              <span>
                {test.name}
                {ready || item === undefined ? null : (
                  <span className="text-muted-foreground">
                    {' '}
                    ·{' '}
                    {item.sentOutTo === undefined
                      ? t(`itemStatus.${item.status}`)
                      : t('sendOuts.form.sentTo', { lab: item.sentOutTo })}
                  </span>
                )}
              </span>
            </label>
          );
        })}
        {missing || fieldError('orderItemIds') !== undefined ? (
          <p id={`${id}-missing`} className="text-sm text-danger">
            {fieldError('orderItemIds') ?? t('sendOuts.form.testsRequired')}
          </p>
        ) : null}
      </fieldset>
      {labs.isError ? (
        <ProblemAlert problem={labs.error} onRetry={() => void labs.refetch()} />
      ) : labs.isPending ? (
        <p className="text-muted-foreground">{t('common:status.loading')}</p>
      ) : inUse.length === 0 ? (
        <Alert tone="info">{t('sendOuts.form.noReferenceLabs')}</Alert>
      ) : (
        <div className="flex flex-wrap gap-4">
          <Field
            id={`${id}-lab`}
            label={t('sendOuts.form.referenceLab')}
            error={fieldError('referenceLabId')}
            className="w-80"
          >
            {(control) => (
              <Select
                {...control}
                value={labId}
                onChange={(event) => {
                  setLab(event.target.value);
                }}
              >
                {inUse.map((each) => (
                  <option key={each.id} value={each.id}>
                    {each.city === undefined
                      ? each.name
                      : t('sendOuts.form.labChoice', { name: each.name, city: each.city })}
                  </option>
                ))}
              </Select>
            )}
          </Field>
          <Field
            id={`${id}-note`}
            label={t('sendOuts.form.note')}
            hint={t('sendOuts.form.noteHint')}
            error={fieldError('note')}
            className="w-96"
          >
            {(control) => (
              <Input
                {...control}
                value={note}
                maxLength={200}
                onChange={(event) => {
                  setNote(event.target.value);
                }}
              />
            )}
          </Field>
        </div>
      )}
      <div className="flex gap-2">
        <Button type="submit" disabled={send.isPending || inUse.length === 0}>
          {send.isPending ? t('sendOuts.form.submitting') : t('sendOuts.form.submit')}
        </Button>
        <Button variant="secondary" disabled={send.isPending} onClick={onCancel}>
          {t('sendOuts.form.cancel')}
        </Button>
      </div>
    </form>
  );
}

/** The tests still out at reference labs, the oldest dispatch first, each with the forms to record its report or that it wasn't done. */
function OutstandingSendOuts() {
  const { t } = useTranslation(['orders', 'common']);
  const id = useId();
  const clock = useLabClock();
  const list = useListSendOuts({ status: 'sent' });
  const [open, setOpen] = useState<{ id: string; form: 'report' | 'return' }>();
  const [done, setDone] = useOutcome();
  const close = (message?: string) => {
    setOpen(undefined);
    setDone(message);
  };
  return (
    <Card aria-labelledby={`${id}-title`}>
      <CardHeader className="flex flex-col gap-2">
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('sendOuts.outstanding.title')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        <MoreRows more={list.data?.more} />
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : list.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('sendOuts.outstanding.empty')}</p>
        ) : (
          <Table>
            <SendOutHead status="sent" />
            <TableBody>
              {list.data.items.map((sendOut) => (
                <SendOutRow key={sendOut.id} sendOut={sendOut} when={formatDateTime(sendOut.dispatchedAt, clock)}>
                  {open?.id === sendOut.id ? null : (
                    <div className="flex flex-wrap justify-end gap-2">
                      <Button
                        size="sm"
                        variant="secondary"
                        aria-label={t('sendOuts.outstanding.recordLabel', {
                          test: sendOut.testName,
                          visit: sendOut.visit.number,
                        })}
                        onClick={() => {
                          setDone(undefined);
                          setOpen({ id: sendOut.id, form: 'report' });
                        }}
                      >
                        {t('sendOuts.outstanding.record')}
                      </Button>
                      <Button
                        size="sm"
                        variant="secondary"
                        aria-label={t('sendOuts.outstanding.notDoneLabel', {
                          test: sendOut.testName,
                          visit: sendOut.visit.number,
                        })}
                        onClick={() => {
                          setDone(undefined);
                          setOpen({ id: sendOut.id, form: 'return' });
                        }}
                      >
                        {t('sendOuts.outstanding.notDone')}
                      </Button>
                    </div>
                  )}
                </SendOutRow>
              ))}
            </TableBody>
          </Table>
        )}
        {list.data?.items.map((sendOut) =>
          open?.id !== sendOut.id ? null : open.form === 'report' ? (
            <ReceiveReport
              key={sendOut.id}
              sendOut={sendOut}
              onReceived={() => {
                close(t('sendOuts.receive.received', { test: sendOut.testName, visit: sendOut.visit.number }));
              }}
              onCancel={() => {
                close();
              }}
            />
          ) : (
            <ReturnTest
              key={sendOut.id}
              sendOut={sendOut}
              onReturned={() => {
                close(t('sendOuts.return.done', { test: sendOut.testName, visit: sendOut.visit.number }));
              }}
              onCancel={() => {
                close();
              }}
            />
          ),
        )}
      </CardContent>
    </Card>
  );
}

interface ReceiveReportProps {
  sendOut: SendOut;
  onReceived: () => void;
  onCancel: () => void;
}

/** Records the reference lab's report: a JPEG, PNG or PDF, kept unchanged as long as ours, and its report number. */
function ReceiveReport({ sendOut, onReceived, onCancel }: ReceiveReportProps) {
  const { t } = useTranslation(['orders', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [file, setFile] = useState<File>();
  const [refusal, setRefusal] = useState<FileRefusal>();
  const [reference, setReference] = useState('');
  const receive = useReceiveSendOut({
    mutation: {
      onSuccess: () => {
        void queryClient.invalidateQueries({ queryKey: getListSendOutsQueryKey({ status: 'sent' }) });
        void queryClient.invalidateQueries({ queryKey: getListSendOutsQueryKey({ status: 'received' }) });
        onReceived();
      },
      onError: (problem) => {
        setRefusal(serverRefusal(problem, REPORT_INVALID));
      },
    },
  });
  const referenceTooLong = receive.error?.errorFor('reference') === 'Size';
  const shown =
    receive.error !== null && serverRefusal(receive.error, REPORT_INVALID) === undefined && !referenceTooLong
      ? receive.error
      : undefined;

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        if (file === undefined) {
          setRefusal('Empty');
          return;
        }
        const refused = refusalOf(file);
        setRefusal(refused);
        if (refused !== undefined) return;
        const kept = reference.trim();
        receive.mutate({ sendOutId: sendOut.id, data: { file, ...(kept === '' ? {} : { reference: kept }) } });
      }}
    >
      <h3 id={`${id}-title`} className="font-medium">
        {t('sendOuts.receive.title', {
          test: sendOut.testName,
          visit: sendOut.visit.number,
          lab: sendOut.referenceLab.name,
        })}
      </h3>
      {shown === undefined ? null : <ProblemAlert problem={shown} />}
      <div className="flex flex-wrap gap-4">
        <Field
          id={`${id}-file`}
          label={t('sendOuts.receive.file')}
          hint={t('sendOuts.receive.fileHint')}
          error={refusal === undefined ? undefined : t(`sendOuts.receive.refused.${refusal}`)}
          required
          className="w-96"
        >
          {(control) => (
            <Input
              {...control}
              type="file"
              accept={PRESCRIPTION_ACCEPT}
              disabled={receive.isPending}
              onChange={(event) => {
                setRefusal(undefined);
                setFile(event.target.files?.[0]);
              }}
            />
          )}
        </Field>
        <Field
          id={`${id}-reference`}
          label={t('sendOuts.receive.reference')}
          error={referenceTooLong ? t('sendOuts.receive.referenceSize') : undefined}
          className="w-56"
        >
          {(control) => (
            <Input
              {...control}
              value={reference}
              maxLength={40}
              onChange={(event) => {
                setReference(event.target.value);
              }}
            />
          )}
        </Field>
      </div>
      <div className="flex gap-2">
        <Button type="submit" disabled={receive.isPending}>
          {receive.isPending ? t('sendOuts.receive.submitting') : t('sendOuts.receive.submit')}
        </Button>
        <Button variant="secondary" disabled={receive.isPending} onClick={onCancel}>
          {t('sendOuts.receive.cancel')}
        </Button>
      </div>
    </form>
  );
}

interface ReturnTestProps {
  sendOut: SendOut;
  onReturned: () => void;
  onCancel: () => void;
}

/** Records why the reference lab didn't do the test, which is then in process again (REQ-ORDR-024, ADR-143). */
function ReturnTest({ sendOut, onReturned, onCancel }: ReturnTestProps) {
  const { t } = useTranslation('orders');
  const id = useId();
  const queryClient = useQueryClient();
  const [reason, setReason] = useState('');
  const [invalid, setInvalid] = useState(false);
  const giveBack = useReturnSendOut({
    mutation: {
      onSuccess: () => {
        void queryClient.invalidateQueries({ queryKey: getListSendOutsQueryKey({ status: 'sent' }) });
        void queryClient.invalidateQueries({ queryKey: getListSendOutsQueryKey({ status: 'returned' }) });
        onReturned();
      },
    },
  });
  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 rounded-lg border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const kept = reason.trim();
        setInvalid(kept.length < MIN_REASON);
        if (kept.length >= MIN_REASON) giveBack.mutate({ sendOutId: sendOut.id, data: { reason: kept } });
      }}
    >
      <h3 id={`${id}-title`} className="font-medium">
        {t('sendOuts.return.title', {
          test: sendOut.testName,
          visit: sendOut.visit.number,
          lab: sendOut.referenceLab.name,
        })}
      </h3>
      <p className="max-w-prose text-muted-foreground">{t('sendOuts.return.intro')}</p>
      {giveBack.error === null ? null : <ProblemAlert problem={giveBack.error} />}
      <Field
        id={`${id}-reason`}
        label={t('sendOuts.return.reason')}
        hint={t('sendOuts.return.reasonHint')}
        error={invalid ? t('sendOuts.return.reasonSize') : undefined}
        required
        className="max-w-xl"
      >
        {(control) => (
          <Input
            {...control}
            value={reason}
            maxLength={200}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-2">
        <Button type="submit" disabled={giveBack.isPending}>
          {giveBack.isPending ? t('sendOuts.return.submitting') : t('sendOuts.return.submit')}
        </Button>
        <Button variant="secondary" disabled={giveBack.isPending} onClick={onCancel}>
          {t('sendOuts.return.cancel')}
        </Button>
      </div>
    </form>
  );
}

/** The tests that came back undone, the latest first, each with why. */
function ReturnedSendOuts() {
  const { t } = useTranslation(['orders', 'common']);
  const id = useId();
  const clock = useLabClock();
  const list = useListSendOuts({ status: 'returned' });
  return (
    <Card aria-labelledby={`${id}-title`}>
      <CardHeader>
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('sendOuts.returned.title')}
        </h2>
      </CardHeader>
      <CardContent>
        <MoreRows more={list.data?.more} />
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : list.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('sendOuts.returned.empty')}</p>
        ) : (
          <Table>
            <SendOutHead status="returned" />
            <TableBody>
              {list.data.items.map((sendOut) => (
                <SendOutRow
                  key={sendOut.id}
                  sendOut={sendOut}
                  when={sendOut.returned === undefined ? '' : formatDateTime(sendOut.returned.at, clock)}
                />
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}

/** The reports received, the latest first, each opened in a tab of its own. */
function ReceivedSendOuts() {
  const { t } = useTranslation(['orders', 'common']);
  const id = useId();
  const clock = useLabClock();
  const list = useListSendOuts({ status: 'received' });
  return (
    <Card aria-labelledby={`${id}-title`}>
      <CardHeader className="flex flex-col gap-2">
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('sendOuts.received.title')}
        </h2>
        <p className="max-w-prose text-muted-foreground">{t('sendOuts.received.intro')}</p>
      </CardHeader>
      <CardContent>
        <MoreRows more={list.data?.more} />
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : list.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('sendOuts.received.empty')}</p>
        ) : (
          <Table>
            <SendOutHead status="received" />
            <TableBody>
              {list.data.items.map((sendOut) => (
                <SendOutRow
                  key={sendOut.id}
                  sendOut={sendOut}
                  when={sendOut.received === undefined ? '' : formatDateTime(sendOut.received.at, clock)}
                >
                  <a
                    href={getGetSendOutReportUrl(sendOut.id)}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="text-sm text-primary underline-offset-4 hover:underline"
                  >
                    {t('sendOuts.received.open', { test: sendOut.testName, visit: sendOut.visit.number })}
                  </a>
                </SendOutRow>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}

function SendOutHead({ status }: { status: SendOutStatus }) {
  const { t } = useTranslation('orders');
  const when = { sent: 'dispatched', received: 'received', returned: 'returned' } as const;
  const detail = { sent: 'note', received: 'reference', returned: 'reason' } as const;
  return (
    <TableHead>
      <tr>
        <TableHeader>{t('sendOuts.columns.visit')}</TableHeader>
        <TableHeader>{t('sendOuts.columns.test')}</TableHeader>
        <TableHeader>{t('sendOuts.columns.referenceLab')}</TableHeader>
        <TableHeader>{t(`sendOuts.columns.${when[status]}`)}</TableHeader>
        <TableHeader>{t(`sendOuts.columns.${detail[status]}`)}</TableHeader>
        <TableHeader>
          <span className="sr-only">{t('sendOuts.columns.actions')}</span>
        </TableHeader>
      </tr>
    </TableHead>
  );
}

interface SendOutRowProps {
  sendOut: SendOut;
  when: string;
  children?: React.ReactNode;
}

function SendOutRow({ sendOut, when, children }: SendOutRowProps) {
  const detail = {
    sent: sendOut.note,
    received: sendOut.received?.reference,
    returned: sendOut.returned?.reason,
  }[sendOut.status];
  return (
    <TableRow>
      <TableCell>
        <span className="font-medium">{sendOut.visit.number}</span>{' '}
        <span className="block text-sm text-muted-foreground">{sendOut.visit.patientName}</span>
      </TableCell>
      <TableCell>{sendOut.testName}</TableCell>
      <TableCell>{sendOut.referenceLab.name}</TableCell>
      <TableCell className="tabular-nums">{when}</TableCell>
      <TableCell>{detail ?? '—'}</TableCell>
      <TableCell>
        <div className="flex justify-end">{children}</div>
      </TableCell>
    </TableRow>
  );
}

const REPORT_INVALID = 'ORDERS_SEND_OUT_REPORT_INVALID';
const MIN_REASON = 3;
