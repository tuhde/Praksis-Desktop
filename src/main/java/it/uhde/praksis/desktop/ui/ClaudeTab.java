// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.shell.api.Conversation;
import it.uhde.praksis.shell.api.ConversationListener;
import it.uhde.praksis.shell.api.EngineException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * The tab for a conversation with a model that works with Praksis through the MCP server (the
 * engine of the Claude Shell). It has no logic of the model in it: it shows what the engine reports
 * and sends what the person types. The engine is started when the tab is first chosen.
 *
 * <p>What the model says is shown as plain text, never as markup. A tool that may change something
 * is confirmed by the person in a dialog that the model cannot see or answer. A model in the cloud
 * gets nothing until the person presses the button that allows it for the session.
 */
final class ClaudeTab {
  /** Starts the engine with this listener; the program loads it from its jar. */
  interface Opener {
    Conversation open(ConversationListener listener) throws EngineException;
  }

  private final Opener opener;
  private final String identity;
  private final Tab tab = new Tab("Claude");
  private final VBox transcript = new VBox(6);
  private final ScrollPane scroll = new ScrollPane(transcript);
  private final Label header = new Label("Not started.");
  private final Label usage = new Label();
  private final Label status = new Label();
  private final Label consentText = new Label();
  private final Button allow = new Button("Allow for this session");
  private final HBox consent = new HBox(10, consentText, allow);
  private final TextField input = new TextField();
  private final Button send = new Button("Send");
  private final Button retry = new Button("Try again");
  private final Button clear = new Button("Clear");
  private Conversation conversation;
  private boolean starting;
  private boolean busy;
  private Label answer;

  ClaudeTab(String identity, Opener opener) {
    this.identity = identity;
    this.opener = opener;
    transcript.setPadding(new Insets(8));
    scroll.setFitToWidth(true);
    scroll.setStyle("-fx-background-color: transparent;");
    VBox.setVgrow(scroll, Priority.ALWAYS);
    status.setWrapText(true);
    consentText.setWrapText(true);
    consent.setStyle("-fx-background-color: #fff3cd; -fx-padding: 8;");
    consent.setVisible(false);
    consent.managedProperty().bind(consent.visibleProperty());
    retry.setVisible(false);
    retry.managedProperty().bind(retry.visibleProperty());
    input.setPromptText("Ask Claude about your rules, your mail or what Praksis did...");
    HBox.setHgrow(input, Priority.ALWAYS);
    input.setDisable(true);
    send.setDisable(true);
    clear.setDisable(true);
    input.setOnAction(e -> send());
    send.setOnAction(e -> send());
    clear.setOnAction(e -> clear());
    allow.setOnAction(e -> allowCloud());
    retry.setOnAction(e -> start());
    HBox top = new HBox(12, header, usage);
    HBox bottom = new HBox(8, input, send, clear);
    VBox box = new VBox(8, top, consent, scroll, status, retry, bottom);
    box.setPadding(new Insets(10));
    tab.setContent(box);
    tab.setClosable(false);
    tab.setOnSelectionChanged(
        e -> {
          if (tab.isSelected()) {
            start();
          }
        });
  }

  Tab tab() {
    return tab;
  }

  /** Stops the engine (and the MCP server it started). */
  void close() {
    Conversation c = conversation;
    conversation = null;
    if (c != null) {
      Work.run(
          () -> {
            c.close();
            return null;
          },
          done -> {},
          why -> {});
    }
  }

  // ------------------------------------------------------------------------------- starting

  /** Starts the engine unless it is running or starting. */
  void start() {
    if (conversation != null || starting) {
      return;
    }
    starting = true;
    status.setStyle("-fx-text-fill: #555555;");
    status.setText("Starting...");
    retry.setVisible(false);
    Work.run(
        () -> opener.open(listener),
        c -> {
          starting = false;
          conversation = c;
          var info = c.info();
          header.setText(
              "Model "
                  + clean(info.model())
                  + " ("
                  + (info.where().equals("cloud")
                      ? "cloud: " + clean(info.destination())
                      : "this machine")
                  + "), "
                  + info.tools()
                  + " tools, mode "
                  + clean(info.mode()));
          status.setText("");
          input.setDisable(false);
          send.setDisable(false);
          clear.setDisable(false);
          if (!c.cloudAllowed()) {
            consentText.setText(
                "This model runs in the cloud ("
                    + clean(info.destination())
                    + "). Your requests and the results of tools, which can contain mail text, are"
                    + " sent there. Nothing is sent until you allow it.");
            consent.setVisible(true);
          }
          input.requestFocus();
        },
        why -> {
          starting = false;
          status.setStyle("-fx-text-fill: #b03a2e;");
          status.setText("Cannot start: " + clean(why));
          retry.setVisible(true);
        });
  }

  private void allowCloud() {
    if (conversation != null) {
      conversation.allowCloud();
      consent.setVisible(false);
      line(
          "Allowed for this session: requests and tool results go to the cloud model.",
          "#666666",
          true);
    }
  }

  // ------------------------------------------------------------------------------- the dialogue

