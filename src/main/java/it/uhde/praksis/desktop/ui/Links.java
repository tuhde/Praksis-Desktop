// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import java.util.function.Consumer;
import javafx.application.HostServices;

/**
 * Opening a link from a mail. A link is opened only by a person: this asks first, and shows the
 * whole address, because the text of a link is not its target. Only http, https and mailto are ever
 * opened, whatever a description says. The browser is the system's; nothing is opened inside this
 * program.
 */
final class Links {
  private static volatile HostServices host;
  private static volatile Consumer<String> opener = Links::system;

  private Links() {}

  /** The way to the system's browser, from the running application. */
  static void host(HostServices services) {
    host = services;
  }

  /** Replaces what opens an address, for tests; null puts the system's back. */
  static void use(Consumer<String> replacement) {
    opener = replacement == null ? Links::system : replacement;
  }

  /** Whether the address is one that this program opens. */
  static boolean allowed(String url) {
    if (url == null || url.length() > 2000) {
      return false;
    }
    if (url.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
      return false;
    }
    String lower = url.toLowerCase(java.util.Locale.ROOT);
    return lower.startsWith("http://")
        || lower.startsWith("https://")
        || lower.startsWith("mailto:");
  }

  /** Asks the person, then opens the address in the system's browser. */
  static void open(String url) {
    if (!allowed(url)) {
      return;
    }
    if (Prompts.current()
        .confirm(
            "Open this link?",
            "The link goes to:\n\n"
                + url
                + "\n\nIt will be opened in your browser. Only open links you trust.")) {
      opener.accept(url);
    }
  }

  private static void system(String url) {
    HostServices services = host;
    if (services != null) {
      services.showDocument(url);
    }
  }
}
