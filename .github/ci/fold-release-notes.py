#!/usr/bin/env python3
"""Fold release-note fragments into the main notes files.

Why (owner 2026-12-19): several pull requests a day each added their line at the top of the same notes file, so
every merge left the others in conflict. Each change now adds its own small files instead:

    <pending-dir>/<yyyy-mm-dd>-<topic>.he.md   one or more "• " lines in Hebrew
    <pending-dir>/<yyyy-mm-dd>-<topic>.en.md   the same in English

Two pull requests never touch the same file, so they never conflict. The promote workflows run this on the build's
commit (newest fragment first, above the existing items) and publish the result; nothing is committed there.
Run it locally with --remove to fold the fragments into the main files for good (then commit).

Usage: fold-release-notes.py <pending-dir> <notes-he> <notes-en> [--blank-lines] [--remove]
--blank-lines: an empty line between items (the TV dialog renders Markdown and merges single newlines).
"""
import pathlib
import sys


def items(path: pathlib.Path) -> list[str]:
    text = path.read_text(encoding="utf-8")
    return [line.rstrip() for line in text.splitlines() if line.strip() and not line.lstrip().startswith("<!--")]


def fold(main: pathlib.Path, new_items: list[str], blank: bool) -> None:
    if not new_items:
        return
    lines = main.read_text(encoding="utf-8").splitlines() if main.exists() else []
    # The header is the first line that is neither a comment nor empty ("מה חדש...", "What's new...").
    at = 0
    for i, line in enumerate(lines):
        if line.strip() and not line.lstrip().startswith("<!--"):
            at = i + 1
            break
    block: list[str] = []
    for item in new_items:
        block.append(item)
        if blank:
            block.append("")  # the old first item follows right after
    out = lines[:at] + block + lines[at:]
    main.write_text("\n".join(out) + "\n", encoding="utf-8")


def main() -> int:
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    blank = "--blank-lines" in sys.argv
    remove = "--remove" in sys.argv
    if len(args) != 3:
        print(__doc__)
        return 2
    pending, he, en = (pathlib.Path(a) for a in args)
    if not pending.is_dir():
        print(f"no fragments ({pending} missing)")
        return 0
    # Newest first: names start with the date; same day sorts by name.
    he_files = sorted(pending.glob("*.he.md"), reverse=True)
    en_files = sorted(pending.glob("*.en.md"), reverse=True)
    for f in he_files:
        if not f.with_name(f.name[: -len(".he.md")] + ".en.md").exists():
            print(f"::warning::{f.name} has no English twin (.en.md)")
    fold(pathlib.Path(he), [i for f in he_files for i in items(f)], blank)
    fold(pathlib.Path(en), [i for f in en_files for i in items(f)], blank)
    print(f"folded {len(he_files)} Hebrew and {len(en_files)} English fragments")
    if remove:
        for f in he_files + en_files:
            f.unlink()
    return 0


if __name__ == "__main__":
    sys.exit(main())
