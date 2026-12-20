import { describe, expect, it, vi } from "vitest";
import { Opener } from "./opener.ts";

const UNREACHABLE = { reason: "The service cannot be reached.", retry: true };
const BAD_CERTIFICATE = { reason: "The certificate is not accepted.", retry: false };

function opener() {
  const pauses: number[] = [];
  let next: (() => void) | undefined;
  const actions = {
    load: vi.fn(),
    show: vi.fn(),
    hide: vi.fn(),
    schedule: (run: () => void, milliseconds: number): void => {
      pauses.push(milliseconds);
      next = run;
    },
  };
  return { opener: new Opener(actions), ...actions, pauses, wait: (): void => next?.() };
}

describe("Opener", () => {
  it("APP-7: tries again after 1 second, then twice as long, up to 30 seconds", () => {
    const { opener: page, load, pauses, wait } = opener();

    for (let i = 0; i < 7; i++) {
      page.failed(UNREACHABLE);
      wait();
    }

    expect(pauses).toEqual([1000, 2000, 4000, 8000, 16000, 30000, 30000]);
    expect(load).toHaveBeenCalledTimes(7);
  });

  it("APP-7: shows the reason, and the page once it is open", () => {
    const { opener: page, show, hide } = opener();

    page.failed(UNREACHABLE);
    expect(show).toHaveBeenCalledWith(UNREACHABLE);
    expect(hide).not.toHaveBeenCalled();

    page.opened();
    expect(hide).toHaveBeenCalled();
  });

  it("APP-7: starts with the short pause again after the page was open", () => {
    const { opener: page, pauses, wait } = opener();

    page.failed(UNREACHABLE);
    wait();
    page.failed(UNREACHABLE);
    wait();
    page.opened();
    page.failed(UNREACHABLE);

    expect(pauses).toEqual([1000, 2000, 1000]);
  });

  it("APP-7: makes one attempt for several failures in a row", () => {
    const { opener: page, pauses } = opener();

    page.failed(UNREACHABLE);
    page.failed(UNREACHABLE);

    expect(pauses).toEqual([1000]);
  });

  it("APP-7: leaves a page alone that opened during the pause", () => {
    const { opener: page, load, wait } = opener();

    page.failed(UNREACHABLE);
    page.opened();
    wait();

    expect(load).not.toHaveBeenCalled();
  });

  it("APP-8: does not try again when the certificate is not accepted", () => {
    const { opener: page, show, pauses } = opener();

    page.failed(BAD_CERTIFICATE);

    expect(show).toHaveBeenCalledWith(BAD_CERTIFICATE);
    expect(pauses).toEqual([]);
  });
});
