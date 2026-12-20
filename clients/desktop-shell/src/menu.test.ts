import type { MenuItemConstructorOptions } from "electron";
import { describe, expect, it } from "vitest";
import { contextMenu, menuBar } from "./menu.ts";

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
    expect(roles(contextMenu(NOTHING))).toEqual(["cut", "copy", "paste", "selectAll"]);
  });

  it("APP-14: offers what works in the place that was pressed", () => {
    const items = contextMenu({ ...NOTHING, canCopy: true, canSelectAll: true });

    expect(items.filter(({ enabled }) => enabled).map(({ role }) => role)).toEqual([
      "copy",
      "selectAll",
    ]);
  });
});

describe("menuBar", () => {
  it("APP-14: has Quit and the editing commands on macOS", () => {
    const bar = menuBar("darwin") ?? [];

    expect(bar.map(({ submenu }) => roles(submenu as MenuItemConstructorOptions[]))).toEqual([
      ["quit"],
      ["cut", "copy", "paste", "selectAll"],
    ]);
  });

  it("APP-14: does not exist on other systems", () => {
    expect(menuBar("linux")).toBeNull();
    expect(menuBar("win32")).toBeNull();
  });
});
