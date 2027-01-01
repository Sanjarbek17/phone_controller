"""The comparing model: turns a sentence and every page into points and picks the closest page.

It writes nothing, so it cannot invent a page. If even the closest page is too far away, it does nothing.

  python match.py minilm              # practice apps only
  python match.py minilm --exam       # the real exam; use it rarely
"""
import argparse
import json

import torch
from transformers import AutoModel, AutoTokenizer

from exam import report


class Matcher:
    def __init__(self, folder):
        self.tokenizer = AutoTokenizer.from_pretrained(folder)
        self.model = AutoModel.from_pretrained(folder, dtype=torch.float32).cuda()

    def points(self, texts):
        """One point (a list of 384 numbers, length 1) per text: the average over its tokens."""
        batch = self.tokenizer(texts, padding=True, truncation=True, max_length=64, return_tensors="pt").to("cuda")
        out = self.model(**batch).last_hidden_state
        mask = batch["attention_mask"].unsqueeze(-1)
        return torch.nn.functional.normalize((out * mask).sum(1) / mask.sum(1), dim=-1)

    def closeness(self, pages, command):
        """How close the command is to each page, 1 is identical. A page counts by its better text."""
        with torch.no_grad():
            said = self.points([command])
            titles = self.points([title for title, _ in pages]) @ said[0]
            full = self.points([f"{title}. {about}" if about else title for title, about in pages]) @ said[0]
        return torch.maximum(titles, full)


def choose(rows, close, limit):
    """limit: the closest page must be at least this close, otherwise do nothing."""
    return [r["pages"][int(c.argmax())][0] if float(c.max()) >= limit else None for r, c in zip(rows, close)]


def best_limit(rows, close):
    """The limit that gives the most right answers. Only ever call this with practice data."""
    limits = [i / 100 for i in range(0, 90)]
    return max(limits, key=lambda l: sum(a == r["want"] for a, r in zip(choose(rows, close, l), rows)))


def main():
    p = argparse.ArgumentParser()
    p.add_argument("model")
    p.add_argument("--exam", action="store_true")
    args = p.parse_args()
    matcher = Matcher(args.model)
    matcher.model.eval()

    dev = [json.loads(line) for line in open("dev.jsonl")]
    close = [matcher.closeness(r["pages"], r["command"]) for r in dev]
    limit = best_limit(dev, close)
    first = [r["pages"][int(c.argmax())][0] == r["want"] for r, c in zip(dev, close) if r["group"] == "practice apps" and r["want"]]
    print(f"limit {limit}; practice apps without any limit: right page {sum(first)}/{len(first)}")
    rows = dev
    if args.exam:
        rows = [json.loads(line) for line in open("exam.jsonl")]
        close = [matcher.closeness(r["pages"], r["command"]) for r in rows]
    report(rows, choose(rows, close, limit))


if __name__ == "__main__":
    main()
