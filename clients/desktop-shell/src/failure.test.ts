import { describe, expect, it } from "vitest";
import { explainFailure } from "./failure.ts";

describe("explainFailure", () => {
  it.each([
    [-102, "ERR_CONNECTION_REFUSED"],
    [-105, "ERR_NAME_NOT_RESOLVED"],
    [-118, "ERR_CONNECTION_TIMED_OUT"],
  ])("APP-7: tries again when the service cannot be reached (%i)", (code, name) => {
    expect(explainFailure(code, name)).toEqual({
      reason: "unreachable",
      error: name,
      retry: true,
    });
  });

  it("APP-7: says the same when nobody listens on the port", () => {
    expect(explainFailure(-20, "ERR_BLOCKED_BY_CLIENT", "none")).toEqual({
      reason: "unreachable",
      retry: true,
    });
  });

  it.each([
    [-200, "ERR_CERT_COMMON_NAME_INVALID"],
    [-202, "ERR_CERT_AUTHORITY_INVALID"],
    [-299, "ERR_CERT_OF_THE_FUTURE"],
  ])("APP-8: does not try again when the certificate is not accepted (%i)", (code, name) => {
    expect(explainFailure(code, name)).toEqual({
      reason: "certificate",
      error: name,
      retry: false,
    });
  });

  it("APP-9: says that another user has the port, and tries again", () => {
    expect(explainFailure(-20, "ERR_BLOCKED_BY_CLIENT", "other")).toEqual({
      reason: "other_user",
      retry: true,
    });
    expect(explainFailure(-20, "ERR_BLOCKED_BY_CLIENT", "unknown")).toEqual({
      reason: "unknown_user",
      retry: true,
    });
  });
});
