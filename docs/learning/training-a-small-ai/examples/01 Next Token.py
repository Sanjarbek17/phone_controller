"""How scores become a choice. Toy data: the model has just written "call:page_"."""
import math

scores = {"1 (Bluetooth)": 0.5, "2 (Display)": 1.0, "3 (Date & time)": 4.0}

# "Softmax": make every score positive with e^score, then divide by the total so they sum to 100%.
positive = {token: math.exp(score) for token, score in scores.items()}
total = sum(positive.values())
chances = {token: value / total for token, value in positive.items()}

for token in scores:
    print(f"page_{token:<16} score {scores[token]:>4}  chance {chances[token]:.0%}")
print("the model writes:", max(chances, key=chances.get))
