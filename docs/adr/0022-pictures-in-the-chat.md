# ADR-0022: A picture is a file of the service, and a message names it

- **Status:** Accepted; decision 4 refined by [ADR-0025](0025-pictures-are-given-not-asked-about.md), decisions 2
  and 3 by [ADR-0026](0026-pictures-of-the-agent.md)
- **Date:** 2026-12-28

## Context

[Issue #305](https://github.com/artemdbondarenko/crawdad/issues/305): the owner shows the agent a screenshot in the
chat. So far a message of the owner is one string all the way from the page to the adapter.

Facts that shape the answer:

- A frame of the conversation is at most 64 KiB (`MSG-1`), and a page of a timeline fits one frame. A screenshot
  takes megabytes.
- The same connection carries **Stop** and the answers to requests for approval, which must not wait.
- The page may show pictures only from its own address: its policy blocks `blob:` and `data:`. Drawing on a canvas
  works. Checked in Firefox 162, Chrome 158, Chromium 158 and Brave 159.
- Agents differ, and within one agent it may depend on the model whether a picture is accepted.
- The data directory is among the places an adapter hides from its agent
  ([ADR-0019](0019-agent-cannot-read-device-keys.md)), so an agent cannot be sent to a file there.
- A paired device can send anything, not only what our client sends.

## Decision

1. **A picture travels apart from the conversation.** The client sends each picture with an HTTP request of its own,
   then the message with their ids. Clients fetch a picture from an address of the service. The policy of the page
   does not change.
2. **The service keeps pictures as files next to the timelines,** as they came, for as long as the chat exists. The
   timeline holds only what names and describes them. When the space runs out, a new picture is refused; an old
   one is never deleted to make room.
3. **A picture belongs to one message for good.** Its id is taken once, only the device that sent it can put it
   into a message, and one that no message names is deleted soon.
4. **A picture can be sent to every agent.** Before each turn the service asks the adapter whether the agent accepts
   pictures now. When it does not, the agent gets a line that says so in place of the pictures, and the owner sees
   that the agent has not seen them. The default answer is "no", so an adapter that knows nothing of pictures needs
   no change.
5. **An adapter gets the content of a picture, not a path,** and writes it to no disk. A copy outside the data
   directory could be read by the agent of another chat and would outlive its own.
6. **The service does not decode pictures.** It reads the type and the size in pixels from the start of the file. The
   client makes large pictures smaller, since it has to decode them anyway.

## Consequences

- Sending takes two steps, so there are pictures without a message. They need a limit and a term of their own.
- The file goes out as it is: the place and time a photo was taken, and anything else hidden in it, reach the agent
  and the provider of its model. A picture that was made smaller loses them.
- Text inside a picture of somebody else can speak to the agent in the name of the owner. The client shows before
  sending exactly what goes out; more cannot be promised.
- Until an adapter accepts pictures, its chats say under every picture that the agent has not seen it.
- `sendMessage` gets a variant that takes the message of the owner as a type of its own. Settings of a turn, such as
  a model, are not part of the message and stay a separate parameter.

## Alternatives considered

- **Pictures inside the WebSocket,** in large or in many frames. One channel and no pictures without a message, but
  **Stop** and approvals would wait behind a picture, and showing it would need HTTP all the same.
- **The whole message in one HTTP request.** It arrives whole or not at all, but the same message would have two
  ways to be sent, and their order would have to be agreed between two channels.
- **A path for agents that do not accept pictures,** so that they open the file with their own tools. It needs a
  folder open to the agent, and the service could not tell the owner whether the agent has seen the picture.
- **Removing hidden data from every file.** It needs code of our own for three formats in the service. Not chosen by
  the owner; the specification says that the file goes out as it is.
