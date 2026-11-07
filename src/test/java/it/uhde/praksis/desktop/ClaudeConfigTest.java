// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class ClaudeConfigTest {
  private static Path dir() throws IOException {
    return Files.createTempDirectory("cc");
  }

  @Test
  void theTabIsOnlyThereWhenThereIsAFileAndAnIdentityOwnFileComesFirst() throws IOException {
    Path d = dir();
    assertThat(ClaudeConfig.find(d, null)).isEmpty();
    assertThat(ClaudeConfig.find(d, "private")).isEmpty();
    Files.writeString(d.resolve("claude.toml"), "x");
    assertThat(ClaudeConfig.find(d, null)).contains(d.resolve("claude.toml"));
    assertThat(ClaudeConfig.find(d, "private")).contains(d.resolve("claude.toml"));
    Files.writeString(d.resolve("claude-private.toml"), "x");
    assertThat(ClaudeConfig.find(d, "private")).contains(d.resolve("claude-private.toml"));
    assertThat(ClaudeConfig.find(d, "work")).contains(d.resolve("claude.toml"));
    assertThat(ClaudeConfig.find(d, null)).contains(d.resolve("claude.toml"));
  }

  @Test
  void theEngineIsNamedInTheFile() throws IOException {
    Path d = dir();
    Path file = d.resolve("claude.toml");
    Files.writeString(file, "default = \"l\"\nengine = \"/opt/engine.jar\"   # the jar\n[mcp]\n");
    assertThat(ClaudeConfig.engineJar(file, Path.of("/home/me")))
        .contains(Path.of("/opt/engine.jar"));
    Files.writeString(file, "engine = \"~/engines/e.jar\"\n");
    assertThat(ClaudeConfig.engineJar(file, Path.of("/home/me")))
        .contains(Path.of("/home/me/engines/e.jar"));
  }

  @Test
  void withoutANameTheNewestInstalledEngineIsFound() throws IOException {
    Path home = dir();
    Path file = home.resolve("claude.toml");
    Files.writeString(file, "default = \"l\"\n");
    assertThat(ClaudeConfig.engineJar(file, home)).isEmpty();
    for (String v : new String[] {"0.1.0", "0.2.0-SNAPSHOT"}) {
      Path a = home.resolve(".m2/repository/it/uhde/praksis-shell-engine/" + v);
      Files.createDirectories(a);
      Files.writeString(a.resolve("praksis-shell-engine-" + v + ".jar"), "x");
    }
    // a version directory without a jar is not an engine
    Files.createDirectories(home.resolve(".m2/repository/it/uhde/praksis-shell-engine/9.9.9"));
    assertThat(ClaudeConfig.engineJar(file, home))
        .contains(
            home.resolve(
                ".m2/repository/it/uhde/praksis-shell-engine/0.2.0-SNAPSHOT/praksis-shell-engine-0.2.0-SNAPSHOT.jar"));
  }
}
