# Pictures in the chat

The owner pastes a picture, such as a screenshot, into the message field and sends it with a text or alone. The
service keeps it with the chat and gives it to an agent that accepts pictures; any other agent is told that there was
one, and the owner sees that the agent has not seen it.

Area of this file: `PIC`.

What an adapter does with pictures is in [Agent adapters](agent-adapters.md), `ADAPTER-52`–`ADAPTER-54`. Why it works
this way is in [ADR-0022](../docs/adr/0022-pictures-in-the-chat.md).

## What this protects against

- **A picture read by anyone but a paired device.** `Host`, `Origin` and the device key are checked for every request
  (`PIC-10`), an address cannot be guessed (`PIC-9`), and the browser keeps no copy (`PIC-15`).
- **A file that only pretends to be a picture.** The service tells the type from the content and answers with that
  type (`PIC-11`, `PIC-15`).
- **A small file that unpacks into a huge picture.** The client checks the size in pixels before it decodes
  (`PIC-3`), and the service refuses what is too large for the other clients (`PIC-11`).
- **A picture of the history replaced later.** An id is taken once, and only the device that sent a picture can put
  it into a message, one time (`PIC-12`, `PIC-13`).
- **A device that fills the disk.** Pictures have limits, those without a message a smaller one and a short term
  (`PIC-14`, `PIC-18`). Revoking a device deletes them.
- **An agent that reads the pictures of another chat.** They are in the data directory, which adapters hide from
  their agents where they can ([`ADAPTER-46`](agent-adapters.md)), and an adapter writes no copy (`ADAPTER-54`).

Not protected against:

- **Text inside a picture.** The author of a picture can write in it, faint or tiny, and the agent may take that for a
  request of the owner. Before sending, the owner can look at exactly what goes out (`PIC-4`).
- **What a file holds besides the picture.** A picture within the limits goes out as it is, with the place and time
  a photo was taken and anything else in the file. An animation is not refused, and the agent may look at another
  frame than the owner.
- **The provider of the model.** An agent that accepts pictures sends them there, with whatever is on the screenshot.
- **Whoever holds a paired device.** They see the pictures of every chat, as they see its texts
  ([Chats](sessions.md)).

## Scenarios

### S-PIC-1. A screenshot with a text

Covers: `PIC-1`, `PIC-2`, `PIC-4`–`PIC-6`, `PIC-9`, `PIC-13`, `PIC-15`, `PIC-19`, `FAKE-13`.

1. A client is connected to the fake agent and shows a chat. The owner types `The button moved` and pastes a
   screenshot. Its thumbnail appears above the field.
2. The owner opens the thumbnail, sees the whole screenshot, closes it and presses **Send**.
3. The text with the picture under it appears in the chat. The agent answers with the text and the type and size of
   the picture.
4. The owner opens the chat on another paired device. The picture is there and opens at full size.

```
client  → PUT /pictures/8f1c…e2                       (the file)
service → 204
client  → {"type":"user.message","session_id":"3f2b9c1e","text":"The button moved","mode_id":"ask","pictures":["8f1c…e2"]}
service → {"type":"agent.message.start","session_id":"3f2b9c1e","message_id":"m1"}
```

### S-PIC-2. An agent that does not accept pictures

Covers: `PIC-7`, `PIC-20`, `ADAPTER-52`.

1. The adapter of the chat does not accept pictures. The owner sends `The button moved` with two pictures.
2. Under the pictures the chat says **The agent has not seen these pictures**.
3. The agent gets the text, an empty line and
   `[The owner attached 2 pictures to this message. You cannot see them.]`. The chat shows only what the owner typed.
4. After a restart of the service with an adapter that accepts pictures, the chat still says so under these two.

### S-PIC-3. No space for pictures

Covers: `PIC-8`, `PIC-11`, `PIC-18`.

1. All pictures together have reached their limit. The owner sends a text with a picture.
2. The service refuses the picture. The client says that there is no space for pictures and that deleting chats
   frees it. No message is sent; the text and the picture are still in the field.
3. The owner deletes a chat with many pictures and presses **Send** again. The message is sent.

### S-PIC-4. A new chat with a picture alone

Covers: `PIC-6`, `PIC-13`, `PIC-16`, `SES-6`.

1. In an empty chat the owner pastes a picture and presses **Send** without a text.
2. The new chat is called **Picture** in the list, on a client in Russian **Картинка**.
3. The owner renames it, and it has that name on every client.

### S-PIC-5. Large and foreign files

Covers: `PIC-2`, `PIC-3`, `PIC-5`.

1. The owner pastes a screenshot of 7680 × 4320 pixels. Its thumbnail says that the picture was made smaller, and to
   which size: 3840 × 2160.
