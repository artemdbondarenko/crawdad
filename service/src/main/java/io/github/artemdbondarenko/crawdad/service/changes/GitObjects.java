package io.github.artemdbondarenko.crawdad.service.changes;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Asks one running git for the objects of the last commit, one after another. */
final class GitObjects implements AutoCloseable {

    static final String[] COMMAND = {"cat-file", "--batch-command"};

    private static final int MAX_LINE = 256;

    private final GitProcess.Talk git;
    private final DataInputStream answers;
    private final Deadline deadline;

    GitObjects(GitProcess.Talk git, Deadline deadline) {
        this.git = git;
        this.answers = new DataInputStream(new BufferedInputStream(git.output()));
        this.deadline = deadline;
    }

    /** The size of a content; -1 when the repository does not have it, as in a partial clone. */
    long size(String object) throws IOException {
        String[] answer = ask("info", object).split(" ");
        if (answer.length == 2 && answer[1].equals("missing")) {
            return -1;
        }
        if (answer.length != 3 || !answer[1].equals("blob")) {
            throw new IOException("Not a content");
        }
        return Long.parseLong(answer[2]);
    }

    /** The content of an object whose {@code size} is known. */
    byte[] content(String object, int size) throws IOException {
        if (!ask("contents", object).equals(object + " blob " + size)) {
            throw new IOException("Not the content that was asked for");
        }
        try {
            byte[] content = answers.readNBytes(size);
            if (content.length != size || answers.readByte() != '\n') {
                throw new EOFException("The content is cut");
            }
            return content;
        } catch (IOException e) {
            throw late(e);
        }
    }

    private String ask(String command, String object) throws IOException {
        try {
            git.input().write((command + " " + object + "\n").getBytes(StandardCharsets.US_ASCII));
            git.input().flush();
            StringBuilder line = new StringBuilder();
            for (int next = answers.read(); next != '\n'; next = answers.read()) {
                if (next < 0 || line.length() == MAX_LINE) {
                    throw new EOFException("No answer of git");
                }
                line.append((char) next);
            }
            return line.toString();
        } catch (IOException e) {
            throw late(e);
        }
    }

    /** A git that was ended with the count fails like any other; the time is the reason to tell. */
    private IOException late(IOException e) throws IOException {
        deadline.check();
        return e;
    }

    @Override
    public void close() {
        git.close();
    }
}
