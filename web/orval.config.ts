import { defineConfig } from 'orval';

// The API client is generated from the contract, the source of truth, and never edited by hand.
export default defineConfig({
  bugHunt: {
    input: { target: '../api/openapi.yaml' },
    output: {
      target: 'src/api/generated/bug-hunt.ts',
      client: 'react-query',
      httpClient: 'fetch',
      mode: 'single',
      clean: true,
      override: {
        mutator: { path: 'src/api/fetcher.ts', name: 'apiFetch' },
        query: { useQuery: true, useInfinite: false, signal: true },
      },
    },
  },
});