  private void send() {
    String text = input.getText() == null ? "" : input.getText().strip();
    if (text.isEmpty() || busy || conversation == null) {
      return;
    }
    if (!conversation.cloudAllowed()) {
      line("Nothing was sent: allow the cloud model for this session first.", "#b03a2e", true);
      return;
    }
    input.clear();
    busy = true;
    send.setDisable(true);
    input.setDisable(true);
    Label you = new Label("You: " + clean(text));
    you.setWrapText(true);
    you.setStyle("-fx-font-weight: bold;");
    transcript.getChildren().add(you);
    Conversation c = conversation;
    Work.run(
        () -> {
          c.ask(text);
          return null;
        },
        done -> finished(),
        why -> {
          line("The request failed: " + clean(why), "#b03a2e", true);
          finished();
        });
  }

  private void finished() {
    busy = false;
    answer = null;
    send.setDisable(false);
    input.setDisable(false);
    input.requestFocus();
  }

  private void clear() {
    if (conversation != null && !busy) {
      conversation.clear();
      transcript.getChildren().clear();
      usage.setText("");
    }
  }

  private Label line(String text, String colour, boolean italic) {
    Label label = new Label(text);
    label.setWrapText(true);
    label.setStyle("-fx-text-fill: " + colour + ";" + (italic ? " -fx-font-style: italic;" : ""));
    transcript.getChildren().add(label);
    scroll.layout();
    scroll.setVvalue(1.0);
    return label;
  }

  /** What the engine tells; called on the thread of the engine, shown on the JavaFX thread. */
  private final ConversationListener listener =
      new ConversationListener() {
        @Override
        public void textDelta(String piece) {
          Platform.runLater(
              () -> {
                if (answer == null) {
                  answer = new Label();
                  answer.setWrapText(true);
                  transcript.getChildren().add(answer);
                }
                answer.setText(answer.getText() + clean(piece));
                scroll.layout();
                scroll.setVvalue(1.0);
              });
        }

        @Override
        public void textEnd() {
          Platform.runLater(() -> answer = null);
        }

        @Override
        public void toolCall(String name, String arguments, boolean writes) {
          Platform.runLater(
              () ->
                  line(
                      "-> "
                          + clean(name)
                          + " "
                          + shorten(arguments, 200)
                          + (writes ? "  [may change]" : ""),
                      "#555555",
                      true));
        }

        @Override
        public void toolResult(String name, int length, boolean error, String shortText) {
          Platform.runLater(
              () ->
                  line(
                      error
                          ? "<- error: " + shorten(shortText, 200)
                          : "<- " + length + " characters",
                      error ? "#b03a2e" : "#555555",
                      true));
        }

        @Override
        public void note(String text) {
          Platform.runLater(() -> line(clean(text), "#8a6d00", true));
        }

        @Override
        public void usage(long read, long written, long limit) {
          Platform.runLater(
              () ->
                  usage.setText(
                      "tokens: "
                          + read
                          + " read, "
                          + written
                          + " written"
                          + (limit > 0 ? " (limit " + limit + ")" : "")));
        }

        @Override
        public boolean confirm(String name, String arguments) {
          // the engine waits here; the person answers in a dialog that the model cannot see
          CompletableFuture<Boolean> answered = new CompletableFuture<>();
          Platform.runLater(
              () -> {
                try {
                  answered.complete(
                      Prompts.labelled(Prompts.current(), identity)
                          .confirm(
                              "Claude wants to call a tool that may change something",
                              clean(name) + " " + shorten(arguments, 600)));
                } catch (RuntimeException e) {
                  answered.complete(false);
                }
              });
          try {
            return answered.get(10, TimeUnit.MINUTES);
          } catch (Exception e) {
            return false;
          }
        }
      };

  // ------------------------------------------------------------------------------- text

  /**
   * Text from a model or a tool can hold control characters (a mail subject that the model
   * repeats); they are replaced, so that what is shown is only text.
   */
  static String clean(String text) {
    StringBuilder out = new StringBuilder(text.length());
    text.codePoints()
        .forEach(
            c -> {
              boolean control = c < 0x20 || (c >= 0x7f && c <= 0x9f);
              if (control && c != '\n' && c != '\t') {
                out.append('\uFFFD');
              } else {
                out.appendCodePoint(c);
              }
            });
    return out.toString();
  }

  private static String shorten(String text, int max) {
    String t = clean(text).replace('\n', ' ');
    return t.length() <= max ? t : t.substring(0, max - 1) + "...";
  }

  // ------------------------------------------------------------------------------- for tests

  /** The lines of the transcript, in order. */
  java.util.List<String> transcriptLines() {
    return transcript.getChildren().stream()
        .filter(n -> n instanceof Label)
        .map(n -> ((Label) n).getText())
        .toList();
  }

  String headerText() {
    return header.getText();
  }

  String usageText() {
    return usage.getText();
  }

  String statusText() {
    return status.getText();
  }

  boolean consentShown() {
    return consent.isVisible();
  }

  boolean inputEnabled() {
    return !input.isDisabled();
  }

  void type(String text) {
    input.setText(text);
  }

  void pressSend() {
    send.fire();
  }

  void pressAllow() {
    allow.fire();
  }

  void pressClear() {
    clear.fire();
  }

  void pressRetry() {
    retry.fire();
  }

  boolean retryShown() {
    return retry.isVisible();
  }
}
