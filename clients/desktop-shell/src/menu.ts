import type { ContextMenuParams, MenuItemConstructorOptions } from "electron";

/** The menu of the right mouse button (APP-14); a command the place does not offer is grey. */
export function contextMenu(flags: ContextMenuParams["editFlags"]): MenuItemConstructorOptions[] {
  return [
    { role: "cut", enabled: flags.canCut },
    { role: "copy", enabled: flags.canCopy },
    { role: "paste", enabled: flags.canPaste },
    { type: "separator" },
    { role: "selectAll", enabled: flags.canSelectAll },
  ];
}

/**
 * The menu bar (APP-14): on macOS, where Cmd+C, Cmd+V and Cmd+Q work through it, with nothing but
 * them; elsewhere none.
 */
export function menuBar(platform: NodeJS.Platform): MenuItemConstructorOptions[] | null {
  if (platform !== "darwin") {
    return null;
  }
  return [
    { label: "Crawdad", submenu: [{ role: "quit" }] },
    {
      label: "Edit",
      submenu: [{ role: "cut" }, { role: "copy" }, { role: "paste" }, { role: "selectAll" }],
    },
  ];
}
