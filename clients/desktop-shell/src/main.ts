import { readFileSync } from "node:fs";
import { join } from "node:path";
import { app, BrowserWindow, dialog, Menu, session } from "electron";
import { APP_NAME } from "./name.ts";
import { portOwner } from "./port-owner.ts";
import { chooseAddress } from "./settings.ts";
import {
  forgetPages,
  guardApp,
  guardContents,
  guardSession,
  WINDOW_OPTIONS,
  type Service,
} from "./shell.ts";
import { refusedSwitch } from "./switches.ts";
import { VERSION } from "./version.ts";

/** Set by the build: whether this is the test build, which must not be installed or paired for real. */
declare const __TEST_BUILD__: boolean;

const args = process.argv.slice(1);
const refused = refusedSwitch(args, __TEST_BUILD__);
let window: BrowserWindow | undefined;

if (refused !== undefined) {
  // Before the app is ready: a debugging port opens only after that.
  dialog.showErrorBox("Crawdad", refused);
  app.exit(2);
} else if (app.requestSingleInstanceLock()) {
  app.enableSandbox();
  guardApp(app, () => window);
  void app.whenReady().then(start);
} else {
  app.exit(0);
}

async function start(): Promise<void> {
  const settingsFile = join(app.getPath("appData"), APP_NAME, "settings.json");
  const address = chooseAddress(args, settingsFile, readText);
  if ("error" in address) {
    dialog.showErrorBox("Crawdad", address.error);
    app.exit(2);
    return;
  }
  const service: Service = { url: address.url };
  const uid = process.getuid?.();
  if (process.platform === "linux" && uid !== undefined) {
    service.portOwner = (port) => portOwner(port, uid, readText);
  }
  Menu.setApplicationMenu(null);
  app.on("web-contents-created", (_event, contents) => {
    guardContents(contents, service);
  });
  guardSession(session.defaultSession, service, VERSION);
  await forgetPages(session.defaultSession);
  window = new BrowserWindow(WINDOW_OPTIONS);
  if (__TEST_BUILD__) {
    window.setTitle("Crawdad TEST BUILD");
    window.on("page-title-updated", (event) => {
      event.preventDefault();
    });
  }
  window.on("closed", () => {
    window = undefined;
  });
  // A page that does not open leaves the window empty for now (APP-7).
  await window.loadURL(address.url).catch(() => undefined);
}

function readText(path: string): string {
  return readFileSync(path, "utf8");
}
