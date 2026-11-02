// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IdentitiesTest {
  @TempDir Path dir;

  @Test
  void aNameIsEnoughAndGetsTheConventionalHomeAndAColour() throws IOException {
    var list =
        Identities.parse(
            List.of(
                "format_version = 1",
                "# my roles",
                "[[identity]]",
                "name = \"private\"",
                "",
                "[[identity]]",
                "name = \"work\"   # the company",
                "home = \"/data/work-home\"",
                "colour = \"#112233\""),
            "t");
    assertThat(list).hasSize(2);
    assertThat(list.get(0).name()).isEqualTo("private");
    assertThat(list.get(0).home())
        .isEqualTo(Path.of(System.getProperty("user.home"), ".praksis-private").normalize());
    assertThat(list.get(0).colour()).matches("#[0-9a-f]{6}");
    assertThat(list.get(0).socket().getFileName().toString()).isEqualTo("praksis.sock");
    assertThat(list.get(1).home()).isEqualTo(Path.of("/data/work-home"));
    assertThat(list.get(1).colour()).isEqualTo("#112233");
    // the two default colours differ, so that two identities are not mistaken for each other
    assertThat(
            Identities.parse(
                    List.of("[[identity]]", "name = \"a\"", "[[identity]]", "name = \"b\""), "t")
                .stream()
                .map(Identities.Identity::colour)
                .distinct())
        .hasSize(2);
  }

  @Test
  void everyProblemIsReported() {
    assertThatThrownBy(
            () ->
                Identities.parse(
                    List.of(
                        "[[identity]]",
                        "name = \"Bad Name\"",
                        "[[identity]]",
                        "name = \"a\"",
                        "colour = \"red\"",
                        "[[identity]]",
                        "name = \"b\"",
                        "bogus = \"x\"",
                        "[[identity]]",
                        "name = \"b\"",
                        "home = nope"),
                    "t"))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("needs a 'name'")
        .hasMessageContaining("must be like #2e7d32")
        .hasMessageContaining("unknown key 'bogus'")
        .hasMessageContaining("listed twice")
        .hasMessageContaining("must be in quotes");
  }

  @Test
  void noFileMeansNoIdentities() throws IOException {
    assertThat(Identities.load(dir.resolve("none.toml"))).isEmpty();
    Files.writeString(dir.resolve("i.toml"), "format_version = 1\n[[identity]]\nname = \"x\"\n");
    assertThat(Identities.load(dir.resolve("i.toml")))
        .extracting(Identities.Identity::name)
        .containsExactly("x");
  }
}
