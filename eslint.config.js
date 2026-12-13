// Lint rules for the web workspace (implementation guide §9). Type-aware, strict, and with the
// accessibility and React Hooks rules the staff screens need.
import { readFileSync } from 'node:fs';
import js from '@eslint/js';
import jsxA11y from 'eslint-plugin-jsx-a11y-x';
import reactHooks from 'eslint-plugin-react-hooks';
import globals from 'globals';
import tseslint from 'typescript-eslint';

// The plan codes in the server's catalogue. A screen asks whether the lab's plan includes a
// feature, never which plan the lab is on (ADR-008); the server's PlanNamesTest has the same rule.
const PLAN_CATALOGUE = 'server/src/main/resources/saas/plans.yaml';
const planCodes = [
  ...readFileSync(new URL(PLAN_CATALOGUE, import.meta.url), 'utf8').matchAll(/^ {2}- code: ([a-z][a-z0-9-]*)$/gm),
].map((match) => match[1]);
if (planCodes.length === 0) throw new Error(`No plan codes found in ${PLAN_CATALOGUE}`);
const planCode = `/^(${planCodes.join('|')})$/`;
const askForTheFeature = "Ask whether the lab's plan includes a feature (useIncludes), never which plan it is on (ADR-008).";

export default tseslint.config(
  {
    ignores: ['**/node_modules/**', '**/dist/**', 'web/packages/api-client/src/generated/**'],
  },
  {
    files: ['web/**/*.{ts,tsx}'],
    extends: [
      js.configs.recommended,
      tseslint.configs.strictTypeChecked,
      tseslint.configs.stylisticTypeChecked,
      jsxA11y.configs.strict,
      reactHooks.configs.flat.recommended,
    ],
    languageOptions: {
      globals: globals.browser,
      parserOptions: {
        projectService: true,
        tsconfigRootDir: import.meta.dirname,
      },
    },
    rules: {
      '@typescript-eslint/consistent-type-imports': 'error',
      '@typescript-eslint/no-floating-promises': 'error',
      '@typescript-eslint/restrict-template-expressions': ['error', { allowNumber: true }],
      'no-console': 'error',
      'no-restricted-syntax': [
        'error',
        { selector: `Literal[value=${planCode}]`, message: askForTheFeature },
        { selector: `TemplateElement[value.cooked=${planCode}]`, message: askForTheFeature },
      ],
    },
  },
  {
    // The end-to-end tests run in Node and drive the browser from outside.
    files: ['web/e2e/**/*.ts'],
    languageOptions: { globals: globals.node },
  },
);
