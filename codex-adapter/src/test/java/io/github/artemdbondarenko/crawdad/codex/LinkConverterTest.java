package io.github.artemdbondarenko.crawdad.codex;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Random;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The links of Codex in an agent message; {@code ⏎} stands for a line ending. */
class LinkConverterTest {

    private static String convert(String... parts) {
        LinkConverter converter = new LinkConverter();
        StringBuilder text = new StringBuilder();
        for (String part : parts) {
            text.append(converter.add(part));
        }
        return text.append(converter.end()).toString();
    }

    /** Converts the message whole, cut in two at every place, and one character at a time: the result is the same. */
    private static void assertConverts(String from, String to) {
        String message = from.replace('⏎', '\n');
        String expected = to.replace('⏎', '\n');
        assertThat(convert(message)).isEqualTo(expected);
        for (int cut = 1; cut < message.length(); cut++) {
            assertThat(convert(message.substring(0, cut), message.substring(cut))).as("cut at %d", cut)
                    .isEqualTo(expected);
        }
        assertThat(convert(message.split(""))).isEqualTo(expected);
    }

    @ParameterizedTest
    @Tag("CODEX-16")
    @Tag("ADAPTER-19")
    @Tag("ADAPTER-22")
    @CsvSource(delimiter = '¦', quoteCharacter = '§', ignoreLeadingAndTrailingWhitespace = false, value = {
        // The vectors of specs/codex-adapter.md.
        "[README describes it on line 2](/p/README.md:2)¦README describes it on line 2 (`/p/README.md:2`)",
        "[line 2 of `src/calc.py`](/p/src/calc.py:2)¦line 2 of `src/calc.py` (`/p/src/calc.py:2`)",
        "[/p/a.txt](/p/a.txt)¦/p/a.txt (`/p/a.txt`)",
        "[`/p/a.txt`](/p/a.txt)¦`/p/a.txt` (`/p/a.txt`)",
        "[odd](/p/odd`name].txt)¦odd (``/p/odd`name].txt``)",
        "[a](/p/a\\).txt)¦a (`/p/a).txt`)",
        "[a b](</p/a b.txt>)¦a b (`/p/a b.txt`)",
        "[a](file:///p/a.txt)¦a (`file:///p/a.txt`)",
        "    [a](/p/a.txt)¦    a (`/p/a.txt`)",
        "See [calc](/p/src/calc.py:2) now.¦See calc (`/p/src/calc.py:2`) now.",
        // Where the text around the link ends.
        "a `b` [a](/p) `c`¦a `b` a (`/p`) `c`",
        "a `b⏎⏎[a](/p)¦a `b⏎⏎a (`/p`)",
        "a `b⏎- [a](/p)¦a `b⏎- a (`/p`)",
        "# a `b⏎[a](/p)¦# a `b⏎a (`/p`)",
        "```⏎x⏎```⏎[a](/p)¦```⏎x⏎```⏎a (`/p`)",
        "~~~ x⏎```⏎~~~⏎[a](/p)¦~~~ x⏎```⏎~~~⏎a (`/p`)",
        "> ```⏎> x⏎[a](/p)¦> ```⏎> x⏎a (`/p`)",
        "- ```⏎  x⏎[a](/p)¦- ```⏎  x⏎a (`/p`)",
        "- x⏎-⏎⏎  ~~~⏎~~~⏎[a](/p)¦- x⏎-⏎⏎  ~~~⏎~~~⏎a (`/p`)",
        "> 2. ~~~⏎   > 1. [a](/p)¦> 2. ~~~⏎   > 1. a (`/p`)",
        "\\`b [a](/p)¦\\`b a (`/p`)",
        "```x``` [a](/p)¦```x``` a (`/p`)",
        // Brackets and parentheses.
        "[a [b] c](/p)¦a [b] c (`/p`)",
        "[a [b](/p) c](/q)¦[a b (`/p`) c](/q)",
        "[a](b [c](/p)¦[a](b c (`/p`)",
        "[a](/p(1).txt)¦a (`/p(1).txt`)",
        "[a⏎b](/p)¦a⏎b (`/p`)",
        "[![i](/i.png)](/p)¦![i](/i.png) (`/p`)",
        "\\![a](/p)¦\\!a (`/p`)",
    })
    void convertsALinkToAFile(String from, String to) {
        assertConverts(from, to);
    }

