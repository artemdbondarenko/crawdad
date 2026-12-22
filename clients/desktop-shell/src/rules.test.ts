import { describe, expect, it } from "vitest";
import { asksToListen, externalAddress, isOnService, mayUse } from "./rules.ts";

const LOOPBACK = "http://127.0.0.1:8460/";
const NETWORK = "https://laptop.example/";

describe("isOnService", () => {
  it.each([
    ["http://127.0.0.1:8460/assets/ui.css?a=1#b", LOOPBACK],
    ["ws://127.0.0.1:8460/ws", LOOPBACK],
    ["https://laptop.example/device", NETWORK],
    ["https://laptop.example:443/", NETWORK],
    ["wss://laptop.example/ws", NETWORK],
  ])("APP-10: %s is on %s", (address, service) => {
    expect(isOnService(address, service)).toBe(true);
  });

  it.each([
    ["http://127.0.0.1:8461/", LOOPBACK],
    ["https://127.0.0.1:8460/", LOOPBACK],
    ["http://localhost:8460/", LOOPBACK],
    ["wss://127.0.0.1:8460/ws", LOOPBACK],
    ["http://127.0.0.1:8460@evil.example/", LOOPBACK],
    ["http://laptop.example/", NETWORK],
    ["https://laptop.example.evil.example/", NETWORK],
    ["file:///etc/passwd", LOOPBACK],
    ["blob:http://127.0.0.1:8460/1234", LOOPBACK],
    ["data:text/html,hello", LOOPBACK],
    ["about:blank", LOOPBACK],
    ["", LOOPBACK],
  ])("APP-10: %j is not on %s", (address, service) => {
    expect(isOnService(address, service)).toBe(false);
  });
});

describe("mayUse", () => {
  const page = { requestingUrl: LOOPBACK, isMainFrame: true };

  it.each(["clipboard-sanitized-write", "fullscreen"])(
    "APP-12: allows %s to the page only",
    (permission) => {
      expect(mayUse(permission, page, LOOPBACK)).toBe(true);
      expect(mayUse(permission, { ...page, isMainFrame: false }, LOOPBACK)).toBe(false);
      expect(mayUse(permission, { isMainFrame: true }, LOOPBACK)).toBe(false);
      const elsewhere = { ...page, requestingUrl: "https://evil.example/" };
      expect(mayUse(permission, elsewhere, LOOPBACK)).toBe(false);
    },
  );

  it.each([
    "clipboard-read",
    "deprecated-sync-clipboard-read",
    "automatic-fullscreen",
    "display-capture",
    "media",
    "notifications",
    "openExternal",
    "usb",
    "unknown",
    "new-in-2030",
  ])("APP-12: refuses %s", (permission) => {
    expect(mayUse(permission, page, LOOPBACK)).toBe(false);
  });
});

describe("asksToListen", () => {
  const page = { requestingUrl: LOOPBACK, isMainFrame: true, mediaTypes: ["audio"] };

  it("APP-12: knows a request of the page for the microphone alone", () => {
    expect(asksToListen("media", page, LOOPBACK)).toBe(true);
  });

  it.each([
    ["the camera", { mediaTypes: ["video"] }],
    ["the microphone with the camera", { mediaTypes: ["audio", "video"] }],
    ["nothing in particular", { mediaTypes: [] }],
    ["media it does not name", { mediaTypes: undefined }],
    ["a frame", { isMainFrame: false }],
    ["another address", { requestingUrl: "https://evil.example/" }],
    ["no address", { requestingUrl: undefined }],
  ])("APP-12: refuses a request for or from %s", (_, change) => {
    const { requestingUrl, mediaTypes, isMainFrame } = { ...page, ...change };
    const source = {
      isMainFrame,
      ...(requestingUrl !== undefined && { requestingUrl }),
      ...(mediaTypes !== undefined && { mediaTypes }),
    };

    expect(asksToListen("media", source, LOOPBACK)).toBe(false);
  });

  it("APP-12: takes no other permission for the microphone", () => {
    expect(asksToListen("display-capture", page, LOOPBACK)).toBe(false);
  });
});

describe("externalAddress", () => {
  it.each(["https://example.com/a?b=1#c", "http://example.com/"])("APP-13: opens %s", (address) => {
    expect(externalAddress(address)).toBe(address);
  });

  it.each([
    "file:///etc/passwd",
    "mailto:me@example.com",
    "javascript:alert(1)",
    "data:text/html,x",
    "vscode://file/x",
    "https://me:secret@example.com/",
    "about:blank",
    "",
  ])("APP-13: does not open %j", (address) => {
    expect(externalAddress(address)).toBeUndefined();
  });
});
