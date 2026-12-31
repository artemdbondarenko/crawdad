import {
  pathName,
  type Changes,
  type ChangesListed,
  type ChangesStatus,
  type RecentEntry,
} from "@crawdad/shared";
import { pathNodes } from "../file-path";
import { ChangesTree } from "./changes-tree";
import { phraseNodes } from "./marks";
import { Widget, type WidgetContext } from "./widget";

/** The changed files as a tree, what is not shown and the sign of recent changes (`VIEW-3`, `VIEW-6`, `VIEW-9`). */
export class ChangesWidget extends Widget {
  private readonly box = this.ownerDocument.createElement("section");
  private readonly untracked = this.ownerDocument.createElement("input");
  private readonly untrackedLabel = this.ownerDocument.createElement("label");
  private readonly message = this.ownerDocument.createElement("div");
  private readonly hiddenBox = this.ownerDocument.createElement("div");
  private readonly lines = this.ownerDocument.createElement("div");
  private readonly nested = this.ownerDocument.createElement("details");
  private readonly nestedCount = this.ownerDocument.createElement("summary");
  private readonly nestedPaths = this.ownerDocument.createElement("ul");
  private readonly sign = this.ownerDocument.createElement("button");
  private readonly recent = this.ownerDocument.createElement("div");
  private tree: ChangesTree | undefined;
  private stop: (() => void) | undefined;

  override connectedCallback(): void {
    super.connectedCallback();
    const changes = this.context?.connection.changes;
    if (!changes || this.stop) return;
    this.draw(changes.changes);
    const unsubscribe = changes.subscribe((now) => this.draw(now));
    changes.watch(true);
    this.stop = () => {
      unsubscribe();
      changes.watch(false);
    };
  }

  override disconnectedCallback(): void {
    super.disconnectedCallback();
    this.stop?.();
    this.stop = undefined;
  }

  protected build({ connection }: WidgetContext): void {
    const { box, untracked, untrackedLabel, message, hiddenBox, lines, nested, sign, recent } =
      this;
    const { changes } = connection;
    box.dataset["role"] = "changes";
    box.setAttribute("aria-label", this.texts.say("changes.tree"));

    untracked.type = "checkbox";
    untracked.dataset["role"] = "changes-untracked";
    untracked.addEventListener("change", () => changes.setShowsUntracked(untracked.checked));
    untrackedLabel.append(untracked, this.texts.say("changes.show_untracked"));
    message.dataset["role"] = "changes-message";
    this.tree = new ChangesTree(this.ownerDocument, this.texts, (path) => changes.choose(path));

    hiddenBox.dataset["role"] = "changes-hidden";
    nested.dataset["role"] = "changes-nested";
    nested.append(this.nestedCount, this.nestedPaths);
    sign.type = "button";
    sign.dataset["role"] = "recent-sign";
    sign.textContent = "!";
    sign.title = this.texts.say("changes.recent");
    sign.setAttribute("aria-label", this.texts.say("changes.recent"));
    sign.addEventListener("click", () => this.showRecent(recent.hidden === true));
    recent.dataset["role"] = "recent-list";
    this.showRecent(false);
    hiddenBox.append(lines, nested, sign, recent);
    box.append(untrackedLabel, message, this.tree.element, hiddenBox);
    this.append(box);
  }

  private showRecent(shows: boolean): void {
    this.recent.hidden = !shows;
    this.sign.ariaExpanded = String(shows);
  }

