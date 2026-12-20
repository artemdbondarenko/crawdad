import { readFileSync } from "node:fs";
import { join } from "node:path";
import { app, BrowserWindow, dialog, Menu, session, shell, WebContentsView } from "electron";
import { contextMenu, menuBar } from "./menu.ts";
import { APP_NAME } from "./name.ts";
import { NOTICE_PREFERENCES, noticePage } from "./notice.ts";
import { portOwner } from "./port-owner.ts";
import { Presses } from "./press.ts";
import { chooseAddress } from "./settings.ts";
import {
  forgetPages,
  guardApp,
  guardContents,
  guardSession,
  linkOpener,
  openPage,
  WINDOW_OPTIONS,
  type Notice,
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
  const bar = menuBar(process.platform);
  Menu.setApplicationMenu(bar && Menu.buildFromTemplate(bar));
  app.on("web-contents-created", (_event, contents) => {
    contents.on("context-menu", (_menuEvent, { editFlags }) => {
      Menu.buildFromTemplate(contextMenu(editFlags)).popup();
    });
  });
  const settingsFile = join(app.getPath("appData"), APP_NAME, "settings.json");
  const address = chooseAddress(args, settingsFile, readText);
  if ("error" in address) {
    const empty = openWindow();
    void empty.loadURL("about:blank");
    coverWith(empty).show("Cannot open Crawdad", [address.error]);
    return;
  }
  const service: Service = { url: address.url };
  const uid = process.getuid?.();
  if (process.platform === "linux" && uid !== undefined) {
    service.portOwner = (port) => portOwner(port, uid, readText);
  }
  const presses = new Presses(() => performance.now());
  const openLink = linkOpener(presses, (url) => shell.openExternal(url));
  app.on("web-contents-created", (_event, contents) => {
    guardContents(contents, service, openLink);
  });
  guardSession(session.defaultSession, service, VERSION);
  await forgetPages(session.defaultSession);
  const opened = openWindow();
  presses.watch(opened.webContents);
  openPage(opened.webContents, service, coverWith(opened), (run, milliseconds) => {
    setTimeout(() => {
      if (!opened.isDestroyed()) {
        run();
      }
    }, milliseconds);
  });
}

function openWindow(): BrowserWindow {
  const opened = new BrowserWindow(WINDOW_OPTIONS);
  window = opened;
  if (__TEST_BUILD__) {
    opened.setTitle("Crawdad TEST BUILD");
    opened.on("page-title-updated", (event) => {
      event.preventDefault();
    });
  }
  opened.on("closed", () => {
    window = undefined;
  });
  return opened;
}

/** A layer of its own over the page, with a session of its own: the page never gets there. */
function coverWith(opened: BrowserWindow): Notice {
  const view = new WebContentsView({ webPreferences: NOTICE_PREFERENCES });
  const fit = (): void => {
    const { width, height } = opened.getContentBounds();
    view.setBounds({ x: 0, y: 0, width, height });
  };
  view.setVisible(false);
  opened.contentView.addChildView(view);
  opened.on("resize", fit);
  return {
    show: (heading, paragraphs) => {
      fit();
      void view.webContents.loadURL(noticePage(heading, paragraphs));
      view.setVisible(true);
    },
    hide: () => {
      view.setVisible(false);
    },
  };
}

function readText(path: string): string {
  return readFileSync(path, "utf8");
}
