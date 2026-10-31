// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * What the maintenance agent has staged: new test files for rules that have none, with the checks
 * of the layer that has them. Nothing here changes a layer. <b>Export</b> writes the files into a
 * directory that the person chooses (their own checkout), and the person commits and pushes them as
 * any change; <b>Drop</b> throws the staged copy away.
 */
final class AgentScreen extends Screen {
  private final ObservableList<Response.StagedList.Staged> staged =
      FXCollections.observableArrayList();
  final TableView<Response.StagedList.Staged> table = Tables.of("Nothing is staged.");
  final TextArea detail = Screen.details();
  final Button export = new Button("Export...");
  final Button drop = new Button("Drop...");
  final Button write = new Button("Write tests...");
  final Button ask = new Button("Ask...");
  final Button notes = new Button("Notes...");
  private Response.StagedDetail shown;

  AgentScreen(Link link) {
    super(link);
  }

  @Override
  String title() {
    return "Agent";
  }

  @Override
  Set<String> topics() {
    return Set.of("events");
  }

  @Override
  Node content() {
    Tables.column(table, "Change", 190, Response.StagedList.Staged::id);
    Tables.column(table, "Layer", 90, Response.StagedList.Staged::layer);
    Tables.column(table, "Rule", 170, Response.StagedList.Staged::rule);
    Tables.column(table, "Files", 200, s -> String.join(", ", s.files()));
    Tables.column(table, "Why", 400, Response.StagedList.Staged::reason);
    table.setItems(staged);
    table.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> select(now));
    export.setDisable(true);
    drop.setDisable(true);
    export.setOnAction(e -> export());
    drop.setOnAction(e -> drop());
    write.setOnAction(e -> writeTests());
    ask.setOnAction(e -> ask());
    notes.setOnAction(e -> notes());
    Button reload = new Button("Look again");
    reload.setOnAction(e -> refresh());

