package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalOption;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionHistoryPage;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/** The entries of a timeline as the messages of the protocol, and what it takes to fit them in a frame. */
final class TimelineMessages {

    /** The largest frame a client accepts ({@code MSG-1}). */
    static final int MAX_FRAME_BYTES = 64 * 1024;

    /** Ends {@code details} that were cut to fit a frame ({@code MSG-16}). */
    static final String CUT_NOTICE = "\n[The rest of the details was cut.]";

    /** As long as a cursor of the store gets. */
    private static final String LONGEST_CURSOR = "999999999:999999999";

    private TimelineMessages() {}

    static SessionHistoryPage page(String sessionId, TimelineStore.TimelinePage page) {
        return new SessionHistoryPage(sessionId, page.entries().stream().map(TimelineMessages::message).toList(),
                page.before());
    }

    /** How many bytes the array of the entries of a page may take. */
    static int pageBytes(String sessionId) {
        // The brackets of the empty array are part of both.
        return MAX_FRAME_BYTES - size(new SessionHistoryPage(sessionId, List.of(), LONGEST_CURSOR)) + 2;
    }

    /** The request with its details cut, if need be, so that it fits a page of the timeline alone. */
    static TimelineEntry.Approval fitting(String sessionId, TimelineEntry.Approval request) {
        return request.withDetails(fitting(request.details(), details -> new SessionHistoryPage(sessionId,
                List.of(message(request.withDetails(details))), LONGEST_CURSOR)));
    }

    /** {@code details}, or as much of them as fits the frame of {@code message} together with the notice. */
    static String fitting(String details, Function<String, ProtocolMessage> message) {
        if (size(message.apply(details)) <= MAX_FRAME_BYTES) {
            return details;
        }
        // The longest prefix, in code points.
        int low = 0;
        int high = details.codePointCount(0, details.length());
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (size(message.apply(cut(details, middle))) <= MAX_FRAME_BYTES) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return cut(details, low);
    }

    private static String cut(String details, int codePoints) {
        return details.substring(0, details.offsetByCodePoints(0, codePoints)) + CUT_NOTICE;
    }

    static int size(ProtocolMessage message) {
        return ProtocolCodec.write(message).getBytes(StandardCharsets.UTF_8).length;
    }

    static String wireName(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static ProtocolMessage.Picture picture(TimelineEntry.Picture picture) {
        return picture == null ? null
                : new ProtocolMessage.Picture(picture.id(), picture.type(), picture.width(), picture.height());
    }

    private static String problem(TimelineEntry.PictureProblem problem) {
        return problem == null ? null : wireName(problem);
    }

    /** What became of a picture the agent has made; it has no place in the text. */
    static ProtocolMessage.AgentPicture message(String sessionId, TimelineEntry.AgentPicture made) {
        return new ProtocolMessage.AgentPicture(sessionId, made.messageId(), null, null, picture(made.picture()),
                problem(made.problem()), null);
    }

    /** What became of an image of an answer; the place is the one in the whole answer. */
    static ProtocolMessage.AgentPicture message(String sessionId, String messageId,
            TimelineEntry.AnswerPicture image) {
        return new ProtocolMessage.AgentPicture(sessionId, messageId, image.place(), image.source(),
                picture(image.picture()), problem(image.problem()), image.shown());
    }

    private static ProtocolMessage.TimelineEntry message(TimelineEntry entry) {
        return switch (entry) {
            case TimelineEntry.User user -> new ProtocolMessage.TimelineEntry.User(user.text(), user.at().toString(),
                    user.pictures().isEmpty() ? null : user.pictures().stream().map(TimelineMessages::picture).toList(),
                    user.unseen() ? true : null);
            case TimelineEntry.Agent agent -> new ProtocolMessage.TimelineEntry.Agent(agent.messageId(), agent.text(),
                    agent.end() == null ? null : wireName(agent.end()), agent.at().toString(),
                    agent.pictures().isEmpty() ? null : agent.pictures().stream().map(image ->
                            new ProtocolMessage.AnswerPicture(image.place(), image.source(), picture(image.picture()),
                                    problem(image.problem()), image.shown())).toList());
            case TimelineEntry.AgentPicture made -> new ProtocolMessage.TimelineEntry.AgentPicture(made.messageId(),
                    picture(made.picture()), problem(made.problem()));
            case TimelineEntry.Tool tool -> new ProtocolMessage.TimelineEntry.Tool(tool.messageId(), tool.toolId(),
                    tool.kind(), tool.title(), tool.status());
            case TimelineEntry.Approval request -> new ProtocolMessage.TimelineEntry.Approval(request.messageId(),
                    request.requestId(), request.toolId(), request.kind(), request.title(), request.details(),
                    request.options().stream().map(option -> new ApprovalOption(option.id(), option.label(),
                            option.kind(), option.modeId())).toList(), request.outcome());
            case TimelineEntry.Note note ->
                    new ProtocolMessage.TimelineEntry.Note(wireName(note.note()), note.at().toString());
            case TimelineEntry.Mode mode -> new ProtocolMessage.TimelineEntry.Mode(mode.modeId(), wireName(mode.by()),
                    mode.device(), mode.at().toString());
        };
    }
}
