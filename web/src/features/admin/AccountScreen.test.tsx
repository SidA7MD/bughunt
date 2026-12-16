import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../../api/session';
import { changeLanguage, setUpI18n } from '../../i18n';
import { renderRoute } from '../../test/renderRoute';
import { AccountScreen } from './AccountScreen';

const ADMIN_ID = '0194b1c2-0a13-7c3e-8f01-a1b2c3d4e503';
const LEARNER_ID = '0194b1c2-0a11-7c3e-8f01-a1b2c3d4e501';

const account = (id: string, roles: string[]) => ({
  id,
  email: 'learner@example.com',
  displayName: 'Amina',
  roles,
  status: 'ACTIVE',
  createdAt: '2026-12-01T08:00:00Z',
  version: 4,
});

const me = {
  id: ADMIN_ID,
  email: 'admin@example.com',
  displayName: null,
  language: 'en',
  roles: ['LEARNER', 'ADMIN'],
  status: 'ACTIVE',
  stats: { huntsPlayed: 0, misconceptionsFixed: 0 },
  createdAt: '2026-12-01T08:00:00Z',
  version: 1,
};

const json = (status: number, body: object) => new Response(JSON.stringify(body), { status });

type Call = { url: string; init: RequestInit | undefined };

const serve = (target: object, patched?: object) => {
  const calls: Call[] = [];
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string, init?: RequestInit) => {
      calls.push({ url, init });
      if (url === '/v1/me') {
        return Promise.resolve(json(200, me));
      }
      return Promise.resolve(json(200, init?.method === 'PATCH' ? (patched ?? target) : target));
    }),
  );
  return calls;
};

describe('admin AccountScreen', () => {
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

  it('grants a role and suspends with a reason, repeating both changes before sending', async () => {
    const calls = serve(account(LEARNER_ID, ['LEARNER']), {
      ...account(LEARNER_ID, ['LEARNER', 'INSTRUCTOR']),
      status: 'SUSPENDED',
      version: 5,
    });
    const user = userEvent.setup();
    renderRoute(() => <AccountScreen accountId={LEARNER_ID} />);

    await user.click(await screen.findByRole('checkbox', { name: 'Instructor' }));
    await user.click(screen.getByRole('radio', { name: 'Suspended' }));
    expect(screen.getByText('Suspending signs this account out everywhere at once.')).toBeInTheDocument();
    expect(
      screen.getByText('Will change: Roles from Learner to Learner, Instructor, Status from Active to Suspended.'),
    ).toBeInTheDocument();
    await user.type(screen.getByLabelText('Reason (recorded in the audit log)'), 'Teaches INF101 this term.');
    await user.click(screen.getByRole('button', { name: 'Save the change' }));

    await screen.findByText('Saved.');
    const patch = calls.find((call) => call.init?.method === 'PATCH');
    expect(patch?.url).toBe(`/v1/admin/accounts/${LEARNER_ID}`);
    expect(new Headers(patch?.init?.headers).get('If-Match')).toBe('"4"');
    expect(JSON.parse(patch?.init?.body as string)).toEqual({
      reason: 'Teaches INF101 this term.',
      roles: ['LEARNER', 'INSTRUCTOR'],
      status: 'SUSPENDED',
    });
  });

  it('never offers to change your own account', async () => {
    serve(account(ADMIN_ID, ['LEARNER', 'ADMIN']));
    renderRoute(() => <AccountScreen accountId={ADMIN_ID} />);

    expect(
      await screen.findByText('This is your own account: another administrator must change it.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'Administrator' })).toBeDisabled();
    expect(screen.queryByRole('button', { name: 'Save the change' })).not.toBeInTheDocument();
  });

  it('keeps the learner role on every account', async () => {
    serve(account(LEARNER_ID, ['LEARNER']));
    renderRoute(() => <AccountScreen accountId={LEARNER_ID} />);

    const learner = await screen.findByRole('checkbox', { name: 'Learner' });
    expect(learner).toBeChecked();
    expect(learner).toBeDisabled();
  });
});
