import { createContext, type ReactNode, useCallback, useContext, useState } from 'react';

const ScreenMemoryContext = createContext<Map<string, unknown> | null>(null);

/**
 * Keeps what screens remember, such as the last search, while the user moves between them. It
 * lives in memory only, so nothing typed outlives the page, and it starts empty for each lab.
 */
export function ScreenMemory({ children }: { children: ReactNode }) {
  const [memory] = useState(() => new Map<string, unknown>());
  return <ScreenMemoryContext value={memory}>{children}</ScreenMemoryContext>;
}

/** Like useState, but the value outlives the screen until the page or the lab changes. */
export function useRememberedState<T>(key: string, initial: T): readonly [T, (next: T) => void] {
  const memory = useContext(ScreenMemoryContext);
  if (memory === null) throw new Error('useRememberedState needs a ScreenMemory around it');
  const [value, setValue] = useState<T>(() => (memory.has(key) ? (memory.get(key) as T) : initial));
  const remember = useCallback(
    (next: T) => {
      memory.set(key, next);
      setValue(next);
    },
    [memory, key],
  );
  return [value, remember] as const;
}
