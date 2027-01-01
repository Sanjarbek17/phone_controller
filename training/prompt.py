"""The exact text the model sees and the exact text it must answer. Training, the exam and the phone
must all use this same text, or the model is asked something it never learned."""
import re

NOTHING = "No page for that."


def build_prompt(pages, command):
    """pages: list of (title, description); the description may be empty.

    Every page is called page_1, page_2 and so on, never by its name. With names the model learned
    them by heart and invented pages for new apps; a number only makes sense after reading the list.
    """
    declarations = "".join(
        f"<start_function_declaration>declaration:page_{number}"
        f"{{description:<escape>Open the {title} page. {about}".rstrip()
        + "<escape>,parameters:{type:<escape>OBJECT<escape>}}<end_function_declaration>"
        for number, (title, about) in enumerate(pages, 1)
    )
    return (
        "<start_of_turn>developer\n"
        "You are a model that can do function calling with the following functions"
        f"{declarations}<end_of_turn>\n"
        f"<start_of_turn>user\n{command}<end_of_turn>\n"
        "<start_of_turn>model\n"
    )


def build_answer(pages, want):
    """want: the title to open, or None when no page fits."""
    if want is None:
        return NOTHING + "<end_of_turn>"
    number = [title for title, _ in pages].index(want) + 1
    return f"<start_function_call>call:page_{number}{{}}<end_function_call><end_of_turn>"


def read_answer(text, pages):
    """The page title the model chose, None for nothing, or '?name' for a page that isn't there."""
    call = re.search(r"call:(\w+)", text)
    if not call:
        return None
    number = re.fullmatch(r"page_(\d+)", call.group(1))
    if number and 1 <= int(number.group(1)) <= len(pages):
        return pages[int(number.group(1)) - 1][0]
    return "?" + call.group(1)
