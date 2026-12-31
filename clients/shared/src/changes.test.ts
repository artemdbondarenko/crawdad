import { describe, expect, it } from "vitest";
import {
  ChangesRegistry,
  changedCount,
  pathName,
  type Changes,
  type ChangesStatus,
} from "./changes";
import type {
  ChangedFileEntry,
  ChangesFile,
  ChangesFilePage,
  ChangesList,
  ChangesPage,
  ChangesWatch,
} from "./generated/protocol";

type Sent = ChangesWatch | ChangesList | ChangesFile;

const READY: ChangesStatus = {
  revision: "r1",
  state: "ready",
  files: 2,
  untracked: 1,
  hidden_files: 0,
  hidden_folders: 0,
  closed_folders: 0,
  nested: 0,
  recent: 0,
};

function file(path: string, id: string, more: Partial<ChangedFileEntry> = {}): ChangedFileEntry {
  return { kind: "file", path, file_id: id, change: "changed", content: "text", ...more };
}

/** A registry with what it sent and what it told; the test plays the service. */
class Service {
  readonly sent: Sent[] = [];
  readonly seen: Changes[] = [];
  readonly registry = new ChangesRegistry((message) => this.sent.push(message));

  constructor() {
    this.registry.subscribe((changes) => this.seen.push(changes));
    this.registry.connected();
  }

  tell(status: Partial<ChangesStatus>): void {
    this.registry.told({ type: "changes.changed", ...READY, ...status });
  }

  page(revision: string, entries: ChangesPage["entries"], next: string | null = null): void {
    this.registry.page({ type: "changes.page", revision, entries, next_cursor: next });
  }

  lines(
    revision: string,
    id: string,
    lines: ChangesFilePage["lines"],
    next: string | null = null,
  ): void {
    this.registry.filePage({
      ...{ type: "changes.file.page", revision, file_id: id },
      ...{ lines, next_cursor: next },
    });
  }

  /** What was sent since the last call. */
  take(): Sent[] {
    return this.sent.splice(0);
  }

  get now(): Changes {
    return this.registry.changes;
  }

  get paths(): string[] | undefined {
    return this.now.listed?.files.map(({ path }) => path);
  }
}

/** The owner sees the files a and b of the revision r1. */
function watching(): Service {
  const service = new Service();
  service.registry.watch(true);
  service.tell({});
  service.page("r1", [file("a", "0"), file("b", "1")]);
  service.take();
  return service;
}

const list = (revision: string, cursor?: string): Sent => ({
  ...{ type: "changes.list", revision },
  ...(cursor && { cursor }),
});
const lines = (revision: string, id: string, cursor?: string): Sent => ({
  ...{ type: "changes.file", revision, file_id: id },
  ...(cursor && { cursor }),
});
const same = (text: string) => ({ change: "same", text }) as const;

