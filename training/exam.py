"""Gives a model the exam.

  python exam.py trained                     # on the server, straight from the trained folder
  python exam.py http://127.0.0.1:18080      # a llama-server, for example the one on the phone
"""
import json
import sys
import time
import urllib.request

from prompt import build_prompt, read_answer


def score(model, tokenizer, rows, size=32):
    """Returns (share right, list of answers)."""
    import torch
    model.eval()
    tokenizer.padding_side = "left"
    stop = [tokenizer.convert_tokens_to_ids(t) for t in ("<end_of_turn>", "<end_function_call>")]
    answers = []
    for i in range(0, len(rows), size):
        part = rows[i:i + size]
        batch = tokenizer([build_prompt(r["pages"], r["command"]) for r in part], return_tensors="pt", padding=True).to("cuda")
        with torch.no_grad(), torch.autocast("cuda", dtype=torch.bfloat16):
            out = model.generate(**batch, max_new_tokens=32, do_sample=False, eos_token_id=stop, pad_token_id=0, top_p=None, top_k=None)
        texts = tokenizer.batch_decode(out[:, batch["input_ids"].shape[1]:], skip_special_tokens=False)
        answers += [read_answer(t, r["pages"]) for t, r in zip(texts, part)]
    return sum(a == r["want"] for a, r in zip(answers, rows)) / len(rows), answers


def ask_server(url, row):
    body = {"prompt": build_prompt(row["pages"], row["command"]), "n_predict": 32, "temperature": 0,
            "cache_prompt": True, "stop": ["<end_function_call>", "<end_of_turn>"]}
    request = urllib.request.Request(url + "/completion", json.dumps(body).encode(), {"Content-Type": "application/json"})
    return read_answer(json.load(urllib.request.urlopen(request, timeout=120))["content"], row["pages"])


def report(rows, answers):
    for group in dict.fromkeys(r["group"] for r in rows):
        pairs = [(r, a) for r, a in zip(rows, answers) if r["group"] == group]
        pages = [(r, a) for r, a in pairs if r["want"] is not None]
        nothing = [(r, a) for r, a in pairs if r["want"] is None]
        print(f"{group}: right page {sum(a == r['want'] for r, a in pages)}/{len(pages)}, "
              f"correctly did nothing {sum(a is None for r, a in nothing)}/{len(nothing)}")
        for r, a in pairs:
            if a != r["want"]:
                print(f"   MISS {r['command']!r}: chose {a or 'nothing'}, should be {r['want'] or 'nothing'}")


def main():
    rows = [json.loads(line) for line in open("exam.jsonl")]
    target = sys.argv[1]
    if target.startswith("http"):
        answers, times = [], []
        for row in rows:
            started = time.time()
            answers.append(ask_server(target, row))
            times.append(time.time() - started)
        print(f"usual time per command: {sorted(times)[len(times) // 2]:.1f}s, slowest {max(times):.1f}s")
    else:
        import torch
        from transformers import AutoModelForCausalLM, AutoTokenizer
        model = AutoModelForCausalLM.from_pretrained(target, dtype=torch.float32).cuda()
        answers = score(model, AutoTokenizer.from_pretrained(target), rows)[1]
    report(rows, answers)


if __name__ == "__main__":
    main()
