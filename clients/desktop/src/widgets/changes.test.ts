import { beforeEach, describe, expect, it } from "vitest";
import {
  ChangesRegistry,
  textsOf,
  type ChangedFileEntry,
  type ChangesEntry,
  type ChangesStatus,
} from "@crawdad/shared";
import type { WidgetContext } from "./widget";
import { defineWidgets } from "./registry";
import type { ChangesWidget } from "./changes";

const READY: ChangesStatus = {
  revision: "r",
  state: "ready",
  files: 0,
  untracked: 0,
  hidden_files: 0,
  hidden_folders: 0,
  closed_folders: 0,
  nested: 0,
  recent: 0,
};

const TRACKED: ChangedFileEntry = {
  ...{ kind: "file", path: "src/app.ts", file_id: "0", change: "changed", content: "text" },
};
const UNTRACKED: ChangedFileEntry = {
  ...{ kind: "file", path: "notes.txt", file_id: "1", change: "new", content: "text" },
  untracked: true,
};

describe("the widget with the changed files", () => {
  let sent: { type: string }[];
  let changes: ChangesRegistry;
  let widget: ChangesWidget;
  let revisions = 0;

  beforeEach(() => {
    defineWidgets(customElements);
    // The widget of the test before leaves the page only now, and says so to its own registry.
    const messages: { type: string }[] = [];
    sent = messages;
    changes = new ChangesRegistry((message) => messages.push(message));
    changes.connected();
    widget = document.createElement("cd-changes") as ChangesWidget;
    // The rest of the page is nothing to this widget.
    const connection = { changes, conversation: {}, subscribe: () => () => {} };
    widget.context = { connection, texts: textsOf("en") } as unknown as WidgetContext;
    document.body.replaceChildren(widget);
  });

  /** A count ends and its list is read. */
  function count(status: Partial<ChangesStatus>, entries: ChangesEntry[] = []): void {
    const revision = `r${++revisions}`;
    changes.told({ type: "changes.changed", ...READY, revision, ...status });
    changes.page({ type: "changes.page", revision, entries, next_cursor: null });
  }

  const part = <T extends HTMLElement>(role: string): T => {
    const found = widget.querySelector<T>(`[data-role="${role}"]`);
    if (!found) throw new Error(`No ${role}`);
    return found;
  };
  const isShown = (role: string): boolean => !part(role).closest("[hidden]");
  /** The words of a part, line by line; nothing of a hidden one. */
  const said = (role: string): string[] =>
    isShown(role)
      ? [...part(role).querySelectorAll("p, summary, li")]
          .filter((line) => !line.closest("[hidden]"))
          .map((line) => line.textContent)
      : [];
  const files = (): string[] =>
    isShown("changes-tree")
      ? [...widget.querySelectorAll("[data-role=changes-file] [data-role=file-name]")].map(
          (name) => name.textContent,
        )
      : [];
  const tick = (on: boolean): void => {
    const box = part<HTMLInputElement>("changes-untracked");
    if (box.checked !== on) box.click();
  };

  it("VIEW-3: shows the tree, and what the owner chooses in it is chosen", () => {
    count({ files: 2, untracked: 1 }, [TRACKED, UNTRACKED]);
    expect(files()).toEqual(["app.ts", "notes.txt"]);
    expect(said("changes-message")).toEqual([]);
    expect(isShown("changes-hidden")).toBe(false);
    widget.querySelector<HTMLElement>("[data-change=changed] [data-role=changes-row]")?.click();
    expect(changes.changes.chosen?.path).toBe("src/app.ts");
    expect(widget.querySelector("[aria-selected=true]")?.textContent).toContain("app.ts");
  });

  it("VIEW-2: the service hears whether the widget is on the page", () => {
    widget.remove();
    changes.told({ type: "changes.changed", ...READY, state: "no_git", revision: null });
    expect(said("changes-message")).toEqual([]);
    document.body.append(widget);
    expect(said("changes-message")).toHaveLength(1);
    expect(sent).toEqual([true, false, true].map((open) => ({ type: "changes.watch", open })));
    count({ files: 1 }, [TRACKED]);
    expect(files()).toEqual(["app.ts"]);
    expect(widget.childElementCount).toBe(1);
  });

  it.each([
    ["untrusted", "Changes are shown once you trust this folder."],
    ["no_git", "Git was not found on the machine of the service."],
    ["no_repository", "This folder has no git repository, so there is nothing to compare with."],
    [
      "foreign_repository",
      "The .git of this folder leads to another place or belongs to another user, so the panel does not read it.",
    ],
    ["unreadable", "The repository could not be read."],
    ["too_slow", "Counting the changes took too long. Crawdad tries again later."],
    ["counting", "Counting the changes…"],
  ] as const)("VIEW-3: in the state %s says why there is no tree", (state, words) => {
    count({ files: 1, hidden_files: 3 }, [TRACKED]);
    count({ state, revision: null });
    expect(said("changes-message")).toEqual([words]);
    expect(files()).toEqual([]);
    expect(isShown("changes-untracked")).toBe(false);
    expect(isShown("changes-hidden")).toBe(false);
    expect(part("changes").dataset["changesState"]).toBe(state);
  });

  it("CHG-10: a count that failed takes the tree away before its list is here", () => {
    count({ files: 1, hidden_files: 3 }, [TRACKED]);
    changes.told({ type: "changes.changed", ...READY, state: "too_slow", recent: 1 });
    expect(files()).toEqual([]);
    expect(said("changes-message")).toHaveLength(1);
    expect(isShown("recent-sign")).toBe(true);
    expect(said("changes-hidden")).toEqual([]);
  });

  it("VIEW-3: in the home folder says why, and what to do", () => {
    count({ state: "home_folder", revision: null });
    expect(said("changes-message")).toEqual([
      "The panel does not work in the home folder.",
      "Any paired device could read all of your files here, such as your keys.",
      "Start Crawdad in the folder of a project.",
    ]);
  });

  it("VIEW-3: says nothing before the service does, and that it counts until the first list is here", () => {
    expect(said("changes-message")).toEqual([]);
    changes.told({ type: "changes.changed", ...READY, files: 1 });
    expect(said("changes-message")).toEqual(["Counting the changes…"]);
    changes.page({ type: "changes.page", revision: "r", entries: [TRACKED], next_cursor: null });
    expect(said("changes-message")).toEqual([]);
    expect(files()).toEqual(["app.ts"]);
  });

  it("VIEW-9: without the tick the files not in git are not shown, and how many is said", () => {
    count({ files: 2, untracked: 1 }, [TRACKED, UNTRACKED]);
    expect(part<HTMLInputElement>("changes-untracked").checked).toBe(true);
    tick(false);
    expect(files()).toEqual(["app.ts"]);
    expect(said("changes-hidden")).toEqual(["1 file that is not in git is not shown."]);

    count({ files: 1, untracked: 1 }, [UNTRACKED]);
    expect(files()).toEqual([]);
    expect(said("changes-message")).toEqual(["No file in git has changes"]);
    // Git tracks it now, or it was only moved.
    count({ files: 1 }, [{ ...TRACKED, path: "moved.ts", change: "renamed", old_path: "a.ts" }]);
    expect(files()).toEqual(["moved.ts"]);
    count({});
    expect(said("changes-message")).toEqual(["No changes since the last commit"]);
    count({ files: 1, untracked: 1 }, [UNTRACKED]);
    tick(true);
    expect(files()).toEqual(["notes.txt"]);
  });

  it("VIEW-6: says what is not shown, also when there are no changes", () => {
    count({ hidden_files: 5, hidden_folders: 1, closed_folders: 2, nested: 1 }, [
      { kind: "nested", path: "vendor/\\xffparser", escaped: true },
    ]);
    expect(said("changes-message")).toEqual(["No changes since the last commit"]);
    expect(said("changes-hidden")).toEqual([
      "The rules of git hide 5 files and 1 whole folder.",
      "Git could not open 2 folders.",
      "The panel does not look into 1 repository inside this folder.",
      "vendor/⟨0xFF⟩parser",
    ]);
    count({ hidden_files: 1 });
    expect(said("changes-hidden")).toEqual(["The rules of git hide 1 file."]);
    count({ hidden_folders: 3 });
    expect(said("changes-hidden")).toEqual(["The rules of git hide 3 whole folders."]);
  });

  it("VIEW-6: says how many files are past the limit of the list, those not in git once", () => {
    count({ files: 7, untracked: 4 }, [TRACKED, UNTRACKED]);
    expect(said("changes-hidden")).toEqual([
      "5 more changed files are not in the list, which is full.",
    ]);
    tick(false);
    expect(said("changes-hidden")).toEqual([
      "4 files that are not in git are not shown.",
      "2 more changed files are not in the list, which is full.",
    ]);
  });

  it("VIEW-6: the sign shows which rules changed and when, also where there is no tree", () => {
    const at = "2026-01-01T10:20:30Z";
    const time = textsOf("en").time(new Date(at));
    const recent = (what: "gitignore" | "global" | "repository", path: string | null) =>
      ({ kind: "recent", what, path, changed_at: at }) as const;
    count({ state: "too_slow", recent: 3 }, [
      recent("gitignore", "tools/.gitignore"),
      recent("global", null),
      recent("repository", null),
    ]);
    const sign = part<HTMLButtonElement>("recent-sign");
    expect(sign.ariaLabel).toBe("Rules of git or the repository changed within the last hour");
    expect(said("recent-list")).toEqual([]);
    expect(sign.ariaExpanded).toBe("false");
    sign.click();
    expect(sign.ariaExpanded).toBe("true");
    expect(said("recent-list")).toEqual([
      `${time}: tools/.gitignore`,
      `${time}: your own rules of git for every repository`,
      `${time}: the repository of this folder was replaced`,
      "This is a hint: rules also change after a pull, a clone or a change of the branch.",
    ]);
    // It stays open from one count to the next, and is closed when the hour is over.
    count({ files: 1, recent: 1 }, [TRACKED, recent("repository", null)]);
    expect(said("recent-list")).toHaveLength(2);
    count({ files: 1 }, [TRACKED]);
    expect(isShown("recent-sign")).toBe(false);
    count({ files: 1, recent: 1 }, [TRACKED, recent("repository", null)]);
    expect(said("recent-list")).toEqual([]);
    sign.click();
    sign.click();
    expect(said("recent-list")).toEqual([]);
  });
});
