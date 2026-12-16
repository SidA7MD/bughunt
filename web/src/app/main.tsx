import '@fontsource/inter/latin-400.css';
import '@fontsource/inter/latin-500.css';
import '@fontsource/space-grotesk/latin-600.css';
import './styles.css';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { setUpI18n } from '../i18n';
import { initialLanguage } from '../i18n/language';
import { createQueryClient } from '../api/queryClient';
import { App } from './App';

const root = document.getElementById('root');
if (root === null) {
  throw new Error('Missing #root element');
}

await setUpI18n(initialLanguage());

createRoot(root).render(
  <StrictMode>
    <App queryClient={createQueryClient()} />
  </StrictMode>,
);
