import os
from pathlib import Path
import sys


SKIPPED_DIRECTORIES = {".git", ".idea", ".vscode", "__pycache__", "target", "data"}
TEXT_EXTENSIONS = {".java", ".py", ".xml", ".yml", ".yaml", ".properties", ".json", ".md", ".txt"}
TEXT_NAMES = {".editorconfig", ".gitignore"}
INDENTATION = {".java": 4, ".py": 4, ".xml": 4, ".yml": 2, ".yaml": 2}


def source_files(root):
    for directory, directories, names in os.walk(root):
        directories[:] = sorted(name for name in directories if name not in SKIPPED_DIRECTORIES)
        for name in sorted(names):
            path = Path(directory) / name
            if not path.is_symlink() and (path.suffix in TEXT_EXTENSIONS or name in TEXT_NAMES):
                yield path


def check_file(path):
    problems = []
    content = path.read_bytes()
    try:
        text = content.decode("utf-8")
    except UnicodeDecodeError:
        return [(1, "file must use UTF-8")]

    if text.startswith("\ufeff"):
        problems.append((1, "UTF-8 byte order mark is not allowed"))
    if not content or not content.endswith(b"\n"):
        problems.append((max(1, text.count("\n") + 1), "file must end with a newline"))

    for number, line in enumerate(text.split("\n"), start=1):
        if "\r" in line:
            problems.append((number, "use LF line endings"))
        if "\t" in line:
            problems.append((number, "use spaces instead of tabs"))
        if line.rstrip(" \t\r") != line.rstrip("\r"):
            problems.append((number, "remove trailing whitespace"))
        if line.strip():
            indentation = len(line) - len(line.lstrip(" "))
            size = INDENTATION.get(path.suffix)
            if size is not None and indentation % size != 0:
                problems.append((number, f"indentation must be a multiple of {size} spaces"))
    return problems


def main():
    root = Path(__file__).resolve().parents[1]
    files = list(source_files(root))
    failures = 0
    for path in files:
        for line, message in check_file(path):
            print(f"{path.relative_to(root)}:{line}: {message}", file=sys.stderr)
            failures += 1
    if failures:
        print(f"Style check failed: {failures} problem(s) in {len(files)} files.", file=sys.stderr)
        return 1
    print(f"Style check passed: {len(files)} files.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
