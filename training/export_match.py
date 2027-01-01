"""Makes the phone version of the comparing model: matcher.onnx (small whole numbers) and vocab.txt.
Also writes tokens.json, which the Android test uses to check that Kotlin cuts text the same way.

  python export_match.py matcher
"""
import json
import sys

import numpy as np
import onnx
import onnxruntime
import torch
from onnxruntime.quantization import QuantType, quantize_dynamic
from onnxruntime.quantization.matmul_nbits_quantizer import MatMulNBitsQuantizer

from match import Matcher


class Points(torch.nn.Module):
    """The model plus the averaging, so the phone gets finished points."""

    def __init__(self, model):
        super().__init__()
        self.model = model

    def forward(self, input_ids, attention_mask):
        out = self.model(input_ids=input_ids, attention_mask=attention_mask, token_type_ids=torch.zeros_like(input_ids)).last_hidden_state
        mask = attention_mask.unsqueeze(-1).to(out.dtype)
        return torch.nn.functional.normalize((out * mask).sum(1) / mask.sum(1), dim=-1)


def main():
    matcher = Matcher(sys.argv[1])
    matcher.model.eval().cpu()
    batch = matcher.tokenizer(["the clock is wrong", "Date & time"], padding=True, return_tensors="pt")
    names = {"input_ids": {0: "texts", 1: "tokens"}, "attention_mask": {0: "texts", 1: "tokens"}}
    torch.onnx.export(Points(matcher.model).eval(), (batch["input_ids"], batch["attention_mask"]), "full.onnx", dynamo=False,
                      input_names=list(names), output_names=["points"], dynamic_axes={**names, "points": {0: "texts"}}, opset_version=17)
    # Word list and multiplications are shrunk in different ways. Plain quantize_dynamic on everything
    # gives the same size, but then about 1 in 25 sentences gets another page than with the original model.
    quantize_dynamic("full.onnx", "words.onnx", weight_type=QuantType.QInt8, op_types_to_quantize=["Gather"])
    small = MatMulNBitsQuantizer(onnx.load("words.onnx"), bits=8, block_size=32, is_symmetric=True, accuracy_level=4)
    small.process()
    small.model.save_model_to_file("matcher.onnx")

    vocab = matcher.tokenizer.get_vocab()
    with open("vocab.txt", "w") as f:
        f.write("\n".join(sorted(vocab, key=vocab.get)) + "\n")

    texts = ["the clock is wrong", "Date & time", "Apps & notifications", "I can't hear my phone ringing!", "Wi‑Fi", "café Ñandú",
             "uninstallable gobbledygook", "Bluetooth, NFC", "  two   spaces ", "24-hour", "привет", "漢字", ""]
    with open("tokens.json", "w") as f:
        json.dump([{"text": t, "ids": matcher.tokenizer(t, truncation=True, max_length=64)["input_ids"]} for t in texts], f, ensure_ascii=False, indent=1)

    # Same answers as the original? Compare which page wins on the practice data.
    session = onnxruntime.InferenceSession("matcher.onnx")
    matcher.model.cuda()
    rows = [json.loads(line) for line in open("dev.jsonl")]
    same, worst = 0, 0.0
    for r in rows:
        titles = [t for t, _ in r["pages"]]
        batch = matcher.tokenizer([r["command"], *titles], padding=True, return_tensors="np")
        points = session.run(None, {k: batch[k] for k in names})[0]
        small = points[1:] @ points[0]
        with torch.no_grad():
            real = matcher.points([r["command"], *titles])
        real = (real[1:] @ real[0]).cpu().numpy()
        same += small.argmax() == real.argmax()
        worst = max(worst, float(np.abs(small - real).max()))
    print(f"same winner {same}/{len(rows)}, biggest difference {worst:.3f}")


if __name__ == "__main__":
    main()
