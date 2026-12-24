import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import { Pretreatment, useRecordWasteBag, WasteCategory } from '@labos/api-client/statutory';
import { Button, Card, CardContent, CardHeader, Field, Input, Select } from '@labos/ui';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { gramsOf } from './weight';

const EMPTY = { barcode: '', category: '', weight: '', pretreatment: '' };
type Form = typeof EMPTY;
type Problems = Partial<Record<keyof Form | 'exists', true>>;

const BARCODE = /^[A-Za-z0-9][A-Za-z0-9 ./_-]{3,59}$/;

interface RecordBagFormProps {
  siteId: string;
  onRecorded: (barcode: string) => void;
}

/** One closed bag, scanned and weighed; the form then stands ready for the next (REQ-STAT-001). */
export function RecordBagForm({ siteId, onRecorded }: RecordBagFormProps) {
  const { t } = useTranslation('statutory');
  const id = useId();
  const barcode = useRef<HTMLInputElement>(null);
  const [key, setKey] = useState(newIdempotencyKey);
  const [form, setForm] = useState<Form>(EMPTY);
  const [problems, setProblems] = useState<Problems>({});
  const record = useRecordWasteBag({
    mutation: {
      onSuccess: (bag) => {
        setForm(EMPTY);
        setKey(newIdempotencyKey());
        barcode.current?.focus();
        onRecorded(bag.barcode);
      },
      onError: (error) => {
        if (error instanceof ApiProblem && error.code === 'STATUTORY_WASTE_BAG_EXISTS') {
          setProblems({ exists: true });
          barcode.current?.focus();
        }
      },
    },
  });
  const change = (field: keyof Form) => (event: { target: { value: string } }) => {
    setForm({ ...form, [field]: event.target.value });
  };

  return (
    <Card aria-label={t('bags.form.title')}>
      <CardHeader>
        <h2 className="text-lg font-semibold">{t('bags.form.title')}</h2>
      </CardHeader>
      <CardContent>
        <form
          noValidate
          aria-label={t('bags.form.title')}
          className="flex flex-col gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            const category = Object.values(WasteCategory).find((each) => each === form.category);
            const pretreatment = Object.values(Pretreatment).find((each) => each === form.pretreatment);
            const weightGrams = gramsOf(form.weight);
            const typed = form.barcode.trim();
            if (!BARCODE.test(typed) || category === undefined || weightGrams === null || pretreatment === undefined) {
              setProblems({
                ...(BARCODE.test(typed) ? {} : { barcode: true }),
                ...(category === undefined ? { category: true } : {}),
                ...(weightGrams === null ? { weight: true } : {}),
                ...(pretreatment === undefined ? { pretreatment: true } : {}),
              });
              return;
            }
            setProblems({});
            record.mutate({
              data: { siteId, barcode: typed, category, weightGrams, pretreatment },
              headers: { 'Idempotency-Key': key },
            });
          }}
        >
          {record.error === null || problems.exists === true ? null : <ProblemAlert problem={record.error} />}
          <div className="grid gap-4 sm:grid-cols-2">
            <Field
              id={`${id}-barcode`}
              label={t('bags.form.barcode')}
              hint={t('bags.form.barcodeHint')}
              error={
                problems.exists === true
                  ? t('bags.form.problems.exists')
                  : problems.barcode === true
                    ? t('bags.form.problems.barcode')
                    : undefined
              }
              required
            >
              {(control) => (
                <Input
                  {...control}
                  ref={barcode}
                  value={form.barcode}
                  maxLength={60}
                  autoComplete="off"
                  onChange={change('barcode')}
                />
              )}
            </Field>
            <Field
              id={`${id}-category`}
              label={t('bags.form.category')}
              error={problems.category === true ? t('bags.form.problems.category') : undefined}
              required
            >
              {(control) => (
                <Select {...control} value={form.category} onChange={change('category')}>
                  <option value="">{t('bags.form.choose')}</option>
                  {Object.values(WasteCategory).map((each) => (
                    <option key={each} value={each}>
                      {t(`categories.${each}`)}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
            <Field
              id={`${id}-weight`}
              label={t('bags.form.weight')}
              hint={t('bags.form.weightHint')}
              error={problems.weight === true ? t('bags.form.problems.weight') : undefined}
              required
            >
              {(control) => (
                <Input
                  {...control}
                  inputMode="decimal"
                  value={form.weight}
                  autoComplete="off"
                  onChange={change('weight')}
                />
              )}
            </Field>
            <Field
              id={`${id}-pretreatment`}
              label={t('bags.form.pretreatment')}
              error={problems.pretreatment === true ? t('bags.form.problems.pretreatment') : undefined}
              required
            >
              {(control) => (
                <Select {...control} value={form.pretreatment} onChange={change('pretreatment')}>
                  <option value="">{t('bags.form.choose')}</option>
                  {Object.values(Pretreatment).map((each) => (
                    <option key={each} value={each}>
                      {t(`pretreatments.${each}`)}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
          </div>
          <Button type="submit" className="w-fit" disabled={record.isPending}>
            {record.isPending ? t('bags.form.saving') : t('bags.form.submit')}
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}
