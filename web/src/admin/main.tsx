import '@fontsource/inter/latin-400.css';
import '@fontsource/inter/latin-500.css';
import '@fontsource/space-grotesk/latin-600.css';
import '../app/styles.css';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { createQueryClient } from '../api/queryClient';
import { setUpI18n } from '../i18n';
import { initialLanguage } from '../i18n/language';
import { AdminApp } from './AdminApp';

// Entry of admin.{domain}, behind Cloudflare Access (ADR 0007). Access adds its token to every request at the edge:
// this code never sees it.
const root = document.getElementById('root');
if (root === null) {
  throw new Error('Missing #root element');
}

await setUpI18n(initialLanguage());

createRoot(root).render(
  <StrictMode>
    <AdminApp queryClient={createQueryClient()} />
  </StrictMode>,
);