    @ParameterizedTest
    @Tag("CODEX-16")
    @Tag("ADAPTER-20")
    @ValueSource(strings = {
        // The vectors of specs/codex-adapter.md.
        "[docs](https://example.com/)",
        "[x](https://github.com@evil.example/)",
        "[a](/p/a.txt \"title\")",
        "`[a](/p/a.txt)`",
        "```text⏎[a](/p/a.txt)⏎```",
        "Run `foo and [a](/p/a.txt)` now.",
        "Run `foo and [a](/p/a.txt)",
        "![a](/p/a.png)",
        "[a](⏎/p/a.txt)",
        "[a](/p/a",
        // Code.
        "``a ` [a](/p)``",
        "`a⏎[a](/p)`",
        "```⏎[a](/p)",
        "````⏎```⏎[a](/p)⏎````",
        "```⏎⏎[a](/p)⏎⏎```",
        "~~~ [a](/p)⏎[a](/p)⏎~~~",
        "1. x⏎⏎   ```⏎   [a](/p)⏎   ```",
        "- x⏎  - y⏎⏎    ```⏎    [a](/p)⏎    ```",
        "> ```⏎> [a](/p)⏎> ```",
        "> - ```⏎>   [a](/p)⏎>   ```",
        "`a⏎14) [a](/p)`",
        "-⏎⏎  ~~~⏎[a](/p)",
        "`a⏎1. ⏎[a](/p)`",
        "`a⏎- ⏎[a](/p)`",
        // Not links, or links that cannot be written.
        "\\[a](/p)",
        "[a] (/p)",
        "[a](/p q)",
        "[a](</p⏎>)",
        "[a]()",
        "[a](<  >)",
        "[a](/p⏎)",
        "![x [a](/p)](/i.png)",
    })
    void leavesEverythingElse(String message) {
        assertConverts(message, message);
    }

    @Test
    @Tag("ADAPTER-21")
    @Tag("MD-12")
    void writesAStringIntoACodeSpan() {
        assertThat(LinkConverter.codeSpan("/home/owner/a.txt")).isEqualTo("`/home/owner/a.txt`");
        assertThat(LinkConverter.codeSpan("a`b")).isEqualTo("``a`b``");
        assertThat(LinkConverter.codeSpan("a``b")).isEqualTo("```a``b```");
        assertThat(LinkConverter.codeSpan("`a")).isEqualTo("`` `a ``");
        assertThat(LinkConverter.codeSpan(" a")).isEqualTo("`  a `");
        assertThat(LinkConverter.codeSpan("a(b)[c]")).isEqualTo("`a(b)[c]`");
        assertThat(LinkConverter.codeSpan("`".repeat(15))).isNotNull();
        for (String impossible : new String[] {"a\nb", "   ", "", "a\tb", "`".repeat(16)}) {
            assertThat(LinkConverter.codeSpan(impossible)).isNull();
        }
    }