    SplitPane split = new SplitPane(table, detail);
    split.setOrientation(javafx.geometry.Orientation.VERTICAL);
    split.setDividerPositions(0.35);
    VBox box = new VBox(8, split, new HBox(8, ask, notes, write, export, drop, reload));
    VBox.setVgrow(split, Priority.ALWAYS);
    return framed(box);
  }

  @Override
  void refresh() {
    refresh(null, false);
  }

  /**
   * Asks for the list again, and then says {@code words} (the list's own refresh clears the line).
   */
  private void refresh(String words, boolean problem) {
    ask(
        new Request.Staged(),
        Response.StagedList.class,
        list -> {
          String selected =
              table.getSelectionModel().getSelectedItem() == null
                  ? null
                  : table.getSelectionModel().getSelectedItem().id();
          staged.setAll(list.items());
          list.items().stream()
              .filter(s -> s.id().equals(selected))
              .findFirst()
              .ifPresentOrElse(
                  s -> table.getSelectionModel().select(s),
                  () -> {
                    shown = null;
                    export.setDisable(true);
                    drop.setDisable(true);
                    if (list.items().isEmpty()) {
                      detail.setText(
                          "The maintenance agent has not staged anything. A change appears here"
                              + " when its checks passed.");
                    } else {
                      table.getSelectionModel().select(0); // the newest
                    }
                  });
          clear();
          if (words != null) {
            if (problem) {
              failed(words);
            } else {
              said(words);
            }
          }
        });
  }

  private void select(Response.StagedList.Staged s) {
    shown = null;
    export.setDisable(true);
    drop.setDisable(s == null);
    if (s == null) {
      return;
    }
    detail.setText(
        "Checking the layer " + s.layer() + " with " + String.join(", ", s.files()) + "...");
    ask(
        new Request.StagedShow(s.id()),
        Response.StagedDetail.class,
        d -> {
          Response.StagedList.Staged now = table.getSelectionModel().getSelectedItem();
          if (now == null || !now.id().equals(s.id())) {
            return; // another change was selected meanwhile
          }
          shown = d;
          List<String> lines = new ArrayList<>();
          lines.add(
              "Written by the maintenance agent for rule "
                  + s.rule()
                  + " of layer "
                  + s.layer()
                  + ".");
          lines.add("Why: " + (s.reason().isEmpty() ? "(not said)" : s.reason()));
          d.files()
              .forEach(
                  (path, content) -> {
                    lines.add("");
                    lines.add("--- " + path);
                    lines.add(content.stripTrailing());
                  });
          lines.add("");
          lines.addAll(Format.verification(d.verification()));
          detail.setText(String.join("\n", lines));
          export.setDisable(d.verification().errors() > 0);
        });
  }

  /** Writes the files into a directory that the person chooses, over nothing that is there. */
  private void export() {
    Response.StagedDetail d = shown;
    if (d == null) {
      return;
    }
    java.util.Optional<Path> directory =
        Prompts.current().chooseDirectory("Your checkout of the layer " + d.change().layer());
    if (directory.isEmpty()) {
      return;
    }
    Work.run(
        () -> write(directory.get(), d.files()),
        lines -> show("Exported", lines),
        why -> failed("Could not export: " + why));
  }

  private static List<String> write(Path directory, Map<String, String> files) throws IOException {
    Path base = directory.toAbsolutePath().normalize();
    for (String path : files.keySet()) {
      Path target = base.resolve(path).normalize();
      if (!target.startsWith(base)) {
        throw new IOException("refused: " + path);
      }
      if (Files.exists(target)) {
        throw new IOException(target + " is there already: nothing was written");
      }
    }
    List<String> lines = new ArrayList<>();
    for (var e : files.entrySet()) {
      Path target = base.resolve(e.getKey()).normalize();
      Files.createDirectories(target.getParent());
      Files.writeString(target, e.getValue(), StandardCharsets.UTF_8);
      lines.add("wrote " + target);
    }
    lines.add("");
    lines.add(
        "Look at the files, then commit and push them yourself: Praksis does neither. When they are"
            + " in the layer, an update of the layers brings them in.");
    return lines;
  }

  /**
   * Asks which rule has no test, and starts the command of the agent ruleset that has a model write
   * one. The result shows up in the list when the checks passed, and otherwise as a note.
   */
  private void writeTests() {
    ask(
        new Request.Untested(),
        Response.UntestedRules.class,
        rules -> {
          if (rules.items().isEmpty()) {
            said("Every rule in a layer that takes proposals has a test.");
            return;
          }
          List<String> names =
              rules.items().stream().map(r -> r.id() + "  (" + r.layer() + ")").toList();
          Prompts.current()
              .pick("Write tests for a rule", "Rule without a test:", names)
              .ifPresent(
                  picked -> {
                    String rule = picked.substring(0, picked.indexOf("  ("));
                    said("The agent is writing tests for " + rule + " (this takes a while)...");
                    Commands.run(
                        link(),
                        "agent.write-tests",
                        Map.<String, Object>of("rule", rule),
                        outcome -> {
                          if (Commands.succeeded(outcome)) {
                            refresh(
                                "The agent is done with " + rule + ": see the list and the notes.",
                                false);
                          } else {
                            refresh(
                                "agent.write-tests: " + String.join("; ", Commands.lines(outcome)),
                                true);
                          }
                        },
                        why -> failed("agent.write-tests: " + why));
                  });
        });
  }

  /**
   * Asks the daemon's agent a question about what Praksis did: the person types it, the command
   * {@code agent.ask} finds what it needs in the logs and has a model answer, and the answer, which
   * the agent leaves as a note, is shown when the command is done.
   */
  private void ask() {
    Prompts.current()
        .input("Ask what Praksis did", "For example: why was the mail from Anna moved?")
        .map(String::strip)
        .filter(q -> !q.isEmpty())
        .ifPresent(
            question -> {
              said("Looking it up (this takes a while)...");
              Commands.run(
                  link(),
                  "agent.ask",
                  Map.<String, Object>of("question", question),
                  outcome -> {
                    if (!Commands.succeeded(outcome)) {
                      failed("agent.ask: " + String.join("; ", Commands.lines(outcome)));
                      return;
                    }
                    clear();
                    ask(
                        new Request.Notes(1),
                        Response.NoteList.class,
                        list -> {
                          if (list.items().isEmpty()) {
                            failed("The agent left no answer.");
                          } else {
                            showNote(list.items().get(0));
                          }
                        });
                  },
                  why -> failed("agent.ask: " + why));
            });
  }

  /** The notes that the agent left: choose one to read. */
  private void notes() {
    ask(
        new Request.Notes(30),
        Response.NoteList.class,
        list -> {
          if (list.items().isEmpty()) {
            said("The agent has left no notes yet.");
            return;
          }
          List<String> titles =
              list.items().stream()
                  .map(n -> n.at().replace('T', ' ').substring(0, 16) + "  " + n.title())
                  .toList();
          Prompts.current()
              .pick("Notes of the agent", "Note:", titles)
              .ifPresent(picked -> showNote(list.items().get(titles.indexOf(picked))));
        });
  }

  private void showNote(Response.NoteList.Note note) {
    show(note.title(), note.text().lines().toList());
  }

  private void drop() {
    Response.StagedList.Staged s = table.getSelectionModel().getSelectedItem();
    if (s == null) {
      return;
    }
    confirm(
        "Drop " + s.id() + "?",
        "The staged files are thrown away. Nothing in a layer is touched.",
        () ->
            ask(
                new Request.StagedDrop(s.id()),
                Response.Done.class,
                done -> {
                  said(done.message());
                  refresh();
                }));
  }
}
