// Generates the staff API client and TanStack Query hooks from each module's contract
// (implementation guide §7.1). The output is not committed: every build regenerates it.
import { defineConfig } from 'orval';

const modules = [
  'analytics',
  'billing',
  'catalog',
  'connect',
  'consent',
  'identity',
  'instruments',
  'integration',
  'orders',
  'platform',
  'pricing',
  'quality',
  'reporting',
  'results',
  'saas',
  'specimen',
  'statutory',
] as const;

/** The shared definitions every module's contract may reference, and nothing else outside it. */
const sharedDefinitions = ['parameters', 'responses', 'schemas'].map((file) => `../common/${file}.yaml`);

/** POST operations that only read: their terms go in the body to keep personal data out of URLs. */
const readsByPost = ['searchPatients', 'findPatientMatches', 'findPatientByLabReference'];

export default defineConfig(
  Object.fromEntries(
    modules.map((module) => [
      module,
      {
        input: {
          target: `../../../contracts/openapi/${module}/${module}.yaml`,
          parserOptions: { externalRefs: { allow: sharedDefinitions } },
        },
        output: {
          mode: 'single',
          target: `src/generated/${module}/${module}.ts`,
          client: 'react-query',
          httpClient: 'fetch',
          clean: true,
          // Header parameters such as Idempotency-Key become arguments.
          headers: true,
          // Let Prettier format the output, so it reads like the rest of the workspace.
          formatter: 'prettier',
          override: {
            mutator: { path: 'src/http.ts', name: 'apiFetch' },
            // Functions resolve to the body; apiFetch throws an ApiProblem for anything else.
            fetch: { includeHttpResponseReturnType: false },
            query: { signal: true },
            operations: Object.fromEntries(
              readsByPost.map((operationId) => [operationId, { query: { useQuery: true, useMutation: false } }]),
            ),
          },
        },
      },
    ]),
  ),
);
