package io.github.artemdbondarenko.crawdad.adapter;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * One item of what an agent reads by itself from the repository ({@code ADAPTER-41}). {@code path} is relative to
 * the working folder; {@code name} is null when the item is the whole file, and holds neither a command nor the
 * value of a variable; {@code link} is null when no symbolic link leads to the file; {@code checked} is false when
 * the fingerprint does not cover the content; {@code text} is only for instructions, null for the rest
 * ({@code ADAPTER-42}, {@code ADAPTER-44}).
 */
public record ConfigurationItem(
        String path, Kind kind, String name, String fingerprint, Link link, boolean checked, String text) {

    /** What an item is, in the order the owner sees: first what can run or allow commands. */
    public enum Kind { HOOK, MCP_SERVER, RULE, ENVIRONMENT, SETTINGS, SKILL, INSTRUCTIONS }

    /** Where a symbolic link on the path of an item leads: inside or outside the repository. */
    public enum Link { INSIDE, OUTSIDE }

    private static final Pattern SHA_256 = Pattern.compile("[0-9a-f]{64}");

    public ConfigurationItem {
        require(path != null && !path.isEmpty(), "An item needs a path");
        require(kind != null, "An item needs a kind");
        require(name == null || !name.isEmpty(), "The name of an item cannot be empty");
        require(fingerprint != null && SHA_256.matcher(fingerprint).matches(),
                "An item needs a fingerprint: a SHA-256 in lower-case hex");
        require(text == null || kind == Kind.INSTRUCTIONS, "Only instructions carry their text");
    }

    /** The SHA-256 of {@code content} in the form an item carries. */
    public static String fingerprintOf(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java platform has SHA-256", e);
        }
    }

    /** Leaves out everything that says what is in the repository: an item may end up in a log. */
    @Override
    public String toString() {
        return "ConfigurationItem[kind=" + kind + ", link=" + link + ", checked=" + checked + "]";
    }

    private static void require(boolean holds, String wrong) {
        if (!holds) {
            throw new IllegalArgumentException(wrong);
        }
    }
}
