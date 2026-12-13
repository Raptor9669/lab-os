import type { ComponentProps } from 'react';
import { cn } from '../cn';
import { focusRing } from '../focus';

export const controlClasses = cn(
  'block w-full rounded-md border border-input bg-surface px-3 text-sm text-foreground',
  'placeholder:text-muted-foreground disabled:cursor-not-allowed disabled:bg-muted',
  'aria-invalid:border-danger',
  focusRing,
);

export function Input({ className, type = 'text', ...props }: ComponentProps<'input'>) {
  return <input type={type} className={cn(controlClasses, 'h-10', className)} {...props} />;
}

export function Textarea({ className, ...props }: ComponentProps<'textarea'>) {
  return <textarea className={cn(controlClasses, 'min-h-20 py-2', className)} {...props} />;
}

/** A native select: it works with the keyboard, screen readers and phones without help. */
export function Select({ className, ...props }: ComponentProps<'select'>) {
  return <select className={cn(controlClasses, 'h-10 pr-8', className)} {...props} />;
}