    /** Points 1 and 2 of MD-9, on the vectors of specs/markdown.md; the client decides by points 3 and 4. */
    @Test
    @Tag("CODEX-16")
    @Tag("MD-9")
    void tellsAWebAddressFromAnythingElse() {
        for (String web : new String[] {"https://example.com/a?b=1", "HTTPS://Example.COM/", "http://127.0.0.1:8080/x",
            "https://ex%41mple.com/", "https://gіthub.com/", "https://github.com@evil.example/",
            "https://user:pw@example.com/", "https://"}) {
            assertThat(LinkConverter.isWebAddress(web)).as(web).isTrue();
        }
        for (String other : new String[] {"https:example.com", "https:/\\example.com", "https://\\example.com",
            "https:///x", "//example.com/x", "/home/owner/a.txt", "/home/owner/a.txt:12", "./a.txt",
            "file:///etc/passwd", "javascript:alert(1)", "&#x6A;avascript:alert(1)", "%6Aavascript:alert(1)",
            "mailto:a@example.com", "ftp://example.com/", "data:text/html,hi", "https://example.com/a b"}) {
            assertThat(LinkConverter.isWebAddress(other)).as(other).isFalse();
        }
    }

    @Test
    @Tag("CODEX-16")
    @Tag("ADAPTER-22")
    void holdsBackOnlyALinkThatMayStillClose() {
        LinkConverter converter = new LinkConverter();
        assertThat(converter.add("See `x` and [calc](/p/src/ca")).isEqualTo("See `x` and ");
        assertThat(converter.add("lc.py:2) now")).isEqualTo("calc (`/p/src/calc.py:2`) now");
        assertThat(converter.add(". Run `foo [a](/p")).isEqualTo(". Run `foo [a](/p");
        assertThat(converter.add("\n\n- ")).isEqualTo("\n\n- ");
        assertThat(converter.add("[a]")).isEmpty();
        assertThat(converter.add(" b")).isEqualTo("[a] b");
        assertThat(converter.end()).isEmpty();
    }

    @Test
    @Tag("CODEX-16")
    @Tag("ADAPTER-22")
    void holdsBackNoMoreThanTheLimit() {
        LinkConverter converter = new LinkConverter();
        String text = "See [" + "x".repeat(5000);
        int given = 0;
        for (int i = 0; i < text.length(); i++) {
            given += converter.add(text.substring(i, i + 1)).length();
            assertThat(i + 1 - given).isLessThanOrEqualTo(LinkConverter.MAX_HELD);
        }
        assertThat(convert(text)).isEqualTo(text);
        assertThat(convert(text + "](/p)")).isEqualTo(text + "](/p)");
        assertThat(convert("[a](/" + "p".repeat(5000) + ") [b](/q)"))
                .isEqualTo("[a](/" + "p".repeat(5000) + ") b (`/q`)");
        String longest = "[a](/" + "p".repeat(LinkConverter.MAX_HELD - 6) + ")";
        assertThat(convert(longest)).startsWith("a (`/p");
    }

    /** Whatever the text, how it is cut into parts changes nothing, and without a link nothing changes. */
    @Test
    @Tag("ADAPTER-20")
    @Tag("ADAPTER-22")
    void theCutIntoPartsChangesNothing() {
        String[] pieces = {"[", "]", "(", ")", "](", "[a](/p)", "`", "```", "~~~", "\n", "\n\n", " ", "    ", "- ",
            "1. ", "> ", "# ", "\\", "!", "<", ">", "\"", "a", "/p", "\t", "\r\n"};
        Random random = new Random(96);
        for (int round = 0; round < 20_000; round++) {
            StringBuilder message = new StringBuilder();
            for (int i = random.nextInt(25); i >= 0; i--) {
                message.append(pieces[random.nextInt(pieces.length)]);
            }
            String whole = convert(message.toString());
            assertThat(convert(message.toString().split(""))).as("%s", message).isEqualTo(whole);
            String noLink = message.toString().replace("(", "");
            assertThat(convert(noLink)).isEqualTo(noLink);
        }
    }

    @Test
    void textMadeToBeSlowIsNot() {
        Assertions.assertTimeout(Duration.ofSeconds(20), () -> {
            for (String piece : new String[] {"[", "[a](b", "![", "](", "[](", "`[", "> ", "[a](/p)["}) {
                convert(piece.repeat(262_144 / piece.length()));
            }
        });
    }
}