2. The owner pastes a GIF. The client says that it takes PNG, JPEG and WebP; the text and the first picture stay.
3. The owner pastes a PNG whose header says 60000 × 60000 pixels. The client says that it is too large and does not
   decode it.

### S-PIC-6. A device tries to change the history

Covers: `PIC-10`, `PIC-12`–`PIC-14`.

1. A paired device sends another file with the id of a picture it has sent but not yet put into a message. The
   service answers `409`, and the first file stays.
2. It names a picture of another device in a `user.message`. The service answers with `error` and the code
   `picture_gone`; no turn starts.
3. The device sends a picture without a message and is revoked. The picture is deleted.

## Requirements

### The message field

- **PIC-1.** The client MUST take pictures pasted into the message field, while the field takes a text. When the
  clipboard holds a text as well, the client MUST paste the text and take no picture. A message holds at most the
  number of pictures of `PIC-18`; the client MUST say when it did not take one for that.
- **PIC-2.** The client MUST take PNG, JPEG and WebP, told by their content. For anything else it MUST say which
  formats it takes. What is in the field MUST stay.
- **PIC-3.** Before it decodes a picture, the client MUST read its size in pixels from the start of the file, and
  MUST refuse one above the limit for decoding (`PIC-18`) or whose size it cannot read, and say so.
- **PIC-4.** The pictures of a message that is not sent yet MUST be shown as a row of thumbnails above the field. Each
  one MUST have a button that takes it out and MUST open to the whole picture, exactly as it will be sent. This MUST
  work with the mouse, touch and the keyboard, and Esc closes the whole picture.
- **PIC-5.** A picture above the limit of the side or of the bytes (`PIC-18`) MUST be made smaller by the client, with
  its proportions kept, and its thumbnail MUST say so, with the new size. Any other picture MUST be sent as the
  bytes that were pasted. The client MUST check a picture it made smaller against what it was made from, and MUST
  refuse it and say so when the browser gave back something else.
- **PIC-6.** **Send** MUST send the pictures one after another (`PIC-9`), then the message with their ids in the order
  shown. A message MAY hold pictures and no text. While the pictures are being sent, the client MUST say so, and the
  field takes nothing. **New chat** and choosing another chat leave the field without pictures, as
  [`UI-18`](conversation.md) says for the text; the client MUST then send neither the rest of them nor the message.
- **PIC-7.** The client MUST show the pictures of a message in the entry of the owner, under the text, in their order.
  Each one MUST open to its full size with the mouse, touch and the keyboard. The place of a picture MUST have its
  size before it is loaded, so that the conversation does not move (`UI-38`). A picture that cannot be loaded MUST be
  shown as such. For an entry with `unseen`, the client MUST say under the pictures that the agent has not seen them.
  Where the client shows a text of the owner elsewhere and there is none, it says **Picture**.
- **PIC-8.** When a picture cannot be sent, the client MUST NOT send the message. When a message with pictures is
  answered with `session.busy` or with an `error` other than `agent_failed`, or is not in the timeline once the client
  is connected again ([`UI-5`](conversation.md)), its text and its pictures MUST be in the field again. In each case
  the client MUST say why, and the next **Send** sends every picture anew, with a new id.

### Requests with pictures

- **PIC-9.** Each address of the service MUST accept these requests from a paired device:

  | Request | What it does | Answer |
  |---|---|---|
  | `PUT /pictures/<id>` | sends a picture for a message | `204`, or an error of `PIC-11` |
  | `GET /pictures/<session_id>/<id>` | the picture of a chat | `200` with the file, or `404` |

  The `<id>` is made by the client for each picture: 32 characters of `0-9a-f`, chosen at random. Every answer MUST
  carry the headers of [`HTTP-3`](conversation.md) and `Cache-Control: no-store`.
- **PIC-10.** The service MUST check in this order, before it reads any of the body: `Host` and `Origin`, for `PUT` as
  [`PAIR-7`](pairing.md) says and for `GET` as [`HTTP-5`](conversation.md) says; the device key
  ([`KEY-2`](pairing.md)); the id; the length; the limits of `PIC-18`, for which it MUST set the space aside until the
  request ends. It MUST check the key again before it keeps the picture.
- **PIC-11.** The service MUST tell the type and the size in pixels from the content, and MUST NOT decode the
  picture. A `PUT` that is refused or fails MUST be answered so:

  | Status | Body | When |
  |---|---|---|
  | `403` | `{"error":"forbidden"}` | `Origin` or `Host` does not match |
  | `401` | `{"error":"not_paired"}` | there is no valid key, or it was revoked meanwhile |
  | `405` | — | another method |
  | `411`, `400` | `{"error":"invalid"}` | no length; the id, or the content is not a PNG, JPEG or WebP whose size can be read |
  | `413` | `{"error":"too_large"}` | above the limit of the bytes or of the side |
  | `409` | `{"error":"exists"}` | the service holds a picture without a message with this id |
  | `429` | `{"error":"busy"}` | the limit of pictures without a message |
  | `507` | `{"error":"full"}` | the limit of all pictures, or the disk is full |
  | `500` | `{"error":"failed"}` | the picture could not be kept for another reason |

