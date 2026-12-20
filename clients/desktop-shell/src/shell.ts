import type {
  App,
  BrowserWindow,
  BrowserWindowConstructorOptions,
  Session,
  WebContents,
} from "electron";
import type { PortOwner } from "./port-owner.ts";
import { isOnService } from "./rules.ts";

/** The window gives the page nothing but the engine (APP-11). */
export const WINDOW_OPTIONS: BrowserWindowConstructorOptions = {
  width: 1200,
  height: 800,
  title: "Crawdad",
  webPreferences: {
    sandbox: true,
    contextIsolation: true,
    nodeIntegration: false,
    webSecurity: true,
    webviewTag: false,
    devTools: false,
    navigateOnDragDrop: false,
    spellcheck: false,
  },
};

export interface Service {
  /** The address of the service, as `chooseAddress` gives it. */
  url: string;
  /** Whose program serves a port on 127.0.0.1; absent where the app does not check it. */
  portOwner?: (port: number) => PortOwner;
}

/**
 * Whether a request of the window may leave the app: only to the service, and on 127.0.0.1 only while a
 * program of the owner serves the port (APP-9, APP-10).
 */
export function mayRequest(address: string, service: Service): boolean {
  if (!isOnService(address, service.url)) {
    return false;
  }
  const { hostname, port } = new URL(service.url);
  if (hostname !== "127.0.0.1" || !service.portOwner) {
    return true;
  }
  return service.portOwner(Number(port || 80)) === "own";
}

/** Puts the rules for requests, permissions and downloads on the session of the window. */
export function guardSession(session: Session, service: Service, version: string): void {
  // Every request passes here: the page itself, what it loads, fetches and its WebSocket.
  session.webRequest.onBeforeRequest((details, callback) => {
    callback({ cancel: !mayRequest(details.url, service) });
  });
  // Electron grants what has no handler, and asks and checks apart from each other (APP-12).
  session.setPermissionRequestHandler((_contents, _permission, callback) => {
    callback(false);
  });
  session.setPermissionCheckHandler(() => false);
  session.setDevicePermissionHandler(() => false);
  session.setDisplayMediaRequestHandler((_request, callback) => {
    callback(null);
  });
  session.on("will-download", (event) => {
    event.preventDefault();
  });
  // For every language the spell checker downloads a dictionary from a server of Google, also when
  // the window has it off.
  session.setSpellCheckerLanguages([]);
  session.setSpellCheckerEnabled(false);
  session.setUserAgent(`${session.getUserAgent()} CrawdadDesktop/${version}`);
}

/** Deletes everything pages have stored except cookies (APP-15): the device key is a cookie. */
export async function forgetPages(session: Session): Promise<void> {
  await session.clearStorageData({
    storages: [
      "filesystem",
      "indexdb",
      "localstorage",
      "shadercache",
      "serviceworkers",
      "cachestorage",
    ],
  });
  await session.clearData({
    dataTypes: [
      "backgroundFetch",
      "cache",
      "downloads",
      "fileSystems",
      "indexedDB",
      "localStorage",
      "serviceWorkers",
      "webSQL",
    ],
  });
}

/** Keeps the window on the service, whatever leads elsewhere (APP-10). */
export function guardContents(contents: WebContents, service: Service): void {
  const stay = (event: { url: string; preventDefault: () => void }): void => {
    if (!isOnService(event.url, service.url)) {
      event.preventDefault();
    }
  };
  contents.on("will-navigate", stay);
  contents.on("will-frame-navigate", stay);
  contents.on("will-redirect", stay);
  contents.on("will-attach-webview", (event) => {
    event.preventDefault();
  });
  contents.setWindowOpenHandler(() => ({ action: "deny" }));
}

/** The rules that hold for the whole app: certificates, a second start, the end of the app. */
export function guardApp(app: App, window: () => BrowserWindow | undefined): void {
  // Electron sends the first certificate of the owner it finds when nobody answers (APP-19).
  app.on("select-client-certificate", (event, _contents, _url, _certificates, callback) => {
    event.preventDefault();
    callback();
  });
  // The arguments of the second start are passed over on purpose (APP-3).
  app.on("second-instance", () => {
    const open = window();
    if (open?.isMinimized()) {
      open.restore();
    }
    open?.show();
    open?.focus();
  });
  app.on("window-all-closed", () => {
    app.quit();
  });
}
