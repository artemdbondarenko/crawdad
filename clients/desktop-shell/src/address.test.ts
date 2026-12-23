import { describe, expect, it } from "vitest";
import { parseAddress } from "./address.ts";

describe("parseAddress", () => {
  it.each([
    ["http://127.0.0.1:8460", "http://127.0.0.1:8460/"],
    ["http://127.0.0.1:8460/", "http://127.0.0.1:8460/"],
    ["https://laptop.example.ts.net:8460", "https://laptop.example.ts.net:8460/"],
    ["https://laptop.example.ts.net/", "https://laptop.example.ts.net/"],
    ["https://192.168.1.20:8460/", "https://192.168.1.20:8460/"],
  ])("APP-6: accepts %s", (text, url) => {
    expect(parseAddress(text)).toEqual({ url });
  });

  it.each([
    ["http://localhost:8460/", "http_not_local"],
    ["http://127.0.0.1/", "http_not_local"],
    ["http://127.1:8460/", "http_not_local"],
    ["http://192.168.1.20:8460/", "http_not_local"],
    ["http://127.0.0.1:0/", "invalid"],
    ["http://127.0.0.1:99999/", "invalid"],
    ["https://laptop:8460\\", "invalid"],
    ["https://me@laptop/", "user"],
    ["https://me:secret@laptop/", "user"],
    ["https://127.0.0.1:8460@evil.example/", "user"],
    ["https://laptop/chat", "more_after_port"],
    ["https://laptop/?a=1", "more_after_port"],
    ["https://laptop/?", "more_after_port"],
    ["http://127.0.0.1:8460/#pair=123456", "more_after_port"],
    ["file:///etc/passwd", "not_web"],
    ["javascript:alert(1)", "not_web"],
    ["127.0.0.1:8460", "not_web"],
    ["", "not_web"],
  ])("APP-6: refuses %j", (text, problem) => {
    expect(parseAddress(text)).toEqual({ problem });
  });
});
