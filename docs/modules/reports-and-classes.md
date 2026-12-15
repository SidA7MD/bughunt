# Module Reports and classes

The report is the product's promise: "the misconceptions you could not spot are your real gaps" (BR-10). Classes bring it to a real course, without turning it into surveillance (BR-14).

## 1. Operations

| operationId | Role | Effect |
| --- | --- | --- |
| `getMyReport` | Learner | Best result per misconception met, totals, recommended topics |
| `createClass`, `listMyClasses`, `getClass` | Instructor | Classes and join codes |
| `getClassReport` | Instructor | Aggregates per misconception; individual totals of consenting learners |
| `joinClass` | Learner | Joins with a code, with an explicit consent choice |
| `listMyClassMemberships`, `leaveClass` | Learner | Memberships; leaving withdraws consent at once |

## 2. Learner report

Each misconception met in a resolved PRACTICE or CLASS hunt appears once, with its **best** result:

| Result | From outcomes | Meaning for the learner |
| --- | --- | --- |
| `MASTERED` | `SPOTTED_AND_FIXED` | You can find this error and explain it away |
| `DETECTED_NOT_CORRECTED` | `SPOTTED_NOT_FIXED` | You can see it but not yet teach it: revise the explanation |
| `BLIND_SPOT` | `MISSED`, `ABANDONED` | You did not see it: this is a real gap |

- A misconception never met is never listed: listing it would reveal titles before play.
- A later better result replaces a worse one; `timesPlayed` counts all resolved hunts on it.
- `recommendedTopicIds`: topics of blind spots first, then of detected-not-corrected ones, each group most recently played first, without repeats, ten at most.
- Order of `misconceptions`: most recently played first.
- `subjectId` restricts the list, the totals and the recommendations to that subject.
- `totals.hunts` counts resolved hunts (`timesPlayed` summed); the other totals count misconceptions by best result.
- `ETag` is taken from the content without `generatedAt`: it changes when a counted hunt resolves.
- TRIAL hunts are never counted.

## 3. Classes

- An instructor creates a class and shares its 6-character `joinCode` (no 0, O, 1, I).
- A learner joins with `consentToShareResults` true or false. The choice is shown in plain words in the three languages before joining.
- A hunt counts for a class only when started with that `classId` (mode CLASS). Personal practice stays private even for members.
- Membership limit: S-08.

## 4. Class report and privacy

| Part | Who is included | Rule |
| --- | --- | --- |
| `misconceptions[]` | Every member's CLASS hunts | `plays`, `spottedPercent`, `fixedPercent`; a misconception with fewer than 5 plays is **not listed**, so that a single learner's result cannot be inferred |
| `learners[]` | Consenting members only | Display name and totals; never conversations, never diagnoses |
| Counts | All members | `memberCount`, `consentingMemberCount` |

Percentages are integers, rounded half up on the server. `spottedPercent` counts SPOTTED_AND_FIXED and SPOTTED_NOT_FIXED plays; `fixedPercent` counts SPOTTED_AND_FIXED only.

- Only current members count: a learner who leaves takes their CLASS plays out of the aggregates at once.
- `misconceptions[]`: the biggest gaps first (lowest `spottedPercent`, then most plays).
- `learners[]`: best result per misconception among the learner's CLASS hunts of this class, ordered by name. A consenting learner without a display name is not listed (the contract requires a name); the join screen asks for one when the learner chooses to share.
- The report is computed on read, never cached.
- **Order of checks for `joinClass`**: code (`CLASS_JOIN_CODE_INVALID`), membership (`ALREADY_CLASS_MEMBER`), limit (`CLASS_FULL`), with the class row locked.

## 5. Events

| Action | Events |
| --- | --- |
| Hunt resolved (PRACTICE or CLASS) | `report.updated` to the learner |
| `joinClass` | `class.member_joined` to the instructor |

## 6. Required tests

- Best result kept across several hunts on the same misconception.
- An unmet misconception never appears, in any field.
- Class report: a misconception with 4 plays hidden, with 5 shown; a non-consenting learner never appears in `learners`; leaving removes the learner at once.
- 50 parallel joins with one seat left: one success.
- An instructor reading another instructor's class: 404.
