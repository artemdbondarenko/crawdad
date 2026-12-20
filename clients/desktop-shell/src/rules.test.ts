import { describe, expect, it } from "vitest";
import { isOnService } from "./rules.ts";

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
