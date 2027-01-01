"""Trains the comparing model: pulls a sentence towards its page and away from the other pages in the list.

  python train_match.py --model minilm --out matcher
"""
import argparse
import json
import random

import torch

from match import Matcher, best_limit, choose

SCALE = 20  # closeness runs from -1 to 1; this spreads it out so the right page can clearly win


def mistake(matcher, nothing, rows):
    """Cross-entropy over the pages of each row plus one extra choice: do nothing."""
    texts, spans = [], []
    for r in rows:
        start = len(texts)
        texts.append(r["command"])
        texts += [title for title, _ in r["pages"]]
        texts += [f"{title}. {about}" if about else title for title, about in r["pages"]]
        spans.append((start, len(r["pages"])))
    unique = {t: i for i, t in enumerate(dict.fromkeys(texts))}
    points = matcher.points(list(unique))[torch.tensor([unique[t] for t in texts]).cuda()]
    total = 0
    for (start, n), r in zip(spans, rows):
        said, titles, full = points[start], points[start + 1:start + 1 + n], points[start + 1 + n:start + 1 + 2 * n]
        close = torch.maximum(titles @ said, full @ said)
        want = n if r["want"] is None else [t for t, _ in r["pages"]].index(r["want"])
        total = total + torch.nn.functional.cross_entropy(torch.cat([close, nothing]) * SCALE, torch.tensor(want).cuda())
    return total / len(rows)


def check(matcher, dev):
    matcher.model.eval()
    close = [matcher.closeness(r["pages"], r["command"]) for r in dev]
    limit = best_limit(dev, close)
    answers = choose(dev, close, limit)
    share = {}
    for group in ("known apps", "practice apps"):
        right = [a == r["want"] for a, r in zip(answers, dev) if r["group"] == group]
        share[group] = sum(right) / len(right)
    return share, limit


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--model", default="minilm")
    p.add_argument("--out", default="matcher")
    p.add_argument("--epochs", type=int, default=4)
    p.add_argument("--batch", type=int, default=32)
    p.add_argument("--lr", type=float, default=2e-5)
    args = p.parse_args()
    random.seed(7)
    torch.manual_seed(7)
    torch.cuda.set_per_process_memory_fraction(0.5)
    matcher = Matcher(args.model)
    nothing = torch.nn.Parameter(torch.tensor([0.3]).cuda())  # how close is close enough, also learned
    optimizer = torch.optim.AdamW([{"params": matcher.model.parameters()}, {"params": [nothing], "lr": 1e-3, "weight_decay": 0}], lr=args.lr)
    train = [json.loads(line) for line in open("train.jsonl")]
    dev = [json.loads(line) for line in open("dev.jsonl")]
    steps = args.epochs * (len(train) // args.batch)
    schedule = torch.optim.lr_scheduler.LambdaLR(optimizer, lambda s: min((s + 1) / 100, 1 - s / (steps + 1)))

    def show(name):
        share, limit = check(matcher, dev)
        print(f"{name}: known apps {share['known apps']:.0%}, practice apps {share['practice apps']:.0%}, limit {limit}", flush=True)
        return share["practice apps"]

    best = show("before training")
    for epoch in range(1, args.epochs + 1):
        matcher.model.train()
        random.shuffle(train)
        for i in range(0, len(train) - args.batch + 1, args.batch):
            loss = mistake(matcher, nothing, train[i:i + args.batch])
            loss.backward()
            torch.nn.utils.clip_grad_norm_(matcher.model.parameters(), 1.0)
            optimizer.step()
            schedule.step()
            optimizer.zero_grad()
        right = show(f"round {epoch}, loss {loss.item():.2f}")
        if right > best:
            best = right
            matcher.model.save_pretrained(args.out)
            matcher.tokenizer.save_pretrained(args.out)
            print("  saved")


if __name__ == "__main__":
    main()
