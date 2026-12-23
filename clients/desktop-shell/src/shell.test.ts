import { EventEmitter } from "node:events";
import type { App, BrowserWindow, Session, WebContents } from "electron";
import { textsOf } from "@crawdad/shared/texts";
import { describe, expect, it, vi } from "vitest";
import type { PortOwner } from "./port-owner.ts";
import type { Presses } from "./press.ts";
import {
  forgetPages,
  guardApp,
  guardContents,
  guardSession,
  linkOpener,
  mayRequest,
  openPage,
  WINDOW_OPTIONS,
  type Service,
} from "./shell.ts";

const LOOPBACK = "http://127.0.0.1:8460/";

function servedBy(owner: PortOwner): Service {
  return { url: LOOPBACK, portOwner: () => owner };
}

/** A window the owner has just pressed in, or has not. */
function pressed(recent: boolean): Presses {
  return { takeForLink: () => recent, takeForMicrophone: () => recent } as Presses;
}

/** Records the handlers the shell sets, as the session of Electron would keep them. */
class FakeSession extends EventEmitter {
  webRequest = { onBeforeRequest: vi.fn() };
  setPermissionRequestHandler = vi.fn();
  setPermissionCheckHandler = vi.fn();
  setDevicePermissionHandler = vi.fn();
  setDisplayMediaRequestHandler = vi.fn();
  setSpellCheckerEnabled = vi.fn();
  setSpellCheckerLanguages = vi.fn();
  clearStorageData = vi.fn(() => Promise.resolve());
  clearData = vi.fn(() => Promise.resolve());
  userAgent = "Mozilla/5.0 Chrome/156.0.0.0 Safari/537.36";
  getUserAgent = (): string => this.userAgent;
  setUserAgent = (userAgent: string): void => {
    this.userAgent = userAgent;
  };
}

function guardedSession(
  service: Service = servedBy("own"),
  presses: Presses = pressed(false),
): FakeSession {
  const session = new FakeSession();
  guardSession(session as unknown as Session, service, presses, "1.2.3");
  return session;
}

/** What the handler a fake got answers through its callback. */
function answer(setter: ReturnType<typeof vi.fn>, ...args: unknown[]): unknown {
  let given: unknown;
  const handler = setter.mock.calls[0]?.[0] as (...all: unknown[]) => void;
  handler(...args, (value: unknown) => {
    given = value;
  });
  return given;
}

function event(url?: string): {
  url: string | undefined;
  preventDefault: ReturnType<typeof vi.fn>;
} {
  return { url, preventDefault: vi.fn() };
}

describe("WINDOW_OPTIONS", () => {
  it("APP-11: keeps the page in the sandbox, without the app and without Node.js", () => {
    expect(WINDOW_OPTIONS.webPreferences).toMatchObject({
      sandbox: true,
      contextIsolation: true,
      nodeIntegration: false,
      webSecurity: true,
      webviewTag: false,
      devTools: false,
    });
    expect(WINDOW_OPTIONS.webPreferences).not.toHaveProperty("preload");
  });
});

describe("mayRequest", () => {
  it.each(["other", "none", "unknown"] as const)(
    "APP-9: sends nothing to 127.0.0.1 when the owner of the port is %s",
    (owner) => {
      expect(mayRequest(LOOPBACK, servedBy(owner))).toBe(false);
      expect(mayRequest("ws://127.0.0.1:8460/ws", servedBy(owner))).toBe(false);
    },
  );

  it("APP-9: asks about the port of the service before every request", () => {
    const owner = vi.fn((): PortOwner => "own");
    const service: Service = { url: LOOPBACK, portOwner: owner };

    expect(mayRequest(LOOPBACK, service)).toBe(true);
    expect(mayRequest("ws://127.0.0.1:8460/ws", service)).toBe(true);
    expect(owner.mock.calls).toEqual([[8460], [8460]]);
  });

  it("APP-9: knows the port 80, which an address leaves out", () => {
    const owner = vi.fn((): PortOwner => "own");

    mayRequest("http://127.0.0.1/", { url: "http://127.0.0.1/", portOwner: owner });

    expect(owner).toHaveBeenCalledWith(80);
  });

  it("does not check the port of a network address, nor where the system has no check", () => {
    const network: Service = { url: "https://laptop/", portOwner: () => "other" };

    expect(mayRequest("https://laptop/device", network)).toBe(true);
    expect(mayRequest(LOOPBACK, { url: LOOPBACK })).toBe(true);
  });
});

