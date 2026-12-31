import { beforeEach, describe, expect, it } from "vitest";
import { textsOf, type ChangedFileEntry } from "@crawdad/shared";
import { ChangesTree, treeOf, type TreeNode } from "./changes-tree";

const texts = textsOf("en");

function file(path: string, more: Partial<ChangedFileEntry> = {}): ChangedFileEntry {
  return { kind: "file", path, file_id: "0", change: "changed", content: "text", ...more };
}

/** The tree as lines, each folder with a slash at its end. */
function outline(nodes: readonly TreeNode[], indent = ""): string[] {
  return nodes.flatMap((node) =>
    node.kind === "file"
      ? [indent + node.name]
      : [`${indent}${node.name}/`, ...outline(node.children, `${indent}  `)],
  );
}

const compare = (a: string, b: string): number => texts.compare(a, b);
const of = (...paths: string[]): string[] =>
  outline(
    treeOf(
      paths.map((path) => file(path)),
      compare,
    ),
  );

describe("the files by their folders", () => {
  it("VIEW-3: folders come first, and one that holds only a folder is one line with it", () => {
    expect(of("z.ts", "a10.ts", "a2.ts", "src/main/java/A.java", "src/main/java/b/B.java")).toEqual(
      ["src/main/java/", "  b/", "    B.java", "  A.java", "a2.ts", "a10.ts", "z.ts"],
    );
    expect(of("a/b/x", "a/c/y", "a/d")).toEqual(["a/", "  b/", "    x", "  c/", "    y", "  d"]);
  });

  it("VIEW-5: paths that differ in bytes only are two files, and a folder of both kinds is one", () => {
    const nodes = treeOf(
      [file("d/\\xff", { escaped: true }), file("d/\\xff"), file("d/a")],
      compare,
    );
    expect(outline(nodes)).toHaveLength(4);
    expect(new Set(outline(nodes)).size).toBe(4);
  });

  it("VIEW-3: folders too deep for a page are in the names of their files", () => {
    // Every folder has a file, so none is one line with the next.
    const paths = Array.from({ length: 500 }, (_, depth) => `${"a/".repeat(depth)}f`);
    const depth = Math.max(...of(...paths).map((line) => line.search(/\S/) / 2));
    expect(depth).toBe(32);
    expect(of(...paths)).toHaveLength(500 + 32);
  });
});

