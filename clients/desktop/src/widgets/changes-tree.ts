import { pathName, type ChangedFileEntry, type Texts } from "@crawdad/shared";
import { nameLine, pathNodes, pathPieces } from "../file-path";
import { place } from "../place";
import { changeMark, fileIcon, fileType } from "./file-icons";
import { mark, phraseNodes } from "./marks";

/** Folders deeper than this are not nested any more: their files have the rest of the path in their names. */
const MAX_DEPTH = 32;

export interface TreeFolder {
  readonly kind: "folder";
  /** Written as `pathName` does, like every path here. */
  readonly path: string;
  /** Several folders, when each of them has nothing but the next one. */
  readonly name: string;
  readonly children: readonly TreeNode[];
}

export interface TreeFile {
  readonly kind: "file";
  readonly path: string;
  readonly name: string;
  readonly file: ChangedFileEntry;
}

export type TreeNode = TreeFolder | TreeFile;

interface Folder {
  readonly folders: Map<string, Folder>;
  readonly files: TreeFile[];
}

/** The files by their folders (`VIEW-3`): folders first, both in the order of `compare`. */
export function treeOf(
  files: readonly ChangedFileEntry[],
  compare: (a: string, b: string) => number,
): TreeNode[] {
  const root: Folder = { folders: new Map(), files: [] };
  for (const file of files) {
    const path = pathName(file);
    const parts = path.split("/");
    const folders = parts.slice(0, Math.min(parts.length - 1, MAX_DEPTH));
    let folder = root;
    for (const name of folders) {
      let next = folder.folders.get(name);
      if (!next) {
        next = { folders: new Map(), files: [] };
        folder.folders.set(name, next);
      }
      folder = next;
    }
    folder.files.push({ kind: "file", path, name: parts.slice(folders.length).join("/"), file });
  }
  const byName = (a: TreeNode, b: TreeNode): number =>
    compare(a.name, b.name) || (a.name < b.name ? -1 : 1);
  const nodes = (folder: Folder, above: string): TreeNode[] => [
    ...[...folder.folders].map(([name, held]) => folderNode(name, held, above)).sort(byName),
    ...folder.files.sort(byName),
  ];
  const folderNode = (first: string, held: Folder, above: string): TreeFolder => {
    let name = first;
    let folder = held;
    for (;;) {
      const [only] = folder.folders;
      if (!only || folder.folders.size > 1 || folder.files.length > 0) break;
      name += `/${only[0]}`;
      folder = only[1];
    }
    const path = above + name;
    return { kind: "folder", path, name, children: nodes(folder, `${path}/`) };
  };
  return nodes(root, "");
}

/** A line of the tree on the page. */
interface Item {
  readonly key: string;
  readonly node: TreeNode;
  readonly element: HTMLLIElement;
  /** What is in a folder. */
  readonly group?: HTMLUListElement;
  /** What the row was drawn from. */
  readonly drawn: string;
}

let rows = 0;

/**
 * The tree of the changed files (`VIEW-3`), for the keyboard as the ARIA pattern of a tree says: one of its items is
 * in the order of Tab, the arrows go to the others. An item stays the same element from one list to the next, with the
 * focus, and so do the folders that the owner closed.
 */
export class ChangesTree {
  readonly element: HTMLUListElement;
  private readonly closed = new Set<string>();
  private items = new Map<string, Item>();
  private readonly byElement = new WeakMap<Element, Item>();
  /** The item that Tab goes to. */
  private active: string | undefined;

  constructor(
    private readonly doc: Document,
    private readonly texts: Texts,
    /** The owner chose the file with this path. */
    private readonly choose: (path: string) => void,
  ) {
    this.element = doc.createElement("ul");
    this.element.dataset["role"] = "changes-tree";
    this.element.setAttribute("role", "tree");
    this.element.setAttribute("aria-label", texts.say("changes.tree"));
    this.element.addEventListener("click", (event) => this.clicked(event));
    this.element.addEventListener("keydown", (event) => this.key(event));
  }

  show(files: readonly ChangedFileEntry[], chosen: string | undefined): void {
    const before = this.visible();
    const at = before.findIndex(({ key }) => key === this.active);
    const hadFocus = this.element.contains(this.doc.activeElement);

    const items = new Map<string, Item>();
    const put = (nodes: readonly TreeNode[]): Element[] =>
      nodes.map((node) => {
        const item = this.item(node);
        items.set(item.key, item);
        this.byElement.set(item.element, item);
        if (node.kind === "folder") {
          if (item.group) place(item.group, put(node.children));
          this.showOpen(item);
        } else {
          item.element.ariaSelected = String(node.path === chosen);
        }
        return item.element;
      });
    place(this.element, put(treeOf(files, (a, b) => this.texts.compare(a, b))));
    this.items = items;

    const visible = this.visible();
    const active = visible.find(({ key }) => key === this.active);
    if (active) {
      // It came to stand in another folder, which took the focus from it.
      if (hadFocus && !this.element.contains(this.doc.activeElement)) active.element.focus();
      return;
    }
    // What the owner was at is gone: the one that is in its place now.
    const next = visible[Math.min(Math.max(at, 0), visible.length - 1)];
    this.active = undefined;
    if (next) this.activate(next, hadFocus);
  }

