import type { Texts } from "@crawdad/shared/texts";
import type {
  App,
  BrowserWindow,
  BrowserWindowConstructorOptions,
  Session,
  WebContents,
} from "electron";
import { explainFailure, LEADS_AWAY } from "./failure.ts";
import { Opener } from "./opener.ts";
import type { PortOwner } from "./port-owner.ts";
import type { Presses } from "./press.ts";
import { failureWords } from "./words.ts";
import { asksToListen, externalAddress, isOnService, mayUse } from "./rules.ts";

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
  const owner = ownerOfPort(service);
  return owner === undefined || owner === "own";
}

/** Whose program serves the port of the service; undefined where the app does not check it. */
function ownerOfPort(service: Service): PortOwner | undefined {
  const { hostname, port } = new URL(service.url);
  return hostname === "127.0.0.1" ? service.portOwner?.(Number(port || 80)) : undefined;
}

/** The layer over the page with a text of the app. */
export interface Notice {
  show: (heading: string, paragraphs: readonly string[]) => void;
  hide: () => void;
}

/** Opens the page in the window, and covers it with the reason while it is not open (APP-7). */
export function openPage(
  contents: WebContents,
  service: Service,
  notice: Notice,
  texts: Texts,
  schedule: (run: () => void, milliseconds: number) => void,
): void {
  const load = (): void => {
    // A failure comes as did-fail-load too, also when the page loads itself again.
    void contents.loadURL(service.url).catch(() => undefined);
  };
  const opener = new Opener({
    load,
    show: (failure) => {
      notice.show(
        texts.say("app.cannot_open", { address: service.url }),
        failureWords(texts, failure),
      );
    },
    hide: notice.hide,
    schedule,
  });
  contents.on("did-fail-load", (_event, code, name, _url, isMainFrame) => {
    if (isMainFrame) {
      opener.failed(explainFailure(code, name, ownerOfPort(service)));
    }
  });
  // Electron gives no did-fail-load for a redirect that guardContents stops.
  contents.on("will-redirect", (event) => {
    if (event.isMainFrame && !isOnService(event.url, service.url)) {
      opener.failed(LEADS_AWAY);
    }
  });
  contents.on("did-navigate", () => {
    opener.opened();
  });
  load();
}

/** Puts the rules for requests, permissions and downloads on the session of the window. */
export function guardSession(
  session: Session,
  service: Service,
  presses: Presses,
  version: string,
): void {
  // Every request passes here: the page itself, what it loads, fetches and its WebSocket.
  session.webRequest.onBeforeRequest((details, callback) => {
    callback({ cancel: !mayRequest(details.url, service) });
  });
  // Electron grants what has no handler, and asks and checks apart from each other (APP-12).
  session.setPermissionRequestHandler((_contents, permission, callback, details) => {
    callback(
      mayUse(permission, details, service.url) ||
        (asksToListen(permission, details, service.url) && presses.takeForMicrophone()),
    );
  });
  // Refuses the microphone also when a request for it would be granted: the page learns no names of devices.
  session.setPermissionCheckHandler((_contents, permission, _origin, details) =>
    mayUse(permission, details, service.url),
  );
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

/**
 * Keeps the window on the service, whatever leads elsewhere (APP-10).
 *
 * @param openLink gets the address of a link to elsewhere that the page follows or opens
 */
export function guardContents(
  contents: WebContents,
  service: Service,
  openLink: (address: string) => void,
): void {
  const stay = (event: { url: string; preventDefault: () => void }): void => {
    if (!isOnService(event.url, service.url)) {
      event.preventDefault();
    }
  };
  contents.on("will-navigate", stay);
  // Comes first, for the main frame too; once it is stopped, will-navigate does not come.
  contents.on("will-frame-navigate", (event) => {
    stay(event);
    if (event.isMainFrame && !isOnService(event.url, service.url)) {
      openLink(event.url);
    }
  });
  contents.on("will-redirect", stay);
  contents.on("will-attach-webview", (event) => {
    event.preventDefault();
  });
  contents.setWindowOpenHandler(({ url }) => {
    openLink(url);
    return { action: "deny" };
  });
}

/** Opens a link in the default browser: a web address, and one for each press (APP-13). */
export function linkOpener(
  presses: Presses,
  openExternal: (address: string) => Promise<void>,
): (address: string) => void {
  return (address) => {
    const external = externalAddress(address);
    if (external !== undefined && presses.takeForLink()) {
      // Without a default browser nothing opens; the page has nothing to do about it.
      void openExternal(external).catch(() => undefined);
    }
  };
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
