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
  CrawdadProtocolMessage as ProtocolMessage,
  Error as ErrorMessage,
  MessageId,
  SessionId,
  SessionStarted,
  TurnStop,
  UserMessage,
} from "./generated/protocol";

export {
  NEW_SESSION_NOTICE,
  ServiceConnection,
  browserSocket,
  serviceUrl,
  toolKind,
  type AnswerItem,
  type ConnectionDependencies,
  type ConnectionState,
  type Conversation,
  type ConversationEntry,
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
} from "./connection";

export {
  pairDevice,
  pairingCodeFromHash,
  type PairFetch,
  type PairResponse,
  type PairingResult,
} from "./pairing";

/** Title shown by a Crawdad client, such as in the window title. */
export function appTitle(clientName: string): string {
  return `Crawdad (${clientName})`;
}
