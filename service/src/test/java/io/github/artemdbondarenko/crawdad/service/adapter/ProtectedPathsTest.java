package io.github.artemdbondarenko.crawdad.service.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("ADAPTER-45")
class ProtectedPathsTest {

    private static final Path DATA = Path.of("/home/owner/.local/share/crawdad");

    @Test
    void listsTheFoldersOfBrowsersTheAppAndTheDataUnderHome() {
        List<Path> places = ProtectedPaths.of(Map.of("HOME", "/home/owner"), DATA);

        assertThat(places).contains(
                Path.of("/home/owner/.mozilla/firefox"),
                Path.of("/home/owner/snap/firefox/common/.mozilla/firefox"),
                Path.of("/home/owner/.var/app/org.mozilla.firefox/.mozilla/firefox"),
                Path.of("/home/owner/Desktop/Old Firefox Data"),
                Path.of("/home/owner/.config/google-chrome"),
                Path.of("/home/owner/.config/chromium"),
                Path.of("/home/owner/snap/chromium/common/chromium"),
                Path.of("/home/owner/.config/microsoft-edge"),
                Path.of("/home/owner/.config/BraveSoftware"),
                Path.of("/home/owner/.var/app/com.brave.Browser"),
                Path.of("/home/owner/.config/crawdad-desktop"),
                DATA);
        assertThat(places).allSatisfy(place -> {
            assertThat(place.isAbsolute()).isTrue();
            assertThat(place.toString()).doesNotContain("*");
        });
        assertThat(places).doesNotHaveDuplicates();
    }

    @Test
    void takesTheFoldersOfClientsFromAnAbsoluteXdgConfigHome() {
        List<Path> places = ProtectedPaths.of(Map.of("HOME", "/home/owner", "XDG_CONFIG_HOME", "/cfg"), DATA);

        assertThat(places).contains(Path.of("/cfg/google-chrome"), Path.of("/cfg/crawdad-desktop"))
                .doesNotContain(Path.of("/home/owner/.config/google-chrome"));
    }

    @Test
    void ignoresARelativeXdgConfigHomeAndWorksWithoutHome() {
        assertThat(ProtectedPaths.of(Map.of("HOME", "/home/owner", "XDG_CONFIG_HOME", "cfg"), DATA))
                .contains(Path.of("/home/owner/.config/chromium"));
        assertThat(ProtectedPaths.of(Map.of(), DATA)).containsExactly(DATA);
    }

    @Test
    void doesNotDependOnTheCurrentFolder() {
        assertThat(ProtectedPaths.of(Map.of("HOME", "/home/owner", "PWD", "/work"), DATA))
                .isEqualTo(ProtectedPaths.of(Map.of("HOME", "/home/owner"), DATA))
                .noneMatch(place -> place.startsWith("/work"));
    }
}
