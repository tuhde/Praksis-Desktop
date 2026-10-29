// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.util.Set;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Rules on trial: new and changed rules are observed and do nothing until the person promotes them.
 * For each: how many events it was seen with, what it would have called, and what the live rules
 * really did for the same events.
 */
final class ShadowScreen extends Screen {
  private final ObservableList<Response.ShadowList.Item> trials =
      FXCollections.observableArrayList();
  final TableView<Response.ShadowList.Item> table = Tables.of("No rule is on trial.");
  final TextArea detail = Screen.details();
  private final Label state = new Label();
  final Button promote = new Button("Promote");
  private final Button reset = new Button("Start the trial again");

  ShadowScreen(Link link) {
    super(link);
  }

  @Override
  String title() {
    return "Shadow";
  }

  @Override
  Set<String> topics() {
    return Set.of("shadow");
  }

  @Override
  Node content() {
    Tables.column(table, "Rule", 190, Response.ShadowList.Item::rule);
    Tables.column(table, "Kind", 70, r -> r.replaces() ? "changed" : "new");
    Tables.column(table, "Events", 70, r -> String.valueOf(r.events()));
    Tables.column(table, "Would call", 90, r -> String.valueOf(r.calling()));
    Tables.column(table, "Refused", 80, r -> String.valueOf(r.denied()));
    Tables.column(table, "Would fail", 90, r -> String.valueOf(r.failing()));
    Tables.column(table, "", 240, Response.ShadowList.Item::status);
    table.setItems(trials);
    table
        .getSelectionModel()
        .selectedItemProperty()
        .addListener(
            (o, was, now) -> {
              detail.setText(now == null ? "" : String.join("\n", Format.trial(now)));
              promote.setDisable(now == null);
              reset.setDisable(now == null);
            });
    promote.setDisable(true);
    reset.setDisable(true);
    promote.setOnAction(
        e -> {
          Response.ShadowList.Item item = table.getSelectionModel().getSelectedItem();
          if (item == null) {
            return;
          }
          confirm(
              "Promote " + item.rule() + "?",
              item.ready()
                  ? "The new version runs live from now on."
                  : "The trial is not over yet (" + item.status() + "). Promote anyway?",
              () ->
                  ask(
                      new Request.ShadowPromote(item.rule()),
                      Response.Done.class,
                      done -> {
                        said(done.message());
                        refresh();
                      }));
        });
    reset.setOnAction(
        e -> {
          Response.ShadowList.Item item = table.getSelectionModel().getSelectedItem();
          if (item != null) {
            ask(
                new Request.ShadowReset(item.rule()),
                Response.Done.class,
                done -> {
                  said(done.message());
                  refresh();
                });
          }
        });
    SplitPane split = new SplitPane(table, detail);
    split.setOrientation(javafx.geometry.Orientation.VERTICAL);
    split.setDividerPositions(0.45);
    VBox box = new VBox(8, state, split, new HBox(8, promote, reset));
    VBox.setVgrow(split, Priority.ALWAYS);
    return framed(box);
  }

  @Override
  void refresh() {
    ask(
        new Request.Shadow(),
        Response.ShadowList.class,
        list -> {
          Response.ShadowList.Item selected = table.getSelectionModel().getSelectedItem();
          trials.setAll(list.rules());
          if (selected != null) {
            list.rules().stream()
                .filter(r -> r.rule().equals(selected.rule()))
                .findFirst()
                .ifPresent(r -> table.getSelectionModel().select(r));
          }
          if (table.getSelectionModel().isEmpty() && !trials.isEmpty()) {
            table.getSelectionModel().select(0);
          }
          state.setText(
              list.enabled()
                  ? "New and changed rules are observed before they run."
                  : "Shadow mode is off. Turn it on with [shadow] enabled = true in praksis.toml.");
          clear();
        });
  }
}
