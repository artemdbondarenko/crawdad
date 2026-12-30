package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.service.pictures.AgentPictureFile;
import io.github.artemdbondarenko.crawdad.service.session.PictureMarks.Mark;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.AnswerPicture;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.PictureProblem;
import io.github.artemdbondarenko.crawdad.service.session.TimelineStore.Draft;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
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
    /** The id the agent completed the answer with, while it waits for its last pictures ({@code PIC-25}), or null. */
    volatile String completedId;
    /** Its images, for as long as the chat reads their files. */
    AnswerPictures pictures;
    /** Completes when the answer is over for the chat. */
    final CompletableFuture<Void> over = new CompletableFuture<>();

    private final Instant startedAt;
    private final StringBuilder text = new StringBuilder();
    /** Completed text segments and events in the order they first appeared. */
    private final Map<String, TimelineEntry> items = new LinkedHashMap<>();
    /** The number of images up to the end of each completed text segment, in their order. */
    private final List<Integer> segmentEnds = new ArrayList<>();
    private final PictureMarks marks = new PictureMarks();
    private int images;
    /** What became of the images, by their places in the answer. */
    private final NavigableMap<Integer, AnswerPicture> told = new TreeMap<>();
    /** Is told of every image, at once. */
    private Consumer<Mark> onImage = image -> {};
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
        // The same images as the service that was killed has found.
        List<Mark> unread = new ArrayList<>();
        answer.onImage(image -> {
            if (AgentPictureFile.pathOf(image.source()).isPresent() && unread.size() < AnswerPictures.MAX_IMAGES) {
                unread.add(image);
            }
        });
        for (TimelineEntry part : parts) {
            switch (part) {
                case TimelineEntry.Agent agent -> {
                    answer.messageId = agent.messageId();
                    answer.add(agent.text());
                    agent.pictures().forEach(answer::add);
                }
                case TimelineEntry.Tool call -> answer.add(call);
                case TimelineEntry.Approval request -> answer.event("request " + request.requestId(),
                        request.outcome() == null ? request.withOutcome("closed") : request);
                case TimelineEntry.Mode change -> answer.add(change);
                case TimelineEntry.AgentPicture picture -> answer.event("picture " + answer.items.size(), picture);
                case TimelineEntry.User user -> {
                    // No part of an answer, and neither is a note: somebody else wrote it there.
                }
                case TimelineEntry.Note note -> {}
            }
        }
        answer.endText();
        for (Mark image : unread) {
            if (!answer.told.containsKey(image.place())) {
                answer.add(new AnswerPicture(image.place(), image.source(), null, PictureProblem.MISSING, null));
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

    void onImage(Consumer<Mark> listener) {
        onImage = listener;
    }

    void add(String part) {
        text.append(part);
        keep(to -> to.keep(part));
        found(marks.add(part));
    }

    /** What became of an image, with its place in the answer; its text segment may have ended by now. */
    void add(AnswerPicture picture) {
        told.put(picture.place(), picture);
        keep(to -> to.keep(new TimelineEntry.Agent(messageId, "", null, startedAt, List.of(picture))));
    }

    /** No more text comes in this segment; may be called again. */
    void endText() {
        found(marks.endSegment());
    }

    private void found(List<Mark> found) {
        images += found.size();
        found.forEach(onImage);
    }

    /** Only a new event ends a segment. A status update keeps the original position. */
    private void event(String key, TimelineEntry entry) {
        if (!text.isEmpty() && !items.containsKey(key)) {
            items.put("text " + items.size(), new TimelineEntry.Agent(messageId, text.toString(), null, startedAt));
            text.setLength(0);
            endText();
            segmentEnds.add(images);
        }
        items.put(key, entry);
    }

    void add(TimelineEntry.Tool call) {
        event("tool " + call.toolId(), call);
        keep(to -> to.keep(call));
    }

    void add(TimelineEntry.Approval request, OpenRequest details) {
        event("request " + request.requestId(), request);
        open.put(request.requestId(), details);
        keep(to -> to.keep(request));
    }

    void add(TimelineEntry.Mode change) {
        event("mode " + items.size(), change);
        keep(to -> to.keep(change));
    }

    /** A picture the agent has made stands where it came, as a tool call does ({@code PIC-26}). */
    void add(TimelineEntry.AgentPicture picture) {
        event("picture " + items.size(), picture);
        keep(to -> to.keep(picture));
    }

    /** The request is not open any more; nothing happens when it was not. */
    void close(String requestId, String outcome) {
        if (open.remove(requestId) != null) {
            TimelineEntry closed = ((TimelineEntry.Approval) items.get("request " + requestId)).withOutcome(outcome);
            event("request " + requestId, closed);
            keep(to -> to.keep(closed));
        }
    }

    void closeAll(String outcome) {
        List.copyOf(open.keySet()).forEach(requestId -> close(requestId, outcome));
    }

    /** A snapshot leaves the current segment open for further deltas. */
    List<TimelineEntry> entries(TimelineEntry.End end, Instant now) {
        List<TimelineEntry> entries = new ArrayList<>(items.size() + 1);
        Instant at = end == null ? startedAt : now;
        boolean hasText = false;
        int segment = 0;
        int before = 0;
        for (TimelineEntry item : items.values()) {
            if (item instanceof TimelineEntry.Agent ended) {
                int last = segmentEnds.get(segment++);
                entries.add(new TimelineEntry.Agent(messageId, ended.text(), end, at, picturesOf(before, last)));
                before = last;
                hasText = true;
            } else {
                entries.add(item);
            }
        }
        // A turn with only actions still needs an entry carrying its end.
        if (messageId != null && (!hasText || !text.isEmpty())) {
            entries.add(new TimelineEntry.Agent(messageId, text.toString(), end, at,
                    picturesOf(before, Integer.MAX_VALUE)));
        }
        return entries;
    }

    /** The pictures of the segment whose images are those after {@code before} up to {@code last}. */
    private List<AnswerPicture> picturesOf(int before, int last) {
        return told.subMap(before, false, last, true).values().stream()
                .map(picture -> new AnswerPicture(picture.place() - before, picture.source(), picture.picture(),
                        picture.problem(), picture.shown())).toList();
    }
}
