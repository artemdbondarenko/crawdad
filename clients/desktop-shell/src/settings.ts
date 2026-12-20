import { parseAddress } from "./address.ts";

export const DEFAULT_ADDRESS = "http://127.0.0.1:8460/";

/** The address the app opens, or the text that says why there is none. */
export type ChosenAddress = { url: string } | { error: string };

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
    return check(argument, "the argument --address");
  }
  let settings: unknown;
  try {
    settings = JSON.parse(readFile(settingsFile));
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") {
      return { url: DEFAULT_ADDRESS };
    }
    return { error: `Cannot read the settings file ${settingsFile}: ${(error as Error).message}` };
  }
  if (typeof settings !== "object" || settings === null || Array.isArray(settings)) {
    return { error: `The settings file ${settingsFile} must hold a JSON object.` };
  }
  if (!("address" in settings)) {
    return { url: DEFAULT_ADDRESS };
  }
  if (typeof settings.address !== "string") {
    return { error: `The field address in ${settingsFile} must be a text.` };
  }
  return check(settings.address, `the field address in ${settingsFile}`);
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

function check(text: string, source: string): ChosenAddress {
  const address = parseAddress(text);
  if ("url" in address) {
    return address;
  }
  return {
    error:
      `The address "${text}" from ${source} cannot be used: ${address.problem}. ` +
      "Use http://127.0.0.1:<port> or https://<name>:<port>.",
  };
}
