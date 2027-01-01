---
tags: [learning, training-a-small-ai]
order: 3
---
# One training step

> [!summary]
> Guess, measure the mistake, find which numbers caused it, nudge them. Repeat thousands of times.

```mermaid
flowchart LR
    A["Guess<br/>page_2: 60%<br/>page_3: 30%"] --> B["Mistake<br/>page_3 was right<br/>loss 1.2"]
    B --> C["Blame<br/>which weights<br/>caused it?"]
    C --> D["Nudge<br/>change them<br/>a tiny bit"]
    D -->|next examples| A
```

The whole idea is a few lines in `main` of `training/train.py`:

```python
loss = mistake(model, ids, labels, mask)  # how wrong was it?
loss.backward()                           # which numbers caused it?
optimizer.step()                          # nudge those numbers
```

- **Loss** is the size of the mistake. It is small when the right token got a high chance, and 0 would be perfect.
- **Learning rate** (`--lr`) is the size of the nudge. Too big and the model forgets what Google taught it. Too small and it learns nothing. We use 0.00003.
- **Epoch** means one round through all examples. We do 3.

Only the answer is graded. `encode` (`training/train.py:20`) marks the prompt with `-100`, which means "don't count this". The model should read your sentence, not learn to write it.

> [!example] The smallest possible training
> One weight `w = 0`. Input 2, right answer 6, so `w` should become 3.
> Step 1: guess 0, mistake 36, nudge → `w = 1.2`. Step 2: guess 2.4, mistake 12.96 → `w = 1.92`.
> After ten steps `w` is almost 3. Our model does the same with 268 million weights.
> Run it: `python3 "examples/03 Training Step.py"` ([[examples/03 Training Step.py]])

> [!warning] Our real problem: memory
> The first three tries ran out of graphics memory. Scoring every position means 262,144 scores for each token of the prompt, and long page lists were all in one group. The fix: score only the answer (`mistake`, `training/train.py:55`), and limit each group by total length (`grouped`, `training/train.py:27`).

← [[02 Writing Examples]] · [[04 The Exam]] →
