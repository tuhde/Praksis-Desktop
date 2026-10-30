// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Starts a command and waits until the daemon has handled its event. */
final class Commands {
  /** How long to wait for the result of a command. */
  static final long WAIT_MILLIS = 60_000;

  private Commands() {}

  /**
   * Starts the command in the background.
   *
   * @param done is given the result on the JavaFX thread
   * @param failed is given a sentence on the JavaFX thread if the daemon refused it (a wrong
   *     argument, no such command) or could not be reached
   */
  static void run(
      Link link,
      String command,
      Map<String, Object> args,
      Consumer<Response.Outcome> done,
      Consumer<String> failed) {
    Work.run(
        () -> {
          Response started = link.ask(new Request.RunCommand(command, args, "praksis-desktop"));
          if (started instanceof Response.Error e) {
            throw new IOException(e.message());
          }
          if (!(started instanceof Response.CommandStarted s)) {
            throw new IOException("The daemon answered with something unexpected.");
          }
          long end = System.nanoTime() + WAIT_MILLIS * 1_000_000L;
          while (true) {
            Response r = link.ask(new Request.Outcome(s.event()));
            if (r instanceof Response.Outcome o && o.done()) {
              return o;
            }
            if (r instanceof Response.Error e) {
              throw new IOException(e.message());
            }
            if (System.nanoTime() > end) {
              throw new IOException("The command is still running; see the log.");
            }
            Thread.sleep(100);
          }
        },
        done,
        failed);
  }

  /** The steps of a result, one line each, and whether every step succeeded. */
  static List<String> lines(Response.Outcome outcome) {
    List<String> out = new ArrayList<>();
    for (Response.LogLines.Line l : outcome.lines()) {
      out.add(
          l.outcome() + (l.actionId() == null ? "  " : "  " + l.actionId() + ": ") + l.message());
    }
    if (out.isEmpty()) {
      out.add("(nothing was done)");
    }
    return out;
  }

  static boolean succeeded(Response.Outcome outcome) {
    // a step that was left out because its condition is false is no failure; a rule that is
    // disabled (SKIPPED without a step) is
    return outcome.lines().stream()
        .allMatch(
            l ->
                l.outcome().equals("OK")
                    || (l.outcome().equals("SKIPPED") && l.actionId() != null));
  }
}
