# Release-note fragments (phone app)

Do not add new items to `SHONTI_RELEASE_NOTES.md` / `SHONTI_RELEASE_NOTES_EN.md` directly: two pull requests that
both add a line at the top of the same file conflict as soon as one of them merges (2026-12-19).

Instead, every change adds two small files here:

- `yyyy-mm-dd-<topic>.he.md`: one or more `• ` items in Hebrew (short, user-facing)
- `yyyy-mm-dd-<topic>.en.md`: the same items in English

The phone promote workflow (`shonti-mobile-promote.yml` on main) puts them on top of the notes for the release,
newest first. Nothing is committed there, so they stay here until someone folds them for good:

    python3 .github/ci/fold-release-notes.py release-notes/pending SHONTI_RELEASE_NOTES.md SHONTI_RELEASE_NOTES_EN.md --remove
