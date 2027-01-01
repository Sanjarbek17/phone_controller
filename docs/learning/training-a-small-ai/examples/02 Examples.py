"""One sentence becomes several different training examples."""
import random

random.seed(1)
pages = ["Bluetooth", "Display", "Date & time"]
sentence, right = "the clock is wrong", "Date & time"

for _ in range(4):
    others = [p for p in pages if p != right]
    shown = random.sample(others, random.randint(1, 2)) + [right]  # always keep the right page
    random.shuffle(shown)                                          # but never in a fixed place
    said = random.choice(["{}", "please {}", "hey, {}"]).format(sentence)
    print(f"{shown!s:<42} {said!r:<28} -> page_{shown.index(right) + 1}")

print(f"{pages[:2]!s:<42} {'tell me a joke'!r:<28} -> No page for that.")
