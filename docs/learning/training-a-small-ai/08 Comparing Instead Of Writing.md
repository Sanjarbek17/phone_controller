---
tags: [learning, training-a-small-ai]
order: 8
---
# Comparing instead of writing

> [!summary]
> Picking a page from a list does not need a model that writes. A much smaller model that only **compares** did better on the same exam.

An **embedding** model turns a text into a point: a list of 384 numbers. Texts with a similar meaning land close together. So we turn your sentence and every page into points, and take the closest page (`closeness` in `training/match.py`).

```mermaid
flowchart LR
    S["the clock is wrong"] --> P((point))
    A["Date & time"] --> Q((point))
    B["Bluetooth"] --> R((point))
    P ---|close: 0.95| Q
    P ---|far: 0.17| R
```

| On the exam | Writing model, trained | Comparing model, untrained | Comparing model, trained |
|---|---|---|---|
| Settings | 18 of 20 | 19 of 20 | **20 of 20** |
| New apps | 23 of 49 | 30 of 49 | **34 of 49** |
| Did nothing when it should | **17 of 21** | 14 of 21 | 12 of 21 |
| Size | 270 million weights | 23 million | 23 million |

It can never invent a page, because it only chooses from the list. Its weak side is saying no: there is always a closest page, even for "play some music". So we need a **limit**: if the closest page is not close enough, do nothing.

> [!example] The limit, with our toy data
> "the clock is wrong": Date & time 0.95, Display 0.50, Bluetooth 0.17. The limit is 0.3, and 0.95 is above it, so it opens **Date & time**.
> "tell me a joke": the closest is Display with -0.03. That is below 0.3, so it does nothing.
> (Invented numbers. Real ones are closer together.)
> Run it: `python3 "examples/08 Closest Page.py"` ([[examples/08 Closest Page.py]])

Training (`training/train_match.py`) is the same idea as in [[03 One Training Step]]: the sentence is pulled towards its page and pushed away from the others. One round was best. After that the practice score fell, which is [[05 Learning Or Memorizing]] again.

> [!tip] When it is unsure, ask
> On the practice apps the first choice was right 40 of 48 times, but the right page was in the **top two** 44 of 48 times. So "Did you mean X or Y?" repairs half of the mistakes.

> [!warning]
> A high limit blocks nonsense but also blocks real commands. No limit is perfect, so choose what a mistake costs: opening a wrong page is harmless, deleting something is not.

← [[07 Do It Yourself]] · [[90 Quiz]] →
