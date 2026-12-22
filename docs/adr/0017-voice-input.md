# ADR-0017: Voice input recognized by a local model in the service

- **Status:** Accepted
- **Date:** 2026-12-22
- **Supersedes:** decision 7 of [ADR-0002](0002-service-and-thin-clients.md)
- **Amends:** [ADR-0005](0005-license-policy.md) (weights of models)

## Context

Decision 7 of ADR-0002 left dictation to the input methods of the system. In practice that gives the owner no
button, no sign that the microphone is on and no clear error, and the quality for Russian speech with
English development terms depends on what happens to be installed
([#208](https://github.com/artemdbondarenko/crawdad/issues/208)).

The sound of a voice is sensitive, and the text goes to an agent that acts on it. So who recognizes the speech,
where the sound goes and how a wrong word is noticed matter as much as the quality. A threat review of the scheme
preceded this decision; its measures are decisions 3 to 7.

A prototype outside of Crawdad ran the chosen model on the owner's recordings and on synthesized speech.

## Decision

1. **The service recognizes, the client records.** The client sends a finished recording and gets its text. One
   implementation serves the browser, the desktop app and a later phone client. Thin clients were a reason for this,
   not a condition.

2. **The model is GigaAM-v4, run by sherpa-onnx.** Russian and English, on the processor, without a graphics card. Both
   are behind an interface "sound in, text out", so another model or engine can replace them without a change to the
   client or the protocol.

3. **The recognizer is a child process of the service.** It is started from the service's own jar and calls the C
   interface of the engine through Java's foreign function interface. A crash of native code ends that process, not
   the chats. It listens on nothing, and it forbids a dump of its memory before it gets the first sound.

4. **The owner installs it with a command.** The engine and the model are not part of the build. `crawdad speech
   install` downloads them and checks them against sums written in Crawdad's code; a new version comes with a pull
   request. Nothing is downloaded otherwise.

5. **Sound stays in memory** and is forgotten with the answer. Neither sound nor text is logged.

6. **The microphone belongs to a press of the owner and is always visible.** The desktop app allows it to the page only
   right after a press, and only sound. While it is on, the title of the window, the chat in the list and the message
   field show it. It goes off when the page can no longer use what it hears.

7. **The owner checks the text.** It is inserted, highlighted and never sent by itself. Nothing more is asked, also not in a
   mode where the agent works without asking.

## Consequences

- The service gets its first requests with a large body and its first native code. The native code never runs inside the
  service itself.
- The machine of the service needs about 250 MB of disk, and about 560 MB of memory while the recognizer is loaded. It is
  unloaded when it is idle.
- Voice input works only where the engine is offered: Linux on x86-64 for now.
- Crawdad passes settings to the engine in the memory layout of one version of the engine. An update of the engine
  means checking that layout, otherwise the engine reads the settings wrongly.
- Names and terms are still often misspelled. A vocabulary of the owner's terms is a possible next step.
- Text that appears while the owner speaks would need another protocol.

## Alternatives considered

- **A model in the client**, in WebAssembly. Not chosen: it needs a weaker content security policy, every device loads the
  model for itself, and the desktop app would load it again at every start.
- **A cloud service.** Not chosen: the voice would leave the owner's machines, and it costs money.
- **The input method of the system**, as before. Not chosen: no button, no sign and no errors in Crawdad.
- **The speech recognition of the browser.** Not chosen: it does not work in Electron, and Chrome sends the sound to a
  server by default.
- **The Java library of the engine.** Not chosen: it is not in Maven Central, and it unpacks native code into `/tmp`, where a
  sandboxed agent may be allowed to write.
- **Python, as in the prototype.** Not chosen: a second runtime on the owner's machine.
- **The programs that come with the engine.** Not chosen: they need the sound in a file or listen on a port of their own.
- **transcribe.cpp as the engine.** Not chosen: a young project without an interface for Java; it was not tried.

## Sources

Checked on 2026-12-22:

- [GigaAM-v4](https://huggingface.co/ai-sage/GigaAM-v4), MIT.
- [sherpa-onnx 2.0.4](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4), Apache-2.0; it contains
  [onnxruntime](https://github.com/microsoft/onnxruntime), MIT.
- [electron#46143](https://github.com/electron/electron/issues/46143): speech recognition of the browser in Electron.
- [Media Capture and Streams](https://www.w3.org/TR/mediacapture-streams/): `getUserMedia` needs no press.
