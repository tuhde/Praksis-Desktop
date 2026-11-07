// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Where the tab for the conversation with a model is configured. The tab is there only if there is
 * a file: {@code claude-NAME.toml} for the identity NAME, else {@code claude.toml}, in the
 * configuration directory of the program (the one of {@code identities.toml}). The file has the
 * format of {@code shell.toml} of the Claude Shell (the model, the MCP server, the limits), and one
 * more line that only this program reads: {@code engine = "/path/praksis-shell-engine.jar"}.
 * Without it the program looks for the installed artifact in the local Maven repository.
 */
public final class ClaudeConfig {
  private static final Pattern ENGINE =
      Pattern.compile("^\\s*engine\\s*=\\s*\"([^\"]+)\"\\s*(#.*)?$", Pattern.MULTILINE);

  private ClaudeConfig() {}

  /** The file for this identity (or for no identity), if there is one. */
  public static Optional<Path> find(Path configDirectory, String identity) {
    if (identity != null) {
      Path own = configDirectory.resolve("claude-" + identity + ".toml");
      if (Files.isRegularFile(own)) {
        return Optional.of(own);
      }
    }
    Path shared = configDirectory.resolve("claude.toml");
    return Files.isRegularFile(shared) ? Optional.of(shared) : Optional.empty();
  }

  /**
   * The jar of the engine: the {@code engine} line of the file, else the newest installed {@code
   * praksis-shell-engine} in the local Maven repository of the person.
   */
  public static Optional<Path> engineJar(Path file, Path userHome) throws IOException {
    Matcher m = ENGINE.matcher(Files.readString(file));
    if (m.find()) {
      String text = m.group(1);
      Path jar = text.startsWith("~/") ? userHome.resolve(text.substring(2)) : Path.of(text);
      return Optional.of(jar);
    }
    Path artifacts = userHome.resolve(".m2/repository/it/uhde/praksis-shell-engine");
    if (!Files.isDirectory(artifacts)) {
      return Optional.empty();
    }
    try (Stream<Path> versions = Files.list(artifacts)) {
      return versions
          .filter(Files::isDirectory)
          .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed())
          .map(v -> v.resolve("praksis-shell-engine-" + v.getFileName() + ".jar"))
          .filter(Files::isRegularFile)
          .findFirst();
    }
  }
}
