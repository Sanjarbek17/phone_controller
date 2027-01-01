"""Teaches the model our examples.

  python train.py --model base --out trained
"""
import argparse
import json
import math
import random
import time

import torch
from transformers import AutoModelForCausalLM, AutoTokenizer

from exam import score
from prompt import build_answer, build_prompt

IGNORE = -100  # PyTorch skips these positions when it measures the mistake


def encode(tokenizer, row):
    prompt = tokenizer(build_prompt(row["pages"], row["command"]))["input_ids"]
    answer = tokenizer(build_answer(row["pages"], row["want"]), add_special_tokens=False)["input_ids"]
    # Only the answer is graded. The prompt is something the model reads, not something it must write.
    return prompt + answer, [IGNORE] * len(prompt) + answer


def grouped(rows, size, tokens):
    """Groups examples of similar length: at most `size` examples and `tokens` tokens together.

    Memory use follows the total length, so a group of long page lists must be smaller.
    """
    groups, group = [], []
    for row in sorted(rows, key=lambda r: len(r[0]) + random.random() * 20, reverse=True):
        longest = len(group[0][0]) + 20 if group else 0
        if group and (len(group) == size or longest * (len(group) + 1) > tokens):
            groups.append(group)
            group = []
        group.append(row)
    groups.append(group)
    random.shuffle(groups)
    return groups


def batches(groups):
    for group in groups:
        longest = max(len(ids) for ids, _ in group)
        # Padding goes in front, so every answer sits at the end and can be cut out in one slice.
        yield (
            torch.tensor([[0] * (longest - len(ids)) + ids for ids, _ in group]).cuda(),
            torch.tensor([[IGNORE] * (longest - len(labels)) + labels for _, labels in group]).cuda(),
            torch.tensor([[0] * (longest - len(ids)) + [1] * len(ids) for ids, _ in group]).cuda(),
        )


def mistake(model, ids, labels, mask):
    """How wrong the model's answers are. 0 would be perfect."""
    answer = int((labels != IGNORE).sum(1).max())
    positions = (mask.cumsum(1) - 1).clamp(min=0)
    # The model has 262,144 possible next tokens for every position, so scoring the whole prompt
    # would fill the graphics card. Score only the end, where the answer is.
    logits = model(input_ids=ids, attention_mask=mask, position_ids=positions, logits_to_keep=answer + 1).logits
    # The output at one position is the guess for the next one, so shift by one.
    return torch.nn.functional.cross_entropy(logits[:, :-1].float().flatten(0, 1), labels[:, -answer:].flatten(), ignore_index=IGNORE)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--model", default="base")
    p.add_argument("--out", default="trained")
    p.add_argument("--epochs", type=int, default=3)
    p.add_argument("--batch", type=int, default=16)
    p.add_argument("--tokens", type=int, default=2000)
    p.add_argument("--lr", type=float, default=3e-5)
    args = p.parse_args()
    random.seed(7)
    torch.manual_seed(7)
    torch.cuda.set_per_process_memory_fraction(0.5)  # other programs share this graphics card

    tokenizer = AutoTokenizer.from_pretrained(args.model)
    model = AutoModelForCausalLM.from_pretrained(args.model, dtype=torch.float32).cuda()
    train = [encode(tokenizer, json.loads(line)) for line in open("train.jsonl")]
    dev = [json.loads(line) for line in open("dev.jsonl")]
    known, new = ([r for r in dev if r["group"] == g] for g in ("known apps", "practice apps"))

    optimizer = torch.optim.AdamW(model.parameters(), lr=args.lr, weight_decay=0.01)
    rounds = [grouped(train, args.batch, args.tokens) for _ in range(args.epochs)]
    steps = sum(len(groups) for groups in rounds)
    warmup = steps // 20
    # Start gently, then take smaller and smaller steps towards the end.
    schedule = torch.optim.lr_scheduler.LambdaLR(
        optimizer, lambda s: (s + 1) / warmup if s < warmup else 0.5 * (1 + math.cos(math.pi * (s - warmup) / (steps - warmup)))
    )
    print(f"{len(train)} examples, {steps} steps")
    print(f"before training: known apps {score(model, tokenizer, known)[0]:.0%}, practice apps {score(model, tokenizer, new)[0]:.0%}", flush=True)
    best, step, started = -1, 0, time.time()
    for epoch, groups in enumerate(rounds, 1):
        model.train()
        for ids, labels, mask in batches(groups):
            with torch.autocast("cuda", dtype=torch.bfloat16):
                loss = mistake(model, ids, labels, mask)  # how wrong was it?
            loss.backward()                                            # which numbers caused it?
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optimizer.step()                                           # nudge those numbers
            schedule.step()
            optimizer.zero_grad()
            step += 1
            if step % 100 == 0 or step == 1:
                print(f"step {step}/{steps} loss {loss.item():.4f} {time.time() - started:.0f}s", flush=True)
        right = score(model, tokenizer, new)[0]  # unseen apps decide, known apps only show memorizing
        print(f"round {epoch}: known apps {score(model, tokenizer, known)[0]:.0%}, practice apps {right:.0%}, graphics memory {torch.cuda.max_memory_allocated() / 1e9:.1f} GB", flush=True)
        if right > best:
            best = right
            model.save_pretrained(args.out)
            tokenizer.save_pretrained(args.out)
    print(f"saved the best round ({best:.0%}) in {args.out}")


if __name__ == "__main__":
    main()
