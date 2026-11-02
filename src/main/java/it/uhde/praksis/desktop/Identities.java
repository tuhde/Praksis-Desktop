// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The identities that this program shows: one daemon per role of the person (private, work, ...),
 * each with its own home and socket. The list is the Desktop's own configuration, {@code
 * identities.toml} in {@code $XDG_CONFIG_HOME/praksis-desktop} (else {@code
 * ~/.config/praksis-desktop}); the program connects directly to every daemon and none relays for
 * another.
 *
 * <pre>
 * format_version = 1
 *
 * [[identity]]
 * name   = "private"
 * home   = "~/.praksis-private"     # optional: this is the default for a name
 * colour = "#2e7d32"                # optional: a colour per identity, so that none is mistaken
 * </pre>
 */
public final class Identities {
  private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]{0,15}");
  private static final Pattern COLOUR = Pattern.compile("#[0-9a-fA-F]{6}");
  private static final List<String> PALETTE =
      List.of("#2e7d32", "#1565c0", "#ad1457", "#e65100", "#6a1b9a", "#00838f");

  private Identities() {}

  /**
   * One identity.
   *
   * @param name its name, which the daemon reports as its identity
   * @param home its home directory; the socket is {@code <home>/praksis.sock}
   * @param colour its colour as {@code #rrggbb}
   */
  public record Identity(String name, Path home, String colour) {
    /** The socket of its daemon. */
    public Path socket() {
      return Home.socket(home);
    }
  }

  /** Where the list is. */
  public static Path file() {
    String xdg = System.getenv("XDG_CONFIG_HOME");
    Path base =
        xdg != null && !xdg.isBlank()
            ? Path.of(xdg)
            : Path.of(System.getProperty("user.home"), ".config");
    return base.resolve("praksis-desktop").resolve("identities.toml");
  }

  /** The identities in a file; none if the file does not exist. */
  public static List<Identity> load(Path file) throws IOException {
    if (!Files.exists(file)) {
      return List.of();
    }
    return parse(Files.readAllLines(file), file.toString());
  }

  /** Parses the text of the file; every problem is reported at once. */
  static List<Identity> parse(List<String> lines, String where) throws IOException {
    List<java.util.Map<String, String>> tables = new ArrayList<>();
    List<String> problems = new ArrayList<>();
    java.util.Map<String, String> current = null;
    int n = 0;
    for (String raw : lines) {
      n++;
      String line = stripComment(raw).strip();
      if (line.isEmpty()) {
        continue;
      }
      if (line.equals("[[identity]]")) {
        current = new java.util.LinkedHashMap<>();
        tables.add(current);
        continue;
      }
      int eq = line.indexOf('=');
      if (eq < 1 || line.startsWith("[")) {
        problems.add(where + ":" + n + ": cannot read '" + line + "'");
        continue;
      }
      String key = line.substring(0, eq).strip();
      String value = line.substring(eq + 1).strip();
      boolean quoted = value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"");
      if (current == null) {
        if (!key.equals("format_version") || !value.equals("1")) {
          problems.add(where + ":" + n + ": only 'format_version = 1' may come before an identity");
        }
        continue;
      }
      if (!quoted) {
        problems.add(where + ":" + n + ": the value of '" + key + "' must be in quotes");
        continue;
      }
      if (!List.of("name", "home", "colour").contains(key)) {
        problems.add(where + ":" + n + ": unknown key '" + key + "'");
        continue;
      }
      current.put(key, value.substring(1, value.length() - 1));
    }
    List<Identity> out = new ArrayList<>();
    Set<String> names = new HashSet<>();
    for (var t : tables) {
      String name = t.get("name");
      if (name == null || !NAME.matcher(name).matches()) {
        problems.add(where + ": an identity needs a 'name' of lower case letters, digits and '-'");
        continue;
      }
      if (!names.add(name)) {
        problems.add(where + ": the identity '" + name + "' is listed twice");
      }
      String colour = t.getOrDefault("colour", PALETTE.get(out.size() % PALETTE.size()));
      if (!COLOUR.matcher(colour).matches()) {
        problems.add(where + ": the colour of '" + name + "' must be like #2e7d32");
        continue;
      }
      Path home = home(t.getOrDefault("home", "~/.praksis-" + name));
      out.add(new Identity(name, home, colour));
    }
    if (!problems.isEmpty()) {
      throw new IOException(String.join("\n", problems));
    }
    return List.copyOf(out);
  }

  private static Path home(String text) {
    if (text.equals("~") || text.startsWith("~/")) {
      return Path.of(System.getProperty("user.home"), text.substring(Math.min(2, text.length())))
          .toAbsolutePath()
          .normalize();
    }
    return Path.of(text).toAbsolutePath().normalize();
  }

  private static String stripComment(String line) {
    boolean quoted = false;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (c == '"') {
        quoted = !quoted;
      } else if (c == '#' && !quoted) {
        return line.substring(0, i);
      }
    }
    return line;
  }
}