describe("guardSession", () => {
  it.each([
    ["the page", LOOPBACK],
    ["a fetch", "http://127.0.0.1:8460/device"],
    ["the WebSocket", "ws://127.0.0.1:8460/ws"],
  ])("APP-9: cancels %s when another user has the port", (_, url) => {
    const own = guardedSession().webRequest.onBeforeRequest;
    const other = guardedSession(servedBy("other")).webRequest.onBeforeRequest;

    expect(answer(own, { url })).toEqual({ cancel: false });
    expect(answer(other, { url })).toEqual({ cancel: true });
  });

  it("APP-10: cancels a request to another address", () => {
    const { onBeforeRequest } = guardedSession().webRequest;

    expect(answer(onBeforeRequest, { url: "https://evil.example/" })).toEqual({ cancel: true });
  });

  it.each([
    ["clipboard-sanitized-write", true],
    ["clipboard-read", false],
  ])("APP-12: answers for %s: %s, asked for or checked", (permission, may) => {
    const session = guardedSession();
    const request = session.setPermissionRequestHandler.mock.calls[0]?.[0] as (
      ...args: unknown[]
    ) => void;
    const check = session.setPermissionCheckHandler.mock.calls[0]?.[0] as (
      ...args: unknown[]
    ) => boolean;
    const page = { requestingUrl: LOOPBACK, isMainFrame: true };
    const callback = vi.fn();

    request(null, permission, callback, page);

    expect(callback).toHaveBeenCalledWith(may);
    expect(check(null, permission, LOOPBACK, page)).toBe(may);
  });

  it("APP-12: gives the microphone right after a press, and never says so when checked", () => {
    const microphone = { requestingUrl: LOOPBACK, isMainFrame: true, mediaTypes: ["audio"] };
    const ask = (session: FakeSession, details: unknown): unknown => {
      const callback = vi.fn();
      const handler = session.setPermissionRequestHandler.mock.calls[0]?.[0] as (
        ...args: unknown[]
      ) => void;
      handler(null, "media", callback, details);
      return callback.mock.calls[0]?.[0];
    };
    const afterPress = guardedSession(servedBy("own"), pressed(true));
    const check = afterPress.setPermissionCheckHandler.mock.calls[0]?.[0] as (
      ...args: unknown[]
    ) => boolean;

    expect(ask(guardedSession(), microphone)).toBe(false);
    expect(ask(afterPress, microphone)).toBe(true);
    expect(ask(afterPress, { ...microphone, mediaTypes: ["audio", "video"] })).toBe(false);
    expect(check(null, "media", LOOPBACK, microphone)).toBe(false);
  });

  it("APP-12: a refused request leaves the press for the page", () => {
    const presses = { takeForMicrophone: vi.fn(() => true) } as unknown as Presses;
    const session = guardedSession(servedBy("own"), presses);
    const handler = session.setPermissionRequestHandler.mock.calls[0]?.[0] as (
      ...args: unknown[]
    ) => void;

    handler(null, "media", vi.fn(), {
      requestingUrl: LOOPBACK,
      isMainFrame: false,
      mediaTypes: ["audio"],
    });

    expect(presses.takeForMicrophone).not.toHaveBeenCalled();
  });

  it("APP-12: refuses devices, capturing the screen and downloads", () => {
    const session = guardedSession();
    const device = session.setDevicePermissionHandler.mock.calls[0]?.[0] as () => boolean;
    const download = event();

    session.emit("will-download", download);

    expect(device()).toBe(false);
    expect(answer(session.setDisplayMediaRequestHandler, {})).toBeNull();
    expect(download.preventDefault).toHaveBeenCalled();
  });

  it("keeps the spell checker from downloading dictionaries", () => {
    const session = guardedSession();

    expect(session.setSpellCheckerLanguages).toHaveBeenCalledWith([]);
    expect(session.setSpellCheckerEnabled).toHaveBeenCalledWith(false);
  });

  it("APP-20: adds its name and version to the User-Agent of the engine", () => {
    expect(guardedSession().userAgent).toBe(
      "Mozilla/5.0 Chrome/156.0.0.0 Safari/537.36 CrawdadDesktop/1.2.3",
    );
  });
});

