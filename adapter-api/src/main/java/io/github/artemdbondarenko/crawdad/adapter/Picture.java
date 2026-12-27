package io.github.artemdbondarenko.crawdad.adapter;

import java.util.Arrays;
import java.util.Objects;

/**
 * A picture of the owner ({@code ADAPTER-53}): {@code type} is {@code image/png}, {@code image/jpeg} or
 * {@code image/webp}, told by the service from the content. The content is written to no disk and no log
 * ({@code ADAPTER-54}), so {@link #toString()} leaves it out.
 */
public record Picture(String type, byte[] content) {

    public Picture {
        if (type == null || type.isEmpty()) {
            throw new IllegalArgumentException("A picture needs a type");
        }
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("A picture needs content");
        }
        content = content.clone();
    }

    /** A copy: call it once and keep the result, since a picture may take megabytes. */
    @Override
    public byte[] content() {
        return content.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Picture picture && type.equals(picture.type)
                && Arrays.equals(content, picture.content);
    }

    @Override
    public int hashCode() {
        return Objects.hash(type, Arrays.hashCode(content));
    }

    @Override
    public String toString() {
        return "Picture[type=" + type + ", " + content.length + " bytes]";
    }
}
