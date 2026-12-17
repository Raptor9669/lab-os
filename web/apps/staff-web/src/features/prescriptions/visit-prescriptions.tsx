import { type ApiProblem, newIdempotencyKey } from '@labos/api-client';
import {
  getGetPrescriptionFileUrl,
  getListPrescriptionsQueryKey,
  type Prescription,
  type PrescriptionList,
  useAttachPrescription,
  useListPrescriptions,
} from '@labos/api-client/orders';
import { formatDateTime } from '@labos/i18n';
import { Alert, Card, CardContent, CardHeader, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { PrescriptionPermissions } from './permissions';
import {
  type FileRefusal,
  isImage,
  PRESCRIPTION_ACCEPT,
  refusalOf,
  serverRefusal,
  sizeText,
} from './prescription-file';

/**
 * The prescription behind a visit (ADR-058): each photo or PDF the desk attached, opened in a tab of
 * its own, and a file input to attach another. A file goes as soon as it is chosen, with a key of
 * its own, so a retry after a lost reply never attaches it twice.
 */
export function VisitPrescriptions({ visitId }: { visitId: string }) {
  const { t } = useTranslation(['orders', 'common']);
  const titleId = useId();
  const list = useListPrescriptions(visitId);
  const canAttach = useCan(PrescriptionPermissions.attach);

  return (
    <Card aria-labelledby={titleId} className="max-w-4xl">
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('prescriptions.title')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : (
          <>
            {list.data.items.length === 0 ? (
              <p className="text-muted-foreground">{t('prescriptions.none')}</p>
            ) : (
              <ul className="flex flex-wrap gap-4">
                {list.data.items.map((prescription, index) => (
                  <PrescriptionItem key={prescription.id} prescription={prescription} index={index + 1} />
                ))}
              </ul>
            )}
            {!canAttach ? null : list.data.items.length >= list.data.maxFiles ? (
              <p className="text-sm text-muted-foreground">{t('prescriptions.full', { max: list.data.maxFiles })}</p>
            ) : (
              <AttachPrescription visitId={visitId} />
            )}
          </>
        )}
      </CardContent>
    </Card>
  );
}

function PrescriptionItem({ prescription, index }: { prescription: Prescription; index: number }) {
  const { t, i18n } = useTranslation('orders');
  const clock = useLabClock();
  const url = getGetPrescriptionFileUrl(prescription.visitId, prescription.id);
  const image = isImage(prescription.contentType);
  const name = t(image ? 'prescriptions.photo' : 'prescriptions.pdf', { index });
  const attachedAt = formatDateTime(prescription.attachedAt, clock);
  return (
    <li className="flex w-48 flex-col gap-1 text-sm">
      <a
        href={url}
        target="_blank"
        rel="noopener noreferrer"
        className="flex h-32 items-center justify-center overflow-hidden rounded-md border bg-muted text-primary underline-offset-4 hover:underline"
      >
        {image ? (
          <img src={url} alt={t('prescriptions.open', { name })} className="h-full w-full object-cover" />
        ) : (
          t('prescriptions.open', { name })
        )}
      </a>
      <span className="font-medium">
        {name} · {sizeText(prescription.sizeBytes, i18n.language)}
      </span>
      <span className="text-muted-foreground">
        {prescription.attachedByName === undefined
          ? attachedAt
          : t('prescriptions.attachedBy', { time: attachedAt, name: prescription.attachedByName })}
      </span>
    </li>
  );
}

function AttachPrescription({ visitId }: { visitId: string }) {
  const { t } = useTranslation('orders');
  const queryClient = useQueryClient();
  const attach = useAttachPrescription();
  const [refusal, setRefusal] = useState<FileRefusal>();
  const [attached, setAttached] = useState(false);
  // A new input for each file, so choosing the same file again after a refusal still sends it.
  const [inputKey, setInputKey] = useState(0);

  const choose = (file: File | undefined) => {
    setAttached(false);
    attach.reset();
    if (file === undefined) return;
    const refused = refusalOf(file);
    setRefusal(refused);
    if (refused !== undefined) return;
    attach.mutate(
      { visitId, data: { file }, headers: { 'Idempotency-Key': newIdempotencyKey() } },
      {
        onSuccess: (prescription) => {
          const key = getListPrescriptionsQueryKey(visitId);
          queryClient.setQueryData<PrescriptionList>(key, (list) =>
            list === undefined || list.items.some((item) => item.id === prescription.id)
              ? list
              : { ...list, items: [...list.items, prescription] },
          );
          void queryClient.invalidateQueries({ queryKey: key });
          setAttached(true);
          setInputKey((current) => current + 1);
        },
        onError: (problem: ApiProblem) => {
          setRefusal(serverRefusal(problem));
        },
      },
    );
  };

  const problem = attach.error !== null && serverRefusal(attach.error) === undefined ? attach.error : undefined;
  return (
    <div className="flex flex-col gap-3">
      {attached ? <Alert tone="success">{t('prescriptions.attached')}</Alert> : null}
      {problem === undefined ? null : <ProblemAlert problem={problem} />}
      <Field
        id={`${visitId}-prescription`}
        label={t('prescriptions.attach')}
        hint={attach.isPending ? t('prescriptions.attaching') : t('prescriptions.hint')}
        error={refusal === undefined ? undefined : t(`prescriptions.refused.${refusal}`)}
        className="max-w-md"
      >
        {(control) => (
          <Input
            {...control}
            key={inputKey}
            type="file"
            accept={PRESCRIPTION_ACCEPT}
            disabled={attach.isPending}
            onChange={(event) => {
              choose(event.target.files?.[0]);
            }}
          />
        )}
      </Field>
    </div>
  );
}
