---
tags: [learning, training-a-small-ai]
order: 6
---
# Onto the phone

> [!summary]
> The trained model is made smaller, put into one file, and run on the phone's own processor. No internet, no graphics card.

```mermaid
flowchart LR
    A["matcher/<br/>91 MB"] -->|export_match.py| B["matcher.onnx<br/>24 MB"]
    B -->|inside the app| C["Handsfree<br/>PageFinder.kt"]
    C --> D["0.03 seconds<br/>per sentence"]
```

**Quantizing** is the step that makes it smaller. Each weight is stored as a whole number from -127 to 127 (one byte), together with one shared scale for a small block of weights. A little accuracy is lost, so the exam must be repeated **on the phone**, with the file the phone really uses.

> [!example] Squeezing four weights
> Weights `0.50, -1.27, 0.03, 0.90`. The biggest is 1.27, so the scale is 1.27 / 127 = 0.01.
> Stored: `50, -127, 3, 90`. Back again: `0.50, -1.27, 0.03, 0.90`.
> Real weights rarely fit this well, so they come back slightly different.
> Run it: `python3 "examples/06 Quantize.py"` ([[examples/06 Quantize.py]])

> [!tip] Why it is quick
> The pages of an app don't change, so the phone keeps their points and only calculates your new sentence. You see it in `points` in `PageFinder.kt`.

> [!warning] Two ways it can go wrong without an error
> - **Shrinking badly.** One way of shrinking gave another page for about 1 in 25 sentences. The one we use agreed on all 256. Always compare with the original model.
> - **Cutting text differently.** The phone must cut a sentence into the same tokens as the training did. `PageFinderTest.kt` checks that.

This is the comparing model from [[08 Comparing Instead Of Writing]]. The writing model never passed the exam, so it never went into the app.

← [[05 Learning Or Memorizing]] · [[07 Do It Yourself]] →
