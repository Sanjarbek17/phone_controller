---
tags: [learning, training-a-small-ai]
order: 1
---
# What the model does

> [!summary]
> A language model does one thing: it reads text and guesses the next piece. Everything else is built on that.

## Background (skip it if you know this)

- Text is cut into small pieces called **tokens**. "Bluetooth" may be one token, a rare word may be three.
- The model is a big pile of numbers, called **weights**. Ours has 268 million.
- Text goes in, gets multiplied with the weights many times, and out comes **one score for every possible next token**. This model knows 262,144 tokens, so it gives 262,144 scores.
- The highest score wins. That token is added to the text, and the model guesses again.

Training changes the weights. Using the model does not.

## How guessing becomes an action

We give it a text that lists the pages, then your sentence, then "now the model speaks". If it learned well, the most likely continuation is a command our app can read.

`training/prompt.py:8`, `build_prompt` makes that text. For our toy data it is:

```text
<start_of_turn>developer
You are a model that can do function calling with the following functions
  page_1  Open the Bluetooth page. ...
  page_2  Open the Display page. ...
  page_3  Open the Date & time page. ...
<start_of_turn>user
the clock is wrong
<start_of_turn>model
```

The wanted continuation comes from `build_answer` (`training/prompt.py:29`):

```text
<start_function_call>call:page_3{}<end_function_call>
```

> [!example] Scores become a choice
> After `call:page_` the model might score `1` → 0.5, `2` → 1.0, `3` → 4.0.
> Turned into chances, that is 3%, 5% and 93%. It writes `3`, and the app opens page 3, **Date & time**.
> Run it: `python3 "examples/01 Next Token.py"` ([[examples/01 Next Token.py]])

> [!warning] The text must be identical everywhere
> Training, the exam and the phone must use the same text, down to the spaces. That is why all of them call the same `prompt.py`.

← [[00 Start Here]] · [[02 Writing Examples]] →
