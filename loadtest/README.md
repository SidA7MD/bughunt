# Load test of the hunt loop

`hunt-loop.js` (k6) checks the first exit criterion of phase 7: 100 learners playing at the same time, unexpected responses under 1 %, quotas holding. It runs against the local staging stack (`deploy/README.md`) with the stub AI provider.

## Scenario

Each virtual user is one new learner, from its own address (`CF-Connecting-IP`, as behind the tunnel):

1. Signs in, reads the configuration, a subject and its topics.
2. Plays one whole hunt: three teaching turns, a partial diagnosis, a matching one (`[stub-match]`), a correction (`[stub-fixed]`), the AHA. Turns and diagnoses are polled every 0.5 s until they leave `PENDING`, as the app does after a lost signal.
3. Reads the debrief and the report.
4. Sends twice S-09 hunt creations at once: at most S-09 may succeed, the rest must answer 409 `ACTIVE_HUNT_LIMIT_REACHED`.
5. Abandons and creates again until 429 `DAILY_HUNT_QUOTA_REACHED`: exactly S-05 hunts must have started.

Thresholds (the run fails otherwise): `http_req_failed` under 1 % (the expected 409 and 429 are not failures), every check above 99 %, 100 debriefs, no quota exceeded, and the hidden misconception never present in a hunt before resolution.

## Results

Local machine, Docker Desktop, stub latency 0.8 s per answer.

| Measure | Worker concurrency 4 (default) | Worker concurrency 32 |
| --- | --- | --- |
| Thresholds | all passed | all passed |
| Requests | 43,437 | 8,399 |
| Unexpected responses | 1 (0.002 %) | 0 |
| Checks | 42,153 of 42,153 | all passed |
| Hunts reaching the debrief | 100 of 100 | 100 of 100 |
| Quota breaches (S-09, S-05) | 0 | 0 |
| Misconception exposed before resolution | 0 | 0 |
| Student reply, average / p95 | 45.5 s / 56.4 s | 4.6 s / 6.4 s |
| Diagnosis verdict, average / p95 | 34.4 s / 50.9 s | 2.8 s / 5.5 s |
| HTTP response time p95 | 0.69 s | 1.52 s |
| Backend memory at the end | 395 MB of 1 GB | |

The unexpected response of the first run was not identified: it predates the check on `abandonHunt`, and the backend logged no error. The second run, with that check, had none.

## Finding: replies wait in the job queue

The HTTP layer holds 100 learners easily. With the default of 4 outbox jobs at once, a turn costs two provider calls, so 100 learners wait about 45 s for each reply: the requests count of the first run is high because the learners poll while they wait. With 32 jobs, replies come back in about 5 s.

The default of 4 is set for the Gemini free tier (`application.yml`, ADR 0014), which allows 20 requests a day. For a jury and a few players it is enough. Before a class of 100 plays at once, the provider needs a paid tier and `BUGHUNT_WORKER_CONCURRENCY` raised to match its rate limit; no code change.
