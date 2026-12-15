# Module Misconceptions

The bank of hidden beliefs. Curated ones seed the catalogue; instructors add the ones they really see in their courses (BR-13). Nothing reaches a learner before an administrator approves it.

## 1. Operations

| operationId | Role | Effect |
| --- | --- | --- |
| `createMisconception` | Instructor | DRAFT; only topic, language, difficulty, title and belief required |
| `listMyMisconceptions`, `getMisconception` | Author | Own misconceptions only |
| `updateMisconception` | Author | DRAFT or REJECTED; a REJECTED one returns to DRAFT |
| `archiveMisconception` | Author | Deletes a DRAFT or REJECTED; archives a PUBLISHED |
| `submitMisconception` | Author | Completeness check, DRAFT to IN_REVIEW |
| `createTrialHunt` | Author | Plays the misconception at any status, never counted |
| `listReviewQueue` | Administrator | IN_REVIEW, oldest first |
| `decideMisconceptionReview` | Administrator | APPROVE to PUBLISHED, REJECT with a reason |

## 2. State machine

```mermaid
stateDiagram-v2
  [*] --> DRAFT: createMisconception
  DRAFT --> IN_REVIEW: submitMisconception
  IN_REVIEW --> PUBLISHED: APPROVE
  IN_REVIEW --> REJECTED: REJECT with reason
  REJECTED --> DRAFT: updateMisconception
  PUBLISHED --> ARCHIVED: archiveMisconception
  DRAFT --> [*]: archiveMisconception (deleted)
  REJECTED --> [*]: archiveMisconception (deleted)
  ARCHIVED --> [*]
```

A PUBLISHED misconception is not edited: a correction is a new misconception and the old one is archived. Hunts already played keep pointing at the version they used.

Deleting a DRAFT or REJECTED misconception also deletes its author's trial hunts, in the same transaction: no other hunt can point at it, since only PUBLISHED misconceptions are drawn.

- **Order of checks for `updateMisconception`**: ownership (`NOT_FOUND`), status (`MISCONCEPTION_NOT_EDITABLE`), `If-Match` (`VERSION_MISMATCH`), the merged content (`VALIDATION_FAILED`), topic (`TOPIC_NOT_AVAILABLE`). A REJECTED misconception keeps its rejection reason visible until it is submitted again.
- **Order of checks for `createTrialHunt`**: ownership (`NOT_FOUND`), topic, difficulty and no class (`VALIDATION_FAILED`), completeness (`MISCONCEPTION_INCOMPLETE`), unresolved hunts (`ACTIVE_HUNT_LIMIT_REACHED`), daily quota (`DAILY_HUNT_QUOTA_REACHED`). A trial counts in the daily quota like any hunt.

## 3. What makes a good misconception

Submission requires, beyond the draft fields: `correctConception`, `whyTempting`, at least one symptom and one hint (`MISCONCEPTION_INCOMPLETE` lists what is missing in `errors`). A trial hunt needs the same, so that it can be judged and revealed. One hint per level. Review checks:

| Check | Reason code if it fails |
| --- | --- |
| The belief is wrong and the correct conception is right, as taught in the course | `INACCURATE` |
| A student could really hold it: it has a reason (`whyTempting`), not just an error | `TOO_OBVIOUS` |
| It is one belief, not two | `INCOMPLETE` |
| Not already in the bank | `DUPLICATE` |
| No offensive, political or personal content | `UNSAFE_CONTENT` |
| Hints point at the area without stating the belief | `INCOMPLETE` |

Before approving, the reviewer plays it as a trial hunt or reads the instructor's trial transcript.

## 4. Examples of good entries

| Subject | Title | Why tempting |
| --- | --- | --- |
| Programming | Assignment copies the list | Reassigning numbers never affects the other name |
| Statistics | Correlation proves causation | Everyday reasoning links events that happen together |
| Physics | Heavier objects fall faster | Air resistance makes a feather fall slower than a stone |
| Economics | Printing money makes a country richer | More money looks like more wealth for one person |

## 5. Events

| Action | Events |
| --- | --- |
| `submitMisconception` | `admin.review_submitted` to administrators |
| `decideMisconceptionReview` | `misconception.review_decided` to the author |

## 6. Required tests

- Every forbidden transition refused (`MISCONCEPTION_NOT_EDITABLE`, `MISCONCEPTION_NOT_IN_REVIEW`).
- Incomplete submission lists every missing field.
- A DRAFT or REJECTED misconception is never drawn by `createHunt`; an ARCHIVED one is never drawn again.
- An instructor reading another instructor's misconception: 404.
- Review decision writes its audit entry in the same transaction.
