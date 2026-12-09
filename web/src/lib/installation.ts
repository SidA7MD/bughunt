const KEY = 'bughunt.installationId';
let fallback: string | undefined;

/**
 * Random id generated once per installation (contract `DeviceRegistration.installationId`): one session per
 * installation, so signing in again on this browser replaces its session instead of adding one.
 */
export const installationId = (): string => {
  try {
    const stored = window.localStorage.getItem(KEY);
    if (stored !== null) {
      return stored;
    }
    const created = crypto.randomUUID();
    window.localStorage.setItem(KEY, created);
    return created;
  } catch {
    fallback ??= crypto.randomUUID();
    return fallback;
  }
};
