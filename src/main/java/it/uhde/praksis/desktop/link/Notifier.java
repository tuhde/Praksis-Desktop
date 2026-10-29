// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.link;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/** Tells the person something even when the window is not in front. */
@FunctionalInterface
public interface Notifier {
  void notify(String title, String body);

  /** Nothing is shown. */
  static Notifier none() {
    return (title, body) -> {};
  }

  /**
   * A desktop notification through {@code notify-send} (Linux). If the program is missing or fails,
   * nothing is shown; the window has its own banner.
   */
  static Notifier desktop() {
    return (title, body) -> {
      try {
        Process p =
            new ProcessBuilder("notify-send", "--app-name=Praksis", "--", title, body)
                .redirectErrorStream(true)
                .start();
        p.getOutputStream().close();
        if (!p.waitFor(5, TimeUnit.SECONDS)) {
          p.destroyForcibly();
        }
      } catch (IOException e) {
        // no notify-send
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    };
  }
}
