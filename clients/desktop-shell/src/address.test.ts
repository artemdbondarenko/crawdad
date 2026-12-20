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
    ["http://localhost:8460/", "over http only 127.0.0.1 with a port is allowed"],
    ["http://127.0.0.1/", "over http only 127.0.0.1 with a port is allowed"],
    ["http://127.1:8460/", "over http only 127.0.0.1 with a port is allowed"],
    ["http://192.168.1.20:8460/", "over http only 127.0.0.1 with a port is allowed"],
    ["http://127.0.0.1:0/", "its name or port is not valid"],
    ["http://127.0.0.1:99999/", "its name or port is not valid"],
    ["https://laptop:8460\\", "its name or port is not valid"],
    ["https://me@laptop/", "it must not have a user name or a password"],
    ["https://me:secret@laptop/", "it must not have a user name or a password"],
    ["https://127.0.0.1:8460@evil.example/", "it must not have a user name or a password"],
    ["https://laptop/chat", "it must not have anything after the port"],
    ["https://laptop/?a=1", "it must not have anything after the port"],
    ["https://laptop/?", "it must not have anything after the port"],
    ["http://127.0.0.1:8460/#pair=123456", "it must not have anything after the port"],
    ["file:///etc/passwd", "it is not an http or https address"],
    ["javascript:alert(1)", "it is not an http or https address"],
    ["127.0.0.1:8460", "it is not an http or https address"],
    ["", "it is not an http or https address"],
  ])("APP-6: refuses %j", (text, problem) => {
    expect(parseAddress(text)).toEqual({ problem });
  });
});
