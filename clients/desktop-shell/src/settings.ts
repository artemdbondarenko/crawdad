import { parseAddress, type AddressProblem } from "./address.ts";

export const DEFAULT_ADDRESS = "http://127.0.0.1:8460/";

/** Why there is no address to open; `file` is the settings file, absent when the address is the argument. */
export type AddressError =
  | { kind: "address"; address: string; file?: string; problem: AddressProblem }
  | { kind: "unreadable"; file: string; error: string }
  | { kind: "not_object" | "not_text"; file: string };

/** The address the app opens, or why there is none. */
export type ChosenAddress = { url: string } | { error: AddressError };

/**
 * The address from `--address`, else from the settings file, else the default one (APP-5).
 *
 * @param readFile reads the settings file; it throws as `readFileSync` does, with `ENOENT` for no file
 */
export function chooseAddress(
  args: readonly string[],
  settingsFile: string,
  readFile: (path: string) => string,
): ChosenAddress {
  const argument = addressArgument(args);
  if (argument !== undefined) {
    return check(argument);
  }
  let settings: unknown;
  try {
    settings = JSON.parse(readFile(settingsFile));
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") {
      return { url: DEFAULT_ADDRESS };
    }
    return {
      error: { kind: "unreadable", file: settingsFile, error: (error as Error).message },
    };
  }
  if (typeof settings !== "object" || settings === null || Array.isArray(settings)) {
    return { error: { kind: "not_object", file: settingsFile } };
  }
  if (!("address" in settings)) {
    return { url: DEFAULT_ADDRESS };
  }
  if (typeof settings.address !== "string") {
    return { error: { kind: "not_text", file: settingsFile } };
  }
  return check(settings.address, settingsFile);
}

/** The value of `--address`; an empty text when the value is missing. */
function addressArgument(args: readonly string[]): string | undefined {
  for (const [i, arg] of args.entries()) {
    if (arg === "--address") {
      return args[i + 1] ?? "";
    }
    if (arg.startsWith("--address=")) {
      return arg.slice("--address=".length);
    }
  }
  return undefined;
}

function check(text: string, file?: string): ChosenAddress {
  const address = parseAddress(text);
  if ("url" in address) {
    return address;
  }
  const { problem } = address;
  return {
    error: { kind: "address", address: text, problem, ...(file !== undefined && { file }) },
  };
}
