import type { MenuItemConstructorOptions } from "electron";
import { textsOf } from "@crawdad/shared/texts";
import { describe, expect, it } from "vitest";
import { contextMenu, menuBar } from "./menu.ts";

const english = textsOf("en");
const NOTHING = {
  canUndo: false,
  canRedo: false,
  canCut: false,
  canCopy: false,
  canPaste: false,
  canDelete: false,
  canSelectAll: false,
  canEditRichly: false,
};

function roles(items: MenuItemConstructorOptions[]): unknown[] {
  return items.filter(({ type }) => type !== "separator").map(({ role }) => role);
}

describe("contextMenu", () => {
  it("APP-14: offers Cut, Copy, Paste and Select All and nothing else", () => {
    expect(roles(contextMenu(english, NOTHING))).toEqual(["cut", "copy", "paste", "selectAll"]);
  });

  it("APP-14: offers what works in the place that was pressed", () => {
    const items = contextMenu(english, { ...NOTHING, canCopy: true, canSelectAll: true });

    expect(items.filter(({ enabled }) => enabled).map(({ role }) => role)).toEqual([
      "copy",
      "selectAll",
    ]);
  });
});

describe("menuBar", () => {
  it("APP-14: has Quit and the editing commands on macOS", () => {
    const bar = menuBar(english, "darwin") ?? [];

    expect(bar.map(({ submenu }) => roles(submenu as MenuItemConstructorOptions[]))).toEqual([
      ["quit"],
      ["cut", "copy", "paste", "selectAll"],
    ]);
  });

  it("APP-14: does not exist on other systems", () => {
    expect(menuBar(english, "linux")).toBeNull();
    expect(menuBar(english, "win32")).toBeNull();
  });
});

describe("the labels", () => {
  it("LANG-1, LANG-4: every command has a label in the language of the app", () => {
    const labels = (items: MenuItemConstructorOptions[]): unknown[] =>
      items.filter(({ type }) => type !== "separator").map(({ label }) => label);
    const russian = textsOf("ru");

    expect(labels(contextMenu(english, NOTHING))).toEqual(["Cut", "Copy", "Paste", "Select All"]);
    expect(labels(contextMenu(russian, NOTHING))).toEqual([
      "Вырезать",
      "Копировать",
      "Вставить",
      "Выделить всё",
    ]);
    const bar = menuBar(russian, "darwin") ?? [];
    expect(labels(bar)).toEqual(["Crawdad", "Правка"]);
    expect(bar.flatMap(({ submenu }) => labels(submenu as MenuItemConstructorOptions[]))).toEqual([
      "Завершить Crawdad",
      "Вырезать",
      "Копировать",
      "Вставить",
      "Выделить всё",
    ]);
  });
});