- **PIC-12.** The service MUST NOT replace or change a picture it holds.
- **PIC-13.** `pictures` of a `user.message` names pictures without a message that the same device has sent. When one
  of them is not there, belongs to another device or is named twice, the service MUST answer with `error` and the code
  `picture_gone`, create no chat and start no turn. When the turn starts, the service MUST first put the pictures into
  the chat, then write the entry of the owner ([`SES-16`](sessions.md)), and only then pass the message on. When the
  entry cannot be written, the pictures MUST NOT stay in the chat.
- **PIC-14.** A picture without a message MUST be deleted when its term (`PIC-18`) is over, unless a `user.message`
  that names it has arrived and waits for its turn; when its device is revoked; and at the start of the service.
- **PIC-15.** `GET` MUST answer with the type the service told from the content and with
  `Cross-Origin-Resource-Policy: same-origin`. It MUST find only pictures of chats a client may see
  ([`SES-3`](sessions.md)); for a picture without a message it answers `404`.

### Keeping and limits

- **PIC-16.** The service MUST keep the pictures of a chat in its data directory ([`FILE-3`](owner-commands.md)) as
  the bytes it was sent, until the chat is deleted ([`SES-43`](sessions.md)). It MUST NOT delete one to make room.
  At
  start it MUST delete the pictures of chats that are not in the registry.
- **PIC-17.** The log MUST NOT hold a picture, its id or its address ([`LOG-10`](service-log.md)).
- **PIC-18.** These limits hold:

  | Limit | Value | Past the limit |
  |---|---|---|
  | the longer side of a picture that is sent | 3840 pixels | the client makes it smaller; the service refuses it |
  | the bytes of a picture that is sent | 7000000 | the client makes it smaller; the service refuses it |
  | a picture before it is made smaller | 50000000 pixels | the client refuses it without decoding |
  | pictures in a message | 10 | the client takes no more; the service refuses the message (`MSG-8`) |
  | pictures without a message | 10 of one device, each for 10 minutes | the service refuses a new one; deletes the old one |
  | all pictures together, with those without a message | 2 GiB | the service refuses a new one |

### Pictures and the agent

- **PIC-19.** Before a turn with pictures, the service MUST ask the adapter whether the agent accepts pictures in this
  session ([`ADAPTER-52`](agent-adapters.md)). When it does, the service MUST pass the text and the pictures, in
  their order, with the type it told from the content. It MUST NOT pass a file name, an id or a path.
- **PIC-20.** When the agent does not accept pictures, the service MUST pass the text, an empty line and
  `[The owner attached N pictures to this message. You cannot see them.]`, or
  `[The owner attached a picture to this message. You cannot see it.]` for one; without a text, only that line. It
  MUST mark the entry of the owner as `unseen` and send `user.pictures.unseen` to the connections that have the chat
  open. The timeline and the clients
  MUST show only what the owner typed. The mark MUST NOT change later.

## Messages

The exact format of each message is the JSON Schema
[`protocol/schema/crawdad-protocol.schema.json`](../protocol/schema/crawdad-protocol.schema.json).

| `type` | Direction | Fields besides `type` | Meaning |
|---|---|---|---|
| `"user.message"` | client → service | as in [Conversation](conversation.md#messages), and `pictures` (may be absent): 1 to 10 ids | a message with pictures; `text` may be empty only when there are pictures |
| `"user.pictures.unseen"` | service → client | `session_id` | the agent does not get the pictures of the last message of the owner in the chat |

An entry `user` of the [timeline](sessions.md#timeline-entries) with pictures holds `pictures`, a list of these, and
`unseen`, which is `true` or absent:

| Field | Value |
|---|---|
| `id` | the id of the picture |
| `type` | `image/png`, `image/jpeg` or `image/webp` |
| `width`, `height` | its size in pixels as it is shown, with the rotation a JPEG asks for |

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
| `PIC-1`–`PIC-8` | The client ignores a pasted picture and shows none. | #305 |
| `PIC-13`, `PIC-14`, `PIC-19`, `PIC-20` | Every message that names a picture is answered with `picture_gone`, so a picture never gets into a chat and is deleted when its term is over. | #305 |
| `PIC-16` | Deleting a chat does not delete its pictures; there are none yet. | #305 |
