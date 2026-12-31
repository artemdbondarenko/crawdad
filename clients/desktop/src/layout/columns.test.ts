import { textsOf } from "@crawdad/shared";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { Columns } from "./columns";
import type { ColumnId } from "./format";

const ALL: readonly ColumnId[] = ["chats", "chat", "changes", "file"];

let changed: ReturnType<typeof vi.fn<() => void>>;
let columns: Columns;

/** Shows a variant with all four columns, of which `folded` are folded at first. */
function variant(folded: readonly ColumnId[], oneOf?: readonly ColumnId[]): void {
  columns.start(oneOf);
  document.body.replaceChildren(
    ...ALL.map((id) => {
      const slot = document.createElement("div");
      columns.add(slot, id, folded.includes(id)).append(document.createElement("input"));
      return slot;
    }),
  );
  columns.show(true);
}

const part = (id: ColumnId, role: string): HTMLElement => {
  const found = document.querySelector<HTMLElement>(`[data-column=${id}] > [data-role=${role}]`);
  if (!found) throw new Error(`${id} has no ${role}`);
  return found;
};
const foldButton = (id: ColumnId): HTMLElement =>
  part(id, "column-head").querySelector("button") as HTMLElement;
const fold = (id: ColumnId): void => foldButton(id).click();
const unfold = (id: ColumnId): void => part(id, "column-strip").click();
const unfolded = (): ColumnId[] => ALL.filter((id) => !part(id, "column-body").hidden);

beforeEach(() => {
  changed = vi.fn<() => void>();
  columns = new Columns(document, textsOf("en", "en-US"), changed);
  columns.tell({ count: undefined, recent: false, hasFile: true });
});

