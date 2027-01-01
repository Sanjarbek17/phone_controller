---
tags: [learning, training-a-small-ai]
order: 6
---
# Onto the phone

> [!summary]
> The trained model is made smaller, put into one file, and run on the phone's own processor. No internet, no graphics card.

```mermaid
flowchart LR
    A["trained/<br/>the full model"] -->|convert_hf_to_gguf.py| B["model.gguf<br/>292 MB"]
    B -->|cable| C["phone<br/>llama-server"]
    C --> D["about 1 to 2 seconds<br/>per command"]
```

**Quantizing** is the step that makes it smaller. Each weight is stored as a whole number from -127 to 127 (one byte), together with one shared scale for a small block of weights. A little accuracy is lost, so the exam must be repeated **on the phone**, with the file the phone really uses.

> [!example] Squeezing four weights
> Weights `0.50, -1.27, 0.03, 0.90`. The biggest is 1.27, so the scale is 1.27 / 127 = 0.01.
> Stored: `50, -127, 3, 90`. Back again: `0.50, -1.27, 0.03, 0.90`.
> Real weights rarely fit this well, so they come back slightly different.
> Run it: `python3 "examples/06 Quantize.py"` ([[examples/06 Quantize.py]])

> [!tip] Why it is quick
> The page list is the long part of the text, and it is the same for every command in an app. The phone keeps it in memory and only reads your new sentence. You see it in `cache_prompt` in `training/exam.py`.

← [[05 Learning Or Memorizing]] · [[07 Do It Yourself]] →
