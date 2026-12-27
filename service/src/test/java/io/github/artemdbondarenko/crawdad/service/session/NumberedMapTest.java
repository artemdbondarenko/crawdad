package io.github.artemdbondarenko.crawdad.service.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.service.session.NumberedMap.Numbered;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class NumberedMapTest {

    private final NumberedMap<String> map = new NumberedMap<>();

    @BeforeEach
    void fill() {
        for (String id : new String[] {"a", "b", "c", "d"}) {
            map.add(id, "chat " + id);
        }
    }

    @Test
    @Tag("SES-19")
    void theNextPageBeginsWhereItWouldHaveWhenAChatBeforeItIsRemoved() {
        int nextPage = map.from(0).get(2).number();

        map.remove("a");

        assertThat(map.from(nextPage)).extracting(Numbered::value).containsExactly("chat c", "chat d");
    }

    @Test
    @Tag("SES-19")
    void theNextPageBeginsWithTheOneAfterWhenItsFirstChatIsRemoved() {
        int nextPage = map.from(0).get(2).number();

        map.remove("c");

        assertThat(map.from(nextPage)).extracting(Numbered::value).containsExactly("chat d");
    }

    @Test
    void aNumberIsNeverGivenTwice() {
        map.remove("d");
        map.add("e", "chat e");

        assertThat(map.from(3)).containsExactly(new Numbered<>(4, "chat e"));
        assertThat(map.next()).isEqualTo(5);
    }

    @Test
    void aRemovedValueIsGoneAndTheOthersKeepTheirOrder() {
        map.remove("b");
        map.remove("b");

        assertThat(map.get("b")).isNull();
        assertThat(map.get("c")).isEqualTo("chat c");
        assertThat(map.values()).containsExactly("chat a", "chat c", "chat d");
        assertThat(map.ids()).containsExactlyInAnyOrder("a", "c", "d");
    }

    @Test
    void anIdIsAddedOnce() {
        assertThatThrownBy(() -> map.add("a", "another")).isInstanceOf(IllegalArgumentException.class);
        assertThat(map.values()).hasSize(4);
    }
}
