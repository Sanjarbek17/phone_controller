---
tags: [learning, training-a-small-ai]
order: 5
---
# Learning or memorizing

> [!summary]
> Our first training looked great and was useless for new apps. This is the most common trap in training, and it has a name: **overfitting**.

## What happened

In the first version every page kept its name in the answer: `open_date_time`, `open_homework`. We trained, and tested:

| Model | Settings (known pages) | New apps | "Do nothing" in new apps |
|---|---|---|---|
| Before training, with names | 17 of 20 | 20 of 49 | 12 of 16 |
| First training, with names | 18 of 20 | **17 of 49** | 16 of 16 |
| Second training, with numbers and more apps | 18 of 20 | **23 of 49** | 12 of 16 |

After the first training it answered "the guy was very kind, give him something" with `open_homeworkhomework...`. There is no homework page in a food app. It came from the School example.

**Why:** each sentence always had the same answer. The model could learn "this sentence → that name" and never look at the list. That is a shortcut, and training always finds the shortcut.

**The fix:** remove the shortcut. Pages became `page_1`, `page_2`, shuffled each time, so the same sentence has a different answer in every example. See `build_prompt` in `training/prompt.py:8`. We also doubled the number of apps.

> [!example] The memorizer and the reader
> Training: "the clock is wrong" → **Date & time**. Now a new app has the pages **Alarm** and **World clock**, and you say "what time is it in Tokyo".
> The memorizer looks for a sentence it knows, finds the closest one, and answers **Date & time**, a page that isn't there.
> The reader compares the sentence with the pages in front of it and picks **World clock**.
> Run it: `python3 "examples/05 Memorizing.py"` ([[examples/05 Memorizing.py]])

## How you can see it

Compare known apps with unseen apps after every round:

```text
before:   known 46%   practice 34%
round 1:  known 78%   practice 59%
round 2:  known 94%   practice 57%   <- known goes up, unseen does not
round 3:  known 93%   practice 61%
```

After round 1 it mostly memorized. More rounds would not help.

> [!warning] It still did not pass
> Our goal for new apps was 9 of 10, and we got 23 of 49. Removing the shortcut helped, but this small model still does not connect "boil the eggs for eight minutes" with Countdown well enough. A negative result like this is normal, and it is why the exam exists.

← [[04 The Exam]] · [[06 Onto The Phone]] →
