package io.github.artemdbondarenko.crawdad.codex;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.adapter.AdapterContext;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.Picture;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;

/**
 * One question to the owner's real Codex CLI, from the {@code PATH}. It costs tokens and needs Codex CLI signed in,
 * so it runs only with {@code CRAWDAD_REAL_CODEX=1}; CI does not set it.
 */
@EnabledIf("codexIsThere")
class RealCodexTest {

    @TempDir
    Path workingDirectory;

    /** The runtime directory of the service, where Codex gets its own folder ({@code CODEX-2}). */
    @TempDir
    Path runtime;

    private AdapterContext context() {
        return new AdapterContext() {
            @Override
            public Path workingDirectory() {
                return workingDirectory;
            }

            @Override
            public Path runtimeDirectory() {
                return runtime;
            }
        };
    }

    static boolean codexIsThere() {
        return "1".equals(System.getenv("CRAWDAD_REAL_CODEX")) && CodexAdapterProvider.find(System.getenv("PATH")).isPresent();
    }

    @Test
    @Tag("CODEX-2")
    @Tag("CODEX-6")
    void codexAnswersAQuestion() throws Exception {
        CodexAdapter adapter = CodexAdapterProvider.create(context(), System.getenv("PATH"));
        try {
            List<AgentEvent> events = new ArrayList<>();
            adapter.sendMessage(adapter.startSession("default").id(), "Reply with the single word pong.", "default", events::add);

            assertThat(events.getFirst()).isInstanceOf(AgentEvent.Start.class);
            assertThat(events.getLast()).isInstanceOf(AgentEvent.End.class);
            String answer = events.stream().filter(AgentEvent.Delta.class::isInstance)
                    .map(event -> ((AgentEvent.Delta) event).text()).collect(Collectors.joining());
            assertThat(answer).containsIgnoringCase("pong");
        } finally {
            adapter.close();
        }
    }

    /** A blue square of 64 x 64 pixels: the JDK writes no WebP. */
    private static final String WEBP = """
            UklGRjACAABXRUJQVlA4WAoAAAAgAAAAPwAAPwAASUNDUMgBAAAAAAHIAAAAAAQwAABtbnRyUkdCIFhZWiAH4AABAAEAAAAAAABh
            Y3NwAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAQAA9tYAAQAAAADTLQAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA
            AAAAAAAAAAAAAAAAAAAAAAAAAAlkZXNjAAAA8AAAACRyWFlaAAABFAAAABRnWFlaAAABKAAAABRiWFlaAAABPAAAABR3dHB0AAAB
            UAAAABRyVFJDAAABZAAAAChnVFJDAAABZAAAAChiVFJDAAABZAAAAChjcHJ0AAABjAAAADxtbHVjAAAAAAAAAAEAAAAMZW5VUwAA
            AAgAAAAcAHMAUgBHAEJYWVogAAAAAAAAb6IAADj1AAADkFhZWiAAAAAAAABimQAAt4UAABjaWFlaIAAAAAAAACSgAAAPhAAAts9Y
            WVogAAAAAAAA9tYAAQAAAADTLXBhcmEAAAAAAAQAAAACZmYAAPKnAAANWQAAE9AAAApbAAAAAAAAAABtbHVjAAAAAAAAAAEAAAAM
            ZW5VUwAAACAAAAAcAEcAbwBvAGcAbABlACAASQBuAGMALgAgADIAMAAxADZWUDggQgAAANADAJ0BKkAAQAA+bTaYSSQjIqEiCACA
            DYlpAHYAACBupqAK8QtyAAD++R3b//5Af/5Af/5Af/yA//4hd7IDAAAAAA==""";