  private draw(changes: Changes): void {
    const { status, listed, showsUntracked } = changes;
    const isReady = status?.state === "ready";
    // The numbers and the files of one count: those of `status` may be ahead of the list.
    const ready = isReady && listed?.status.state === "ready" ? listed : undefined;
    const files = ready?.files.filter((file) => showsUntracked || !file.untracked) ?? [];

    this.box.dataset["changesState"] = status?.state ?? "";
    this.untracked.checked = showsUntracked;
    this.untrackedLabel.hidden = !isReady;
    const said = status && files.length === 0 ? this.words(status, ready) : [];
    this.message.hidden = said.length === 0;
    this.message.replaceChildren(...said.map((words) => this.paragraph(words)));
    if (this.tree) {
      this.tree.show(files, changes.chosen?.path);
      this.tree.element.hidden = files.length === 0;
    }

    const lines = ready ? this.notShown(ready, showsUntracked) : [];
    this.lines.replaceChildren(...lines.map((words) => this.paragraph(words)));
    this.drawNested(ready);
    this.sign.hidden = !status?.recent;
    if (this.sign.hidden) this.showRecent(false);
    this.drawRecent(listed?.recent ?? []);
    this.hiddenBox.hidden = lines.length === 0 && this.nested.hidden && this.sign.hidden;
  }

  /** What is said in place of the tree. */
  private words({ state }: ChangesStatus, ready: ChangesListed | undefined): string[] {
    const { texts } = this;
    if (state === "home_folder") {
      return [
        texts.say("changes.state.home_folder"),
        texts.say("changes.state.home_folder.why"),
        texts.say("changes.state.home_folder.start"),
      ];
    }
    if (state !== "ready") return [texts.say(`changes.state.${state}`)];
    // The list is on its way.
    if (!ready) return [texts.say("changes.state.counting")];
    return [texts.say(ready.status.files === 0 ? "changes.none" : "changes.none_in_git")];
  }

  private notShown({ status, files }: ChangesListed, showsUntracked: boolean): string[] {
    const { texts } = this;
    const { hidden_files: hidden, hidden_folders: folders, closed_folders: closed } = status;
    const lines: string[] = [];
    if (!showsUntracked && status.untracked > 0)
      lines.push(texts.say("changes.untracked_hidden", { count: status.untracked }));
    if (hidden > 0 && folders > 0)
      lines.push(texts.say("changes.hidden.both", { files: hidden, folders }));
    else if (hidden > 0) lines.push(texts.say("changes.hidden.files", { count: hidden }));
    else if (folders > 0) lines.push(texts.say("changes.hidden.folders", { count: folders }));
    // Past the limit of the list; those that are not in git are not told twice.
    const unlisted = showsUntracked
      ? status.files - files.length
      : status.files - status.untracked - files.filter((file) => !file.untracked).length;
    if (unlisted > 0) lines.push(texts.say("changes.unlisted", { count: unlisted }));
    if (closed > 0) lines.push(texts.say("changes.closed_folders", { count: closed }));
    return lines;
  }

  private drawNested(ready: ChangesListed | undefined): void {
    const count = ready?.status.nested ?? 0;
    this.nested.hidden = count === 0;
    this.nestedCount.textContent = this.texts.say("changes.nested", { count });
    const paths = (ready?.nested ?? []).map((entry) => {
      const item = this.ownerDocument.createElement("li");
      item.append(...pathNodes(this.ownerDocument, this.texts, pathName(entry)));
      return item;
    });
    this.nestedPaths.replaceChildren(...paths);
  }

  private drawRecent(entries: readonly RecentEntry[]): void {
    const list = this.ownerDocument.createElement("ul");
    for (const entry of entries) {
      const item = this.ownerDocument.createElement("li");
      item.append(...this.recentWords(entry));
      list.append(item);
    }
    this.recent.replaceChildren(list, this.paragraph(this.texts.say("changes.recent.hint")));
  }

  private recentWords({ what, path, escaped, changed_at: at }: RecentEntry): (Node | string)[] {
    const { texts } = this;
    const doc = this.ownerDocument;
    const time = texts.time(new Date(at));
    if (what === "repository") return [texts.say("changes.recent.repository", { time })];
    if (path === null) return [texts.say("changes.recent.global", { time })];
    const nodes = pathNodes(doc, texts, pathName({ path, ...(escaped && { escaped }) }));
    return phraseNodes(doc, texts.compose("changes.recent.rules", { time, path: nodes }));
  }

  private paragraph(words: string): HTMLParagraphElement {
    const paragraph = this.ownerDocument.createElement("p");
    paragraph.textContent = words;
    return paragraph;
  }
}
