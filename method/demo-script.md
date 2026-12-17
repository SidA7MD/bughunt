# Demo script

The jury demo of Bug Hunt, about six minutes, then questions. It shows the main path of `method/tests.md` section 4: sign in, start a hunt, teach, diagnose (partial, then match), correct, AHA, debrief, report.

## The AI budget decides the rehearsals

The Gemini free tier allows 20 requests a day per Flash model (ADR 0014). One demo hunt uses about 7 Flash requests: one student reply per turn, one judge call per diagnosis, a judge call and the AHA reply for the correction (the leak guard uses Flash-Lite, counted apart). That is **two live hunts a day**.

- Rehearse on the local staging stack with the stub provider (`deploy/README.md`), as often as needed. The automated rehearsal is `web/e2e-staging/demo.spec.ts`: the same path on the production build, network throttled to 3G. It passes in about 20 s with no console error and no security-policy violation.
- Before the demo day, put the new key in `.env` (no code change). Do one live dry run, the day before, then keep the rest for the jury.
- Do not run `LiveEvalTest` or any other live call on the demo day.

## Before going on stage

| Check | How |
| --- | --- |
| Production build reachable | The learner address opens the sign-in screen |
| Provider configured | `BUGHUNT_LLM_PROVIDER=gemini`, key and model codes set; a turn does not answer 503 |
| Quota left | No live call yet today, apart from the dry run |
| Browser | A clean profile, zoom 125 %, notifications off, the address bar hidden in presentation mode |
| Phone hotspot | Ready as a second network |
| Accounts | A fresh e-mail address for the live hunt; a second account that already played a few hunts, for the report |

## On stage

| Minute | Screen | What to do | What to say |
| --- | --- | --- | --- |
| 0:00 | Sign-in | Enter the fresh address, Continue | "No password, no code: the jury signs in with any address." |
| 0:20 | Start | Read the rules aloud: messages, tries, hints | "An AI classmate holds one wrong belief. You must find it, then fix it." |
| 0:40 | Start a hunt | Programming, Variables and references, Easy, French or Arabic | "Every text is in Arabic, French and English, the student too." |
| 1:00 | Hunt | Ask: "Si j'écris `b = a` puis `b.append(4)`, que contient `a` ?" | "Watch the answer: it applies its belief without saying it." |
| 1:40 | Hunt | One more question that makes the belief show, then point at the hidden-bug icon | "The belief is never sent to the browser before the end." |
| 2:30 | Name the bug | A vague statement first, to show the partial verdict | "The judge answers with codes, never with text that could leak." |
| 3:10 | Name the bug | The precise belief: "Tu crois que `b = a` copie la liste" | "Found. Now teaching starts again: fix it." |
| 3:40 | Correction | Explain that both names point to the same list, with a short example | "It only gives in to an explanation, not to an order." |
| 4:20 | AHA | Let the reaction show | |
| 4:40 | Debrief | The belief revealed, the turn where it showed, the score | "What the learner missed is now visible, with why it was tempting." |
| 5:20 | Report | Switch to the second account | "Mastered, spotted but not fixed, blind spots: what to practise next." |
| 5:50 | | Close | "Instructors add the beliefs they see in their own courses; an administrator reviews each one." |

## When something goes wrong

| Problem | Answer |
| --- | --- |
| The venue network is slow | Switch to the hotspot. The app is built for weak networks: a message sent twice is one turn, and a lost answer is fetched again. |
| A reply takes long | Say what the screen says ("the student is thinking"); the turn is never lost. |
| A turn answers "the student is unavailable" (503) | The provider is down or the quota is spent: play the second account's finished hunt from its debrief, and show the report. |
| The student states its belief outright | Report the reply with the flag button: it shows the administrator path. |
