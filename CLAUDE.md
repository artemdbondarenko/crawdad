# CLAUDE.md

Rules for agents working on this repository.

## Branches

1. Nothing is written to GitHub (branches, commits, pull requests) without an issue for it. When
   there is no issue yet, create one first.
2. The name of a branch starts with the key of its issue: `GH-<number>-<short-slug>`, for example
   `GH-96-codex-markdown`.
3. Every branch is checked out as a git worktree in the subfolder `.claude-trees/` of the project
   folder, for example `git worktree add -b GH-96-codex-markdown .claude-trees/GH-96-codex-markdown origin/main`.
