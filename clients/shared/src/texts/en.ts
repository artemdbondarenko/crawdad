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
  "change.added": "Added:",
  "change.binary": "Binary file",
  "change.binary_size": {
    by: "count",
    one: "Binary file, {count} byte",
    other: "Binary file, {count} bytes",
  },
  "change.empty": "The file is empty",
  "change.gone": "This file no longer differs from the last commit",
  "change.line_ends": "Only the ends of lines differ: LF against CRLF",
  "change.link": "A link; what is shown is the path it leads to",
  "change.lossy": "Some bytes of this file could not be read",
  "change.not_read":
    "The content was not read: the file cannot be opened, or there are too many changes",
  "change.reading": "Reading the file…",
  "change.removed": "Removed:",
  "change.same": "Unchanged:",
  "change.same_content": "The content of the file did not change",
  "change.show_same": {
    by: "lines",
    one: "Show {lines} unchanged line",
    other: "Show {lines} unchanged lines",
  },
  "change.too_large": "The file is too large to be shown",
  "changes.closed_folders": {
    by: "count",
    one: "Git could not open {count} folder.",
    other: "Git could not open {count} folders.",
  },
  "changes.back_to_chat": "Back to the chat",
  "changes.back_to_files": "Back to the files",
  "changes.chat_waiting": "The chat is waiting for your answer.",
  "changes.count": {
    by: "count",
    one: "{count} changed file",
    other: "{count} changed files",
  },
  "changes.executable.added": "Can now be run as a program",
  "changes.executable.removed": "Can no longer be run as a program",
  "changes.hidden.both": {
    by: "files",
    one: {
      by: "folders",
      one: "The rules of git hide {files} file and {folders} whole folder.",
      other: "The rules of git hide {files} file and {folders} whole folders.",
    },
    other: {
      by: "folders",
      one: "The rules of git hide {files} files and {folders} whole folder.",
      other: "The rules of git hide {files} files and {folders} whole folders.",
    },
  },
  "changes.hidden.files": {
    by: "count",
    one: "The rules of git hide {count} file.",
    other: "The rules of git hide {count} files.",
  },
  "changes.hidden.folders": {
    by: "count",
    one: "The rules of git hide {count} whole folder.",
    other: "The rules of git hide {count} whole folders.",
  },
  "changes.kind.changed": "Changed",
  "changes.kind.deleted": "Deleted",
  "changes.kind.new": "New",
  "changes.kind.renamed": "Renamed",
  "changes.nested": {
    by: "count",
    one: "The panel does not look into {count} repository inside this folder.",
    other: "The panel does not look into {count} repositories inside this folder.",
  },
  "changes.none": "No changes since the last commit",
  "changes.none_in_git": "No file in git has changes",
  "changes.old_path": "Before: {path}",
  "changes.recent": "Rules of git or the repository changed within the last hour",
  "changes.recent.global": "{time}: your own rules of git for every repository",
  "changes.recent.hint":
    "This is a hint: rules also change after a pull, a clone or a change of the branch.",
  "changes.recent.repository": "{time}: the repository of this folder was replaced",
  "changes.recent.rules": "{time}: {path}",
  "changes.show_untracked": "Show files that are not in git",
  "changes.state.counting": "Counting the changes…",
  "changes.state.foreign_repository":
    "The .git of this folder leads to another place or belongs to another user, so the panel does not read it.",
  "changes.state.home_folder": "The panel does not work in the home folder.",
  "changes.state.home_folder.start": "Start Crawdad in the folder of a project.",
  "changes.state.home_folder.why":
    "Any paired device could read all of your files here, such as your keys.",
  "changes.state.no_git": "Git was not found on the machine of the service.",
  "changes.state.no_repository":
    "This folder has no git repository, so there is nothing to compare with.",
  "changes.state.too_slow": "Counting the changes took too long. Crawdad tries again later.",
  "changes.state.unreadable": "The repository could not be read.",
  "changes.state.untrusted": "Changes are shown once you trust this folder.",
  "changes.tree": "Changed files",
  "changes.type.binary": "Binary file",
  "changes.type.link": "Link",
  "changes.type.other": "File",
  "changes.type.picture": "Picture",
  "changes.type.settings": "Settings",
  "changes.unlisted": {
    by: "count",
    one: "{count} more changed file is not in the list, which is full.",
    other: "{count} more changed files are not in the list, which is full.",
  },
  "changes.untracked_hidden": {
    by: "count",
    one: "{count} file that is not in git is not shown.",
    other: "{count} files that are not in git are not shown.",
  },
  "chat.new": "New chat",
  "chats.answering": "Answering…",
  "chats.archive": "Archived ({count})",
  "chats.delete.agent": {
    decides:
      "The agent deletes its own record of the chat too, if it can, with whatever was done in it outside Crawdad.",
  },
  "chats.delete.busy": {
    decides: "The answer under way is stopped, and an open request is declined.",
  },
  "chats.delete.cancel": "Cancel",
  "chats.delete.for_good": { decides: "This cannot be undone." },
  "chats.delete.question": { decides: 'Delete "{title}"?' },
  "chats.delete.yes": { decides: "Delete" },
  "chats.failure": "{chat}: {reason}",
  "chats.interrupted": "Interrupted",
  "chats.label": "Chats",
  "chats.menu": "Actions for the chat {title}",
  "chats.menu.archive": "Archive",
  "chats.menu.delete": "Delete…",
  "chats.menu.pin": "Pin",
  "chats.menu.rename": "Rename",
  "chats.menu.unarchive": "Unarchive",
  "chats.menu.unpin": "Unpin",
  "chats.microphone_on": "Microphone on",
  "chats.new_title": "New name of the chat",
  "chats.none": "No chats yet",
  "chats.pinned": "Pinned",
  "chats.record_left": "{chat}: deleted in Crawdad. The agent still has its own record of it.",
  "chats.sort.created": "Newest",
  "chats.sort.last_turn": "Last message",
  "chats.sort.title": "Title",
  "chats.sort_by": "Sort by {choice}",
  "chats.subchat_of": "Subchat of {chat}",
  "chats.subchats": "Subchats of the chat {title}",
  "chats.subchats.answering": {
    by: "count",
    one: "{count} answering…",
    other: "{count} answering…",
  },
  "chats.subchats.waiting": {
    by: "count",
    one: "{count} waiting for you",
    other: "{count} waiting for you",
  },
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
  "commands.activity_changes": "Checking changes",
  "commands.activity_delete": "Deleting files",
  "commands.activity_edit": "Editing files",
  "commands.activity_execute": "Running a command",
  "commands.activity_fetch": "Fetching data",
  "commands.activity_history": "Checking commit history",
  "commands.activity_list": "Listing files",
  "commands.activity_move": "Moving files",
  "commands.activity_other": "Working",
  "commands.activity_read": "Reading files",
  "commands.activity_search": "Searching files",
  "commands.activity_test": "Running tests",
  "commands.activity_think": "Thinking",
  "commands.completed_changes": "Checked changes",
  "commands.completed_delete": "Deleted files",
  "commands.completed_edit": "Edited files",
  "commands.completed_execute": "Ran a command",
  "commands.completed_fetch": "Fetched data",
  "commands.completed_history": "Checked commit history",
  "commands.completed_list": "Listed files",
  "commands.completed_move": "Moved files",
  "commands.completed_other": "Finished work",
  "commands.completed_read": "Read files",
  "commands.completed_search": "Searched files",
  "commands.completed_test": "Ran tests",
  "commands.completed_think": "Finished thinking",
  "commands.declined": {
    by: "count",
    one: "{count} command — declined",
    other: "{count} commands — some declined",
  },
  "commands.done": {
    by: "count",
    one: "{count} command — done",
    other: "Ran {count} commands",
  },
  "commands.failed": {
    by: "count",
    one: "{count} command — failed",
    other: "{count} commands — some failed",
  },
  "commands.inspected": {
    by: "count",
    one: "Explored the project in {count} command",
    other: "Explored the project in {count} commands",
  },
  "commands.unfinished": {
    by: "count",
    one: "{count} command — unfinished",
    other: "{count} commands — unfinished",
  },
  "composer.answer_question": "Answer the question above first",
  "composer.answering": "The agent is answering…",
  "composer.message": "Message",
  "composer.picture_open": "Open picture {number}",
  "composer.picture_reduced": "Reduced to {width}\u00a0×\u00a0{height}",
  "composer.picture_remove": "Remove picture {number}",
  "composer.pictures": "Pictures of the message",
  "composer.pictures_altered":
    "The browser changed the picture while making it smaller, so it was not taken. A setting against tracking may do that.",
  "composer.pictures_format": "Only PNG, JPEG and WebP pictures can be sent.",
  "composer.pictures_preparing": "Preparing the pictures…",
  "composer.pictures_sending": "Sending the pictures…",
  "composer.pictures_too_large":
    "The picture has too many pixels. At most 50 megapixels can be taken.",
  "composer.pictures_too_many": "A message holds at most 10 pictures.",
  "composer.pictures_unreadable": "The picture is damaged and cannot be read.",
  "composer.send": "Send",
  "composer.stop": "Stop",
  "column.changes": "Changes",
  "column.changes.count": {
    by: "count",
    one: "Changes: {count} file",
    other: "Changes: {count} files",
  },
  "column.changes.count_recent": {
    by: "count",
    one: "Changes: {count} file. Rules of git or the repository changed within the last hour",
    other: "Changes: {count} files. Rules of git or the repository changed within the last hour",
  },
  "column.changes.recent": "Changes: rules of git or the repository changed within the last hour",
  "column.chat": "Chat",
  "column.chat.waiting": "Chat: waiting for your answer",
  "column.chats": "Chats",
  "column.chats.waiting": "Chats: another one is waiting for your answer",
  "column.file": "Code",
  "column.fold": "Fold: {column}",
  "conversation.close": "Close",
  "conversation.error": "Error",
  "conversation.expand": "Expand",
  "conversation.interrupted": "Interrupted",
  "conversation.loading": "Loading the beginning of this answer…",
  "conversation.notice": "Notice",
  "conversation.older": "Earlier messages",
  "conversation.question": "Question",
  "conversation.stopped": "Stopped",
  "conversation.subchat_anew":
    'This is just a new chat: the agent does not know the chat "{title}".',
  "conversation.subchat_forked": 'The agent remembers the chat "{title}" up to this point.',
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
  "error.adapter_message": "The adapter reports:",
  "error.agent_delete_failed":
    "The chat was not deleted: the agent could not delete its record of it.",
  "error.agent_delete_unknown":
    "The agent did not answer in time, so the chat was not deleted. The agent may not remember it any more. You can delete it again.",
  "error.agent_failed": "The agent could not answer.",
  "error.agent_mode_not_changed": "The agent could not change its mode for this text.",
  "error.agent_not_released":
    "The agent has not let go of the answer that was stopped. Send the text again in a moment.",
  "error.agent_record_busy":
    "The chat was not deleted: it is open in another program. Close it there and delete the chat again.",
  "error.cannot_stop": "The agent cannot stop an answer.",
  "error.change_unavailable": "The changes of this file cannot be shown.",
  "error.chat_archived": "An archived chat cannot be pinned. Take it out of the archive first.",
  "error.chat_busy": "The chat has an answer under way. Archive it when the answer has ended.",
  "error.chat_changed":
    "The chat has gone on since you were asked. Look at it before you delete it.",
  "error.chat_deleting": "The chat is being deleted.",
  "error.chat_mode_changed": "The mode of the chat has changed. Check it and send the text again.",
  "error.chat_not_created": "The chat could not be created.",
  "error.chat_not_deleted":
    "The chat could not be deleted completely: a file is left. Delete it again.",
  "error.chat_not_open": "The chat is not open on this page. Open it again.",
  "error.chat_not_saved": "The change of the chat could not be saved.",
  "error.configuration_unlisted": "The adapter could not list the configuration of the folder.",
  "error.device_unpaired": "This device is not paired any more.",
  "error.folder_changed": "The folder has changed since the question was shown. Read it again.",
  "error.folder_replaced": "The working folder became another one while it was read.",
  "error.folder_unreadable": "The working folder cannot be read.",
  "error.folder_untrusted": "You have not trusted the working folder.",
  "error.fork_unavailable":
    "The agent could not copy the conversation of the main chat, so no subchat was created.",
  "error.invalid_message":
    "The service did not understand a message of this page. Load the page again.",
  "error.mode_changes_too_often": "The mode of the chat changes too often. Try again in a minute.",
  "error.mode_not_saved": "The mode of the chat could not be saved.",
  "error.mode_unavailable": "The mode is not available.",
  "error.new_chat_mode_changed":
    "The mode of new chats has changed. Check it and send the text again.",
  "error.new_chat_mode_not_saved": "The mode of new chats could not be saved.",
  "error.pairing_request_closed": "The request to confirm a new device is closed.",
  "error.picture_gone":
    "A picture of the message is no longer on the service, so nothing was sent to the agent. Send the message again.",
  "error.subchat_not_pinned": "A subchat cannot be pinned. Pin its main chat.",
  "error.text_not_kept": "The text could not be kept in the chat and was not sent to the agent.",
  "error.timeline_unreadable": "The conversation of this chat could not be read.",
  "error.too_many_answers":
    "Too many chats have an answer under way. Send the text again when one has ended.",
  "error.too_many_new_chats": "Too many new chats. Try again in a minute.",
  "error.trust_not_saved": "The trust in the folder could not be saved.",
  "error.unknown_chat": "The service does not have this chat.",
  "error.unknown_cursor": "The service could not go on with a list. Load the page again.",
  "error.unknown_option": "The request does not have this answer.",
  "error.unknown_request": "The request is closed already.",
  "error.unknown_revision": "The list of changed files is out of date.",
  "item_too_long.environment":
    "An environment variable in the configuration has a path or a name too long to show.",
  "item_too_long.hook": "A hook in the configuration has a path or a name too long to show.",
  "item_too_long.instructions":
    "A file of instructions in the configuration has a path or a name too long to show.",
  "item_too_long.mcp_server":
    "An MCP server in the configuration has a path or a name too long to show.",
  "item_too_long.rule": "A rule in the configuration has a path or a name too long to show.",
  "item_too_long.settings":
    "A file of settings in the configuration has a path or a name too long to show.",
  "item_too_long.skill": "A skill in the configuration has a path or a name too long to show.",
  "mode.back": "Back",
  "mode.bounded_by.agent_rules": {
    decides: "Only the agent's own rules hold it to this.",
  },
  "mode.bounded_by.none": {
    decides: "Nothing holds the agent to this.",
  },
  "mode.bounded_by.os_sandbox": {
    decides: "A sandbox of the operating system holds the agent to this.",
  },
  "mode.brief.command": {
    decides: "Runs commands without asking.",
  },
  "mode.brief.command_outside": {
    decides: "Runs commands and reaches outside the folder or the network without asking.",
  },
  "mode.brief.edit": {
    decides: "Changes files without asking.",
  },
  "mode.brief.edit_command": {
    decides: "Changes files and runs commands without asking.",
  },
  "mode.brief.edit_command_outside": {
    decides:
      "Changes files, runs commands and reaches outside the folder or the network without asking.",
  },
  "mode.brief.edit_outside": {
    decides: "Changes files and reaches outside the folder or the network without asking.",
  },
  "mode.brief.outside": {
    decides: "Reaches outside the folder or the network without asking.",
  },
  "mode.brief.read": {
    decides: "Only reading goes without asking.",
  },
  "mode.cancel": {
    decides: "Cancel",
  },
  "mode.change": "Change",
  "mode.decides.model": {
    decides: "A model of the agent decides about everything else.",
  },
  "mode.decides.nobody": {
    decides: "Nothing else is done.",
  },
  "mode.decides.owner": {
    decides: "You decide about everything else.",
  },
  "mode.details": "Details of {mode}",
  "mode.keys": {
    decides: "This agent can read the device keys of browsers on this computer.",
  },
  "mode.label": "Mode of the chat",
  "mode.line": "Mode: {mode}",
  "mode.new_chats_line": "New chats with this agent in this folder: {mode}",
  "mode.next": "Now: {current}. From the next message: {next}.",
  "mode.start_new": {
    decides: "Start new chats in {mode}",
  },
  "mode.start_new_question": {
    decides: "Start new chats in {mode}?",
  },
  "mode.switch": {
    decides: "Switch to {mode}",
  },
  "mode.switch_question": {
    decides: "Switch to {mode}?",
  },
  "mode.unasked.anything": {
    decides: "The agent may do anything without asking.",
  },
  "mode.unasked.change_command": {
    decides: "Goes without asking: commands that change something.",
  },
  "mode.unasked.edit": {
    decides: "Goes without asking: changing files in the folder.",
  },
  "mode.unasked.nothing": {
    decides: "Nothing goes without asking.",
  },
  "mode.unasked.outside": {
    decides: "Goes without asking: reaching outside the folder or the network.",
  },
  "mode.unasked.read_command": {
    decides: "Goes without asking: commands that only read.",
  },
  "mode.unavailable": {
    decides: "Not available.",
  },
  "mode.unavailable.data_directory": {
    decides: "Not available: the working folder holds the data of Crawdad.",
  },
  "mode.unavailable.home_folder": {
    decides: "Not available: the working folder is or holds your home folder.",
  },
  "mode.unavailable.keys_unprotected": {
    decides: "Not available: this agent could read the device keys of browsers on this computer.",
  },
  "mode.warning.crawdad": {
    decides: "A command of the agent may pair a new device and change the files of Crawdad.",
  },
  "mode.warning.goes_on": {
    decides: "The agent goes on working while any client is open.",
  },
  "mode.warning.hooks": {
    decides: "Files the agent changes, and the hooks of the repository, may run without asking.",
  },
  "mode.warning.instructions": {
    decides: "The agent changes the files of its own instructions without asking.",
  },
  "mode.warning.keys": {
    decides:
      "The agent cannot read the device keys of the browsers and of the app Crawdad knows; other browsers, copies of a profile, servers of tools and what you approve or run yourself are not covered.",
  },
  "more-below": "More below ↓",
  "notice.context_lost": "The agent does not remember the messages above.",
  "notice.deleted": "The chat that was here was deleted.",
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
  picture: "Picture",
  "picture.actual_size": "Actual size",
  "picture.fit": "Fit to window",
  "picture.not_loaded": "Not loaded. Press to try again.",
  "picture.open": "Open picture {number} of {count}",
  "picture.problem_missing": "Picture not shown: the file is not found or cannot be read",
  "picture.problem_no_space": "Picture not shown: there is no more space for pictures of the agent",
  "picture.problem_too_large": "Picture not shown: it is larger than 3840 pixels or 7 MB",
  "picture.problem_too_many": "Picture not shown: there are too many pictures in this answer",
  "picture.problem_unsupported": "Picture not shown: it is not a PNG, JPEG or WebP",
  "picture.unseen": {
    by: "pictures",
    one: "The agent has not seen this picture",
    other: "The agent has not seen these pictures",
  },
  "problem.first_text_lost":
    "The connection was lost before the service answered. The text may not have been sent.",
  "problem.message_lost":
    "The connection was lost, and the message did not get into the chat. It is in the field again.",
  "problem.picture_busy":
    "Too many pictures are waiting on the service. The message was not sent. Try again in ten minutes.",
  "problem.picture_failed": "The service could not keep a picture. The message was not sent.",
  "problem.picture_forbidden":
    "The service does not take pictures from this page. The message was not sent.",
  "problem.picture_full":
    "The space for pictures is used up. The message was not sent. To free space, delete chats you do not need.",
  "problem.picture_invalid": "The service cannot read a picture. The message was not sent.",
  "problem.picture_not_paired": "This device is not paired any more. The message was not sent.",
  "problem.picture_offline":
    "A picture could not be sent to the service. The message was not sent.",
  "problem.picture_too_large": "A picture is too large for the service. The message was not sent.",
  "problem.pictures_interrupted":
    "The connection was lost while the pictures were being sent. The message was not sent.",
  "problem.pictures_too_late":
    "The chat changed while the pictures were being sent. The message was not sent.",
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
  "tool.unfinished": "unfinished",
  "trust.again": {
    decides: "Try again",
  },
  "trust.agent": {
    decides: "Agent: {agent}. Folder:",
  },
  "trust.change.changed": {
    decides: "changed",
  },
  "trust.change.new": {
    decides: "new",
  },
  "trust.change.removed": {
    decides: "removed",
  },
  "trust.changes_cut": {
    decides: "[The rest of the changes was cut.]",
  },
  "trust.commands": {
    decides: "Can run or allow commands",
  },
  "trust.decline": {
    decides: "Don't trust",
  },
  "trust.declined": {
    decides: "The agent does not run in a folder you do not trust.",
  },
  "trust.empty": {
    decides: "The agent found no configuration here.",
  },
  "trust.give": {
    decides: "Trust",
  },
  "trust.instructions": {
    decides: "Instructions and skills",
  },
  "trust.item.environment": {
    decides: "Environment variable {path}",
  },
  "trust.item.hook": {
    decides: "Hook {path}",
  },
  "trust.item.instructions": {
    decides: "Instructions {path}",
  },
  "trust.item.mcp_server": {
    decides: "MCP server {path}",
  },
  "trust.item.rule": {
    decides: "Rule {path}",
  },
  "trust.item.settings": {
    decides: "Settings {path}",
  },
  "trust.item.skill": {
    decides: "Skill {path}",
  },
  "trust.item_named.environment": {
    decides: "Environment variable {name} in {path}",
  },
  "trust.item_named.hook": {
    decides: "Hook {name} in {path}",
  },
  "trust.item_named.instructions": {
    decides: "Instructions {name} in {path}",
  },
  "trust.item_named.mcp_server": {
    decides: "MCP server {name} in {path}",
  },
  "trust.item_named.rule": {
    decides: "Rule {name} in {path}",
  },
  "trust.item_named.settings": {
    decides: "Settings {name} in {path}",
  },
  "trust.item_named.skill": {
    decides: "Skill {name} in {path}",
  },
  "trust.label": {
    decides: "Trust in the folder",
  },
  "trust.not_checked": {
    decides: "Not checked",
  },
  "trust.outside": {
    decides: "→ outside the repository",
  },
  "trust.question": {
    decides: "Do you trust this folder?",
  },
  "trust.reading": {
    decides: "Reading what the agent finds there…",
  },
  "trust.show": {
    decides: "Show the question",
  },
  "trust.unchanged": {
    decides: {
      by: "items",
      one: "{items} item is as you trusted before.",
      other: "{items} items are as you trusted before.",
    },
  },
  "trust.unchecked": {
    decides:
      "Not checked: scripts, imports and files that these refer to, instructions in subfolders, Git hooks and build scripts. The agent may run them.",
  },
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