describe("the changes in the working folder", () => {
  it("VIEW-2: nothing is read until the owner can see it, and the service hears of that", () => {
    const service = new Service();
    service.tell({});
    expect(service.now.status?.files).toBe(2);
    expect(service.take()).toEqual([]);

    service.registry.watch(true);
    service.registry.watch(true);
    expect(service.take()).toEqual([{ type: "changes.watch", open: true }, list("r1")]);

    service.page("r1", []);
    service.registry.watch(false);
    service.tell({ revision: "r2" });
    expect(service.take()).toEqual([{ type: "changes.watch", open: false }]);
  });

  it("CHG-12: a list is shown once all of its pages are here", () => {
    const service = new Service();
    service.registry.watch(true);
    service.tell({});
    service.take();
    service.page("r1", [file("a", "0")], "1");
    expect(service.paths).toBeUndefined();
    expect(service.take()).toEqual([list("r1", "1")]);

    const nested = { kind: "nested", path: "lib" } as const;
    const at = "2026-01-01T10:00:00Z";
    const recent = { kind: "recent", path: null, what: "repository", changed_at: at } as const;
    service.page("r1", [file("b", "1"), nested, recent]);
    expect(service.paths).toEqual(["a", "b"]);
    expect(service.now.listed).toMatchObject({ nested: [nested], recent: [recent] });
    expect(service.seen.at(-1)).toEqual(service.now);
    expect(service.take()).toEqual([]);
  });

  it("VIEW-7: a count that comes while a list is read is read after it, and what is shown stays meanwhile", () => {
    const service = watching();
    service.tell({ revision: "r2" });
    service.page("r2", [file("a", "0")], "1");
    service.tell({ revision: "r3" });
    service.tell({ revision: "r4" });
    expect(service.take()).toEqual([list("r2"), list("r2", "1")]);
    expect(service.paths).toEqual(["a", "b"]);

    service.page("r2", [file("c", "1")]);
    expect(service.paths).toEqual(["a", "c"]);
    expect(service.take()).toEqual([list("r4")]);
    service.page("r1", [file("late", "0")]);
    expect(service.paths).toEqual(["a", "c"]);
  });

  it("VIEW-7: when a revision is gone, the current one is asked for", () => {
    const service = watching();
    service.registry.choose("a");
    service.tell({ revision: "r2" });
    service.tell({ revision: "r3" });
    service.take();

    expect(service.registry.failed("unknown_revision")).toBe(true);
    expect(service.take()).toEqual([list("r3")]);
    service.page("r2", [file("late", "0")]);
    expect(service.paths).toEqual(["a", "b"]);
    // Now it is about the file: the current list is on its way and is not asked for twice.
    service.registry.failed("unknown_revision");
    expect(service.take()).toEqual([]);
    service.page("r3", [file("a", "7")]);
    expect(service.take()).toEqual([lines("r3", "7")]);

    // The list is the current one, and the file is still read of the one before.
    service.tell({ revision: "r4" });
    service.page("r4", [file("a", "8")]);
    service.take();
    service.registry.failed("unknown_revision");
    expect(service.take()).toEqual([lines("r4", "8")]);
  });

  it("CHG-10: a count that did not succeed takes the place of the list at once", () => {
    const service = watching();
    service.tell({ revision: "r2" });
    service.take();
    service.tell({ revision: null, state: "too_slow", files: 0, untracked: 0 });
    expect(service.now.listed).toMatchObject({ files: [], status: { state: "too_slow" } });
    service.page("r2", [file("late", "0")]);
    expect(service.paths).toEqual([]);
    expect(service.take()).toEqual([]);
  });

  it("VIEW-4: the lines of the chosen file are shown once all are here, a long line whole", () => {
    const service = watching();
    service.registry.choose("nowhere");
    expect(service.now.chosen).toBeUndefined();
    service.registry.choose("b");
    service.registry.choose("b");
    expect(service.take()).toEqual([lines("r1", "1")]);
    expect(service.now.chosen).toEqual({ path: "b", file: file("b", "1") });

    service.lines("r1", "1", [same("one"), { change: "added", text: "lo", more: true }], "1");
    expect(service.now.chosen?.lines).toBeUndefined();
    expect(service.take()).toEqual([lines("r1", "1", "1")]);
    service.lines("r1", "0", [same("of another file")]);
    service.lines("r1", "1", [{ change: "added", text: "ng" }]);
    expect(service.now.chosen?.lines).toEqual([same("one"), { change: "added", text: "long" }]);
  });

  it("CHG-13: a page that comes twice, as the file was chosen again, is taken once", () => {
    const service = watching();
    service.registry.choose("a");
    service.registry.choose("b");
    service.registry.choose("a");
    expect(service.take()).toEqual([lines("r1", "0"), lines("r1", "1"), lines("r1", "0")]);
    service.lines("r1", "0", [same("one")], "1");
    service.lines("r1", "0", [same("one")], "1");
    service.lines("r1", "0", [same("two")]);
    expect(service.now.chosen?.lines).toEqual([same("one"), same("two")]);
  });

  it("VIEW-7: the chosen file is read again with every count, and its lines stay until then", () => {
    const service = watching();
    service.registry.choose("b");
    service.lines("r1", "1", [same("old")]);
    service.tell({ revision: "r2" });
    service.page("r2", [file("b", "0")]);
    expect(service.take()).toEqual([lines("r1", "1"), list("r2"), lines("r2", "0")]);
    expect(service.now.chosen?.lines).toEqual([same("old")]);

    // A count comes while the file is read: that is finished first.
    service.tell({ revision: "r3" });
    service.page("r3", [file("b", "5")]);
    expect(service.take()).toEqual([list("r3")]);
    service.lines("r2", "0", [same("new")]);
    expect(service.now.chosen?.lines).toEqual([same("new")]);
    expect(service.take()).toEqual([lines("r3", "5")]);
  });

  it("VIEW-7: a chosen file that no longer differs is told so, and is there again when it does", () => {
    const service = watching();
    service.registry.choose("b");
    service.lines("r1", "1", [same("old")]);
    service.tell({ revision: null, state: "too_slow" });
    // Nobody knows whether it differs.
    expect(service.now.chosen?.lines).toEqual([same("old")]);

    service.tell({ revision: "r2" });
    service.page("r2", [file("a", "0")]);
    expect(service.now.chosen).toEqual({ path: "b" });
    service.tell({ revision: "r3" });
    service.page("r3", [file("b", "0", { content: "binary" })]);
    expect(service.now.chosen?.file?.content).toBe("binary");
    expect(service.take().filter(({ type }) => type === "changes.file")).toEqual([
      lines("r1", "1"),
    ]);
  });

  it("CHG-9: a file whose lines cannot be given says so", () => {
    const service = watching();
    service.registry.choose("a");
    expect(service.registry.failed("change_unavailable")).toBe(true);
    expect(service.now.chosen).toEqual({ path: "a", file: file("a", "0"), failed: true });
    expect(service.registry.failed("change_unavailable")).toBe(true);
    expect(service.registry.failed("folder_untrusted")).toBe(true);
    expect(service.registry.failed("chat_not_saved")).toBe(false);
  });

  it("VIEW-7: a lost connection leaves what is shown, and the next one goes on", () => {
    const service = watching();
    service.tell({ revision: "r2" });
    service.page("r2", [file("half", "0")], "1");
    service.registry.lost();
    expect(service.paths).toEqual(["a", "b"]);
    service.take();

    service.registry.connected();
    service.tell({ revision: "r2" });
    expect(service.take()).toEqual([{ type: "changes.watch", open: true }, list("r2")]);
    service.page("r2", [file("whole", "0")]);
    expect(service.paths).toEqual(["whole"]);
  });

  it("VIEW-7: without a connection nothing is sent, and what the owner did meanwhile is made up for", () => {
    const service = watching();
    service.registry.choose("a");
    service.lines("r1", "0", [same("half")], "1");
    service.registry.lost();
    service.registry.choose("b");
    service.registry.watch(false);
    service.registry.watch(true);
    expect(service.take()).toEqual([lines("r1", "0"), lines("r1", "0", "1")]);

    // Only the connection was gone: the revision is the same.
    service.registry.connected();
    service.tell({});
    expect(service.take()).toEqual([{ type: "changes.watch", open: true }, lines("r1", "1")]);
    service.lines("r1", "1", [same("whole")]);
    expect(service.now.chosen?.lines).toEqual([same("whole")]);
    service.tell({});
    expect(service.take()).toEqual([]);
  });

  it("VIEW-1: counts every choice of a file that is listed, the same one again too, and reads it once", () => {
    const service = watching();
    expect(service.now.choices).toBe(0);
    service.registry.choose("a");
    service.registry.choose("a");
    service.registry.choose("nowhere");
    expect(service.now.choices).toBe(2);
    expect(service.take()).toEqual([lines("r1", "0")]);
  });

  it("VIEW-1, VIEW-9: the number is that of the files the owner wants to see", () => {
    const service = new Service();
    expect(changedCount(service.now)).toBeUndefined();
    service.tell({});
    expect(changedCount(service.now)).toBe(2);
    service.registry.setShowsUntracked(false);
    expect(service.seen.at(-1)?.showsUntracked).toBe(false);
    expect(changedCount(service.now)).toBe(1);
    service.tell({ files: 1 });
    expect(changedCount(service.now)).toBeUndefined();
    service.tell({ state: "unreadable" });
    expect(changedCount(service.now)).toBeUndefined();
    const told = service.seen.length;
    service.registry.setShowsUntracked(false);
    expect(service.seen).toHaveLength(told);
  });

  it("VIEW-5: an escaped path and one that only looks like it have two names", () => {
    expect(pathName({ path: "a\\xff", escaped: true })).toBe("a\\xff");
    expect(pathName({ path: "a\\xff" })).toBe("a\\\\xff");
  });
});
