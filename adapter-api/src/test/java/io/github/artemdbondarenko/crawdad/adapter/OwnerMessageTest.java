package io.github.artemdbondarenko.crawdad.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class OwnerMessageTest {

    private static final Picture PICTURE = new Picture("image/png", new byte[] {1, 2, 3});

    @Test
    @Tag("ADAPTER-53")
    void aMessageMayHavePicturesAndNoText() {
        assertThat(new OwnerMessage("", List.of(PICTURE)).pictures()).containsExactly(PICTURE);
    }

    @Test
    @Tag("ADAPTER-53")
    void aMessageWithNeitherTextNorPicturesIsRefused() {
        assertThatThrownBy(() -> new OwnerMessage("", List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("ADAPTER-53")
    void thePicturesOfAMessageDoNotChangeWithTheListTheyCameIn() {
        List<Picture> list = new ArrayList<>(List.of(PICTURE));
        OwnerMessage message = new OwnerMessage("look", list);

        list.clear();

        assertThat(message.pictures()).containsExactly(PICTURE);
    }

    @Test
    @Tag("ADAPTER-53")
    void theContentOfAPictureCannotBeChangedFromOutside() {
        byte[] content = {1, 2, 3};
        Picture picture = new Picture("image/png", content);

        content[0] = 9;
        picture.content()[1] = 9;

        assertThat(picture.type()).isEqualTo("image/png");
        assertThat(picture.content()).containsExactly(1, 2, 3);
    }

    @Test
    void picturesAreEqualByTypeAndContent() {
        assertThat(new Picture("image/png", new byte[] {1, 2, 3})).isEqualTo(PICTURE).hasSameHashCodeAs(PICTURE);
        assertThat(new Picture("image/webp", new byte[] {1, 2, 3})).isNotEqualTo(PICTURE);
        assertThat(new Picture("image/png", new byte[] {1, 2, 4})).isNotEqualTo(PICTURE)
                .doesNotHaveSameHashCodeAs(PICTURE);
    }

    @Test
    @Tag("ADAPTER-54")
    void theWordsForAPictureInALogDoNotHoldItsContent() {
        assertThat(PICTURE).hasToString("Picture[type=image/png, 3 bytes]");
    }

    @Test
    void aPictureNeedsATypeAndContent() {
        assertThatThrownBy(() -> new Picture("", new byte[] {1})).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Picture("image/png", new byte[0])).isInstanceOf(IllegalArgumentException.class);
    }
}
