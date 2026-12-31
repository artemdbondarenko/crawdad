package io.github.artemdbondarenko.crawdad.service.changes;

import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangedLine;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesEntry;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesFilePage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesPage;
import io.github.artemdbondarenko.crawdad.service.changes.ChangedFile.Change;
import io.github.artemdbondarenko.crawdad.service.changes.ChangedFile.Executable;
import io.github.artemdbondarenko.crawdad.service.changes.RecentChanges.Recent;
import io.github.artemdbondarenko.crawdad.service.changes.Revisions.Revision;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.StandardCharsets;
import java.nio.CharBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.Pattern;

/** What was found out about the working folder, as the messages have it ({@code specs/changes.md}, "Messages"). */
final class ChangesMessages {

    /** What the entries of a page may take of a frame of 64 KiB; the rest is for the fields around them. */
    private static final int ROOM = 63 * 1024;
    private static final int EMPTY = length(new ChangesPage("r", List.of(), null));
    private static final Pattern NUMBER = Pattern.compile("0|[1-9][0-9]{0,8}");

    private ChangesMessages() {}

    static ChangesChanged changed(Revision revision) {
        CountResult result = revision.result();
        return new ChangesChanged(revision.name(), name(result.state()), result.fileCount(), result.untracked(),
                result.hiddenFiles(), result.hiddenFolders(), result.closedFolders(), result.nestedCount(),
                result.recent().size());
    }

    /** The page that starts at {@code cursor}; none when no page does. */
    static Optional<ProtocolMessage> page(Revision revision, String cursor) {
        CountResult result = revision.result();
        int files = result.files().size();
        int nested = files + result.nested().size();
        int count = nested + Math.min(result.recent().size(), Count.MAX_LISTED);
        int start = cursor == null ? 0 : number(cursor).orElse(-1);
        if (start < 0 || start >= count && start > 0) {
            return Optional.empty();
        }
        List<ChangesEntry> page = new ArrayList<>();
        int left = ROOM;
        int next = start;
        for (; next < count; next++) {
            ChangesEntry entry = next < files ? file(result.files().get(next), next)
                    : next < nested ? nested(result.nested().get(next - files))
                    : recent(result.recent().get(next - nested));
            left -= size(entry);
            if (left < 0 && !page.isEmpty()) {
                break;
            }
            page.add(entry);
        }
        return Optional.of(new ChangesPage(revision.name(), page, next < count ? String.valueOf(next) : null));
    }

    /** The page of lines with the number {@code cursor}; none when there is no such page. */
    static Optional<ProtocolMessage> lines(String revision, String file, List<List<FileLine>> pages, String cursor) {
        int number = cursor == null ? 0 : number(cursor).orElse(-1);
        if (number < 0 || number >= pages.size()) {
            return Optional.empty();
        }
        List<ChangedLine> lines = pages.get(number).stream()
                .map(line -> new ChangedLine(name(line.change()), line.text(), line.more() ? true : null)).toList();
        return Optional.of(new ChangesFilePage(revision, file, lines,
                number + 1 < pages.size() ? String.valueOf(number + 1) : null));
    }

    /** The number a client got as a name or a cursor. */
    static OptionalInt number(String text) {
        return NUMBER.matcher(text).matches() ? OptionalInt.of(Integer.parseInt(text)) : OptionalInt.empty();
    }

    /** What {@code entry} adds to a page, with its comma. */
    private static int size(ChangesEntry entry) {
        return length(new ChangesPage("r", List.of(entry), null)) - EMPTY + 1;
    }

    private static int length(ChangesPage page) {
        return ProtocolCodec.write(page).getBytes(StandardCharsets.UTF_8).length;
    }

    private static ChangesEntry file(ChangedFile file, int id) {
        boolean escaped = !isText(file.path()) || file.oldPath() != null && !isText(file.oldPath());
        return new ChangesEntry.File(path(file.path(), escaped), escaped ? true : null, String.valueOf(id),
                name(file.change()), file.untracked() ? true : null,
                file.oldPath() == null ? null : path(file.oldPath(), escaped), name(file.content()),
                file.change() == Change.DELETED ? null : file.size(),
                file.executable() == Executable.SAME ? null : name(file.executable()), file.lossy() ? true : null);
    }

    private static ChangesEntry nested(String path) {
        boolean escaped = !isText(path);
        return new ChangesEntry.Nested(path(path, escaped), escaped ? true : null);
    }

    private static ChangesEntry recent(Recent recent) {
        String path = recent.path();
        boolean escaped = path != null && !isText(path);
        return new ChangesEntry.Recent(path == null ? null : path(path, escaped), escaped ? true : null,
                name(recent.what()), recent.changedAt().toString());
    }

    private static String name(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static boolean isText(String raw) {
        try {
            StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(RawText.bytes(raw)));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    /** The text of {@code raw}; escaped, a byte that is not UTF-8 is {@code \x} and two digits. */
    private static String path(String raw, boolean escaped) {
        byte[] bytes = RawText.bytes(raw);
        if (!escaped) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        ByteBuffer in = ByteBuffer.wrap(bytes);
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder();
        StringBuilder path = new StringBuilder();
        while (true) {
            CharBuffer out = CharBuffer.allocate(bytes.length);
            CoderResult result = decoder.reset().decode(in, out, true);
            path.append(out.flip().toString().replace("\\", "\\\\"));
            if (!result.isError()) {
                return path.toString();
            }
            for (int i = 0; i < result.length(); i++) {
                path.append(String.format("\\x%02x", in.get() & 0xff));
            }
        }
    }
}
