"""A memorizer and a reader, asked about an app they have never seen."""
memory = {"the clock is wrong": "Date & time", "pair my headphones": "Bluetooth"}


def words(text):
    return set(text.lower().split())


def memorizer(sentence, pages):
    """Finds the most similar sentence it was trained on and repeats its answer."""
    return memory[max(memory, key=lambda known: len(words(known) & words(sentence)))]


def reader(sentence, pages):
    """Ignores old answers and compares the sentence with the list in front of it."""
    return max(pages, key=lambda page: len(words(pages[page]) & words(sentence)))


known = {"Bluetooth": "pair headphones", "Date & time": "set the clock"}
new = {"Alarm": "wake you up", "World clock": "what time it is in other cities"}
for sentence, pages in (("the clock is wrong", known), ("what time is it in Tokyo", new)):
    print(sentence, "| pages:", list(pages))
    for who in (memorizer, reader):
        answer = who(sentence, pages)
        print(f"   {who.__name__:<10} -> {answer}", "" if answer in pages else "(this page does not exist!)")
