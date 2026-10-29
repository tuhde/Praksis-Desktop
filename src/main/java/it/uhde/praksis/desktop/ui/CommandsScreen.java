// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.util.Map;
import java.util.Set;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * The commands: rules that only a person starts. Each has a form made from its typed parameters;
 * running one shows what the daemon did. A command whose call was refused is disabled until the
 * request for its permission is answered, and says so.
 */
final class CommandsScreen extends Screen {
  private final ObservableList<Response.CommandList.Command> commands =
      FXCollections.observableArrayList();
  final TableView<Response.CommandList.Command> table = Tables.of("No commands.");
  private final VBox form = new VBox(8);
  private final Label title = new Label();
  private final Label description = new Label();
  final Button run = new Button("Run");
  final TextArea result = Screen.details();
  private Forms.Form current;
  private String shownId;
  private boolean updating;

  CommandsScreen(Link link) {
    super(link);
  }

  @Override
  String title() {
    return "Commands";
  }

  @Override
  Set<String> topics() {
    return Set.of("approvals");
  }

  @Override
  Node content() {
    Tables.column(table, "Command", 190, Response.CommandList.Command::id);
    Tables.column(table, "Title", 220, Response.CommandList.Command::title);
    Tables.column(table, "Effect", 100, Response.CommandList.Command::effect);
    Tables.column(table, "Layer", 90, Response.CommandList.Command::owner);
    Tables.column(table, "", 280, c -> c.disabled() == null ? "" : "disabled: " + c.disabled());
    table.setItems(commands);
    table.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> select(now));

    title.setStyle("-fx-font-weight: bold; -fx-font-size: 120%;");
    description.setWrapText(true);
    run.setDisable(true);
    run.setOnAction(e -> run());
    result.setPrefRowCount(5);
    VBox lower = new VBox(8, title, description, form, run, result);
    SplitPane split = new SplitPane(table, lower);
    split.setOrientation(javafx.geometry.Orientation.VERTICAL);
    split.setDividerPositions(0.35);
    VBox.setVgrow(split, Priority.ALWAYS);
    return framed(split);
  }

  @Override
  void refresh() {
    ask(
        new Request.Commands(),
        Response.CommandList.class,
        list -> {
          Response.CommandList.Command selected = table.getSelectionModel().getSelectedItem();
          // the list is replaced, which clears the selection for a moment: that is not a choice
          updating = true;
          commands.setAll(list.commands());
          Response.CommandList.Command again =
              selected == null
                  ? null
                  : list.commands().stream()
                      .filter(c -> c.id().equals(selected.id()))
                      .findFirst()
                      .orElse(null);
          if (again != null) {
            table.getSelectionModel().select(again);
          }
          updating = false;
          if (selected != null) {
            select(again); // the same command keeps its form, a vanished one clears it
          } else if (!commands.isEmpty()) {
            table.getSelectionModel().select(0);
          }
        });
  }

  private void select(Response.CommandList.Command command) {
    if (updating) {
      return;
    }
    if (command != null && command.id().equals(shownId)) {
      // the same command again, e.g. after the list was asked for again: keep the form as it is
      run.setDisable(command.disabled() != null);
      return;
    }
    shownId = command == null ? null : command.id();
    form.getChildren().clear();
    current = null;
    result.clear();
    if (command == null) {
      title.setText("");
      description.setText("");
      run.setDisable(true);
      return;
    }
    title.setText(command.title());
    description.setText(command.description() == null ? "" : command.description());
    current = Forms.build(command.params(), Map.of(), env(null, null));
    form.getChildren().add(current.node());
    run.setDisable(command.disabled() != null);
    if (command.disabled() != null) {
      failed("This command cannot run: " + command.disabled());
    } else {
      clear();
    }
  }

  private void run() {
    Response.CommandList.Command command = table.getSelectionModel().getSelectedItem();
    if (command == null || current == null) {
      return;
    }
    Map<String, Object> args;
    try {
      args = current.collect().call();
    } catch (IllegalArgumentException e) {
      failed(e.getMessage());
      return;
    } catch (Exception e) {
      failed(String.valueOf(e.getMessage()));
      return;
    }
    Runnable start =
        () -> {
          run.setDisable(true);
          result.setText("Running...");
          Commands.run(
              link(),
              command.id(),
              args,
              outcome -> {
                run.setDisable(command.disabled() != null);
                result.setText(String.join("\n", Commands.lines(outcome)));
                if (Commands.succeeded(outcome)) {
                  said("Done.");
                } else {
                  failed("Not everything succeeded.");
                }
                refresh(); // a refused call disables the command
              },
              why -> {
                run.setDisable(command.disabled() != null);
                result.setText("");
                failed(why);
              });
        };
    if (command.effect().equals("external") || command.effect().equals("destructive")) {
      confirm(
          "Run " + command.title() + "?",
          "This command has the effect '" + command.effect() + "'.",
          start);
    } else {
      start.run();
    }
  }

  /** The form of the selected command, for tests. */
  Forms.Form form() {
    return current;
  }
}
