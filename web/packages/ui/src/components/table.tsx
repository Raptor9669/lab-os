import type { ComponentProps } from 'react';
import { cn } from '../cn';
import { ScrollBox } from './scroll-box';

/**
 * A table that scrolls sideways inside its own box when it is wider than the page. The box is
 * positioned, so absolutely positioned content such as `sr-only` header text stays inside it
 * instead of widening the page.
 */
export function Table({ className, ...props }: ComponentProps<'table'>) {
  return (
    <ScrollBox>
      <table className={cn('w-full border-collapse text-sm', className)} {...props} />
    </ScrollBox>
  );
}

export function TableHead({ className, ...props }: ComponentProps<'thead'>) {
  return <thead className={cn('border-b border-border text-left text-muted-foreground', className)} {...props} />;
}

export function TableBody({ className, ...props }: ComponentProps<'tbody'>) {
  return <tbody className={cn('divide-y divide-border', className)} {...props} />;
}

export function TableRow({ className, ...props }: ComponentProps<'tr'>) {
  return <tr className={cn('hover:bg-muted/60', className)} {...props} />;
}

export function TableHeader({ className, scope = 'col', ...props }: ComponentProps<'th'>) {
  return <th scope={scope} className={cn('px-3 py-2 font-medium', className)} {...props} />;
}

export function TableCell({ className, ...props }: ComponentProps<'td'>) {
  return <td className={cn('px-3 py-2 align-top', className)} {...props} />;
}
