# AGENTS.md

Rules for agents working on this repository.

## Repository

### Language and documentation

1. Everything in this repository is in English, except the locales.
2. A pull request that changes behaviour also brings `README.md`, `docs/` and `specs/` in line with it.
3. The decision in an accepted ADR is not rewritten. A new ADR refines or supersedes it, and the status of
   the old one links to the new one.

### Writing to GitHub

1. Nothing is written to GitHub (branches, commits, pull requests) without an issue for it. When
   there is no issue yet, create one first.
2. Once the owner has given a task, carry it through to an open pull request: commit, push and open it
   without asking for permission, then report the link. Open it only when the work in it is finished and
   checked. Merge only with the explicit permission of the owner.
3. The repository is public. Never put a link to an agent session, such as
   `https://claude.ai/code/session_...` or a `Claude-Session:` line, into an issue, a pull request, a
   comment, a commit message or a file, even when your default settings tell you to add one.

### Branches

1. The name of a branch starts with the key of its issue: `GH-<number>-<short-slug>`, for example
   `GH-96-codex-markdown`.
2. Every branch is checked out as a git worktree in the subfolder `.claude-trees/` of the project
   folder, for example `git worktree add -b GH-96-codex-markdown .claude-trees/GH-96-codex-markdown origin/main`.
3. After the pull request of a branch is merged, delete the worktree, the local branch and the branch on
   GitHub. Before that, check that the worktree holds no uncommitted work.

### Pull requests

1. Every change reaches `main` through a pull request. Nothing is committed to `main` directly.
2. One pull request is one commit with one purpose. Corrections are amended to that commit and pushed
   with `--force-with-lease`.
3. Keep pull requests small where possible. Split a large change into several, each complete in itself:
   it can be reviewed on its own, and `main` works after it is merged.
4. Several pull requests may be open at the same time. Preferably they are independent: they can be
   reviewed and merged in any order. When one does depend on another that is not merged yet, open it as
   a draft on top of the branch of that one and name the dependency in its description.