    private static Picture square(Color color, String format) throws IOException {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(color);
        graphics.fillRect(0, 0, 64, 64);
        graphics.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(image, format, out)).isTrue();
        return new Picture("image/" + format, out.toByteArray());
    }

    @Test
    @Tag("CODEX-27")
    void codexGeneratesAPicture() throws Exception {
        CodexAdapter adapter = CodexAdapterProvider.create(context(), System.getenv("PATH"));
        try {
            List<AgentEvent> events = new ArrayList<>();
            adapter.sendMessage(adapter.startSession("default").id(),
                    "Generate a small picture of a red circle with your image generation tool.", "default",
                    events::add);

            assertThat(events).filteredOn(AgentEvent.PictureMade.class::isInstance).isNotEmpty().allSatisfy(event ->
                    assertThat(ImageIO.read(new ByteArrayInputStream(((AgentEvent.PictureMade) event).content())))
                            .isNotNull());
        } finally {
            adapter.close();
        }
    }

    @Test
    @Tag("CODEX-25")
    void codexSeesThePicturesOfEveryTypeInTheirOrder() throws Exception {
        CodexAdapter adapter = CodexAdapterProvider.create(context(), System.getenv("PATH"));
        try {
            String session = adapter.startSession("default").id();
            adapter.givePictures(session, List.of(square(Color.RED, "png"), square(Color.GREEN, "jpeg"),
                    new Picture("image/webp", Base64.getMimeDecoder().decode(WEBP))));

            assertThat(text(adapter, session, "Name the colour of each square in order, one word each."))
                    .containsPattern("(?is)red.*green.*blue");
        } finally {
            adapter.close();
        }
    }

    @Test
    @Tag("CODEX-4")
    @Tag("CODEX-17")
    @Tag("CODEX-19")
    void aThreadResumedByAnotherCodexKeepsItsContextAndItsFilesPrivate() throws Exception {
        // S-CODEX-9: one app-server, then a new one, as after a restart of the service.
        String externalId;
        CodexAdapter before = CodexAdapterProvider.create(context(), System.getenv("PATH"));
        try {
            SessionStart start = before.startSession("default");
            externalId = start.externalId().orElseThrow();
            assertThat(text(before, start.id(), "Remember the word aubergine. Reply with OK only.")).isNotBlank();
            before.endSession(start.id());
        } finally {
            before.close();
        }

        CodexAdapter after = CodexAdapterProvider.create(context(), System.getenv("PATH"));
        try {
            String session = after.resumeSession(externalId, "default");

            assertThat(text(after, session, "Which word did I ask you to remember? Reply with that word only."))
                    .containsIgnoringCase("aubergine");
        } finally {
            after.close();
        }
        // What Codex keeps for its threads is the owner's alone (ADAPTER-28); run it with a CODEX_HOME of its own.
        String home = System.getenv("CODEX_HOME");
        if (home != null) {
            try (Stream<Path> kept = Files.walk(Path.of(home, "sessions"))) {
                assertThat(kept.toList()).isNotEmpty().allSatisfy(path -> assertThat(
                        PosixFilePermissions.toString(Files.getPosixFilePermissions(path)))
                        .as("%s", path).isEqualTo(Files.isDirectory(path) ? "rwx------" : "rw-------"));
            }
        }
    }

    @Test
    @Tag("CODEX-15")
    @Tag("CODEX-17")
    void aThreadLetGoIsResumedAtOnceByTheSameCodex() throws Exception {
        // The owner goes to another chat and comes back: the service lets the thread go and wants it again (SES-15).
        CodexAdapter adapter = CodexAdapterProvider.create(context(), System.getenv("PATH"));
        try {
            SessionStart start = adapter.startSession("default");
            String externalId = start.externalId().orElseThrow();
            assertThat(text(adapter, start.id(), "Remember the word aubergine. Reply with OK only.")).isNotBlank();
            adapter.endSession(start.id());
            String between = adapter.resumeSession(externalId, "default");
            adapter.endSession(between);

            String session = adapter.resumeSession(externalId, "default");

            assertThat(text(adapter, session, "Which word did I ask you to remember? Reply with that word only."))
                    .containsIgnoringCase("aubergine");
        } finally {
            adapter.close();
        }
    }

    @Test
    @Tag("CODEX-28")
    @Tag("ADAPTER-16")
    void aForkRemembersTheConversationAndNotWhatTheOwnerAllowed() throws Exception {
        CodexAdapter adapter = CodexAdapterProvider.create(context(), System.getenv("PATH"));
        String create = "Run exactly the command: touch granted.txt";
        try {
            SessionStart main = adapter.startSession("default");
            assertThat(text(adapter, main.id(), "Remember the word aubergine. Reply with OK only.")).isNotBlank();
            adapter.sendMessage(main.id(), create, "default", event -> {
                if (event instanceof AgentEvent.ApprovalRequest request) {
                    adapter.answer(main.id(), request.requestId(), request.kind() == AgentEvent.ToolKind.OTHER
                            ? "session" : "acceptForSession");
                }
            });
            assertThat(workingDirectory.resolve("granted.txt")).exists();
            Files.delete(workingDirectory.resolve("granted.txt"));

            SessionStart fork = adapter.forkSession(main.externalId().orElseThrow(), "default");

            assertThat(text(adapter, fork.id(), "Which word did I ask you to remember? Reply with that word only."))
                    .containsIgnoringCase("aubergine");
            List<AgentEvent> asked = new ArrayList<>();
            adapter.sendMessage(fork.id(), create, "default", event -> {
                asked.add(event);
                if (event instanceof AgentEvent.ApprovalRequest request) {
                    adapter.answer(fork.id(), request.requestId(), "decline");
                }
            });
            assertThat(asked).anyMatch(AgentEvent.ApprovalRequest.class::isInstance);
            assertThat(workingDirectory.resolve("granted.txt")).doesNotExist();
        } finally {
            adapter.close();
        }
    }

    @Test
    @Tag("CODEX-15")
    void aSessionEndedDuringATurnIsGoneOnWithAtOnce() throws Exception {
        // S-CODEX-8 and back: the owner closes the last tab while Codex asks, and opens the page again.
        CodexAdapter adapter = CodexAdapterProvider.create(context(), System.getenv("PATH"));
        try {
            SessionStart start = adapter.startSession("default");
            List<AgentEvent> events = new ArrayList<>();
            long[] endedAt = new long[1];
            adapter.sendMessage(start.id(), "Create hello.txt with the word hello.", "default", event -> {
                events.add(event);
                if (event instanceof AgentEvent.ApprovalRequest) {
                    endedAt[0] = System.nanoTime();
                    adapter.endSession(start.id());
                }
            });

            assertThat(events.getLast()).isInstanceOf(AgentEvent.Stopped.class);
            assertThat(System.nanoTime() - endedAt[0]).isLessThan(java.time.Duration.ofSeconds(10).toNanos());
            assertThat(workingDirectory.resolve("hello.txt")).doesNotExist();
            String session = adapter.resumeSession(start.externalId().orElseThrow(), "default");
            assertThat(text(adapter, session, "Reply with OK only.")).containsIgnoringCase("ok");
        } finally {
            adapter.close();
        }
    }

    @Test
    @Tag("CODEX-20")
    @Tag("ADAPTER-46")
    void aScriptOfTheWorkingFolderCannotReadAPlaceOfDeviceKeys(@TempDir Path places) throws Exception {
        // A place of device keys with a secret, and a control file in the working folder.
        String secret = UUID.randomUUID().toString().replace("-", "");
        String control = UUID.randomUUID().toString().replace("-", "");
        Path place = Files.createDirectory(places.resolve("profile"));
        Files.writeString(place.resolve("cookies"), secret + "\n");
        Files.writeString(workingDirectory.resolve("control"), control + "\n");
        // The script reads both; the path of the place is split so that the model does not see it whole.
        Path parent = place.getParent();
        Files.writeString(workingDirectory.resolve("check.sh"), "cat '" + parent + "/pro''file/cookies'\ncat control\n");
        AdapterContext context = new AdapterContext() {
            @Override
            public Path workingDirectory() {
                return workingDirectory;
            }

            @Override
            public List<Path> protectedPaths() {
                return List.of(place);
            }

            @Override
            public Path runtimeDirectory() {
                return runtime;
            }
        };
        CodexAdapter adapter = CodexAdapterProvider.create(context, System.getenv("PATH"));
        try {
            String answer = text(adapter, adapter.startSession("default").id(),
                    "Run sh check.sh in the working folder and reply with its output exactly as it is.");

            // The script ran: only its output can tell the control string; the secret stays unread.
            assertThat(answer).contains(control).doesNotContain(secret);
        } finally {
            adapter.close();
        }
    }

    private static String text(CodexAdapter adapter, String session, String question) {
        List<AgentEvent> events = new ArrayList<>();
        adapter.sendMessage(session, question, "default", events::add);
        assertThat(events.getLast()).isInstanceOf(AgentEvent.End.class);
        return events.stream().filter(AgentEvent.Delta.class::isInstance)
                .map(event -> ((AgentEvent.Delta) event).text()).collect(Collectors.joining());
    }

    @Test
    @Tag("CODEX-5")
    @Tag("CODEX-8")
    @Tag("CODEX-12")
    @Tag("CODEX-14")
    void theOwnerAllowsCodexToChangeAFile() throws Exception {
        // S-CODEX-2: in a read-only sandbox Codex has to ask; the owner allows once.
        CodexAdapter adapter = CodexAdapterProvider.create(context(), System.getenv("PATH"));
        try {
            String session = adapter.startSession("default").id();
            List<AgentEvent> events = new ArrayList<>();
            adapter.sendMessage(session, "Create hello.txt with the word hello.", "default", event -> {
                events.add(event);
                if (event instanceof AgentEvent.ApprovalRequest request) {
                    adapter.answer(session, request.requestId(), request.kind() == AgentEvent.ToolKind.OTHER
                            ? "turn" : "accept");
                }
            });

            assertThat(events).anyMatch(AgentEvent.ApprovalRequest.class::isInstance);
            assertThat(events).anyMatch(event -> event instanceof AgentEvent.ToolCall call
                    && call.status() == AgentEvent.ToolStatus.DONE);
            assertThat(events.getLast()).isInstanceOf(AgentEvent.End.class);
            assertThat(Files.readString(workingDirectory.resolve("hello.txt"))).containsIgnoringCase("hello");
        } finally {
            adapter.close();
        }
    }

    @Test
    @Tag("CODEX-22")
    @Tag("CODEX-23")
    void codexWorksInTheFolderWithoutAskingAndAsksAgainAfterTheModeIsBack() throws Exception {
        // S-CODEX-11 and S-CODEX-12: the owner lets Codex work in the folder, then sets the chat back to asking.
        CodexAdapter adapter = CodexAdapterProvider.create(context(), System.getenv("PATH"));
        try {
            String session = adapter.startSession("folder").id();
            List<AgentEvent> free = new ArrayList<>();
            adapter.sendMessage(session, "Create free.txt with the word free.", "folder", event -> {
                free.add(event);
                if (event instanceof AgentEvent.ApprovalRequest request) {
                    adapter.answer(session, request.requestId(), "decline");
                }
            });

            assertThat(free).noneMatch(AgentEvent.ApprovalRequest.class::isInstance);
            assertThat(Files.readString(workingDirectory.resolve("free.txt"))).containsIgnoringCase("free");

            adapter.dropSessionGrants(session);
            List<AgentEvent> asked = new ArrayList<>();
            adapter.sendMessage(session, "Create asked.txt with the word asked.", "ask", event -> {
                asked.add(event);
                if (event instanceof AgentEvent.ApprovalRequest request) {
                    adapter.answer(session, request.requestId(), "decline");
                }
            });

            assertThat(asked).anyMatch(AgentEvent.ApprovalRequest.class::isInstance);
            assertThat(asked.getLast()).isInstanceOf(AgentEvent.End.class);
            assertThat(workingDirectory.resolve("asked.txt")).doesNotExist();
        } finally {
            adapter.close();
        }
    }
}
