import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../../api/session';
import { changeLanguage, setUpI18n } from '../../i18n';
import { renderRoute } from '../../test/renderRoute';
import { SettingsScreen } from './SettingsScreen';

const settings = {
  turnLimit: 20,
  diagnosisAttemptLimit: 3,
  hintLimit: 3,
  inactivityExpiryMinutes: 60,
  dailyHuntQuota: 10,
  hintPenaltyPoints: 10,
  dailyTurnQuota: 200,
  classMemberLimit: 200,
  maxActiveHunts: 3,
  updatedAt: '2026-12-05T10:00:00Z',
  version: 6,
};

const json = (status: number, body: object) => new Response(JSON.stringify(body), { status });

type Call = { url: string; init: RequestInit | undefined };

const serve = (answer: (call: Call) => Response) => {
  const calls: Call[] = [];
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string, init?: RequestInit) => {
      calls.push({ url, init });
      return Promise.resolve(answer({ url, init }));
    }),
  );
  return calls;
};

describe('admin SettingsScreen', () => {
  beforeAll(async () => {
    await setUpI18n('en');
  });

  beforeEach(async () => {
    await changeLanguage('en');
    session.store({ accessToken: 'access', refreshToken: 'R'.repeat(43) });
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    session.clear();
  });

  it('repeats what will change, then sends only the changed values with the reason and If-Match', async () => {
    const calls = serve(({ init }) =>
      init?.method === 'PATCH' ? json(200, { ...settings, turnLimit: 15, version: 7 }) : json(200, settings),
    );
    const user = userEvent.setup();
    renderRoute(SettingsScreen);

    const turns = await screen.findByLabelText('S-01 Turns per hunt');
    expect(screen.getByText('Nothing changes yet.')).toBeInTheDocument();
    const save = screen.getByRole('button', { name: 'Save the settings' });
    expect(save).toBeDisabled();

    await user.clear(turns);
    await user.type(turns, '15');
    expect(screen.getByText('Will change: S-01 Turns per hunt from 20 to 15.')).toBeInTheDocument();
    expect(save).toBeDisabled();
    await user.type(screen.getByLabelText('Reason (recorded in the audit log)'), 'Shorter hunts for the demo.');
    await user.click(save);

    await screen.findByText('Saved.');
    const patch = calls.find((call) => call.init?.method === 'PATCH');
    expect(patch?.url).toBe('/v1/admin/settings');
    expect(new Headers(patch?.init?.headers).get('If-Match')).toBe('"6"');
    expect(new Headers(patch?.init?.headers).get('Content-Type')).toBe('application/merge-patch+json');
    expect(JSON.parse(patch?.init?.body as string)).toEqual({ reason: 'Shorter hunts for the demo.', turnLimit: 15 });
  });

  it('keeps an out-of-bounds value from being sent', async () => {
    serve(() => json(200, settings));
    const user = userEvent.setup();
    renderRoute(SettingsScreen);

    const hints = await screen.findByLabelText('S-03 Hints per hunt');
    await user.clear(hints);
    await user.type(hints, '4');
    await user.type(screen.getByLabelText('Reason (recorded in the audit log)'), 'More hints for everyone.');

    expect(hints).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByText('0 to 3')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save the settings' })).toBeDisabled();
  });

  it('marks the fields the server refuses and translates the code', async () => {
    serve(({ init }) =>
      init?.method === 'PATCH'
        ? json(422, {
            type: 'https://api.bughunt.app/problems/setting-value-invalid',
            title: 'Server text never shown',
            status: 422,
            code: 'SETTING_VALUE_INVALID',
            traceId: 'a'.repeat(32),
            errors: [{ field: 'turnLimit', code: 'OUT_OF_RANGE' }],
          })
        : json(200, settings),
    );
    const user = userEvent.setup();
    renderRoute(SettingsScreen);

    const turns = await screen.findByLabelText('S-01 Turns per hunt');
    await user.clear(turns);
    await user.type(turns, '30');
    await user.type(screen.getByLabelText('Reason (recorded in the audit log)'), 'Longer hunts.');
    await user.click(screen.getByRole('button', { name: 'Save the settings' }));

    expect(await screen.findByText('A value is outside its bounds.')).toBeInTheDocument();
    expect(screen.queryByText('Server text never shown')).not.toBeInTheDocument();
    await waitFor(() => {
      expect(turns).toHaveAttribute('aria-invalid', 'true');
    });
  });

  it('speaks Arabic with Western digits', async () => {
    await changeLanguage('ar');
    serve(() => json(200, settings));
    renderRoute(SettingsScreen);

    expect(await screen.findByRole('heading', { level: 1, name: 'الإعدادات' })).toBeInTheDocument();
    expect(await screen.findByText('من 5 إلى 100')).toBeInTheDocument();
  });
});
