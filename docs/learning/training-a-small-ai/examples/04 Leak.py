"""Find exam questions hiding in the training data."""
exam = ["show connected devices", "the clock is wrong"]
training = ["hey, show connected devices", "my phone is one hour behind", "please the clock is wrong"]


def core(text):
    words = text.lower().replace(",", "").split()
    return " ".join(w for w in words if w not in ("hey", "please", "ok"))


print("simple comparison finds:", [t for t in training if t in exam])
print("comparing the core finds:", [t for t in training if core(t) in {core(e) for e in exam}])
