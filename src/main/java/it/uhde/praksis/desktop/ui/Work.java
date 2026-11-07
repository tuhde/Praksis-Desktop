// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javafx.application.Platform;

/** Runs requests to the daemon off the JavaFX thread and hands the result back on it. */
final class Work {
  private static final ExecutorService POOL = Executors.newVirtualThreadPerTaskExecutor();

  private Work() {}

  /**
   * @param job runs in the background
   * @param done is called on the JavaFX thread with the result
   * @param failed is called on the JavaFX thread with a sentence if the job threw
   */
  static <T> void run(Callable<T> job, Consumer<T> done, Consumer<String> failed) {
    POOL.execute(
        () -> {
          try {
            T result = job.call();
            Platform.runLater(() -> done.accept(result));
          } catch (Exception | LinkageError | java.util.ServiceConfigurationError e) {
            // a class that cannot be linked (an engine loaded from a jar that does not fit) must
            // end as a message, not as a thread that dies and leaves the screen waiting
            String why = e.getMessage() == null ? e.toString() : e.getMessage();
            Platform.runLater(() -> failed.accept(why));
          }
        });
  }
}
