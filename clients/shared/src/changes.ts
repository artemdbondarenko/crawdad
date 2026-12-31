import type {
  ChangedFileEntry,
  ChangesChanged,
  ChangesFile,
  ChangesFilePage,
  ChangesList,
  ChangesPage,
  ChangesWatch,
  ErrorCode,
  NestedEntry,
  RecentEntry,
} from "./generated/protocol";

/** The numbers of the last count, and why there are none (`CHG-1`, `CHG-11`). */
export type ChangesStatus = Omit<ChangesChanged, "type">;

/** What a count lists, whole: never a part of it. */
export interface ChangesListed {
  readonly status: ChangesStatus;
  readonly files: readonly ChangedFileEntry[];
  readonly nested: readonly NestedEntry[];
  readonly recent: readonly RecentEntry[];
}

/** A whole line of a changed file. */
export interface ChangedFileLine {
  readonly change: "same" | "added" | "removed";
  readonly text: string;
}

/** The file the owner chose (`VIEW-7`). */
export interface ChosenFile {
  /** Its name in every revision, see `pathName`. */
  readonly path: string;
  /** Absent once the file no longer differs. */
  readonly file?: ChangedFileEntry;
  /** Absent until all of them are here, and for a file that has none to show. */
  readonly lines?: readonly ChangedFileLine[];
  /** The service could not give the lines. */
  readonly failed?: true;
}

/** What a client shows of the changes in the working folder; a new object on every change. */
export interface Changes {
  /** Absent until the service has told it. */
  readonly status?: ChangesStatus;
  /** The last revision that was read; the one of `status` follows as long as the owner can see it. */
  readonly listed?: ChangesListed;
  readonly chosen?: ChosenFile;
  /** How many times the owner has chosen a file, the same one again too. */
  readonly choices: number;
  /** The checkbox **Show files that are not in git** (`VIEW-9`). */
  readonly showsUntracked: boolean;
}

/** One name for one path, whether the service escaped it or not: written the escaped way. */
export function pathName({ path, escaped }: { path: string; escaped?: true }): string {
  return escaped ? path : path.replaceAll("\\", "\\\\");
}

/** How many changed files there are for the owner; undefined while no number is shown (`VIEW-1`, `VIEW-9`). */
export function changedCount({ status, showsUntracked }: Changes): number | undefined {
  if (status?.state !== "ready") return undefined;
  return status.files - (showsUntracked ? 0 : status.untracked) || undefined;
}

/** The kinds of content that have lines. */
const WITH_LINES: ReadonlySet<ChangedFileEntry["content"]> = new Set(["text", "link", "line_ends"]);

type Entry = ChangesPage["entries"][number];

/**
 * The changes in the working folder as the client knows them. It reads a list and a file page by page, only while the
 * owner can see them, and shows what it had until all pages are here. A revision that is being read is read to its
 * end, also when a newer one is told meanwhile: the service keeps two.
 */
export class ChangesRegistry {
  private readonly listeners = new Set<(changes: Changes) => void>();
  private isConnected = false;
  private isWatched = false;
  private status: ChangesStatus | undefined;
  private listed: ChangesListed | undefined;
  private chosen: ChosenFile | undefined;
  private choices = 0;
  private showsUntracked = true;
  private list: { readonly status: ChangesStatus; readonly entries: Entry[] } | undefined;
  private reading:
    | {
        readonly revision: string;
        readonly file: ChangedFileEntry;
        readonly lines: ChangesFilePage["lines"];
        /** The cursors that were asked for. */
        readonly asked: Set<string>;
      }
    | undefined;

  /** `send` sends a message to the service; it is called only while the service is connected and ready. */
  constructor(
    private readonly send: (message: ChangesWatch | ChangesList | ChangesFile) => void = () => {},
  ) {}

  get changes(): Changes {
    return {
      ...(this.status && { status: this.status }),
      ...(this.listed && { listed: this.listed }),
      ...(this.chosen && { chosen: this.chosen }),
      choices: this.choices,
      showsUntracked: this.showsUntracked,
    };
  }