describe("forgetPages", () => {
  it("APP-15, APP-18: deletes what pages stored and keeps the cookies", async () => {
    const session = new FakeSession();

    await forgetPages(session as unknown as Session);

    const { storages } = session.clearStorageData.mock.calls[0]?.[0 as never] as unknown as {
      storages: string[];
    };
    const { dataTypes } = session.clearData.mock.calls[0]?.[0 as never] as unknown as {
      dataTypes: string[];
    };
    expect(storages).toEqual(expect.arrayContaining(["serviceworkers", "cachestorage"]));
    expect(dataTypes).toEqual(expect.arrayContaining(["serviceWorkers", "cache"]));
    expect([...storages, ...dataTypes]).not.toContain("cookies");
  });
});

describe("guardContents", () => {
  function guarded(openLink = vi.fn()) {
    const contents = Object.assign(new EventEmitter(), { setWindowOpenHandler: vi.fn() });
    guardContents(contents as unknown as WebContents, servedBy("own"), openLink);
    return contents;
  }

  it.each(["will-navigate", "will-frame-navigate", "will-redirect"])(
    "APP-10: stays on the service at %s",
    (name) => {
      const contents = guarded();
      const away = event("https://evil.example/");
      const within = event("http://127.0.0.1:8460/other");

      contents.emit(name, away);
      contents.emit(name, within);

      expect(away.preventDefault).toHaveBeenCalled();
      expect(within.preventDefault).not.toHaveBeenCalled();
    },
  );

  it("APP-10: opens no new window and no embedded view", () => {
    const contents = guarded();
    const attach = event();
    const open = contents.setWindowOpenHandler.mock.calls[0]?.[0] as (details: unknown) => unknown;

    contents.emit("will-attach-webview", attach);

    expect(open({ url: LOOPBACK })).toEqual({ action: "deny" });
    expect(attach.preventDefault).toHaveBeenCalled();
  });
});

describe("links", () => {
  it("APP-13: hands over a link the page follows or opens, not a redirect or a frame", () => {
    const openLink = vi.fn();
    const contents = Object.assign(new EventEmitter(), { setWindowOpenHandler: vi.fn() });
    guardContents(contents as unknown as WebContents, servedBy("own"), openLink);
    const open = contents.setWindowOpenHandler.mock.calls[0]?.[0] as (details: unknown) => unknown;

    const follow = (url: string, isMainFrame: boolean): void => {
      contents.emit("will-frame-navigate", { ...event(url), isMainFrame });
    };

    follow("https://followed.example/", true);
    follow("http://127.0.0.1:8460/within", true);
    follow("https://frame.example/", false);
    contents.emit("will-redirect", event("https://redirect.example/"));
    open({ url: "https://opened.example/" });

    expect(openLink.mock.calls).toEqual([
      ["https://followed.example/"],
      ["https://opened.example/"],
    ]);
  });

  it("APP-13: opens a web address right after a press", () => {
    const openExternal = vi.fn(() => Promise.reject(new Error("no browser")));

    linkOpener(pressed(true), openExternal)("https://example.com/");

    expect(openExternal).toHaveBeenCalledWith("https://example.com/");
  });

  it("APP-13: opens nothing without a press and no other kind of address", () => {
    const openExternal = vi.fn(() => Promise.resolve());

    linkOpener(pressed(false), openExternal)("https://example.com/");
    linkOpener(pressed(true), openExternal)("file:///etc/passwd");

    expect(openExternal).not.toHaveBeenCalled();
  });
});