5. Before opening a pull request, rebase its branch on the current `main`, or on the branch it depends on,
   and run the full build on it: `./mvnw verify`. The build must pass. Only a pull request that
   [CI does not build](docs/development.md#build-everything) needs none.

## Issues

### Relations between issues

When you create an issue, look for existing issues it is connected with. Create every connection you
find as a relation in GitHub, not only as a mention in the text: "blocked by" or "blocking" when one
has to be finished before the other, a sub-issue when one is a part of the other. Where GitHub has no
relation of that kind, mention the issue in the description.

```
id=$(gh api repos/{owner}/{repo}/issues/<blocking issue> --jq .id)
gh api -X POST repos/{owner}/{repo}/issues/<blocked issue>/dependencies/blocked_by -F issue_id="$id"
```

```
id=$(gh api repos/{owner}/{repo}/issues/<sub-issue> --jq .id)
gh api -X POST repos/{owner}/{repo}/issues/<parent issue>/sub_issues -F sub_issue_id="$id"
```

### Metafeatures

A metafeature is an umbrella issue for a large direction of work whose exact features are not known in
advance. It has the label `metafeature` instead of `enhancement`.

1. The description of a metafeature is abstract and has no acceptance criteria. It has these sections:
   - **Goal**: what changes for the user, in a few sentences.
   - **What it should feel like**: a short picture of the finished result, without technical decisions.
   - **Questions to judge readiness**: three to five questions about using the result, such as "Can I
     work from the phone all day without going back to the computer?".
   - **Boundaries**: what does not belong to it.
   - **Ideas**: what is still missing and is not a feature yet.
2. The features of a metafeature are invented together with the owner along the way. Each one is an
   ordinary issue with a concrete description, linked to the metafeature as its sub-issue. "Blocked by"
   is only for the order of work, not for belonging to a metafeature.
3. A metafeature is never taken into work itself; only its features are. When the owner asks to take a
   metafeature, suggest its open features or help to invent the next one.
4. When a feature of a metafeature is closed, go through the questions and the ideas with the owner,
   looking at all its closed features. When something is still missing, propose the next feature.
   Update the ideas in the description.
5. A metafeature is closed only when the owner agrees in words that it is ready. That all its features
   are closed does not make it ready.

### Workflow issues

A workflow issue changes how people and agents work on this repository: the rules in this file, the use of
skills, the CI. A user of Crawdad does not notice such a change. It has the label `workflow` instead of
`enhancement` or `documentation`.

1. Link it as a sub-issue to the metafeature
   [#309](https://github.com/artemdbondarenko/crawdad/issues/309).
2. Do not use the `pfr-*` skills for it, unless the owner asks for them directly. It needs no ADR and no
   specification.
3. Do not start with an interview, as [a new feature](#taking-a-new-feature) does. Show the owner the
   finished text of the rule or the description of the change, and wait for their approval. Ask questions
   only when something is really unclear.
4. All the other rules of this file apply to it as to any other issue.

### Status of an issue

Every issue has a status on GitHub; it says where the work on it stands. This is for every kind of issue
(a feature, a bug, a task). A metafeature is never worked on itself, so it stays in Draft or Backlog.

1. **Draft**: every new issue is created as one. GitHub puts a new issue into Backlog, so set Draft right
   after `gh issue create`.
2. **Backlog**: the owner has agreed its description.
3. **In progress**: work on it has started. Set it before any other work, when the owner says to take the
   issue and nothing blocks it. When the issue is in progress already, somebody may be working on it:
   say so and wait for the owner's decision. When the work is dropped, set it back to Backlog.
4. **In review**: everything of it is merged, and the owner's acceptance has not passed yet.
5. **Done**: the owner has accepted it; close the issue, which sets this status.

Read the status with `gh api repos/{owner}/{repo}/issues/<number> --jq .status.name` and set it with
`gh api -X PATCH repos/{owner}/{repo}/issues/<number> -f status="In progress"`. Labels do not say the
status.

### Name of the chat

When you take an issue into work, rename the chat to `#<number> - <title of the issue>`, for example
`#305 - Pictures in the chat`. Do it together with setting the issue to In progress.

1. Use the tool `rename_session` (in Claude Code its full name is `mcp__rename-session__rename_session`).
   Do not ask for permission.
2. The name is one line of up to 100 characters. Shorten a longer title.
3. When the chat goes on to another issue, rename it again. Creating or discussing an issue does not
   rename the chat.
4. When there is no such tool, give the owner the finished name in one line and go on with the work.

## Work on a feature

### Choosing a feature

1. When the owner says to take a feature, first check that no open issue blocks it:
   `gh api repos/{owner}/{repo}/issues/<number>/dependencies/blocked_by`. Read its description too: a
   dependency may be named only there. When the feature is blocked, say by what and wait for the
   owner's decision; do not start it.
2. When the owner asks what to take next, suggest only features that are not blocked, and prefer those
   that block others. Name a blocked feature only together with what blocks it. Suggest only issues in
   Backlog: `gh issue list --search 'status:Backlog'`. A Draft has no agreed description yet, and an
   issue in progress or in review is somebody's work already.

### Taking a new feature

When the owner says to take a new feature, its issue is usually a rough draft. Do not plan anything
from it and do not start the `pfr-*` skills until its final description is agreed:

1. Read the issue and work out what the feature is for.
2. Look at what already exists: the code, `specs/`, `docs/adr/` and the related issues.
3. Interview the owner: the goal, the scenarios, the scope, the constraints, and whatever is unclear
   or contradicts what already exists. Do not ask what the repository already answers.
4. Write the final description of the feature: its requirements, its constraints and what is out of
   scope. Show it to the owner and wait for their approval. Then put it into the issue and set the issue
   to Backlog.
5. Only then start the `pfr-*` skills. The agreed description is their source. The order is: the research,
   the design, then the ADR and the specification, then the plan and the code. Do not offer an ADR or a
   specification before there is a design.

### Texts of the interface

1. A feature that adds or changes a text the client shows brings its translations into every language of
   the client in the same pull request. Translation is never left for later or for another issue.
2. Everything that can be translated is: buttons, labels, hints, states, errors, the texts for screen
   readers, and the windows of the desktop app. The answers of the agent, the messages of the owner,
   commands, code and the texts of an adapter are shown as they are.
3. The `crawdad` commands in the terminal and the logs are not translated.
4. No text is written in the code of a widget. It goes into `clients/shared/src/texts/en.ts` and, under the
   same key, into the file of every other language next to it; the widget says it with
   `this.texts.say("key", { name })`. A translation is needed even while the page does not show its
   language yet.
5. A phrase is one text with named places for its values, such as `Paired {device} from {address}`
   (`LANG-14`). It is never put together from pieces, neither from two texts nor from a text and a word or
   an ending added in the code. When the words depend on a number, the phrase has the forms for it. When
   more than a value differs, it is a text of its own.
6. An amount is passed as a number, a date is written by `this.texts.dateTime` or `this.texts.time`, and
   what only looks like a number, such as a port or a version, is passed as a string (`LANG-6`).
7. A phrase by which the owner allows or trusts something is marked with `decides` (`LANG-9`). When a pull
   request changes one, its description shows the English text and every translation side by side.

### Finishing a feature

When the work on a feature is done and merged, set its issue to In review and offer the owner to carry
out its acceptance: say what to check and how. When the acceptance passes, close the issue. Do not take or
start the next feature until the owner explicitly asks for it.
