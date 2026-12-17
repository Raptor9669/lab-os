import type { ReactNode } from 'react';

/** A page of its own, before the app's frame: signing in, choosing a lab, or a shared PC's lock screen. */
export function FullPage({ busy = false, children }: { busy?: boolean; children: ReactNode }) {
  return (
    <main className="mx-auto flex min-h-screen max-w-md flex-col justify-center gap-4 p-6" aria-busy={busy}>
      {children}
    </main>
  );
}
