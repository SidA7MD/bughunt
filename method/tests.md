# Tests

A behaviour exists only if it is tested. A fix is accepted only with the test that failed before it.

## 1. Levels

| Level | Proves | When |
| --- | --- | --- |
| Unit | Business rules, state machines, scoring | Every pull request |
| Property | The leak invariant over random hunts and states; budgets never exceeded | Every pull request |
| Integration (real PostgreSQL in containers, stub LLM) | Transactions, locks, constraints, outbox, feed | Every pull request |
| Contract | Every response and error matches `openapi.yaml`; a fuzzer (Schemathesis) against the running app finds no 500 | Every pull request |
| Architecture | Module boundaries; no endpoint without an access rule; no LLM or e-mail call inside a transaction | Every pull request |
| Concurrency | Turns, diagnoses, joins, idempotency, audit chain under parallel threads | Every pull request and nightly |
| AI evaluation | `evals/`: belief shows, never stated, AHA only on real correction, red-team set | On prompt or adapter change, and nightly with the real provider |
| Web application | Components, journeys in three languages, RTL, accessibility | Every pull request |
| Load | Hunt loop with SSE under load | Phase 7 |
| Dynamic security | Headers, injections, configuration | Each staging deployment |

## 2. Writing rules

- Test name states the expected behaviour: `refuses_turn_when_hunt_version_is_stale`.
- Arrange, Act, Assert, visually separated.
- No dependency between tests; no fixed `sleep`: wait for a condition with a timeout.
- Injected clock everywhere; expiry is tested by moving the clock.
- Real database for anything touching SQL or locks.
- The LLM is a stub in unit and integration tests, with scripted replies, leaks and timeouts. The real provider runs only in `evals/`.
- A flaky test is fixed or removed before any other merge.

## 3. What is tested for each operation

1. Nominal case, response validated against the contract.
2. Each code of `x-error-codes` specific to the operation, triggered and checked (status, `code`, no sensitive data, no misconception content).
3. Missing authentication, wrong role, another account's resource (404).
4. For an idempotent operation: replay with the same key, same key with another body, concurrent request with the same key.
5. For an `If-Match` operation: stale version (412), missing (428).
6. Feed events and outbox rows produced, and none on failure.
7. The audit entry for any administration write.

## 4. End-to-end scenarios

| Scenario | Checks |
| --- | --- |
| Sign in, start a hunt, teach, diagnose (partial then match), correct, AHA, debrief, report | Main path |
| Abandon in ACTIVE, then in CORRECTING | Outcomes and credit |
| Spend the turn budget | Resolution and debrief |
| Instructor drafts, trials, submits; administrator approves; learner draws it | Bank lifecycle |
| Class join with and without consent, class report | Privacy |
| Network cut while sending a turn, then retry | Idempotency and resume |
