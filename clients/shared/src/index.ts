export type {
  AgentApprovalClosed,
  AgentApprovalRequest,
  AgentMessageDelta,
  AgentMessageEnd,
  AgentMessageStart,
  AgentMessageStopped,
  AgentTool,
  ApprovalAnswer,
  ApprovalOption,
  ChangedFileEntry,
  ChangesFilePage,
  ChangesEntry,
  NestedEntry,
  RecentEntry,
  AgentEntry as AgentTimelineEntry,
  ApprovalEntry as ApprovalTimelineEntry,
  CrawdadProtocolMessage as ProtocolMessage,
  Cursor,
  DraftId,
  Error as ErrorMessage,
  FolderTrustChanged,
  FolderTrustGet,
  FolderTrustGive,
  FolderTrustPage,
  MessageId,
  Mode,
  ModeEntry as ModeTimelineEntry,
  ModeId,
  NoteEntry as NoteTimelineEntry,
  ServiceReady,
  SessionArchiveSet,
  SessionBusy,
  SessionChanged,
  SessionClose,
  SessionDelete,
  SessionDeleted,
  SessionHistory,
  SessionHistoryPage,
  SessionId,
  SessionList,
  SessionListPage,
  SessionModeSet,
  SessionOpen,
  PictureProblem,
  SessionOpened,
  SessionPinSet,
  SessionRename,
  SessionSummary,
  SettingsChanged,
  SettingsNewChatModeSet,
  TimelineEntry,
  ToolEntry as ToolTimelineEntry,
  TrustItem,
  TurnStop,
  UserEntry as UserTimelineEntry,
  UserMessage,
  UserMessageInChat,
  UserMessageInNewChat,
} from "./generated/protocol";

export {
  ServiceConnection,
  answerParts,
  browserSocket,
  serviceUrl,
  toolKind,
  type AnswerItem,
  type ChatMode,
  type ConnectionDependencies,
  type ConnectionState,
  type Conversation,
  type ConversationEntry,
  type ServiceError,
  type PictureItem,
  type PlacedOutcome,
  type ShownPicture,
  type DeviceFetch,
  type DeviceResponse,
  type PageLocation,
  type RequestItem,
  type Socket,
  type SocketEvents,
  type SocketFactory,
  type Timers,
  type ToolCallItem,
  type ToolKind,
  type PairingNoticeView,
  type PairingRequestView,
  type TrustQuestion,
} from "./connection";

export { MAX_PICTURES, type MessagePicture, type PictureFailure } from "./pictures";

export {
  ChangesRegistry,
  changedCount,
  pathName,
  type ChangedFileLine,
  type Changes,
  type ChangesListed,
  type ChangesStatus,
  type ChosenFile,
} from "./changes";

export {
  ChatRegistry,
  chatTitle,
  mainChatOf,
  titleOrder,
  type ChatFailure,
  type ChatList,
  type ChatSort,
} from "./chats";

export {
  MARKDOWN_VERSIONS,
  parseAnswer,
  isTooLong,
  type PictureOutcome,
  type PictureOutcomes,
  webAddress,
  type CodeBlock,
  type MarkdownBlock,
  type MarkdownInline,
} from "./markdown";

export { guessLanguage } from "./code/guess";

export {
  highlightCode,
  highlightWholeCode,
  type CodeKind,
  type HighlightedPiece,
} from "./code/highlight";

export {
  CODE_LANGUAGES,
  PLAIN_TEXT,
  codeLanguage,
  languageOfFile,
  namedLanguage,
  type CodeLanguage,
} from "./code/languages";

export {
  isFree,
  keysNotice,
  modeBrief,
  modeProperties,
  modeWarnings,
  whyUnavailable,
} from "./modes";

export { pictureMarks, type PictureMark } from "./picture-marks";

export {
  newCheck,
  pairDevice,
  pairingCodeFromHash,
  type RandomSource,
  type PairFetch,
  type PairResponse,
  type PairingResult,
} from "./pairing";

export {
  askForSpeech,
  cancelSpeech,
  newRecordingId,
  recognizeSpeech,
  type SpeechFailure,
  type SpeechFetch,
  type SpeechResponse,
  type SpeechResult,
} from "./speech";

export { preferredTexts, textsOf, type Texts } from "./texts/index";

/** Title shown by a Crawdad client, such as in the window title. */
export function appTitle(clientName: string): string {
  return `Crawdad (${clientName})`;
}
export { ENGLISH } from "./texts/en";
