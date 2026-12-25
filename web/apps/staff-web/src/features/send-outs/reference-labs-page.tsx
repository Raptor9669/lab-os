import { newIdempotencyKey } from '@labos/api-client';
import {
  getListReferenceLabsQueryKey,
  type ReferenceLab,
  useCreateReferenceLab,
  useListReferenceLabs,
  useRetireReferenceLab,
} from '@labos/api-client/orders';
import { useOutcome } from '@labos/api-client/outcomes';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
  Field,
  Input,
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
import { VISITS_FEATURE } from '../visits/permissions';
import { SendOutPermissions } from './permissions';

export function ReferenceLabsPage() {
  const { t } = useTranslation('orders');
  useDocumentTitle(t('referenceLabs.title'));
  return (
    <ScreenAccess feature={VISITS_FEATURE} permission={SendOutPermissions.manageReferenceLabs}>
      <div className="flex max-w-5xl flex-col gap-6">
        <ReferenceLabs />
        <AddReferenceLab />
      </div>
    </ScreenAccess>
  );
}

/** The reference labs in use (REQ-ORDR-008, ADR-066), each retired once the lab stops using it. */
function ReferenceLabs() {
  const { t } = useTranslation(['orders', 'common']);
  const queryClient = useQueryClient();
  const labs = useListReferenceLabs();
  const [done, setDone] = useOutcome();
  const retire = useRetireReferenceLab({
    mutation: {
      onSuccess: (retired) => {
        void queryClient.invalidateQueries({ queryKey: getListReferenceLabsQueryKey() });
        setDone(t('referenceLabs.retired', { name: retired.name }));
      },
    },
  });
  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('referenceLabs.title')}</h1>
        <p className="max-w-prose text-muted-foreground">{t('referenceLabs.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {retire.error === null ? null : <ProblemAlert problem={retire.error} />}
        {labs.isError ? (
          <ProblemAlert problem={labs.error} onRetry={() => void labs.refetch()} />
        ) : labs.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : labs.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('referenceLabs.empty')}</p>
        ) : (
          <ReferenceLabTable
            labs={labs.data.items}
            busy={retire.isPending}
            onRetire={(lab) => {
              setDone(undefined);
              retire.mutate({ referenceLabId: lab.id });
            }}
          />
        )}
      </CardContent>
    </Card>
  );
}

interface ReferenceLabTableProps {
  labs: ReferenceLab[];
  busy: boolean;
  onRetire: (lab: ReferenceLab) => void;
}

function ReferenceLabTable({ labs, busy, onRetire }: ReferenceLabTableProps) {
  const { t } = useTranslation('orders');
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('referenceLabs.columns.name')}</TableHeader>
          <TableHeader>{t('referenceLabs.columns.city')}</TableHeader>
          <TableHeader>{t('referenceLabs.columns.accreditation')}</TableHeader>
          <TableHeader>
            <span className="sr-only">{t('referenceLabs.columns.actions')}</span>
          </TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {labs.map((lab) => (
          <TableRow key={lab.id}>
            <TableCell className="font-medium">{lab.name}</TableCell>
            <TableCell>{lab.city ?? '—'}</TableCell>
            <TableCell>{lab.accreditation ?? '—'}</TableCell>
            <TableCell>
              <div className="flex justify-end">
                <Button
                  size="sm"
                  variant="ghost"
                  disabled={busy}
                  aria-label={t('referenceLabs.retireLabel', { name: lab.name })}
                  onClick={() => {
                    onRetire(lab);
                  }}
                >
                  {t('referenceLabs.retire')}
                </Button>
              </div>
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

type ReferenceLabField = 'name' | 'city' | 'accreditation';

/** The lab admin's form for a new reference lab. Each has its own idempotency key, so a retry never adds it twice. */
function AddReferenceLab() {
  const { t } = useTranslation(['orders', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [key, setKey] = useState(newIdempotencyKey);
  const [name, setName] = useState('');
  const [city, setCity] = useState('');
  const [accreditation, setAccreditation] = useState('');
  const [done, setDone] = useOutcome();
  const create = useCreateReferenceLab({
    mutation: {
      onSuccess: (lab) => {
        void queryClient.invalidateQueries({ queryKey: getListReferenceLabsQueryKey() });
        setKey(newIdempotencyKey());
        setName('');
        setCity('');
        setAccreditation('');
        setDone(t('referenceLabs.add.added', { name: lab.name }));
      },
    },
  });
  // The field errors the server gives for a new reference lab, each with its message.
  const messages: Record<string, string> = {
    'name.Required': t('referenceLabs.errors.name.Required'),
    'name.Size': t('referenceLabs.errors.name.Size'),
    'name.Taken': t('referenceLabs.errors.name.Taken'),
    'city.Size': t('referenceLabs.errors.city.Size'),
    'accreditation.Size': t('referenceLabs.errors.accreditation.Size'),
  };
  const fieldError = (field: ReferenceLabField): string | undefined => {
    const code = create.error?.errorFor(field);
    return code === undefined ? undefined : (messages[`${field}.${code}`] ?? t('common:errors.fallback'));
  };
  const placed = create.error !== null && create.error.errors.length > 0;

  return (
    <Card aria-labelledby={`${id}-title`}>
      <CardHeader>
        <h2 id={`${id}-title`} className="text-lg font-semibold">
          {t('referenceLabs.add.title')}
        </h2>
      </CardHeader>
      <CardContent>
        <form
          noValidate
          className="flex flex-col gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            setDone(undefined);
            const optional = (value: string) => (value.trim() === '' ? undefined : value);
            create.mutate({
              data: { name, city: optional(city), accreditation: optional(accreditation) },
              headers: { 'Idempotency-Key': key },
            });
          }}
        >
          {done === undefined ? null : <Alert tone="success">{done}</Alert>}
          {create.error === null || placed ? null : <ProblemAlert problem={create.error} />}
          <div className="flex flex-wrap gap-4">
            <Field
              id={`${id}-name`}
              label={t('referenceLabs.add.name')}
              error={fieldError('name')}
              required
              className="w-80"
            >
              {(control) => (
                <Input
                  {...control}
                  value={name}
                  maxLength={80}
                  onChange={(event) => {
                    setName(event.target.value);
                  }}
                />
              )}
            </Field>
            <Field id={`${id}-city`} label={t('referenceLabs.add.city')} error={fieldError('city')} className="w-56">
              {(control) => (
                <Input
                  {...control}
                  value={city}
                  maxLength={60}
                  onChange={(event) => {
                    setCity(event.target.value);
                  }}
                />
              )}
            </Field>
            <Field
              id={`${id}-accreditation`}
              label={t('referenceLabs.add.accreditation')}
              hint={t('referenceLabs.add.accreditationHint')}
              error={fieldError('accreditation')}
              className="w-56"
            >
              {(control) => (
                <Input
                  {...control}
                  value={accreditation}
                  maxLength={40}
                  onChange={(event) => {
                    setAccreditation(event.target.value);
                  }}
                />
              )}
            </Field>
          </div>
          <div>
            <Button type="submit" disabled={create.isPending}>
              {t('referenceLabs.add.submit')}
            </Button>
          </div>
        </form>
      </CardContent>
    </Card>
  );
}
