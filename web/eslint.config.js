import js from '@eslint/js';
import boundaries from 'eslint-plugin-boundaries';
import reactHooks from 'eslint-plugin-react-hooks';
import globals from 'globals';
import tseslint from 'typescript-eslint';

export default tseslint.config(
  { ignores: ['dist', 'src/api/generated', 'playwright-report', 'test-results'] },
  js.configs.recommended,
  ...tseslint.configs.strictTypeChecked,
  {
    languageOptions: {
      globals: { ...globals.browser, ...globals.node },
      parserOptions: { projectService: true, tsconfigRootDir: import.meta.dirname },
    },
    plugins: { 'react-hooks': reactHooks, boundaries },
    settings: {
      'boundaries/elements': [
        { type: 'app', pattern: 'src/app' },
        { type: 'app', pattern: 'src/admin' },
        { type: 'feature', pattern: 'src/features/*' },
        { type: 'shared', pattern: ['src/ui', 'src/lib', 'src/api', 'src/i18n', 'src/realtime', 'src/test'] },
      ],
      // Relative imports without extensions, as TypeScript writes them.
      'import/resolver': { node: { extensions: ['.ts', '.tsx', '.js', '.json'] } },
    },
    rules: {
      ...reactHooks.configs.recommended.rules,
      '@typescript-eslint/restrict-template-expressions': ['error', { allowNumber: true }],
      // Model output, hints and misconceptions are rendered as text, never as HTML (frontend guide section 13).
      'no-restricted-syntax': [
        'error',
        {
          selector: "JSXAttribute[name.name='dangerouslySetInnerHTML']",
          message: 'Render text, never HTML (frontend guide section 13).',
        },
      ],
      // Feature folders never import from each other; shared code lives in ui/ or lib/ (frontend guide section 3).
      'boundaries/dependencies': [
        'error',
        {
          default: 'allow',
          policies: [
            {
              from: { element: { type: 'feature' } },
              disallow: { to: { element: { type: 'feature' } } },
              message: 'A feature never imports another feature: move shared code to ui/ or lib/.',
            },
            {
              from: { element: { type: 'shared' } },
              disallow: { to: { element: { types: ['feature', 'app'] } } },
              message: 'Shared code never depends on a feature or on the app entry.',
            },
          ],
        },
      ],
    },
  },
  {
    // The admin entry and screens are type-checked in their own program (tsconfig.admin.json): two routers never meet.
    files: ['src/admin/**', 'src/features/admin/**'],
    languageOptions: {
      parserOptions: { projectService: false, project: './tsconfig.admin.json', tsconfigRootDir: import.meta.dirname },
    },
  },
  {
    files: ['eslint.config.js'],
    extends: [tseslint.configs.disableTypeChecked],
  },
);
