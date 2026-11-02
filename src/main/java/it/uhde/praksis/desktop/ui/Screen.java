// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * One screen of the engine: a tab that shows what the daemon describes and sends the person's
 * actions back as requests. A screen keeps no state of its own that the daemon does not have; it
 * asks again when the daemon says that one of its topics changed.
 */
abstract class Screen {
  private final Link link;
  private final Label message = new Label();

  Screen(Link link) {
    this.link = link;
    message.setWrapText(true);
    message.setPadding(new Insets(4, 0, 0, 0));
  }

  /** The connection to the daemon. */
  final Link link() {
    return link;
  }

  /** The title of the tab. */
  abstract String title();

  /** The nodes of the screen, built once. */
  abstract Node content();

  /** The topics of the daemon whose change makes the screen ask again. */
  Set<String> topics() {
    return Set.of();
  }

  /** Asks the daemon for what the screen shows; called on the JavaFX thread. */
  abstract void refresh();

  /** The content with a line for messages below it. */
  final VBox framed(Node center) {
    VBox box = new VBox(6, center, message);
    box.setPadding(new Insets(10));
    VBox.setVgrow(center, Priority.ALWAYS);
    return box;
  }

  /** Sends a request in the background; shows the answer if it is of the expected type. */
  final <R extends Response> void ask(Request request, Class<R> type, Consumer<R> done) {
    Work.run(
        () -> link.ask(request),
        response -> {
          if (type.isInstance(response)) {
            done.accept(type.cast(response));
          } else if (response instanceof Response.Error e) {
            failed(e.message());
          } else {
            failed("The daemon answered with something unexpected.");
          }
        },
        this::failed);
  }

  /**
   * What the widgets of a form need: a place for a file that is attached, and suggestions from the
   * lookup of a view (if there is one). Both talk to the daemon and are called in the background.
   */
  final Forms.Env env(String view, Response.ViewComponent.Lookup lookup) {
    return new Forms.Env() {
      @Override
      public String upload(java.nio.file.Path file) throws Exception {
        Response answer = link.ask(new Request.Upload());
        if (!(answer instanceof Response.Uploaded ticket)) {
          throw new IllegalStateException(
              answer instanceof Response.Error e ? e.message() : "the daemon gave no place");
        }
        java.nio.file.Files.copy(
            file,
            java.nio.file.Path.of(ticket.path()),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return ticket.token();
      }

      @Override
      public List<java.util.Map<String, Object>> suggest(String typed) throws Exception {
        Response answer =
            link.ask(
                new Request.Lookup(
                    view, lookup.capability(), java.util.Map.of(lookup.arg(), typed)));
        return answer instanceof Response.Suggestions s ? s.items() : List.of();
      }

      @Override
      public boolean canSuggest() {
        return lookup != null && view != null;
      }
    };
  }

  final void failed(String text) {
    message.setStyle("-fx-text-fill: #b03a2e;");
    message.setText(text);
  }

  final void said(String text) {
    message.setStyle("-fx-text-fill: #1e6b3a;");
    message.setText(text);
  }

  /** The line below the screen, for tests. */
  final String message() {
    return message.getText();
  }

  final void clear() {
    message.setText("");
  }

  /** The prompts, naming the identity if the daemon is one of several. */
  final Prompts prompts() {
    return Prompts.labelled(Prompts.current(), link.identity());
  }

  /** Asks the person to confirm; runs the action on yes. */
  final void confirm(String header, String text, Runnable onYes) {
    if (prompts().confirm(header, text)) {
      onYes.run();
    }
  }

  /** Asks for a line of text. */
  final Optional<String> input(String header, String label) {
    return prompts().input(header, label);
  }

  /** Shows text the person may read and copy. */
  final void show(String header, List<String> lines) {
    prompts().show(header, lines);
  }

  /** A read-only text area in monospace, for details. */
  static TextArea details() {
    TextArea area = new TextArea();
    area.setEditable(false);
    area.setWrapText(true);
    area.setStyle("-fx-font-family: monospace;");
    return area;
  }
}
