// Load test of the hunt loop (method/phases.md, phase 7): LEARNERS learners play at the same time against a server
// whose AI provider is the stub (BUGHUNT_LLM_PROVIDER=stub). Each learner signs in, plays one whole hunt (teach,
// a partial diagnosis, a match, a correction, the AHA), reads the debrief and the report, then tries to break the
// quotas with parallel requests: S-09 (unresolved hunts) and S-05 (hunts per day) must hold.
//
// Exit criteria, as thresholds: unexpected responses under 1 %, every learner reaches the debrief, no quota exceeded.
// Expected refusals (409 ACTIVE_HUNT_LIMIT_REACHED, 429 DAILY_HUNT_QUOTA_REACHED) are not errors.
import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://web';
const LEARNERS = Number(__ENV.LEARNERS || 100);
const TEACHING_TURNS = Number(__ENV.TEACHING_TURNS || 3);
// A fresh set of accounts per run, so a rerun the same day does not start with spent quotas.
const RUN = __ENV.RUN_ID || `${Date.now()}`;

export const options = {
  scenarios: {
    learners: { executor: 'per-vu-iterations', vus: LEARNERS, iterations: 1, maxDuration: '15m' },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    checks: ['rate>0.99'],
    hunts_debriefed: [`count==${LEARNERS}`],
    quota_breaches: ['count==0'],
    hidden_misconception_exposed: ['count==0'],
  },
};

const debriefed = new Counter('hunts_debriefed');
const quotaBreaches = new Counter('quota_breaches');
const exposed = new Counter('hidden_misconception_exposed');
const turnLatency = new Trend('turn_reply_ms', true);
const diagnosisLatency = new Trend('diagnosis_verdict_ms', true);

const OK = http.expectedStatuses(200, 201, 202);
const QUOTA_OUTCOMES = http.expectedStatuses(201, 409, 429);

const uuid = () =>
  'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    return (c === 'x' ? r : (r & 0x3) | 0x8).toString(16);
  });

// Each learner comes from its own address, as real devices behind the Cloudflare tunnel (CF-Connecting-IP).
const address = () => `10.${(__VU >> 8) & 255}.${__VU & 255}.1`;

const headers = (token, extra = {}) => ({
  'Content-Type': 'application/json',
  'CF-Connecting-IP': address(),
  'X-App-Platform': 'WEB',
  'X-App-Version': '1.0.0',
  'Accept-Language': 'en',
  ...(token ? { Authorization: `Bearer ${token}` } : {}),
  ...extra,
});

const get = (token, path, name) => http.get(`${BASE}${path}`, { headers: headers(token), tags: { name }, responseCallback: OK });

const post = (token, path, body, name, responseCallback = OK) =>
  http.post(`${BASE}${path}`, JSON.stringify(body), {
    headers: headers(token, { 'Idempotency-Key': uuid() }),
    tags: { name },
    responseCallback,
  });

const must = (response, status, what) => {
  if (!check(response, { [`${what} answers ${status}`]: (r) => r.status === status })) {
    fail(`${what}: ${response.status} ${response.body}`);
  }
  return response.json();
};

/** Before resolution the hunt never carries its misconception (AGENTS.md section 3). */
const watch = (hunt) => {
  const resolved = hunt.status === 'SOLVED' || hunt.status === 'REVEALED' || hunt.status === 'EXPIRED';
  if (!resolved && hunt.misconception !== null) {
    exposed.add(1);
  }
  return hunt;
};

const huntOf = (token, id) => watch(must(get(token, `/v1/hunts/${id}`, 'getHunt'), 200, 'getHunt'));

/** Polls a turn or a diagnosis until it leaves PENDING, as the app does after a lost signal. */
const settle = (token, path, name, latency) => {
  const start = Date.now();
  for (let i = 0; i < 240; i++) {
    const item = must(get(token, path, name), 200, name);
    if (item.status !== 'PENDING') {
      latency.add(Date.now() - start);
      return item;
    }
    sleep(0.5);
  }
  fail(`${name} still PENDING after 2 minutes`);
};

const teach = (token, hunt, message) => {
  const turn = must(post(token, `/v1/hunts/${hunt.id}/turns`, { huntVersion: hunt.version, message }, 'createTurn'), 202, 'createTurn');
  const done = settle(token, `/v1/hunts/${hunt.id}/turns/${turn.id}`, 'getTurn', turnLatency);
  check(done, { 'turn completed': (t) => t.status === 'COMPLETED' && t.studentReply !== null });
  return huntOf(token, hunt.id);
};

const diagnose = (token, hunt, statement) => {
  const diagnosis = must(
    post(token, `/v1/hunts/${hunt.id}/diagnoses`, { huntVersion: hunt.version, statement }, 'createDiagnosis'),
    202,
    'createDiagnosis',
  );
  const done = settle(token, `/v1/hunts/${hunt.id}/diagnoses/${diagnosis.id}`, 'getDiagnosis', diagnosisLatency);
  check(done, { 'diagnosis evaluated': (d) => d.status === 'EVALUATED' });
  return [done, huntOf(token, hunt.id)];
};

