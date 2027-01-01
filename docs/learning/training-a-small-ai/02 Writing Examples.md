---
tags: [learning, training-a-small-ai]
order: 2
---
# Writing examples

> [!summary]
> The examples decide almost everything. The training code is short and nearly always the same.

One line of `training/apps.txt` holds a page, what it is for, and the ways people ask for it:

```text
Date & time | Set the clock, date and time zone | my phone is one hour behind; use the 24 hour format; ...
```

`make_data.py` turns each sentence into several training examples. Three tricks matter.

**1. Change everything that should not matter.** `some_pages` (`training/make_data.py:50`) takes a random part of the pages in a random order. `vary` (`training/make_data.py:44`) sometimes adds "please" or removes capitals, because speech has none.

**2. Teach it to say no.** About 30% of the examples have the answer "No page for that." Without them, the model would open something for every sentence, even "tell me a joke".

**3. Mix easy and hard.** "open bluetooth" is easy. "hook up my wireless earbuds" never mentions the page. The model needs both.

> [!example] One sentence, three examples
> "the clock is wrong" can become:
>
> | Page list | Sentence | Answer |
> |---|---|---|
> | Bluetooth, Display, Date & time | the clock is wrong | `page_3` |
> | Date & time, Bluetooth | hey, the clock is wrong | `page_1` |
> | Bluetooth, Display | tell me a joke | No page for that. |
>
> The answer changes with the list, so the model has to read it.
> Run it: `python3 "examples/02 Examples.py"` ([[examples/02 Examples.py]])

> [!tip]
> When the AI gets something wrong on your phone, the first fix is usually a few new sentences in `apps.txt`, not new code.

← [[01 What The Model Does]] · [[03 One Training Step]] →
