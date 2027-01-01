---
tags: [learning, training-a-small-ai]
order: 0
---
# Training a small AI

> [!summary]
> Your phone needs a small AI that hears "the clock is wrong" and opens **Date & time**.
> This course shows how we taught it that, using the real scripts in `training/`.

We did not build an AI from zero. We took a finished small model from Google ([[FunctionGemma]], 270 million numbers) and showed it thousands of examples of our one job. That is called **fine-tuning**.

```mermaid
flowchart LR
    A["apps.txt<br/>pages and sentences"] -->|make_data.py| B["train.jsonl<br/>thousands of examples"]
    A -->|make_data.py| E["exam.jsonl<br/>90 secret questions"]
    M["base model<br/>from Google"] --> T["train.py<br/>on the graphics card"]
    B --> T
    T --> N["trained model"]
    N --> X["exam.py<br/>did it learn?"]
    E --> X
    N -->|convert| G["file for the phone"]
```

## Read in this order

1. [[01 What The Model Does]]
2. [[02 Writing Examples]]
3. [[03 One Training Step]]
4. [[04 The Exam]]
5. [[05 Learning Or Memorizing]]: the most important one, with our real mistake
6. [[06 Onto The Phone]]
7. [[07 Do It Yourself]]: the exact commands
8. [[08 Comparing Instead Of Writing]]: the smaller model that did better
9. [[90 Quiz]]

> [!example] The toy data used in every note
> An app with three pages: **Bluetooth**, **Display**, **Date & time**.
> You say: "the clock is wrong". The right answer is **Date & time**.

Track yourself in [[Learned]]. What we skipped is in [[To Learn]].
