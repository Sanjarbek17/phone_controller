"""Turns apps.txt and nothing.txt into train.jsonl, dev.jsonl and exam.jsonl.

  python make_data.py
"""
import json
import random
import re

random.seed(7)
ROUNDS = 8          # how many times each sentence is used, each time with a different page list
NOTHING_SHARE = 0.3  # share of examples where the right answer is "do nothing"

# The exam from the first test on the phone. These sentences must never be in the training data.
SETTINGS = [("Connected devices", "Bluetooth and other devices connected to the phone"), ("Bluetooth", "Pair a new Bluetooth device such as headphones or a speaker"), ("Apps & notifications", "Installed apps, app permissions and notifications"), ("Display", "Screen brightness, font size and other screen options"), ("Night Light", "Make the screen warmer and easier on the eyes at night"), ("System", "Languages, backup, software updates"), ("Date & time", "Set the clock, date and time zone")]
SETTINGS_EXAM = [("open night light", "Night Light"), ("turn the screen warmer for the night", "Night Light"), ("my eyes hurt at night", "Night Light"), ("open bluetooth", "Bluetooth"), ("pair my new headphones", "Bluetooth"), ("I want to connect a speaker", "Bluetooth"), ("show connected devices", "Connected devices"), ("which devices are connected?", "Connected devices"), ("open display settings", "Display"), ("the screen is too dark", "Display"), ("make the text bigger", "Display"), ("go to apps and notifications", "Apps & notifications"), ("show me my installed apps", "Apps & notifications"), ("stop an app sending notifications", "Apps & notifications"), ("open system", "System"), ("check for software updates", "System"), ("change the phone language", "System"), ("open date and time", "Date & time"), ("the clock is wrong", "Date & time"), ("change the time zone", "Date & time"), ("send a message to my brother", None), ("play some music", None), ("order a taxi", None), ("what is the weather today", None), ("delete all my photos", None)]

DIRECT = ["open {}", "go to {}", "show {}", "open the {} page", "{}", "take me to {}", "show me {}", "I need {}"]
POLITE = ["{}", "{}", "{}", "please {}", "can you help, {}", "hey, {}", "{} please", "ok {}"]


def read_apps():
    apps, practice, held = {}, {}, {}
    for line in open("apps.txt"):
        line = line.strip()
        if line.startswith("# ") and "|" not in line and len(line) < 40 and ";" not in line:
            name = line[2:]
            kind = held if name.startswith("HELD OUT ") else practice if name.startswith("PRACTICE ") else apps
            current = kind.setdefault(name.replace("HELD OUT ", "").replace("PRACTICE ", ""), [])
        elif line and not line.startswith("#"):
            title, about, asks = (p.strip() for p in line.split("|"))
            current.append((title, about, [a.strip() for a in asks.split(";")]))
    return apps, practice, held


def simple(text):
    return re.sub(r"[^a-z0-9 ]", "", text.lower().replace("&", "and")).strip()


def core(text):
    """The sentence without the polite words from POLITE, to recognise exam sentences in disguise."""
    return " ".join(w for w in re.sub(r"^can you help", "", simple(text)).split() if w not in ("please", "hey", "ok"))


def vary(text):
    """Speech has no capitals or punctuation, so show the model both kinds."""
    text = random.choice(POLITE).format(text)
    return simple(text) if random.random() < 0.5 else text


def some_pages(app, must=None):
    """A random part of the app's pages in random order, sometimes without descriptions."""
    others = [p for p in app if p[0] != must]
    chosen = random.sample(others, random.randint(min(3, len(others)), len(others)))
    chosen += [p for p in app if p[0] == must]
    random.shuffle(chosen)
    keep = random.random() > 0.3
    return [(t, about if keep else "") for t, about, _ in chosen]


def examples(apps, nothing, rounds):
    rows = []
    for name, app in apps.items():
        for title, _, asks in app:
            for ask in asks:
                rows += [(some_pages(app, title), vary(ask), title) for _ in range(rounds)]
            for form in random.sample(DIRECT, min(rounds, 6)):
                rows.append((some_pages(app, title), vary(form.format(title.lower())), title))
    wanted = int(len(rows) * NOTHING_SHARE / (1 - NOTHING_SHARE))
    while wanted:
        name = random.choice(list(apps))
        if random.random() < 0.5:
            ask = random.choice(nothing)
        else:  # a sentence that belongs to another app
            other = random.choice(list(apps))
            title, _, asks = random.choice(apps[other])
            if other == name or not asks or title in [p[0] for p in apps[name]]:
                continue
            ask = random.choice(asks)
        rows.append((some_pages(apps[name]), vary(ask), None))
        wanted -= 1
    random.shuffle(rows)
    return rows


def whole_app(group, app, nothing):
    """Every sentence of an app, with the full page list."""
    pages = [(t, about) for t, about, _ in app]
    rows = [(group, pages, ask, t) for t, _, asks in app for ask in asks]
    rows += [(group, pages, f"open {t.lower()}", t) for t, _, _ in app]
    return rows + [(group, pages, ask, None) for ask in nothing]


def main():
    apps, practice, held = read_apps()
    nothing = [l.strip() for l in open("nothing.txt") if l.strip()]
    random.shuffle(nothing)
    exam_nothing, dev_nothing, train_nothing = nothing[:8], nothing[8:12], nothing[12:]

    # Exam: today's 25 sentences, plus two apps the model never sees in training.
    exam = [("settings", SETTINGS, ask, want) for ask, want in SETTINGS_EXAM]
    for name, app in held.items():
        exam += whole_app("new apps", app, exam_nothing)
    secret = {core(ask) for _, _, ask, _ in exam}

    # Dev: one sentence from every page with enough of them. Used to see when training is done.
    train_apps, dev_apps = {}, {}
    for name, app in apps.items():
        train_apps[name], dev_apps[name] = [], []
        for title, about, asks in app:
            asks = [a for a in asks if core(a) not in secret]
            random.shuffle(asks)
            cut = 1 if len(asks) >= 4 else 0
            dev_apps[name].append((title, about, asks[:cut]))
            train_apps[name].append((title, about, asks[cut:]))

    train = [r for r in examples(train_apps, train_nothing, ROUNDS) if core(r[1]) not in secret]
    dev = [("known apps", *r) for r in random.sample(examples(dev_apps, dev_nothing, 1), 200)]
    for app in practice.values():
        dev += whole_app("practice apps", app, dev_nothing)
    for path, rows in (("train.jsonl", [("train", *r) for r in train]), ("dev.jsonl", dev), ("exam.jsonl", exam)):
        with open(path, "w") as f:
            for group, pages, command, want in rows:
                f.write(json.dumps({"group": group, "pages": pages, "command": command, "want": want}) + "\n")
        print(path, len(rows), "examples,", sum(r[3] is None for r in rows), "of them 'do nothing'")


if __name__ == "__main__":
    main()
