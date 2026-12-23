import type { Texts } from "@crawdad/shared/texts";
import type { ContextMenuParams, MenuItemConstructorOptions } from "electron";

/**
 * The menu of the right mouse button (APP-14); a command the place does not offer is grey.
 * Electron names the commands in English only, so each has a label of the app (`LANG-1`).
 */
export function contextMenu(
  texts: Texts,
  flags: ContextMenuParams["editFlags"],
): MenuItemConstructorOptions[] {
  return [
    { role: "cut", label: texts.say("app.menu.cut"), enabled: flags.canCut },
    { role: "copy", label: texts.say("app.menu.copy"), enabled: flags.canCopy },
    { role: "paste", label: texts.say("app.menu.paste"), enabled: flags.canPaste },
    { type: "separator" },
    { role: "selectAll", label: texts.say("app.menu.select_all"), enabled: flags.canSelectAll },
  ];
}

/**
 * The menu bar (APP-14): on macOS, where Cmd+C, Cmd+V and Cmd+Q work through it, with nothing but
 * them; elsewhere none.
 */
export function menuBar(
  texts: Texts,
  platform: NodeJS.Platform,
): MenuItemConstructorOptions[] | null {
  if (platform !== "darwin") {
    return null;
  }
  return [
    { label: "Crawdad", submenu: [{ role: "quit", label: texts.say("app.menu.quit") }] },
    {
      label: texts.say("app.menu.edit"),
      submenu: [
        { role: "cut", label: texts.say("app.menu.cut") },
        { role: "copy", label: texts.say("app.menu.copy") },
        { role: "paste", label: texts.say("app.menu.paste") },
        { role: "selectAll", label: texts.say("app.menu.select_all") },
      ],
    },
  ];
}
