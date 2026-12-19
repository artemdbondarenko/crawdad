package io.github.artemdbondarenko.crawdad.service.session;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The answer under way in a chat, as far as it has come: what the timeline gets once it ends, and until then the end
 * of its last page ({@code SES-17}). Not thread-safe: the chat guards it.
 */
final class Answer {

    /** An open request: its kind, the kinds of its options by id, and the modes of those that change the mode. */
    record OpenRequest(String kind, Map<String, String> optionKinds, Map<String, String> optionModes) {}

    /** The connection the text came from; the answer stops when its device is revoked ({@code SES-14}). */
    final ChatClient from;
    /** Requests still open, by id. */
    final Map<String, OpenRequest> open = new HashMap<>();
    /** The tool calls a request was about; a decline of any other was made without asking. */
    final Set<String> askedToolIds = new HashSet<>();
    /** The modes the owner let the agent go on in, by request ({@code SES-33}). */
    final Map<String, String> agreedModes = new HashMap<>();
    /** The mode was reset meanwhile, so the answer must not go on ({@code SES-35}). */
    boolean resetMeanwhile;

    private final Instant startedAt;
    private final StringBuilder text = new StringBuilder();
    /** Tool calls, requests and changes of the mode in the order the clients were shown them first. */
    private final Map<String, TimelineEntry> items = new LinkedHashMap<>();
    /** Null until the agent has started. */
    private String messageId;

    Answer(ChatClient from, Instant startedAt) {
        this.from = from;
        this.startedAt = startedAt;
    }

    String messageId() {
        return messageId;
    }

    void started(String id) {
        messageId = id;
    }

    void add(String part) {
        text.append(part);
    }

    void add(TimelineEntry.Tool call) {
        items.put("tool " + call.toolId(), call);
    }

    void add(TimelineEntry.Approval request, OpenRequest details) {
        items.put("request " + request.requestId(), request);
        open.put(request.requestId(), details);
    }

    void add(TimelineEntry.Mode change) {
        items.put("mode " + items.size(), change);
    }

    /** The request is not open any more; nothing happens when it was not. */
    void close(String requestId, String outcome) {
        if (open.remove(requestId) != null) {
            items.computeIfPresent("request " + requestId,
                    (key, entry) -> ((TimelineEntry.Approval) entry).withOutcome(outcome));
        }
    }

    void closeAll(String outcome) {
        List.copyOf(open.keySet()).forEach(requestId -> close(requestId, outcome));
    }

    /** The entries of the answer, its text last; with {@code end} null, as far as it has come. */
    List<TimelineEntry> entries(TimelineEntry.End end, Instant now) {
        List<TimelineEntry> entries = new ArrayList<>(items.values());
        if (messageId != null) {
            entries.add(new TimelineEntry.Agent(messageId, text.toString(), end, end == null ? startedAt : now));
        }
        return entries;
    }
}
