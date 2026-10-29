// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;

/** What tests with real JavaFX controls need: the toolkit, the JavaFX thread, and waiting. */
final class FxSupport {
  private static boolean started;
  private static boolean available;

  private FxSupport() {}

  /** Starts the toolkit once; false if there is no display to start it on. */
  static synchronized boolean toolkit() {
    if (!started) {
      started = true;
      try {
        CompletableFuture<Void> up = new CompletableFuture<>();
        Platform.startup(() -> up.complete(null));
        up.get(30, TimeUnit.SECONDS);
        available = true;
      } catch (IllegalStateException alreadyRunning) {
        available = true;
      } catch (Exception | Error e) {
        available = false;
      }
    }
    return available;
  }

  /** Runs on the JavaFX thread and waits for the result. */
  static <T> T onFx(Callable<T> job) throws Exception {
    CompletableFuture<T> result = new CompletableFuture<>();
    Platform.runLater(
        () -> {
          try {
            result.complete(job.call());
          } catch (Exception e) {
            result.completeExceptionally(e);
          }
        });
    return result.get(30, TimeUnit.SECONDS);
  }

  /** Waits until the condition, evaluated on the JavaFX thread, holds. */
  static void await(String what, Callable<Boolean> condition) throws Exception {
    long end = System.nanoTime() + 30_000_000_000L;
    while (!onFx(condition)) {
      if (System.nanoTime() > end) {
        throw new AssertionError("timed out waiting for " + what);
      }
      Thread.sleep(25);
    }
  }
}
