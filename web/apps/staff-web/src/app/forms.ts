import {
  type FieldPath,
  type FieldValues,
  get,
  type RegisterOptions,
  type UseFormRegisterReturn,
  type UseFormReturn,
} from 'react-hook-form';

/**
 * Registers the field a form puts the cursor in as it opens. The form put the cursor there, not the
 * user, so leaving the field as it opened isn't validated: with `mode: 'onTouched'` it would show an
 * error on a field nobody has touched. Once it has changed, or the form was submitted, it is
 * validated like any other.
 */
export function registerOpeningField<TValues extends FieldValues, TName extends FieldPath<TValues>>(
  form: Pick<UseFormReturn<TValues>, 'register' | 'getValues' | 'formState'>,
  name: TName,
  options?: RegisterOptions<TValues, TName>,
): UseFormRegisterReturn<TName> {
  const field = form.register(name, options);
  return {
    ...field,
    onBlur: async (event) => {
      const asOpened = Object.is(form.getValues(name), get(form.formState.defaultValues, name));
      if (!asOpened || form.formState.isSubmitted) await field.onBlur(event);
    },
  };
}
