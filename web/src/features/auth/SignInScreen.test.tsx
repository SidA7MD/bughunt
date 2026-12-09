import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import { session } from '../../api/session';
import { changeLanguage, setUpI18n } from '../../i18n';
import { renderRoute } from '../../test/renderRoute';
import { SignInScreen } from './SignInScreen';

const tokens = {
  accessToken: 'eyJhbGciOiJFUzI1NiJ9.eyJzdWIiOiIwMTk0YjFjMiJ9.c2lnbmF0dXJl',
  accessTokenExpiresAt: '2026-12-09T13:45:00Z',
  refreshToken: 'r9Qm1pZt7Vx2Lk8Nf3Hs6Dw0Jc5Ba4Ey1Gu9Io7Pa2S',
  refreshTokenExpiresAt: '2027-03-09T13:30:00Z',
  account: {
    id: '0194b1c2-0a11-7c3e-8f01-a1b2c3d4e501',
    roles: ['LEARNER'],
    status: 'ACTIVE',
    displayName: null,
    language: 'fr',
  },
};

describe('SignInScreen', () => {
  beforeAll(async () => {
    await setUpI18n('en');
  });

  afterEach(async () => {
    vi.unstubAllGlobals();
    session.clear();
    await changeLanguage('en');
  });

  it('signs in with the address and this installation, then follows the account language', async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(JSON.stringify(tokens), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    const router = renderRoute(() => <SignInScreen redirect="/home" />);

    await userEvent.type(await screen.findByLabelText('E-mail address'), 'learner@example.com');
    await userEvent.click(screen.getByRole('button', { name: 'Continue' }));

    expect(await screen.findByText('home page')).toBeInTheDocument();
    const body = JSON.parse((fetchMock.mock.calls[0]?.[1] as RequestInit).body as string) as {
      email: string;
      device: { installationId: string; platform: string; appVersion: string };
    };
    expect(body.email).toBe('learner@example.com');
    expect(body.device.platform).toBe('WEB');
    expect(body.device.installationId).toMatch(/^[0-9a-f-]{36}$/);
    expect(session.isSignedIn()).toBe(true);
    expect(document.documentElement).toHaveAttribute('lang', 'fr');
    expect(router.state.location.pathname).toBe('/home');
  });

  it('shows the field error of an invalid address', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(
          JSON.stringify({ code: 'VALIDATION_FAILED', errors: [{ field: 'email', code: 'INVALID_FORMAT' }] }),
          {
            status: 400,
          },
        ),
      ),
    );
    renderRoute(() => <SignInScreen redirect={undefined} />);

    await userEvent.type(await screen.findByLabelText('E-mail address'), 'nope');
    await userEvent.click(screen.getByRole('button', { name: 'Continue' }));

    expect(await screen.findByText('Enter a valid e-mail address.')).toBeInTheDocument();
    expect(screen.getByLabelText('E-mail address')).toHaveAttribute('aria-invalid', 'true');
    expect(session.isSignedIn()).toBe(false);
  });
});
