"""Training with a single weight: learn that the answer to 2 is 6."""
w = 0.0               # the model. It should become 3, because 2 * 3 = 6
x, right = 2.0, 6.0
learning_rate = 0.05  # size of the nudge. Try 0.3: it jumps past the answer and gets worse

for step in range(1, 11):
    guess = w * x
    loss = (guess - right) ** 2        # the mistake
    blame = 2 * (guess - right) * x    # how the mistake changes when w changes ("gradient")
    w -= learning_rate * blame         # nudge w the other way
    print(f"step {step:>2}: guess {guess:5.2f}  mistake {loss:6.2f}  new weight {w:.2f}")
