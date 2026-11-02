// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.desktop.ui.App;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import it.uhde.praksis.protocol.Wire;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javafx.application.Application;

/**
 * Starts the window, or with {@code --check} only asks the daemon how it is, prints it and exits
 * (exit code 0 if it answers and speaks this program's protocol, 3 if nothing answers, 4 if it
 * speaks another protocol). {@code --home <dir>} says where the Praksis home is. {@code
 * --install-desktop-entry} puts the program into the menu of the desktop (and {@code
 * --uninstall-desktop-entry} takes it out again). Without {@code --home} the identities of {@code
 * identities.toml} are shown; {@code --identity <name>} opens one of them.
 */
public final class Main {
  private Main() {}

  public static void main(String[] args) {
    String home = null;
    String tab = null;
    String identity = null;
    String identities = null;
    String dataHome = null;
    String entry = null;
    boolean check = false;
    for (int i = 0; i < args.length; i++) {
      switch (args[i]) {
        case "--check" -> check = true;
        case "--home" -> {
          if (i + 1 >= args.length) {
            System.err.println(
                "usage: praksis-desktop [--home <dir> | --identity <name>] [--tab <n>] [--check] [--version]\n       praksis-desktop --install-desktop-entry | --uninstall-desktop-entry [--data-home <dir>]");
            System.exit(2);
          }
          home = args[++i];
        }
        case "--identity" -> identity = i + 1 < args.length ? args[++i] : null;
        case "--identities" -> identities = i + 1 < args.length ? args[++i] : null;
        case "--install-desktop-entry" -> entry = "install";
        case "--uninstall-desktop-entry" -> entry = "uninstall";
        case "--data-home" -> dataHome = i + 1 < args.length ? args[++i] : null;
        case "--tab" -> tab = i + 1 < args.length ? args[++i] : "0"; // which tab opens first
        case "--version" -> {
          System.out.println("praksis-desktop 0.1.0-SNAPSHOT, protocol " + Wire.PROTOCOL_VERSION);
          return;
        }
        default -> {
          System.err.println(
              "usage: praksis-desktop [--home <dir> | --identity <name>] [--tab <n>] [--check] [--version]\n       praksis-desktop --install-desktop-entry | --uninstall-desktop-entry [--data-home <dir>]");
          System.exit(2);
        }
      }
    }
    if (check) {
      System.exit(check(Home.socket(Home.find(home))));
    }
    if (entry != null) {
      System.exit(desktopEntry(entry.equals("install"), dataHome));
    }
    List<String> named = new ArrayList<>();
    if (home != null) {
      named.add("--home=" + home);
    }
    if (tab != null) {
      named.add("--tab=" + tab);
    }
    if (identity != null) {
      named.add("--identity=" + identity);
    }
    if (identities != null) {
      named.add("--identities=" + identities);
    }
    Application.launch(App.class, named.toArray(String[]::new));
  }

  /** Puts the program into the menu of the desktop, or takes it out. */
  static int desktopEntry(boolean install, String dataHome) {
    Path data = dataHome == null ? DesktopEntry.dataHome() : Path.of(dataHome).toAbsolutePath();
    try {
      if (!install) {
        DesktopEntry.uninstall(data);
        System.out.println("removed the entry and the icon from " + data);
        return 0;
      }
      Path launcher = DesktopEntry.launcher().orElse(null);
      if (launcher == null) {
        System.err.println(
            "this program was not started from the runtime image (target/praksis-desktop/bin),"
                + " so there is no command to put into the menu");
        return 2;
      }
      System.out.println("wrote " + DesktopEntry.install(launcher, data));
      return 0;
    } catch (java.io.IOException e) {
      System.err.println("cannot write to " + data + ": " + e.getMessage());
      return 1;
    }
  }

  /** Asks the daemon once. */
  static int check(Path socket) {
    try {
      Response r = Link.to(socket).ask(new Request.Status());
      if (!(r instanceof Response.StatusReport s)) {
        System.err.println("the daemon answered with something unexpected");
        return 3;
      }
      System.out.printf(
          "daemon pid %d, ruleset %s (%d rules), protocol %d%n",
          s.pid(), s.ruleset(), s.rules(), s.protocol());
      if (s.protocol() != Wire.PROTOCOL_VERSION) {
        System.err.printf(
            "this program speaks protocol %d and cannot work with it%n", Wire.PROTOCOL_VERSION);
        return 4;
      }
      return 0;
    } catch (IOException e) {
      System.err.println("no daemon answers at " + socket + ": " + e.getMessage());
      return 3;
    }
  }
}
