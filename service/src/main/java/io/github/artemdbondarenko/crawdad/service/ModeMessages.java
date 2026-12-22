package io.github.artemdbondarenko.crawdad.service;

import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.service.mode.ModePolicy;
import java.util.List;
import java.util.Locale;

/** The modes of the adapter as the clients get them in {@code service.ready} ({@code MSG-3}, {@code SES-31}). */
final class ModeMessages {

    private ModeMessages() {}

    static List<ProtocolMessage.Mode> of(ModePolicy policy) {
        return policy.modes().stream().map(mode -> message(mode, policy)).toList();
    }

    private static ProtocolMessage.Mode message(Mode mode, ModePolicy policy) {
        String unavailable = policy.unavailable(mode).map(ModeMessages::wireName).orElse(null);
        // In the order of the enum, so that every client and every run gets the same list.
        List<String> unasked = mode.unasked() == null ? null
                : mode.unasked().stream().sorted().map(ModeMessages::wireName).toList();
        return new ProtocolMessage.Mode(mode.id(), mode.label(), mode.description(), unasked,
                mode.decides() == null ? null : wireName(mode.decides()),
                mode.boundedBy() == null ? null : wireName(mode.boundedBy()),
                mode.safe(), mode.hidesPaths(), unavailable == null, unavailable);
    }

    private static String wireName(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
