// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Puts Praksis into the menu of a Linux desktop: a {@code .desktop} file and an icon in the data
 * directory of the user ({@code $XDG_DATA_HOME}, else {@code ~/.local/share}). Nothing outside that
 * directory is touched, and nothing needs the rights of an administrator.
 */
public final class DesktopEntry {
  private static final String FILE = "applications/praksis-desktop.desktop";
  private static final String ICON = "icons/hicolor/scalable/apps/praksis-desktop.svg";

  private DesktopEntry() {}

  /** The data directory of the user. */
  public static Path dataHome() {
    String xdg = System.getenv("XDG_DATA_HOME");
    return xdg != null && !xdg.isBlank()
        ? Path.of(xdg)
        : Path.of(System.getProperty("user.home"), ".local", "share");
  }

  /**
   * The launcher of the runtime image that this program runs in, or empty if it was started some
   * other way (for example from the sources).
   */
  public static java.util.Optional<Path> launcher() {
    return ProcessHandle.current()
        .info()
        .command()
        .map(Path::of)
        .map(java -> java.resolveSibling("praksis-desktop"))
        .filter(Files::isExecutable);
  }

  /**
   * Writes the entry and the icon.
   *
   * @param launcher the command that starts Praksis Desktop
   * @param dataHome where {@code applications} and {@code icons} are
   * @return the file of the entry
   */
  public static Path install(Path launcher, Path dataHome) throws IOException {
    String entry = resource("praksis-desktop.desktop.in").replace("@EXEC@", exec(launcher));
    Path file = dataHome.resolve(FILE);
    Files.createDirectories(file.getParent());
    Files.writeString(file, entry, StandardCharsets.UTF_8);
    Path icon = dataHome.resolve(ICON);
    Files.createDirectories(icon.getParent());
    Files.writeString(icon, resource("praksis-desktop.svg"), StandardCharsets.UTF_8);
    return file;
  }

  /** Removes what {@link #install} wrote. */
  public static void uninstall(Path dataHome) throws IOException {
    Files.deleteIfExists(dataHome.resolve(FILE));
    Files.deleteIfExists(dataHome.resolve(ICON));
  }

  /**
   * The value of {@code Exec}: a path with a space or another special character is quoted, and
   * inside the quotes {@code "}, {@code `}, {@code $} and {@code \} are escaped, then every
   * backslash again as the file format wants (see the Desktop Entry Specification).
   */
  static String exec(Path launcher) {
    String path = launcher.toAbsolutePath().toString();
    if (path.chars().noneMatch(c -> " \t\n\"'\\><~|&;$*?#()`%".indexOf(c) >= 0)) {
      return path;
    }
    String quoted = path.replaceAll("([\"`$\\\\])", "\\\\$1");
    return "\"" + quoted.replace("\\", "\\\\").replace("%", "%%") + "\"";
  }

  private static String resource(String name) throws IOException {
    try (InputStream in = DesktopEntry.class.getResourceAsStream("/desktop-entry/" + name)) {
      if (in == null) {
        throw new IOException("missing resource " + name);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
