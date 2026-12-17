import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { readFileSync } from 'node:fs';
import type { Connect, Plugin } from 'vite';
import { defineConfig } from 'vitest/config';

const { version } = JSON.parse(readFileSync(new URL('./package.json', import.meta.url), 'utf-8')) as {
  version: string;
};

// Same origin as the API (no CORS, docs/07-security.md): in development and preview, /v1 is proxied to the Prism
// mock by default, or to a running backend through BUGHUNT_API.
const api = process.env.BUGHUNT_API ?? 'http://127.0.0.1:4010';
const proxy = { '/v1': { target: api, changeOrigin: false } };

// The administration screens are a separate entry, served only on the admin host (frontend guide section 1): no admin
// code ships to learners. In development and preview, a host starting with `admin.` (admin.localhost) gets admin.html
// for every page, as Caddy does in production; API calls, assets and modules pass through.
const adminPages: Connect.NextHandleFunction = (request, _response, next) => {
  const host = request.headers.host ?? '';
  const accept = request.headers.accept ?? '';
  const path = request.url ?? '/';
  if (host.startsWith('admin.') && accept.includes('text/html') && !path.startsWith('/v1/')) {
    request.url = '/admin.html';
  }
  next();
};

const adminHost = (): Plugin => ({
  name: 'bughunt-admin-host',
  configureServer(server) {
    server.middlewares.use(adminPages);
  },
  configurePreviewServer(server) {
    server.middlewares.use(adminPages);
  },
});

export default defineConfig({
  plugins: [react(), tailwindcss(), adminHost()],
  define: { __APP_VERSION__: JSON.stringify(version) },
  server: { host: '127.0.0.1', port: 5173, strictPort: true, proxy },
  preview: { host: '127.0.0.1', port: 4173, strictPort: true, proxy },
  build: {
    target: 'es2022',
    // Built for debugging, never referenced: the bundles carry no sourceMappingURL and Caddy refuses *.map.
    sourcemap: 'hidden',
    rolldownOptions: { input: { app: 'index.html', admin: 'admin.html' } },
  },
  test: {
    environment: 'jsdom',
    setupFiles: ['src/test/setup.ts'],
    include: ['src/**/*.test.{ts,tsx}'],
    restoreMocks: true,
  },
});
