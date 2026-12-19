# Release-note fragments (TV app)

Do not add new items to `updates/notes-he.md` / `updates/notes-en.md` directly: two pull requests that both add a
line at the top of the same file conflict as soon as one of them merges (2026-12-19).

Instead, every change adds two small files here:

- `yyyy-mm-dd-<topic>.he.md`: one or more `• ` items in Hebrew (short, user-facing, no ◀ ▶ arrows)
- `yyyy-mm-dd-<topic>.en.md`: the same items in English

The promote workflow (`shonti-promote.yml`) puts them on top of the notes for the release, newest first, with an
empty line between items. Nothing is committed there, so they stay here until someone folds them for good:

    python3 .github/ci/fold-release-notes.py updates/pending updates/notes-he.md updates/notes-en.md --blank-lines --remove