describe("the tree on the page", () => {
  const chosen: string[] = [];
  let tree: ChangesTree;

  beforeEach(() => {
    chosen.length = 0;
    tree = new ChangesTree(document, texts, (path) => chosen.push(path));
    document.body.replaceChildren(tree.element);
  });

  const items = (): HTMLElement[] => [
    ...tree.element.querySelectorAll<HTMLElement>("[role=treeitem]"),
  ];
  /** What an item is called: the name of a file or a folder without the words of its pictures. */
  const called = (item: Element | null | undefined): string =>
    item?.querySelector("[data-role=file-name]")?.textContent ?? "";
  const item = (name: string): HTMLElement => {
    const found = items().find((one) => called(one) === name);
    if (!found) throw new Error(`No ${name}`);
    return found;
  };
  const row = (name: string): HTMLElement => item(name).firstElementChild as HTMLElement;
  const inSight = (): string[] =>
    items()
      .filter((one) => !one.parentElement?.closest("[hidden]"))
      .map(called);
  const press = (key: string, more: KeyboardEventInit = {}): KeyboardEvent => {
    const event = new KeyboardEvent("keydown", { key, bubbles: true, cancelable: true, ...more });
    document.activeElement?.dispatchEvent(event);
    return event;
  };
  const focused = (): string => called(document.activeElement);
  const FILES = [file("src/a.ts"), file("src/b.ts"), file("z.ts")];

  it("VIEW-3: an item has the change, the type and the name, and what else is to be said", () => {
    tree.show(
      [
        file("new.py", { change: "new" }),
        file("dir/now.ts", { change: "renamed", old_path: "was\u202E.ts" }),
        file("run.sh", { executable: "added" }),
        file("stop.sh", { executable: "removed" }),
        file("gone.md", { change: "deleted" }),
        file("byte.sh", { change: "renamed", old_path: "\\xff.sh", escaped: true }),
      ],
      "run.sh",
    );
    const spoken = (name: string): (string | null)[] =>
      [...row(name).querySelectorAll("[role=img]")].map((picture) => picture.ariaLabel);
    expect(spoken("new.py")).toEqual(["New", "Python"]);
    expect(spoken("now.ts")).toEqual(["Renamed", "TypeScript"]);
    expect(spoken("gone.md")).toEqual(["Deleted", "Markdown"]);
    expect(item("gone.md").dataset["change"]).toBe("deleted");
    expect(row("now.ts").textContent).toContain("Before: was⟨RLO⟩.ts");
    expect(row("byte.sh").textContent).toContain("Before: ⟨0xFF⟩.sh");
    expect(row("run.sh").textContent).toContain("Can now be run as a program");
    expect(row("stop.sh").textContent).toContain("Can no longer be run as a program");
    expect(item("run.sh").ariaSelected).toBe("true");
    expect(item("stop.sh").ariaSelected).toBe("false");

    // Named by its own row, not by everything in the folder.
    const folder = item("dir");
    expect(folder.getAttribute("aria-labelledby")).toBe(row("dir").id);
    expect(new Set(items().map((one) => one.getAttribute("aria-labelledby"))).size).toBe(7);
    expect(row("now.ts").querySelector<HTMLElement>("[data-role=file-name]")?.title).toBe("now.ts");
  });

  it("VIEW-7: the folders the owner closed stay closed when files come and go", () => {
    tree.show(FILES, undefined);
    row("src").click();
    expect(item("src").ariaExpanded).toBe("false");
    expect(inSight()).toEqual(["src", "z.ts"]);

    tree.show([...FILES, file("src/c.ts")], undefined);
    expect(inSight()).toEqual(["src", "z.ts"]);
    tree.show([file("z.ts")], undefined);
    tree.show(FILES, undefined);
    expect(inSight()).toEqual(["src", "z.ts"]);
    row("src").click();
    expect(inSight()).toEqual(["src", "a.ts", "b.ts", "z.ts"]);
    expect(chosen).toEqual([]);
  });

  it("VIEW-3: a press on a file chooses it, one beside the rows does nothing", () => {
    tree.show(FILES, undefined);
    row("b.ts").click();
    item("src").click();
    tree.element.click();
    expect(chosen).toEqual(["src/b.ts"]);
    expect(focused()).toBe("b.ts");
    expect(inSight()).toHaveLength(4);
  });

  it("VIEW-3: the arrows go through the tree, close and open folders, and one item is in the order of Tab", () => {
    tree.show(FILES, undefined);
    const tabs = (): string[] =>
      items()
        .filter(({ tabIndex }) => tabIndex === 0)
        .map(called);
    expect(tabs()).toEqual(["src"]);
    item("src").focus();
    const steps: [string, string][] = [
      ["ArrowUp", "src"],
      ["ArrowRight", "a.ts"],
      ["ArrowRight", "a.ts"],
      ["ArrowDown", "b.ts"],
      ["ArrowLeft", "src"],
      ["End", "z.ts"],
      ["ArrowDown", "z.ts"],
      ["ArrowLeft", "z.ts"],
      ["ArrowUp", "b.ts"],
      ["Home", "src"],
      ["ArrowLeft", "src"],
      ["ArrowDown", "z.ts"],
      ["Home", "src"],
      ["ArrowRight", "src"],
      ["ArrowDown", "a.ts"],
    ];
    for (const [key, name] of steps) {
      expect(press(key).defaultPrevented, key).toBe(true);
      expect(focused(), key).toBe(name);
      expect(tabs()).toEqual([name]);
    }
    press("Enter");
    press("ArrowDown");
    press(" ");
    expect(chosen).toEqual(["src/a.ts", "src/b.ts"]);
    expect(press("x").defaultPrevented).toBe(false);
    expect(press("ArrowDown", { altKey: true }).defaultPrevented).toBe(false);
    expect(focused()).toBe("b.ts");
  });

  it("VIEW-7: the focus stays on its file, and goes to the one in its place when the file is gone", () => {
    tree.show(FILES, undefined);
    row("b.ts").click();
    const element = item("b.ts");
    tree.show([file("src/a0.ts"), ...FILES], undefined);
    expect(document.activeElement).toBe(element);

    // Its folder was one line with the one above and now stands in it, so its element moves.
    tree.show([file("top/src/b.ts")], undefined);
    row("b.ts").click();
    tree.show([file("top/src/b.ts"), file("top/c.ts")], undefined);
    expect(inSight()).toEqual(["top", "src", "b.ts", "c.ts"]);
    expect(focused()).toBe("b.ts");

    tree.show(FILES, undefined);
    row("b.ts").click();
    tree.show([file("src/a.ts"), file("z.ts")], undefined);
    expect(focused()).toBe("z.ts");
    tree.show([], undefined);
    tree.show(FILES, undefined);
    expect(tree.element.contains(document.activeElement)).toBe(false);
    expect(
      items()
        .filter(({ tabIndex }) => tabIndex === 0)
        .map(called),
    ).toEqual(["src"]);
  });

  it("VIEW-2: a tree without the focus never takes it", () => {
    const field = document.createElement("textarea");
    document.body.append(field);
    field.focus();
    tree.show(FILES, undefined);
    tree.show([file("z.ts")], undefined);
    expect(document.activeElement).toBe(field);
  });

  it("VIEW-3: a file is drawn again when something of it changed, and only then", () => {
    tree.show(FILES, undefined);
    const [before, same] = [row("a.ts"), row("b.ts")];
    tree.show(
      [file("src/a.ts", { change: "new" }), file("src/b.ts", { file_id: "9" })],
      "src/b.ts",
    );
    expect(row("a.ts")).not.toBe(before);
    expect(item("a.ts").childElementCount).toBe(1);
    expect(item("a.ts").dataset["change"]).toBe("new");
    expect(row("b.ts")).toBe(same);
    expect(item("b.ts").ariaSelected).toBe("true");
  });
});
