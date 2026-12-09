# Rules for AI agents (and for everyone)

This file applies to any AI agent that reads, writes or checks Bug Hunt code or documentation. It applies to developers too: no rule here is for agents only.

## 1. Reading order

1. This file.
2. `README.md` (structure and commands).
3. `architecture/system-design.md`.
4. `docs/01-conventions.md` to `08-data-model.md`.
5. The module concerned in `docs/modules/`.
6. The operations concerned in `api/openapi.yaml`, and their codes in `api/errors.yaml`.
7. `method/phases.md` to know which phase you are in and what it must deliver.
8. For screen work: `frontend/frontend-guide.md`.

## 2. Source hierarchy

When two sources disagree, the higher one wins and the contradiction is reported to the lead instead of being settled silently:

1. `api/openapi.yaml` and `api/errors.yaml`
2. `decisions/` (accepted ADRs)
3. `docs/`
4. `architecture/system-design.md`
5. `frontend/frontend-guide.md`
6. `method/`

Product rules BR-xx and settings S-xx are listed in `api/requirements-coverage.yaml` and `docs/modules/admin.md`.

## 3. Invariants never to break

- **The hidden misconception never reaches a learner before resolution**: not in a response field, an error, a signal, a log line, a judge explanation or a student reply.
- **No LLM, e-mail or other network call inside a database transaction**: everything goes through the outbox.
- **The judge returns codes, never free text.**
- **One pending evaluation per hunt**, enforced by code and by the database.
- **Every hunt action carries `huntVersion`**; no action is ever queued for later.
- **Budgets are fixed at hunt creation** from settings; a running hunt never changes limits.
- **S-01 to S-09 come from the settings table**, never a constant in code.
- **Another account's resource answers 404**, never 403.
- **The model never receives personal data.**
- **Every administration write produces its audit entry in the same transaction.**
- **Class results**: aggregates below 5 plays hidden, individual totals only with consent.

## 4. Way of working

- Work by phase on a branch `feat/phase-X-name` (or `fix/`, `refactor/`, `chore/`, `docs/`, `sec/`), lower case, no accents.
- **Stop and ask for explicit approval before every commit, push and merge.** Show the diff and the evidence (command output, tests).
- Never merge into `main`, never push directly to `main` or `development`, never force-push, never disable or bypass a gate, never lower a threshold.
- Commit messages: Conventional Commits, a body that explains the problem and the decision. No emoji.
- Pull requests: 400 lines at most.
- A fix comes with the test that failed before it.
- The contract changes before the code: `method/add-or-change-an-operation.md`.
- Prompts in `prompts/` are code: reviewed, versioned, and gated by `evals/`.

## 5. Forbidden

- Inventing an operation, field, error code or event type absent from the contract.
- Placeholder implementations, stubs left in place, `TODO` without a ticket, disabled tests.
- Editing a generated file by hand: `references/*`, generated clients and interfaces.
- A dependency without an exact version, or a GitHub Action without a commit hash.
- A secret, token, real personal data or real learner conversation in code, tests, logs, messages or pull requests.
- Adding CORS headers.
- Showing `title` or `detail` of an error to the user instead of translating `code`.
- Giving the LLM any tool, function call or write access.

## 6. Checks to run

```bash
cd api && npm ci --ignore-scripts && npm run lint && cd ..
python3 -I tools/verify_contract.py --api api --out references
```

A check that was not run is never reported as passed.

## 7. Writing

- Documentation and code in English; user-facing text in Arabic, French and English, Western digits.
- Short, precise, verifiable sentences. No emoji, no em dash.
- No duration or date in a phase plan: phases follow dependencies and exit criteria.
- Interface: never a coloured line or bar to mark an active or selected item.

## 8. Glossary

| Term | Meaning |
| --- | --- |
| Hunt | One game: one AI student, one hidden misconception |
| Misconception | A specific wrong belief with a reason to be tempting |
| Turn | One learner message and the student's reply |
| Diagnosis | The learner's statement of what the student wrongly believes |
| Correction | Phase after a MATCH, where the learner must fix the belief |
| AHA | The student's visible reaction when the belief is corrected |
| Debrief | What happened, revealed after resolution |
| Blind spot | A misconception the learner missed or abandoned |
| Trial hunt | An instructor playing their own misconception, never counted |
| BR-xx | Product rule |
| S-xx | Setting changed by an administrator |
