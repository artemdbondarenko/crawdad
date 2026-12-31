import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  ChangesRegistry,
  textsOf,
  type ChangedFileEntry,
  type ChangesFilePage,
} from "@crawdad/shared";
import type { ChangeWidget } from "./change";
import { defineWidgets } from "./registry";
import type { WidgetContext } from "./widget";

type Lines = ChangesFilePage["lines"];

/** A worker that answers when the test says so. */
class FakeWorker {
  static last: FakeWorker | undefined;
  onmessage: ((event: { data: unknown }) => void) | null = null;
  requests: { language: string; now: string }[] = [];
  constructor() {
    FakeWorker.last = this;
  }
  postMessage(request: { language: string; now: string }): void {
    this.requests.push(request);
  }
  terminate(): void {}
}

describe("the widget with the code of the chosen file", () => {
  let changes: ChangesRegistry;
  let widget: ChangeWidget;
  let revision = 0;

  beforeEach(() => {
    vi.stubGlobal("Worker", FakeWorker);
    FakeWorker.last = undefined;
    defineWidgets(customElements);
    changes = new ChangesRegistry();
    changes.connected();
    changes.watch(true);
    widget = document.createElement("cd-change") as ChangeWidget;
    // The rest of the page is nothing to this widget.
    const connection = { changes, conversation: {}, subscribe: () => () => {} };
    widget.context = { connection, texts: textsOf("en", "en-US") } as unknown as WidgetContext;
    document.body.replaceChildren(widget);
  });
  afterEach(() => vi.unstubAllGlobals());

  const file = (more: Partial<ChangedFileEntry> = {}): ChangedFileEntry => ({
    ...{ kind: "file", path: "src/app.ts", file_id: "0", change: "changed", content: "text" },
    ...more,
  });
  /** A count lists these files. */
  function count(...entries: ChangedFileEntry[]): void {
    const name = `r${++revision}`;
    changes.told({
      ...{ type: "changes.changed", revision: name, state: "ready", files: entries.length },
      ...{ untracked: 0, hidden_files: 0, hidden_folders: 0, closed_folders: 0 },
      ...{ nested: 0, recent: 0 },
    });
    changes.page({ type: "changes.page", revision: name, entries, next_cursor: null });
  }
  const answer = (...lines: Lines): void =>
    changes.filePage({
      ...{ type: "changes.file.page", revision: `r${revision}`, file_id: "0", next_cursor: null },
      lines,
    });
  const same = (text: string): Lines[number] => ({ change: "same", text });
  const added = (text: string): Lines[number] => ({ change: "added", text });
  function choose(entry: ChangedFileEntry, ...lines: Lines): void {
    count(entry);
    changes.choose(entry.path);
    if (lines.length > 0) answer(...lines);
  }

  const part = (role: string): HTMLElement => {
    const found = widget.querySelector<HTMLElement>(`[data-role="${role}"]`);
    if (!found) throw new Error(`No ${role}`);
    return found;
  };
  const head = (): string[] => [...part("change-head").children].map((line) => line.textContent);
  const message = (): string | undefined =>
    part("changes-message").hidden ? undefined : part("changes-message").textContent;
  const code = (): string | undefined =>
    part("change-code").hidden ? undefined : part("change-code").textContent;

  it("VIEW-4: is empty until a file is chosen, then shows its path and its code", () => {
    expect(part("change").hidden).toBe(true);
    choose(file());
    expect(part("change").hidden).toBe(false);
    expect([head(), message(), code()]).toEqual([["src/app.ts"], "Reading the file…", undefined]);
    answer(same("a"), added("b"));
    expect([head(), message(), code()]).toEqual([["src/app.ts"], undefined, "a\nAdded:b\n"]);
  });

  it("VIEW-4, VIEW-5: the path is whole, with marks, and so is the one before", () => {
    const path = "docs/\\xffa\u202Every_long_name_of_a_file.md";
    count(file({ path, escaped: true, change: "renamed", old_path: "\\xfe.md" }));
    changes.choose(path);
    answer(added("x"));
    expect(head()).toEqual(["docs/⟨0xFF⟩a⟨RLO⟩very_long_name_of_a_file.md", "Before: ⟨0xFE⟩.md"]);
  });

  it.each<[string, Partial<ChangedFileEntry>]>([
    ["Binary file, 1,234 bytes", { content: "binary", size: 1234 }],
    ["Binary file", { content: "binary", change: "deleted" }],
    ["The file is too large to be shown", { content: "too_large" }],
    [
      "The content was not read: the file cannot be opened, or there are too many changes",
      { content: "not_read" },
    ],
  ])("VIEW-4: says why there is no code: %s", (words, more) => {
    choose(file(more));
    expect([message(), code()]).toEqual([words, undefined]);
  });

  it("VIEW-4: says that a file is empty, and that the service could not give it", () => {
    choose(file({ change: "new" }));
    answer();
    expect(message()).toBe("The file is empty");
    count(file());
    changes.failed("change_unavailable");
    expect([message(), code()]).toEqual(["The changes of this file cannot be shown.", undefined]);
  });

  it.each<[string[], Partial<ChangedFileEntry>]>([
    [["Only the ends of lines differ: LF against CRLF"], { content: "line_ends" }],
    [["A link; what is shown is the path it leads to"], { content: "link" }],
    [["Some bytes of this file could not be read"], { lossy: true }],
    [
      ["Can now be run as a program", "The content of the file did not change"],
      { executable: "added" },
    ],
  ])("VIEW-4: says above the code what it does not show: %s", (notes, more) => {
    choose(file(more), same("a"));
    expect([head().slice(1), message(), code()]).toEqual([notes, undefined, "a\n"]);
  });

  it("VIEW-4: says of a file whose ends of lines and right to run changed only that", () => {
    choose(file({ executable: "added", content: "line_ends" }), same("a"));
    expect(head().slice(1)).toEqual([
      "Only the ends of lines differ: LF against CRLF",
      "Can now be run as a program",
    ]);
  });

  it("VIEW-4: does not call a content unchanged that has changes", () => {
    choose(file({ executable: "removed" }), same("a"), added("b"));
    expect(head()).toEqual(["src/app.ts", "Can no longer be run as a program"]);
  });

  it("S-CHG-5, VIEW-7: a new count shows the new content; the old one stays until it is here", () => {
    choose(file(), same("a"), added("b"));
    const line = widget.querySelector("[data-line]");
    count(file(), file({ path: "other.ts", file_id: "1" }));
    expect(code()).toBe("a\nAdded:b\n");
    answer(same("a"), added("b"));
    expect(widget.querySelector("[data-line]")).toBe(line);
    expect(FakeWorker.last?.requests).toHaveLength(1);
    const path = part("change-path");
    changes.setShowsUntracked(false);
    expect(part("change-path")).toBe(path);
    count(file());
    answer(same("a"), added("c"));
    expect([message(), code()]).toEqual([undefined, "a\nAdded:c\n"]);
  });

  it("VIEW-7: another file starts at its beginning, also when it was chosen while the widget was away", () => {
    const other = file({ path: "other.ts", file_id: "1" });
    count(file(), other);
    changes.choose("src/app.ts");
    answer(added("a"));
    const lines = (name: string): void =>
      changes.filePage({
        ...{ type: "changes.file.page", revision: `r${revision}`, file_id: "1", next_cursor: null },
        lines: [added(name)],
      });
    part("change-code").scrollTop = 50;
    changes.choose("other.ts");
    lines("b");
    expect(part("change-code").scrollTop).toBe(0);

    part("change-code").scrollTop = 50;
    widget.remove();
    changes.choose("src/app.ts");
    answer(added("a"));
    document.body.append(widget);
    expect([part("change-code").scrollTop, code()]).toEqual([0, "Added:a\n"]);
  });

  it("VIEW-7: says that the file no longer differs, and shows it when it does again", () => {
    choose(file(), added("b"));
    count();
    expect([head(), message(), code()]).toEqual([
      ["src/app.ts"],
      "This file no longer differs from the last commit",
      undefined,
    ]);
    count(file());
    answer(added("c"));
    expect([message(), code()]).toEqual([undefined, "Added:c\n"]);
  });

  it("VIEW-9: the code stays when the checkbox hides its file", () => {
    choose(file({ change: "new", untracked: true }), added("b"));
    changes.setShowsUntracked(false);
    expect(code()).toBe("Added:b\n");
  });

  it("VIEW-4: colours the code by the name of the file, also when a count comes before the colours", async () => {
    choose(file(), added("let"));
    const worker = FakeWorker.last;
    expect(worker?.requests).toEqual([{ language: "typescript", now: "let", before: "" }]);
    // The next count has the same content, and the colours are still on their way.
    count(file());
    answer(added("let"));
    worker?.onmessage?.({ data: { now: [[{ kind: "keyword", text: "let" }]] } });
    await vi.waitFor(() => expect(widget.querySelector("[data-token=keyword]")).not.toBeNull());

    count(file());
    answer(added("var"));
    count(file());
    answer(added("new"));
    worker?.onmessage?.({ data: { now: [[{ kind: "keyword", text: "new" }]] } });
    await new Promise((done) => setTimeout(done));
    expect(code()).toBe("Added:new\n");
  });

  it("PAGE-4: the widget keeps its code in another place of the page and follows the changes there", () => {
    choose(file(), added("b"));
    const line = widget.querySelector("[data-line]");
    widget.remove();
    count(file({ content: "too_large" }));
    expect(message()).toBeUndefined();
    document.body.append(widget);
    expect(message()).toBe("The file is too large to be shown");
    expect(widget.childElementCount).toBe(1);
    expect(line?.isConnected).toBe(true);
  });
});