const createHunts = (token, choice, count) =>
  http.batch(
    Array.from({ length: count }, () => ({
      method: 'POST',
      url: `${BASE}/v1/hunts`,
      body: JSON.stringify(choice),
      params: { headers: headers(token, { 'Idempotency-Key': uuid() }), tags: { name: 'createHunt (quota)' }, responseCallback: QUOTA_OUTCOMES },
    })),
  );

export default function learner() {
  const email = `load-${RUN}-${__VU}@example.test`;
  const session = must(
    post(null, '/v1/auth/sign-ins', { email, device: { installationId: uuid(), platform: 'WEB', appVersion: '1.0.0' } }, 'signIn'),
    200,
    'signIn',
  );
  const token = session.accessToken;
  const limits = must(get(token, '/v1/app/config', 'getAppConfig'), 200, 'getAppConfig').limits;

  const subjects = must(get(token, '/v1/subjects', 'listSubjects'), 200, 'listSubjects').items;
  const subject = subjects[__VU % subjects.length];
  const topics = must(get(token, `/v1/subjects/${subject.id}/topics`, 'listTopics'), 200, 'listTopics').items;
  const topic = topics.find((t) => t.availableLanguages.includes('en')) || fail(`no English topic in ${subject.id}`);
  const choice = { topicId: topic.id, language: 'en', codeSwitching: false, difficulty: topic.availableDifficulties[0], classId: null };

  // One whole hunt. The stub judges MATCH only with [stub-match] and accepts a correction only with [stub-fixed].
  let hunt = watch(must(post(token, '/v1/hunts', choice, 'createHunt'), 201, 'createHunt'));
  for (let i = 1; i <= TEACHING_TURNS; i++) {
    hunt = teach(token, hunt, `Here is example ${i}: what do you expect it to print, and why?`);
    sleep(1 + Math.random());
  }
  let verdict;
  [verdict, hunt] = diagnose(token, hunt, 'I think the problem is somewhere in how you read this.');
  check(verdict, { 'first diagnosis is partial': (d) => d.verdict === 'PARTIAL' });
  [verdict, hunt] = diagnose(token, hunt, 'You believe exactly this wrong idea [stub-match]');
  check(verdict, { 'second diagnosis matches': (d) => d.verdict === 'MATCH' });
  check(hunt, { 'hunt moves to correction': (h) => h.status === 'CORRECTING' });
  hunt = teach(token, hunt, 'Look again: here is why it works the other way [stub-fixed]');
  check(hunt, { 'hunt solved with the AHA': (h) => h.status === 'SOLVED' && h.outcome === 'SPOTTED_AND_FIXED' });
  const debrief = get(token, `/v1/hunts/${hunt.id}/debrief`, 'getHuntDebrief');
  if (check(debrief, { 'debrief answers 200': (r) => r.status === 200 })) {
    debriefed.add(1);
  }
  check(get(token, '/v1/me/report', 'getMyReport'), { 'report answers 200': (r) => r.status === 200 });

  // S-09 under concurrency: twice the limit at once, never more than the limit created.
  const burst = createHunts(token, choice, limits.maxActiveHunts * 2);
  const opened = burst.filter((r) => r.status === 201).map((r) => watch(r.json()));
  const refusedS09 = burst.filter((r) => r.status === 409 && r.json('code') === 'ACTIVE_HUNT_LIMIT_REACHED').length;
  if (opened.length > limits.maxActiveHunts) quotaBreaches.add(1);
  check(burst, { 'S-09: the rest refused with ACTIVE_HUNT_LIMIT_REACHED': () => opened.length + refusedS09 === burst.length });

  // S-05: abandon and start again until the daily quota answers; the total started today must equal it exactly.
  let started = 1 + opened.length;
  let active = opened;
  for (let round = 0; round < limits.dailyHuntQuota && started < limits.dailyHuntQuota + 1; round++) {
    for (const open of active) {
      const abandoned = post(token, `/v1/hunts/${open.id}/abandonment`, { huntVersion: open.version }, 'abandonHunt');
      check(abandoned, { 'abandonHunt answers 200': (r) => r.status === 200 }) || console.warn(`abandonHunt ${abandoned.status} ${abandoned.body}`);
    }
    const next = createHunts(token, choice, limits.maxActiveHunts);
    active = next.filter((r) => r.status === 201).map((r) => watch(r.json()));
    started += active.length;
    if (next.some((r) => r.status === 429 && r.json('code') === 'DAILY_HUNT_QUOTA_REACHED')) break;
  }
  if (started > limits.dailyHuntQuota) quotaBreaches.add(1);
  check(started, { 'S-05: exactly the daily quota started': (n) => n === limits.dailyHuntQuota });
}
