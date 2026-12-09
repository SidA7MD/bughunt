# Definition of ready and done

## 1. Ready (before starting a phase or a pull request)

- [ ] The operations exist in the contract with `x-phase`, `x-error-codes` and `x-requirements`.
- [ ] Each acceptance criterion is testable and written as a sentence.
- [ ] The leak question is answered: no new path for misconception content before resolution.
- [ ] The threat model impact is assessed: new data, new surface, new LLM input.
- [ ] Tests are listed, error and concurrency cases included.
- [ ] Dependencies are merged into `development`.
- [ ] No open question on behaviour: an ambiguity is settled and recorded before coding.

## 2. Done (before asking for the merge)

Code and contract:

- [ ] Behaviour matches the contract; the contract was changed first if needed.
- [ ] No placeholder implementation, no `TODO` without a ticket, no dead code, no hard-coded value that belongs to S-01 to S-09.
- [ ] Module boundaries respected.

Tests:

- [ ] Tests of `tests.md` section 3 exist for each operation touched.
- [ ] CI gates green, with no exception added and no threshold lowered.
- [ ] A fix comes with the test that failed before it.

Security, data and AI:

- [ ] No personal data in logs, signals, error messages or LLM prompts.
- [ ] No misconception content in any learner-facing response before resolution.
- [ ] Prompt changes pass `evals/`.
- [ ] Every administration write produces its audit entry.

Application:

- [ ] Texts present in Arabic, French and English; screens checked in RTL.
- [ ] Loading, thinking, error, empty and offline states handled for each screen touched.
- [ ] Each error code of the operation has its translation and behaviour.

Documentation:

- [ ] Guides updated if a behaviour, code or rule changed.
- [ ] An ADR for any decision that commits the architecture.
- [ ] The pull request says what it does not do, and stays under 400 lines.
