// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop;

import java.nio.file.Path;

/** Where the Praksis home directory is, found the way the command line finds it. */
public final class Home {
  private Home() {}

  /**
   * The home directory: the argument if there is one, else {@code $PRAKSIS_HOME}, else {@code
   * ~/.praksis}. The socket of the daemon is always {@code <home>/praksis.sock}.
   */
  public static Path find(String argument) {
    if (argument != null && !argument.isBlank()) {
      return Path.of(argument).toAbsolutePath().normalize();
    }
    String env = System.getenv("PRAKSIS_HOME");
    if (env != null && !env.isBlank()) {
      return Path.of(env).toAbsolutePath().normalize();
    }
    return Path.of(System.getProperty("user.home"), ".praksis");
  }

  /** The socket of the daemon of a home directory. */
  public static Path socket(Path home) {
    return home.resolve("praksis.sock");
  }
}
