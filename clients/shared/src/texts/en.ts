import type { EnglishTable } from "./phrase";

/**
 * Every text of the interface in English. The keys and the places for values are defined here; a translation is a
 * file `<language>.json` next to this one with the same keys. A phrase is never put together from pieces
 * (`LANG-14`). A phrase by which the owner allows or trusts something is written as `{ decides: "…" }` (`LANG-9`).
 */
export const ENGLISH = {
  "app.address.argument": 'The address "{address}" from the argument {argument} cannot be used.',
  "app.address.file": 'The address "{address}" from the field {field} in {file} cannot be used.',
  "app.address.http_not_local": "Over http only 127.0.0.1 with a port is allowed.",
  "app.address.invalid": "Its name or port is not valid.",
  "app.address.more_after_port": "It must not have anything after the port.",
  "app.address.not_web": "It is not an http or https address.",
  "app.address.use": "Use http://127.0.0.1:<port> or https://<name>:<port>.",
  "app.address.user": "It must not have a user name or a password.",
  "app.build_again": "Time to build Crawdad again",
  "app.build_again.detail":
    "This build of Crawdad is from {date}. Its browser engine, Electron {version}, does not get security fixes by itself. Update Electron in the repository and build the app again; on Ubuntu, install it again too.",
  "app.cannot_open": "Cannot open {address}",
  "app.cannot_open_app": "Cannot open Crawdad",
  "app.failure.certificate": {
    decides: "The certificate of the service is not accepted ({error}). Nothing was sent to it.",
  },
  "app.failure.leads_away":
    "What answers there leads to another address, so it is not the service of Crawdad.",
  "app.failure.other_user": {
    decides: "The port is used by a program of another user. Nothing was sent to it.",
  },
  "app.failure.unknown_user": {
    decides: "The system does not tell whose program uses the port. Nothing was sent to it.",
  },
  "app.failure.unreachable": "The service cannot be reached.",
  "app.failure.unreachable_error": "The service cannot be reached ({error}).",
  "app.keeps_trying": "Crawdad keeps trying.",
  "app.menu.copy": "Copy",
  "app.menu.cut": "Cut",
  "app.menu.edit": "Edit",
  "app.menu.paste": "Paste",
  "app.menu.quit": "Quit Crawdad",
  "app.menu.select_all": "Select All",
  "app.refused.certificates": {
    decides:
      "Crawdad does not start with the option {option}: it turns off the check of certificates.",
  },
  "app.refused.debugging": {
    decides: "Crawdad does not start with the option {option}: it opens a debugging port.",
  },
  "app.refused.names": {
    decides: "Crawdad does not start with the option {option}: it sends names to other addresses.",
  },
  "app.refused.sandbox": {
    decides: "Crawdad does not start with the option {option}: it turns off the sandbox.",
  },
  "app.refused.sites": {
    decides:
      "Crawdad does not start with the option {option}: it turns off the rules between sites.",
  },
  "app.settings.not_object": "The settings file {file} must hold a JSON object.",
  "app.settings.not_text": "The field {field} in {file} must be a text.",
  "app.settings.unreadable": "Cannot read the settings file {file}: {error}",
  "app.start_again": "Start Crawdad again once this is fixed.",
  "chat.new": "New chat",
  "chats.answering": "Answering…",
  "chats.interrupted": "Interrupted",
  "chats.label": "Chats",
  "chats.microphone_on": "Microphone on",
  "chats.none": "No chats yet",
  "chats.sort.created": "Newest",
  "chats.sort.last_turn": "Last message",
  "chats.sort.title": "Title",
  "chats.sort_by": "Sort by {choice}",
  "chats.waiting": "Waiting for you",
  "chats.waiting_first": "Waiting for me",
  "code.copied": "Copied",
  "code.copied_invisible": "Copied, {invisible} invisible",
  "code.copy": "Copy",
  "code.copy_incomplete": {
    by: "lines",
    one: "Copy {lines} line of incomplete code",
    other: "Copy {lines} lines of incomplete code",
  },
  "code.copy_lines": {
    by: "lines",
    one: "Copy {lines} line",
    other: "Copy {lines} lines",
  },
  "code.invisible": {
    by: "invisible",
    one: "This code has {invisible} invisible character. It is shown in the code in a colour of its own.",
    other:
      "This code has {invisible} invisible characters. They are shown in the code in a colour of their own.",
  },
  "code.invisible_control": {
    by: "invisible",
    one: {
      by: "control",
      one: "This code has {invisible} invisible character. It is shown in the code in a colour of its own. It is a control character, which is not copied.",
      other:
        "This code has {invisible} invisible character. It is shown in the code in a colour of its own. {control} of them are control characters, which are not copied.",
    },
    other: {
      by: "control",
      one: "This code has {invisible} invisible characters. They are shown in the code in a colour of their own. {control} of them is a control character, which is not copied.",
      other:
        "This code has {invisible} invisible characters. They are shown in the code in a colour of their own. {control} of them are control characters, which are not copied.",
    },
  },
  "code.language": "Language of the code",
  "code.not_copied": "Not copied",
  "code.plain_text": "Plain text",
  "code.show_all": {
    by: "lines",
    one: "Show all {lines} lines",
    other: "Show all {lines} lines",
  },
  "code.show_less": "Show less",
  "composer.answer_question": "Answer the question above first",
  "composer.answering": "The agent is answering…",
  "composer.message": "Message",
  "composer.send": "Send",
  "composer.stop": "Stop",
  "conversation.agent": "Agent",
  "conversation.error": "Error",
  "conversation.interrupted": "Interrupted",
  "conversation.loading": "Loading the beginning of this answer…",
  "conversation.notice": "Notice",
  "conversation.older": "Earlier messages",
  "conversation.stopped": "Stopped",
  "conversation.user": "You",
  "details.cut": "[The rest of the details was cut.]",
  "details.size": {
    by: "lines",
    one: {
      by: "characters",
      one: "Details: {lines} line, {characters} character",
      other: "Details: {lines} line, {characters} characters",
    },
    other: {
      by: "characters",
      one: "Details: {lines} lines, {characters} character",
      other: "Details: {lines} lines, {characters} characters",
    },
  },
  "details.size_cut": {
    by: "lines",
    one: {
      by: "characters",
      one: "Details shown: {lines} line, {characters} character — the rest was cut",
      other: "Details shown: {lines} line, {characters} characters — the rest was cut",
    },
    other: {
      by: "characters",
      one: "Details shown: {lines} lines, {characters} character — the rest was cut",
      other: "Details shown: {lines} lines, {characters} characters — the rest was cut",
    },
  },
  "more-below": "More below ↓",
  "notice.context_lost": "The agent does not remember the messages above.",
  "notice.device_revoked": "Stopped: the device that started it was unpaired.",
  "notice.elsewhere": "This chat is open elsewhere. The text was not sent.",
  "notice.interrupted": "The answer was interrupted when the service stopped.",
  "notice.mode_agent": "Mode: {mode}, as the owner chose in the request above.",
  "notice.mode_owner": "Mode: {mode}, set from {device}.",
  "notice.mode_reset": "Mode: {mode}: free modes were reset when a device was unpaired.",
  "notice.no_client": "Stopped: no client was connected.",
  "pairing.button": "Pair this device",
  "pairing.check": "Check value: {check}",
  "pairing.code": "Pairing code",
  "pairing.code_hint": "6-digit code",
  "pairing.enter_code": "Enter the 6-digit code",
  "pairing.failure.declined": "Pairing was declined on a paired device",
  "pairing.failure.invalid_code": "Invalid or expired code",
  "pairing.failure.not_confirmed": "Pairing was not confirmed in time",
  "pairing.failure.refused": "Pairing was refused by the service",
  "pairing.failure.unreachable": "Could not reach the service",
  "pairing.hint": "Run {command} on the computer with Crawdad and enter the code it shows.",
  "pairing.notice": "Paired {device} from {address} at {time}",
  "pairing.notice.dismiss": "OK",
  "pairing.outcome.confirmed": "Confirmed on {device}",
  "pairing.outcome.confirmed_unnamed": "Confirmed on a paired device",
  "pairing.outcome.declined": "Declined on {device}",
  "pairing.outcome.declined_unnamed": "Declined on a paired device",
  "pairing.outcome.expired": "Time ran out",
  "pairing.outcome.failed": "Pairing failed",
  "pairing.outcome.left": "The new device left",
  "pairing.outcome.no_confirmer": "No paired device is left to confirm",
  "pairing.outcome.refused": "The request is closed already",
  "pairing.request.address": "From the address {address}",
  "pairing.request.advice": {
    decides:
      "Confirm only if the device in your hands shows the same check value and you started the pairing.",
  },
  "pairing.request.check": {
    decides: "Check value: {check}",
  },
  "pairing.request.confirm": {
    decides: "Confirm",
  },
  "pairing.request.decline": {
    decides: "Decline",
  },
  "pairing.request.no_browser": "No browser named",
  "pairing.request.time_left": "Time left: {time}",
  "pairing.request.title": {
    decides: "A new device asks to be paired",
  },
  "pairing.wait":
    "Confirm this device in Crawdad open on a paired device, if it shows the same check value. The wait lasts at most five minutes from when {command} gave the code.",
  "problem.first_text_lost":
    "The connection was lost before the service answered. The text may not have been sent.",
  "problem.unreadable_message": "The service sent a message the client cannot read.",
  "status.connected": "Connected",
  "status.connecting": "Connecting…",
  "status.lost": "Connection lost",
  "status.revoked": "This device was unpaired",
  "status.unpaired": "This device is not paired",
  "status.wrong_address": "Open this page at the address Crawdad prints when it starts",
  "title.microphone-on": "🎤 Microphone on – {title}",
  "tool.declined": "declined",
  "tool.done": "done",
  "tool.failed": "failed",
  "tool.running": "running",
  "voice.button.dictate": "Dictate",
  "voice.button.finish": "Finish the recording",
  "voice.button.turn_off": "Turn the microphone off",
  "voice.cancel": "Cancel",
  "voice.check": "Check the text before you send it.",
  "voice.deleted": "The recording was deleted.",
  "voice.ending": {
    by: "seconds",
    one: "Microphone on, ends in less than {seconds} second",
    other: "Microphone on, ends in less than {seconds} seconds",
  },
  "voice.failure.busy":
    "Another recording of this device is not finished, or the service is busy. Try again in a moment.",
  "voice.failure.failed": "The speech could not be recognized. Try again.",
  "voice.failure.forbidden": "The service does not take recordings from this page.",
  "voice.failure.invalid": "The service did not accept the recording. Try again.",
  "voice.failure.missing": "There is no microphone on this device.",
  "voice.failure.no_access":
    "The browser gives no microphone to a page at this address. Open Crawdad over https, or on the service machine itself.",
  "voice.failure.not_installed":
    "Voice input is not installed. Run this command on the service machine: {command}",
  "voice.failure.not_paired": "This device is no longer paired.",
  "voice.failure.offline": "The service did not answer. Try again when the connection is back.",
  "voice.failure.refused":
    "The microphone is not allowed. Allow it for this page and press the button again.",
  "voice.failure.silence": "No speech was heard.",
  "voice.failure.unusable":
    "The microphone is there but cannot be used. Another program may be using it.",
  "voice.recognizing": "Recognizing…",
  "voice.recording": "Microphone on",
  "voice.silent": "Microphone on, but silent. Is it muted?",
  "voice.starting": "Turning the microphone on…",
  "voice.waiting": "Microphone on. Wait for the signal…",
} as const satisfies EnglishTable;
