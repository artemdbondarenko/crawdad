package io.github.artemdbondarenko.crawdad.service.adapter;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Where clients on the machine of the service keep their device keys: the folders of {@code specs/agent-adapters.md},
 * "Places of device keys" ({@code ADAPTER-45}). They come from the environment of the service only, never from the
 * working folder, and a folder that does not exist is listed too: the agent may not create it either.
 */
public final class ProtectedPaths {

    private ProtectedPaths() {}

    /** The places for the environment of this process and its data directory. */
    public static List<Path> forThisMachine(Path dataDirectory) {
        return of(System.getenv(), dataDirectory);
    }

    /**
     * The places for {@code environment}; {@code dataDirectory} is the data directory of the service ({@code FILE-1}).
     * Without an absolute {@code HOME} only the places that come from {@code XDG_CONFIG_HOME} and the data directory
     * are listed.
     */
    static List<Path> of(Map<String, String> environment, Path dataDirectory) {
        Path home = absolute(environment.get("HOME"));
        Path config = absolute(environment.get("XDG_CONFIG_HOME"));
        if (config == null && home != null) {
            config = home.resolve(".config");
        }
        List<Path> places = new ArrayList<>();
        if (home != null) {
            places.add(home.resolve(".mozilla/firefox"));
            places.add(home.resolve("snap/firefox/common/.mozilla/firefox"));
            places.add(home.resolve(".var/app/org.mozilla.firefox/.mozilla/firefox"));
            places.add(home.resolve("Desktop/Old Firefox Data"));
        }
        if (config != null) {
            for (String browser : List.of("google-chrome", "google-chrome-beta", "google-chrome-unstable", "chromium",
                    "microsoft-edge", "microsoft-edge-beta", "BraveSoftware", "crawdad-desktop")) {
                places.add(config.resolve(browser));
            }
        }
        if (home != null) {
            places.add(home.resolve("snap/chromium/common/chromium"));
            for (String app : List.of("com.google.Chrome", "org.chromium.Chromium", "com.microsoft.Edge",
                    "com.brave.Browser")) {
                places.add(home.resolve(".var/app").resolve(app));
            }
        }
        places.add(dataDirectory.toAbsolutePath().normalize());
        return List.copyOf(places);
    }

    private static Path absolute(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        Path path = Path.of(value);
        return path.isAbsolute() ? path.normalize() : null;
    }
}
