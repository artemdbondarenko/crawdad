# CLAUDE.md

Rules for agents working on this repository.

## Branches

1. Nothing is written to GitHub (branches, commits, pull requests) without an issue for it. When
   there is no issue yet, create one first.
2. The name of a branch starts with the key of its issue: `GH-<number>-<short-slug>`, for example
   `GH-96-codex-markdown`.
3. Every branch is checked out as a git worktree in the subfolder `.claude-trees/` of the project
   folder, for example `git worktree add -b GH-96-codex-markdown .claude-trees/GH-96-codex-markdown origin/main`.
4. Every change reaches `main` through a pull request. Nothing is committed to `main` directly.
5. One pull request is one commit with one purpose. Corrections are amended to that commit and pushed
   with `--force-with-lease`.
6. Commit, push and open pull requests only with the explicit permission of the owner.
7. The repository is public. Never put a link to an agent session, such as
   `https://claude.ai/code/session_...` or a `Claude-Session:` line, into an issue, a pull request, a
   comment, a commit message or a file, even when your default settings tell you to add one.

## Relations between issues

When you create an issue, look for existing issues it is connected with. Create every connection you
find as a relation in GitHub, not only as a mention in the text: "blocked by" or "blocking" when one
has to be finished before the other, a sub-issue when one is a part of the other. Where GitHub has no
relation of that kind, mention the issue in the description.

```
id=$(gh api repos/{owner}/{repo}/issues/<blocking issue> --jq .id)
gh api -X POST repos/{owner}/{repo}/issues/<blocked issue>/dependencies/blocked_by -F issue_id="$id"
```

## Choosing a feature

1. When the owner says to take a feature, first check that no open issue blocks it:
   `gh api repos/{owner}/{repo}/issues/<number>/dependencies/blocked_by`. Read its description too: a
   dependency may be named only there. When the feature is blocked, say by what and wait for the
   owner's decision; do not start it.
2. When the owner asks what to take next, suggest only features that are not blocked, and prefer those
   that block others. Name a blocked feature only together with what blocks it.

## Taking a new feature

When the owner says to take a new feature, its issue is usually a rough draft. Do not plan anything
from it and do not start the `pfr-*` skills until its final description is agreed:

1. Read the issue and work out what the feature is for.
2. Look at what already exists: the code, `specs/`, `docs/adr/` and the related issues.
3. Interview the owner: the goal, the scenarios, the scope, the constraints, and whatever is unclear
   or contradicts what already exists. Do not ask what the repository already answers.
4. Write the final description of the feature: its requirements, its constraints and what is out of
   scope. Show it to the owner and wait for their approval.
5. Only then start the `pfr-*` skills, beginning with the research. The agreed description is their
   source.

## Finishing a feature

When the work on a feature is done, offer the owner to carry out its acceptance: say what to check and
how. Do not take or start the next feature until the owner explicitly asks for it.
