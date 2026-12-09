import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import { changeLanguage, setUpI18n } from '../../i18n';
import type { Language } from '../../i18n/language';
import { StartScreen } from './StartScreen';

// The contract's example of getAppConfig, with distinct limits so each line is checked.
const config = {
  minimumVersions: { android: '1.0.0', ios: '1.0.0', web: '1.0.0' },
  latestVersions: { android: '1.0.0', ios: '1.0.0', web: '1.0.2' },
  termsVersion: '2026-12-01',
  privacyPolicyUrl: 'https://bughunt.app/privacy',
  termsUrl: 'https://bughunt.app/terms',
  supportEmail: 'support@bughunt.app',
  limits: {
    maxMessageLength: 2000,
    maxDiagnosisLength: 500,
    turnLimit: 20,
    diagnosisAttemptLimit: 3,
    hintLimit: 1,
    dailyHuntQuota: 10,
    maxActiveHunts: 2,
  },
  supportedLanguages: ['ar', 'fr', 'en'],
};

const respond = (status: number, body: object) =>
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify(body), { status })));

const show = async (language: Language) => {
  await changeLanguage(language);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <StartScreen />
    </QueryClientProvider>,
  );
};

describe('StartScreen', () => {
  beforeAll(async () => {
    await setUpI18n('en');
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('shows the limits from getAppConfig in English', async () => {
    respond(200, config);
    await show('en');

    expect(await screen.findByText('20 messages to teach')).toBeInTheDocument();
    expect(screen.getByText('3 tries to name the bug')).toBeInTheDocument();
    expect(screen.getByText('1 hint, at a cost')).toBeInTheDocument();
    expect(screen.getByText('Messages up to 2,000 characters')).toBeInTheDocument();
    expect(screen.getByText('10 hunts a day')).toBeInTheDocument();
    expect(screen.getByText('Up to 2 unfinished hunts at a time')).toBeInTheDocument();
    expect(document.documentElement).toHaveAttribute('dir', 'ltr');
  });

  it('shows them in French', async () => {
    respond(200, config);
    await show('fr');

    expect(await screen.findByText('20 messages pour enseigner')).toBeInTheDocument();
    expect(screen.getByText('1 indice, avec une pénalité')).toBeInTheDocument();
    expect(document.documentElement).toHaveAttribute('lang', 'fr');
  });

  it('shows them in Arabic, right to left, with Western digits', async () => {
    respond(200, config);
    await show('ar');

    expect(await screen.findByText('20 رسالة للشرح')).toBeInTheDocument();
    expect(screen.getByText('3 محاولات لتسمية الخطأ')).toBeInTheDocument();
    expect(screen.getByText('تلميح واحد مقابل نقاط')).toBeInTheDocument();
    expect(screen.getByText('جولتان غير منتهيتين في الوقت نفسه')).toBeInTheDocument();
    expect(document.documentElement).toHaveAttribute('dir', 'rtl');
    expect(document.body.textContent).not.toMatch(/[٠-٩۰-۹]/);
  });

  it('shows the translated code of a refusal, never the server text', async () => {
    respond(503, { code: 'SERVICE_UNAVAILABLE', title: 'Service unavailable', detail: 'server text' });
    await show('en');

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'The service is unavailable right now. Try again in a minute.',
    );
    expect(document.body.textContent).not.toContain('server text');
    expect(document.body.textContent).not.toContain('Service unavailable');
  });

  it('shows the trace id of an unexpected error for support', async () => {
    respond(500, { code: 'INTERNAL_ERROR', traceId: '4bf92f3577b34da6a3ce929d0e0e4736' });
    await show('en');

    expect(await screen.findByText('Reference: 4bf92f3577b34da6a3ce929d0e0e4736')).toBeInTheDocument();
  });
});
