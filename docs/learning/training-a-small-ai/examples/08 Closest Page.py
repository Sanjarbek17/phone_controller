"""Pick the closest page, or nothing. Real models use 384 numbers per text, here we invent 3:
how much the text is about (time, screen, wireless)."""
import math

pages = {"Date & time": (0.9, 0.1, 0.0), "Display": (0.1, 0.9, 0.1), "Bluetooth": (0.0, 0.1, 0.9)}
said = {"the clock is wrong": (0.7, 0.3, 0.1), "make it brighter": (0.0, 0.8, 0.0), "tell me a joke": (-0.5, 0.1, -0.6)}
LIMIT = 0.3


def closeness(a, b):
    """1 = same direction, 0 = nothing in common, below 0 = opposite."""
    return sum(x * y for x, y in zip(a, b)) / (math.hypot(*a) * math.hypot(*b))


for sentence, point in said.items():
    close = {page: closeness(point, p) for page, p in pages.items()}
    best = max(close, key=close.get)
    print(sentence, {page: round(c, 2) for page, c in close.items()}, "->", best if close[best] >= LIMIT else "do nothing")
