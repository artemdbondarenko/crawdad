package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.service.session.TimelineStore.Draft;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The answer under way in a chat, as far as it has come: what the timeline gets once it ends, and until then the end
 * of its last page ({@code SES-17}). Every step of it also goes to its draft, from which the next start of a service
 * that was killed puts it together again ({@code SES-10}). Not thread-safe: the chat guards it.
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
    /** Null when there is none, or it could not be written. */
    private Draft draft;
    /** A draft that takes no more. */
    private Draft draftLeft;
    private final Consumer<IOException> unwritten;

    /** {@code unwritten} is told, once, when {@code draft} cannot be written; null is an answer without a draft. */
    Answer(ChatClient from, Instant startedAt, Draft draft, Consumer<IOException> unwritten) {
        this.from = from;
        this.startedAt = startedAt;
        this.draft = draft;
        this.unwritten = unwritten;
    }

    /**
     * The entries of an answer that was cut, from the parts of its draft: its open requests are closed, and its text
     * ends {@code interrupted}.
     */
    static List<TimelineEntry> interrupted(List<TimelineEntry> parts, Instant now) {
        Answer answer = new Answer(null, now, null, null);
        for (TimelineEntry part : parts) {
            switch (part) {
                case TimelineEntry.Agent agent -> {
                    answer.messageId = agent.messageId();
                    answer.text.append(agent.text());
                }
                case TimelineEntry.Tool call -> answer.add(call);
                case TimelineEntry.Approval request -> answer.items.put("request " + request.requestId(),
                        request.outcome() == null ? request.withOutcome("closed") : request);
                case TimelineEntry.Mode change -> answer.add(change);
                case TimelineEntry.User user -> {
                    // No part of an answer, and neither is a note: somebody else wrote it there.
                }
                case TimelineEntry.Note note -> {}
            }
        }
        return answer.entries(TimelineEntry.End.INTERRUPTED, now);
    }

    /** One write to the draft. */
    private interface Step {
        void to(Draft draft) throws IOException;
    }

    private void keep(Step step) {
        if (draft == null) {
            return;
        }
        try {
            step.to(draft);
        } catch (IOException e) {
            unwritten.accept(e);
            // What was kept so far is still worth something, but nothing may be missing in the middle.
            draftLeft = draft;
            draft = null;
        }
    }

    /** The answer is in the timeline, so nothing has to be kept for it. */
    void deleteDraft() throws IOException {
        Draft done = draft != null ? draft : draftLeft;
        draft = null;
        draftLeft = null;
        if (done != null) {
            done.delete();
        }
    }

    String messageId() {
        return messageId;
    }

    void started(String id) {
        messageId = id;
        keep(to -> to.keep(new TimelineEntry.Agent(id, "", null, startedAt)));
    }

    void add(String part) {
        text.append(part);
        keep(to -> to.keep(part));
    }

    void add(TimelineEntry.Tool call) {
        items.put("tool " + call.toolId(), call);
        keep(to -> to.keep(call));
    }

    void add(TimelineEntry.Approval request, OpenRequest details) {
        items.put("request " + request.requestId(), request);
        open.put(request.requestId(), details);
        keep(to -> to.keep(request));
    }

    void add(TimelineEntry.Mode change) {
        items.put("mode " + items.size(), change);
        keep(to -> to.keep(change));
    }

    /** The request is not open any more; nothing happens when it was not. */
    void close(String requestId, String outcome) {
        if (open.remove(requestId) != null) {
            TimelineEntry closed = ((TimelineEntry.Approval) items.get("request " + requestId)).withOutcome(outcome);
            items.put("request " + requestId, closed);
            keep(to -> to.keep(closed));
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
