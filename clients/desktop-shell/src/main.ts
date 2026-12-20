import { readFileSync } from "node:fs";
import { join } from "node:path";
import { app, dialog } from "electron";
import { APP_NAME } from "./name.ts";
import { chooseAddress } from "./settings.ts";
import { refusedSwitch } from "./switches.ts";
import { VERSION, notReadyText } from "./version.ts";

const args = process.argv.slice(1);
const refused = refusedSwitch(args);
if (refused === undefined) {
  void app.whenReady().then(start);
} else {
  // Before the app is ready: a debugging port opens only after that.
  dialog.showErrorBox("Crawdad", refused);
  app.exit(2);
}

function start(): void {
  const settingsFile = join(app.getPath("appData"), APP_NAME, "settings.json");
  const address = chooseAddress(args, settingsFile, (path) => readFileSync(path, "utf8"));
  dialog.showErrorBox("Crawdad", "error" in address ? address.error : notReadyText(VERSION));
  app.exit("error" in address ? 2 : 0);
}