describe("Columns", () => {
  it("LAYOUT-7, LAYOUT-9: a column has a title and a button, a folded one is a strip with its title", () => {
    variant(["file"]);
    expect(part("chats", "column-head").textContent).toBe("Chats");
    expect(foldButton("chats").getAttribute("aria-label")).toBe("Fold: Chats");
    expect(foldButton("chats").getAttribute("aria-expanded")).toBe("true");
    expect(part("chats", "column-strip").hidden).toBe(true);

    const strip = part("file", "column-strip");
    expect(strip.textContent).toBe("Code");
    expect(strip.getAttribute("aria-expanded")).toBe("false");
    expect([strip.hidden, part("file", "column-head").hidden]).toEqual([false, true]);
    expect(strip.parentElement?.hasAttribute("data-folded")).toBe(true);
    expect(part("chats", "column-body").parentElement?.hasAttribute("data-folded")).toBe(false);
  });

  it("LAYOUT-10: the strips of the chat and of the chats say that something waits, also in the next variant", () => {
    const said = (id: ColumnId): [boolean, string | null] => [
      !part(id, "column-strip").querySelector<HTMLElement>("[data-role=column-sign]")?.hidden,
      part(id, "column-strip").querySelector("[data-role=column-words]")?.textContent ?? null,
    ];
    variant(["chats"]);
    expect(said("chats")).toEqual([false, "Chats"]);
    columns.wait(new Set<ColumnId>(["chats"]));
    expect(said("chats")).toEqual([true, "Chats: another one is waiting for your answer"]);
    expect(said("chat")).toEqual([false, "Chat"]);
    columns.wait(new Set<ColumnId>(["chat"]));
    expect(said("chats")).toEqual([false, "Chats"]);
    variant(["chat"]);
    expect(said("chat")).toEqual([true, "Chat: waiting for your answer"]);
    // The sign is for the eye; a screen reader has the words.
    const sign = part("chat", "column-strip").querySelector("[data-role=column-sign]");
    expect(sign?.getAttribute("aria-hidden")).toBe("true");
  });

  it("LAYOUT-7: chats and the chat fold to the left, the files and the code to the right", () => {
    variant([]);
    const picture = (element: HTMLElement): string | null | undefined =>
      element.querySelector("path")?.getAttribute("d");
    const [chats, chat, changes, file] = ALL.map((id) => picture(foldButton(id)));
    expect(chats).toBe(chat);
    expect(changes).toBe(file);
    expect(chats).not.toBe(changes);
    // The strip points the other way.
    expect(picture(part("chats", "column-strip"))).toBe(changes);
    expect(picture(part("file", "column-strip"))).toBe(chats);
  });

  it("LAYOUT-7, LAYOUT-9: folding and unfolding go on from the keyboard, and the page is told", () => {
    variant([]);
    foldButton("changes").focus();
    fold("changes");
    expect(unfolded()).toEqual(["chats", "chat", "file"]);
    expect(document.activeElement).toBe(part("changes", "column-strip"));
    unfold("changes");
    expect(unfolded()).toEqual(ALL);
    expect(document.activeElement).toBe(foldButton("changes"));
    expect(changed).toHaveBeenCalledTimes(2);
  });

  it("LAYOUT-8: the last unfolded column does not fold", () => {
    variant(["chats", "file"]);
    fold("changes");
    expect(foldButton("chat").getAttribute("aria-disabled")).toBe("true");
    fold("chat");
    expect(unfolded()).toEqual(["chat"]);
    unfold("file");
    expect(foldButton("chat").getAttribute("aria-disabled")).toBe("false");
    fold("chat");
    expect(unfolded()).toEqual(["file"]);
  });

  it("LAYOUT-8: a layout that folds everything still has one column unfolded", () => {
    variant(ALL);
    expect(unfolded()).toEqual(["chats"]);
  });

  it("LAYOUT-8: one column of one_of is unfolded at a time, at first the first one without folded", () => {
    variant(["chats"], ["chats", "changes", "file"]);
    expect(unfolded()).toEqual(["chat", "changes"]);
    unfold("file");
    expect(unfolded()).toEqual(["chat", "file"]);
    unfold("chats");
    expect(unfolded()).toEqual(["chats", "chat"]);
    fold("chats");
    expect(unfolded()).toEqual(["chat"]);
  });

  it("LAYOUT-9: the choice of the owner goes on in another variant as far as its one_of allows", () => {
    variant(["file"]);
    fold("chats");
    unfold("file");
    variant([], ["chats", "changes", "file"]);
    // The files are unfolded by the layout, the code by the owner.
    expect(unfolded()).toEqual(["chat", "file"]);
    unfold("chats");

    variant(["file"]);
    // What one_of folded comes back, since the owner did not fold it.
    expect(unfolded()).toEqual(ALL);
    fold("changes");
    variant([]);
    expect(unfolded()).toEqual(["chats", "chat", "file"]);
  });

  it("LAYOUT-8, LAYOUT-9: of several columns the owner unfolded, one_of leaves the latest", () => {
    variant(["chats", "file"]);
    unfold("chats");
    unfold("file");
    fold("chats");
    unfold("chats");
    variant([], ["chats", "changes", "file"]);
    expect(unfolded()).toEqual(["chats", "chat"]);
  });

  const strip = (id: ColumnId): HTMLElement => part(id, "column-strip");
  const count = (id: ColumnId, at: string): HTMLElement =>
    part(id, at).querySelector("[data-role=column-count]") as HTMLElement;

  it("VIEW-1: the strip of the code does nothing until a file is chosen, also in the next variant", () => {
    columns.tell({ count: 1, recent: false, hasFile: false });
    variant(["file"]);
    expect(strip("file").getAttribute("aria-disabled")).toBe("true");
    unfold("file");
    expect(unfolded()).toEqual(["chats", "chat", "changes"]);
    expect(changed).not.toHaveBeenCalled();
    columns.tell({ count: 1, recent: false, hasFile: true });
    expect(strip("file").getAttribute("aria-disabled")).toBe("false");
    unfold("file");
    expect(unfolded()).toEqual(ALL);
  });

  it("VIEW-1: the number of changed files is at the title of the files and on their strip, nowhere else", () => {
    variant([]);
    columns.tell({ count: 1234, recent: false, hasFile: false });
    for (const at of ["column-head", "column-strip"]) {
      expect(count("changes", at).textContent).toBe("1,234");
      expect(count("changes", at).getAttribute("aria-label")).toBe("1,234 changed files");
      expect(ALL.filter((id) => !count(id, at).hidden)).toEqual(["changes"]);
    }
    expect(strip("changes").getAttribute("aria-label")).toBe("Changes: 1,234 files");
    columns.tell({ count: undefined, recent: false, hasFile: false });
    expect(count("changes", "column-head").hidden).toBe(true);
    expect(strip("changes").hasAttribute("aria-label")).toBe(false);
  });

  it("VIEW-6: the strip of the files has the sign of recent changes, and says it in words", () => {
    variant(["changes"]);
    const sign = strip("changes").querySelector("[data-role=column-sign]") as HTMLElement;
    const hour = "ules of git or the repository changed within the last hour";
    expect(sign.hidden).toBe(true);
    columns.tell({ count: undefined, recent: true, hasFile: false });
    expect(sign.hidden).toBe(false);
    expect(strip("changes").getAttribute("aria-label")).toBe(`Changes: r${hour}`);
    columns.tell({ count: 1, recent: true, hasFile: false });
    expect(strip("changes").getAttribute("aria-label")).toBe(`Changes: 1 file. R${hour}`);
    expect(strip("changes").title).toBe(`Changes: 1 file. R${hour}`);
    expect(strip("chat").querySelector<HTMLElement>("[data-role=column-sign]")?.hidden).toBe(true);
  });

  it("VIEW-1, VIEW-2: a column opened from another one leaves the focus, unless its place has folded", () => {
    variant(["chats", "file"], ["chats", "changes", "file"]);
    const field = part("chat", "column-body").querySelector("input") as HTMLElement;
    field.focus();
    columns.open("file");
    expect(unfolded()).toEqual(["chat", "file"]);
    expect(document.activeElement).toBe(field);

    unfold("changes");
    part("changes", "column-body").querySelector("input")?.focus();
    columns.open("file");
    expect(unfolded()).toEqual(["chat", "file"]);
    expect(document.activeElement).toBe(foldButton("file"));
    expect(changed).toHaveBeenCalledTimes(3);
  });

  it("VIEW-1: a column opened where there is none is unfolded in the variant that has it", () => {
    columns.start();
    columns.open("file");
    variant(["file"]);
    expect(unfolded()).toEqual(ALL);
  });

  it("LAYOUT-9: what a column holds stays as it is, scrolled to the same place", () => {
    variant([]);
    const body = part("chat", "column-body");
    const slot = body.parentElement as HTMLElement;
    const field = body.querySelector("input") as HTMLInputElement;
    field.value = "half typed";
    body.scrollTop = 120;
    slot.scrollTop = 30;
    fold("chat");
    // As a browser does with what is not shown.
    body.scrollTop = 0;
    slot.scrollTop = 0;
    unfold("chat");
    expect(body.querySelector("input")).toBe(field);
    expect(field.value).toBe("half typed");
    expect([body.scrollTop, slot.scrollTop]).toEqual([120, 30]);
  });

  it("LAYOUT-9: where nothing folds there is no strip and no button, and the columns are whole", () => {
    variant(["file"]);
    fold("chats");
    columns.show(false);
    expect(unfolded()).toEqual(ALL);
    for (const id of ALL) {
      expect(part(id, "column-head").hidden).toBe(true);
      expect(part(id, "column-strip").hidden).toBe(true);
    }
    columns.show(true);
    expect(unfolded()).toEqual(["chat", "changes"]);
  });
});