describe("openPage", () => {
  function opened(service: Service = servedBy("own")) {
    const loadURL = vi.fn(() => Promise.reject(new Error("failed")));
    const contents = Object.assign(new EventEmitter(), { loadURL });
    const notice = { show: vi.fn(), hide: vi.fn() };
    const schedule = vi.fn();
    openPage(contents as unknown as WebContents, service, notice, textsOf("en"), schedule);
    const fail = (code: number, name: string, isMainFrame = true): void => {
      contents.emit("did-fail-load", event(), code, name, LOOPBACK, isMainFrame);
    };
    return { contents, loadURL, notice, schedule, fail };
  }

  it("APP-1: opens the configured address", () => {
    expect(opened().loadURL.mock.calls).toEqual([[LOOPBACK]]);
  });

  it("APP-7: shows the address and the reason, and tries again", () => {
    const { loadURL, notice, schedule, fail } = opened();

    fail(-102, "ERR_CONNECTION_REFUSED");

    expect(notice.show).toHaveBeenCalledWith("Cannot open http://127.0.0.1:8460/", [
      "The service cannot be reached (ERR_CONNECTION_REFUSED).",
      "Crawdad keeps trying.",
    ]);
    const [run, milliseconds] = schedule.mock.calls[0] as [() => void, number];
    expect(milliseconds).toBe(1000);
    run();
    expect(loadURL).toHaveBeenCalledTimes(2);
  });

  it("APP-7: uncovers the page when it opens", () => {
    const { contents, notice } = opened();

    contents.emit("did-navigate", event(), LOOPBACK, 200, "OK");

    expect(notice.hide).toHaveBeenCalled();
  });

  it("APP-8: says that it does not go on when the certificate is not accepted", () => {
    const { notice, schedule, fail } = opened({ url: "https://laptop/" });

    fail(-202, "ERR_CERT_AUTHORITY_INVALID");

    expect(notice.show).toHaveBeenCalledWith("Cannot open https://laptop/", [
      expect.stringContaining("certificate"),
      "Start Crawdad again once this is fixed.",
    ]);
    expect(schedule).not.toHaveBeenCalled();
  });

  it("APP-9: says that another user has the port", () => {
    const { notice, fail } = opened(servedBy("other"));

    fail(-20, "ERR_BLOCKED_BY_CLIENT");

    expect(notice.show).toHaveBeenCalledWith(expect.any(String), [
      expect.stringContaining("another user"),
      "Crawdad keeps trying.",
    ]);
  });

  it("APP-10: says that the service leads to another address", () => {
    const { contents, notice, schedule } = opened();

    contents.emit("will-redirect", { url: "http://127.0.0.1:8460/ui", isMainFrame: true });
    contents.emit("will-redirect", { url: "https://evil.example/", isMainFrame: false });
    expect(notice.show).not.toHaveBeenCalled();

    contents.emit("will-redirect", { url: "https://evil.example/", isMainFrame: true });
    expect(notice.show).toHaveBeenCalledWith("Cannot open http://127.0.0.1:8460/", [
      expect.stringContaining("another address"),
      "Crawdad keeps trying.",
    ]);
    expect(schedule).toHaveBeenCalled();
  });

  it("leaves the page open when only a frame in it fails", () => {
    const { notice, fail } = opened();

    fail(-102, "ERR_CONNECTION_REFUSED", false);

    expect(notice.show).not.toHaveBeenCalled();
  });
});

describe("guardApp", () => {
  function guarded(
    window?: Partial<BrowserWindow>,
  ): EventEmitter & { quit: ReturnType<typeof vi.fn> } {
    const app = Object.assign(new EventEmitter(), { quit: vi.fn() });
    guardApp(app as unknown as App, () => window as BrowserWindow | undefined);
    return app;
  }

  it("APP-19: sends no certificate of the owner", () => {
    const app = guarded();
    const select = event();
    const callback = vi.fn();

    app.emit("select-client-certificate", select, null, "https://laptop/", [{}], callback);

    expect(select.preventDefault).toHaveBeenCalled();
    expect(callback).toHaveBeenCalledWith();
  });

  it("APP-19: leaves the certificate of the service to the engine", () => {
    expect(guarded().listenerCount("certificate-error")).toBe(0);
  });

  it("APP-3: a second start brings the open window to the front", () => {
    const window = { isMinimized: () => true, restore: vi.fn(), show: vi.fn(), focus: vi.fn() };

    guarded(window).emit("second-instance", event(), ["--address", "https://other/"], "/");

    expect(window.restore).toHaveBeenCalled();
    expect(window.show).toHaveBeenCalled();
    expect(window.focus).toHaveBeenCalled();
  });

  it("APP-3: a second start while the first has no window yet does nothing", () => {
    expect(() => guarded().emit("second-instance", event(), [], "/")).not.toThrow();
  });

  it("APP-4: ends the app with its window, on macOS too", () => {
    const app = guarded();

    app.emit("window-all-closed");

    expect(app.quit).toHaveBeenCalled();
  });
});
