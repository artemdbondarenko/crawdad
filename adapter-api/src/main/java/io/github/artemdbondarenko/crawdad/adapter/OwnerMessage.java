package io.github.artemdbondarenko.crawdad.adapter;

import java.util.List;
import java.util.Objects;

/**
 * A message of the owner: its text and its pictures, in the order the owner put them ({@code ADAPTER-53}). The text may
 * be empty only when there are pictures.
 */
public record OwnerMessage(String text, List<Picture> pictures) {

    public OwnerMessage {
        Objects.requireNonNull(text, "text");
        pictures = List.copyOf(pictures);
        if (text.isEmpty() && pictures.isEmpty()) {
            throw new IllegalArgumentException("A message needs a text or a picture");
        }
    }
}
