---
tags: [learning, training-a-small-ai]
order: 4
---
# The exam

> [!summary]
> A model that is tested on its own training sentences always looks good. Only questions it has never seen tell you the truth.

We keep three separate groups:

| Group | Used for | Who sees it |
|---|---|---|
| training | changing the weights | the model |
| practice (`dev.jsonl`) | choosing between rounds and ideas | you, as often as you like |
| exam (`exam.jsonl`) | the final grade | you, as rarely as possible |

Why not just use the exam all the time? Because every time you change something *because of* the exam, you teach it to the exam through yourself. Slowly the grade stops meaning anything.

Our exam has two parts. **Settings** asks new sentences about known pages. **New apps** uses two whole apps, Clock and Food delivery, that were never in the training. The second part is the one that matters for new maps.

> [!example] A leak we found
> "show connected devices" is an exam question. The training data contained "**hey**, show connected devices".
> A simple comparison says these are different sentences. For the model they are the same.
> `core` (`training/make_data.py:39`) removes the polite words first, so both become `show connected devices` and the copy is thrown out.
> Run it: `python3 "examples/04 Leak.py"` ([[examples/04 Leak.py]])

> [!warning]
> If a grade suddenly looks too good, look for a leak before you celebrate.

← [[03 One Training Step]] · [[05 Learning Or Memorizing]] →