  private item(node: TreeNode): Item {
    const key = `${node.kind} ${node.path}`;
    const known = this.items.get(key);
    const drawn =
      node.kind === "folder"
        ? node.name
        : JSON.stringify([node.name, { ...node.file, file_id: "", size: 0 }]);
    if (known?.drawn === drawn) return { ...known, node };

    const element = known?.element ?? this.doc.createElement("li");
    const row = this.doc.createElement("div");
    row.dataset["role"] = "changes-row";
    row.id = `cd-changes-row-${++rows}`;
    // Without it an item of a folder would be called by everything in the folder.
    element.setAttribute("aria-labelledby", row.id);
    element.setAttribute("role", "treeitem");
    element.dataset["role"] = `changes-${node.kind}`;
    if (!known) element.tabIndex = -1;
    if (node.kind === "folder") {
      row.append(this.name(node.name));
      const group = known?.group ?? this.doc.createElement("ul");
      group.setAttribute("role", "group");
      if (known) element.firstElementChild?.replaceWith(row);
      else element.append(row, group);
      return { key, node, element, group, drawn };
    }
    this.drawFile(row, node);
    element.dataset["change"] = node.file.change;
    element.replaceChildren(row);
    return { key, node, element, drawn };
  }

  private drawFile(row: HTMLElement, { name, file }: TreeFile): void {
    const { doc, texts } = this;
    const { escaped, old_path: old, executable } = file;
    row.append(
      changeMark(doc, texts, file.change),
      fileIcon(doc, texts, fileType(file)),
      this.name(name),
    );
    if (old !== undefined) {
      const line = mark(doc, "old-path", "");
      const path = pathNodes(doc, texts, pathName({ path: old, ...(escaped && { escaped }) }));
      line.append(...phraseNodes(doc, texts.compose("changes.old_path", { path })));
      row.append(line);
    }
    if (executable)
      row.append(mark(doc, "changes-executable", texts.say(`changes.executable.${executable}`)));
  }

  /** The tooltip has the whole of a name that is shortened. */
  private name(name: string): HTMLElement {
    const line = nameLine(this.doc, this.texts, name);
    line.title = pathPieces(name)
      .map((piece) => (piece.kind === "text" ? piece.text : `⟨${piece.name}⟩`))
      .join("");
    return line;
  }

  private showOpen({ node, element, group }: Item): void {
    const isOpen = !this.closed.has(node.path);
    element.ariaExpanded = String(isOpen);
    if (group) group.hidden = !isOpen;
  }

  private setOpen(item: Item, isOpen: boolean): void {
    if (isOpen) this.closed.delete(item.node.path);
    else this.closed.add(item.node.path);
    this.showOpen(item);
  }

  private act(item: Item): void {
    if (item.node.kind === "folder") this.setOpen(item, this.closed.has(item.node.path));
    else this.choose(item.node.path);
  }

  private clicked({ target }: Event): void {
    const row = target instanceof Element ? target.closest("[data-role=changes-row]") : null;
    const item = row?.parentElement && this.byElement.get(row.parentElement);
    if (!item) return;
    this.activate(item, true);
    this.act(item);
  }

  private key(event: KeyboardEvent): void {
    if (event.ctrlKey || event.altKey || event.metaKey || event.shiftKey) return;
    const visible = this.visible();
    const at = visible.findIndex(({ key }) => key === this.active);
    const item = visible[at];
    if (!item) return;
    const isOpen = item.node.kind === "folder" && !this.closed.has(item.node.path);
    let next: Item | undefined;
    switch (event.key) {
      case "ArrowDown":
        next = visible[at + 1];
        break;
      case "ArrowUp":
        next = visible[at - 1];
        break;
      case "Home":
        next = visible[0];
        break;
      case "End":
        next = visible.at(-1);
        break;
      case "ArrowRight":
        if (isOpen) next = visible[at + 1];
        else if (item.node.kind === "folder") this.setOpen(item, true);
        break;
      case "ArrowLeft": {
        const folder = item.element.parentElement?.closest("[data-role=changes-folder]");
        if (isOpen) this.setOpen(item, false);
        else if (folder) next = this.byElement.get(folder);
        break;
      }
      case "Enter":
      case " ":
        this.act(item);
        break;
      default:
        return;
    }
    event.preventDefault();
    if (next) this.activate(next, true);
  }

  private activate(item: Item, focus: boolean): void {
    const before = this.active === undefined ? undefined : this.items.get(this.active);
    if (before) before.element.tabIndex = -1;
    this.active = item.key;
    item.element.tabIndex = 0;
    if (focus) item.element.focus();
  }

  /** The items that are not in a closed folder, from the top. */
  private visible(): Item[] {
    return [...this.element.querySelectorAll("[role=treeitem]")].flatMap((element) => {
      const item = this.byElement.get(element);
      return item && !element.parentElement?.closest("[role=group][hidden]") ? [item] : [];
    });
  }
}
