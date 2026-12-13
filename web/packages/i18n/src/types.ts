import type { defaultNamespace, resources } from './resources';

// Types every `t` call against the English catalogue, so a missing key or argument fails the build.
declare module 'i18next' {
  interface CustomTypeOptions {
    defaultNS: typeof defaultNamespace;
    resources: (typeof resources)['en'];
  }
}
