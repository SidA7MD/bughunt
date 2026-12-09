# Adding or changing an operation

The contract is written **before** the code (design-first). Code follows the contract, never the reverse.

## 1. Steps

1. **Check it does not exist** in `references/operation-index.md`. An existing operation that almost fits gets an optional field rather than a twin.
2. **Choose the shape** with `docs/01-conventions.md`: plural resource, action as a noun sub-resource, method, success status.
3. **Write the operation in `api/openapi.yaml`** with:
   - `operationId` in camelCase, verb first, never reused;
   - short `summary` and a `description` that states the effect, the conditions and what not to do;
   - the module's tag and the right `security`;
   - `x-roles`, `x-phase`, `x-requirements`, `x-error-codes`;
   - `x-idempotent: true` and `Idempotency-Key` if the action has a business effect;
   - `Location` on a 201, or `x-location-exception` with its reason;
   - schemas with `additionalProperties: false`, lengths, patterns, bounds, `required`, and an example on every request body and 2xx response;
   - error responses by reference to the components, listing their codes in the description.
4. **Add new codes** to `api/errors.yaml`: status, meaning, client action, rules.
5. **Update `api/requirements-coverage.yaml`** if the operation covers a product rule.
6. **Ask the leak question**: can any field, error or signal of this operation carry misconception content before resolution? If yes, redesign.
7. **Check locally**:

   ```bash
   cd api && npm ci --ignore-scripts && npm run lint && cd ..
   python3 -m pip install -r tools/requirements.txt
   python3 -I tools/verify_contract.py --api api --out references
   ```

8. **Open a pull request for the contract alone**, reviewed by the lead. The front end can start on the mock once merged.
9. **Regenerate clients** and server interfaces; never edit generated code by hand.
10. **Implement** in the owning module, with the tests of `method/tests.md` section 3.
11. **Update the module guide** in `docs/modules/` and, if needed, the event catalogue.

## 2. Changing an existing operation

| Change | Allowed in `/v1` |
| --- | --- |
| Add a response field | Yes |
| Add an optional request field | Yes |
| Add a response enum value | Yes; clients already handle unknown values |
| Add an error code | Yes, with its translation in the three languages |
| Make a request field required | No |
| Remove or rename a field, operation or code | No |
| Change a type, format or status | No |
| Tighten a request bound | No |

oasdiff refuses the second half in CI. If unavoidable: new operation or `/v2`, an ADR, and progressive removal with `Deprecation` and `Sunset`.