  /** Calls `listener` on every change; returns the function that stops it. */
  subscribe(listener: (changes: Changes) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  /** Whether the owner can see the files or the code (`VIEW-2`). */
  watch(open: boolean): void {
    if (open === this.isWatched) return;
    this.isWatched = open;
    if (this.isConnected) this.send({ type: "changes.watch", open });
    this.readList();
  }

  setShowsUntracked(shows: boolean): void {
    if (shows === this.showsUntracked) return;
    this.showsUntracked = shows;
    this.changed();
  }

  /** The owner chooses a file by its `pathName`; nothing happens for one that is not listed. */
  choose(path: string): void {
    const file = this.find(path);
    if (!file) return;
    this.choices++;
    if (path !== this.chosen?.path) {
      this.chosen = { path, file };
      this.reading = undefined;
      this.readFile();
    }
    this.changed();
  }

  /** For the connection: the service is ready, and knows nothing yet of this client. */
  connected(): void {
    this.isConnected = true;
    if (this.isWatched) this.send({ type: "changes.watch", open: true });
  }

  /** For the connection: it is gone, with the answers that were on their way; what is shown stays. */
  lost(): void {
    this.isConnected = false;
    this.stopReading();
  }

  /** For the connection: a count ended with another result. */
  told(status: ChangesChanged): void {
    this.status = status;
    if (status.revision === null) {
      this.stopReading();
      this.finishList({ status, entries: [] });
    }
    this.readList();
    const { chosen, listed } = this;
    // The connection went before all of its lines were here, and nothing has changed since.
    if (
      status.revision === listed?.status.revision &&
      chosen?.file &&
      !chosen.lines &&
      !chosen.failed
    )
      this.readFile();
    this.changed();
  }

  /** For the connection: a page of a list. */
  page(page: ChangesPage): void {
    const { list } = this;
    if (page.revision !== list?.status.revision) return;
    list.entries.push(...page.entries);
    if (page.next_cursor !== null) {
      this.send({ type: "changes.list", revision: page.revision, cursor: page.next_cursor });
      return;
    }
    this.list = undefined;
    this.finishList(list);
    this.readList();
    this.changed();
  }

  /** For the connection: a page of the lines of a file. */
  filePage(page: ChangesFilePage): void {
    const { reading } = this;
    if (page.revision !== reading?.revision || page.file_id !== reading.file.file_id) return;
    const cursor = page.next_cursor;
    if (cursor !== null) {
      // The same page again: the file was chosen, left and chosen again while the first one was on its way.
      if (reading.asked.has(cursor)) return;
      reading.asked.add(cursor);
      reading.lines.push(...page.lines);
      this.askForFile(page.revision, page.file_id, cursor);
      return;
    }
    reading.lines.push(...page.lines);
    this.finishFile(reading.file, { lines: wholeLines(reading.lines) });
  }

  /** For the connection: an error about no chat; false when it is not about the changes. */
  failed(code: ErrorCode | undefined): boolean {
    switch (code) {
      case "change_unavailable":
        if (this.reading) this.finishFile(this.reading.file, { failed: true });
        return true;
      case "unknown_revision": {
        // The error names no revision, and the current one is known: what is lost is what is being read of an older one.
        const revision = this.status?.revision;
        if (this.list?.status.revision !== revision) this.list = undefined;
        if (this.reading?.revision !== revision) this.reading = undefined;
        this.readList();
        // Without the current list the file has no name to ask for; it is read once the list is here.
        if (this.listed?.status.revision === revision) this.readFile();
        return true;
      }
      case "folder_untrusted":
        // The service has told of it before.
        return true;
      default:
        return false;
    }
  }

  private stopReading(): void {
    this.list = undefined;
    this.reading = undefined;
  }

  private readList(): void {
    const { status } = this;
    if (!this.isConnected || !this.isWatched || this.list || !status || status.revision === null)
      return;
    if (status.revision === this.listed?.status.revision) return;
    this.list = { status, entries: [] };
    this.send({ type: "changes.list", revision: status.revision });
  }

  private finishList({ status, entries }: { status: ChangesStatus; entries: Entry[] }): void {
    this.listed = {
      status,
      files: entries.filter((entry) => entry.kind === "file"),
      nested: entries.filter((entry) => entry.kind === "nested"),
      recent: entries.filter((entry) => entry.kind === "recent"),
    };
    this.readFile();
  }

  /** Reads the chosen file of the revision that is listed; a state other than `ready` says nothing of the files. */
  private readFile(): void {
    const { chosen, listed } = this;
    if (!this.isConnected || !chosen || this.reading || listed?.status.state !== "ready") return;
    const { revision } = listed.status;
    const file = this.find(chosen.path);
    if (!file || revision === null) {
      this.chosen = { path: chosen.path };
    } else if (!WITH_LINES.has(file.content)) {
      this.chosen = { path: chosen.path, file };
    } else {
      this.reading = { revision, file, lines: [], asked: new Set() };
      this.askForFile(revision, file.file_id);
    }
  }

  private askForFile(revision: string, file: string, cursor?: string): void {
    this.send({
      type: "changes.file",
      revision,
      file_id: file,
      ...(cursor !== undefined && { cursor }),
    });
  }

  private finishFile(file: ChangedFileEntry, what: Pick<ChosenFile, "lines" | "failed">): void {
    const revision = this.reading?.revision;
    this.reading = undefined;
    this.chosen = { path: pathName(file), file, ...what };
    // A newer revision was listed meanwhile.
    if (revision !== this.listed?.status.revision) this.readFile();
    this.changed();
  }

  private find(path: string): ChangedFileEntry | undefined {
    return this.listed?.files.find((file) => pathName(file) === path);
  }

  private changed(): void {
    const { changes } = this;
    for (const listener of this.listeners) listener(changes);
  }
}

/** A line too long for one page comes in parts. */
function wholeLines(parts: ChangesFilePage["lines"]): ChangedFileLine[] {
  const lines: ChangedFileLine[] = [];
  let text = "";
  for (const part of parts) {
    text += part.text;
    if (part.more) continue;
    lines.push({ change: part.change, text });
    text = "";
  }
  return lines;
}
