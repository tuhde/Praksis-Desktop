// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * The requests for permissions: a rule whose call no grant covers is disabled and asks. The person
 * allows it once, allows it always (which writes a grant for exactly what was seen) or refuses, and
 * says what happens to the events the rule missed meanwhile.
 */
final class RequestsScreen extends Screen {
  private final ObservableList<Response.ApprovalList.Item> rows =
      FXCollections.observableArrayList();
  final TableView<Response.ApprovalList.Item> table = Tables.of("No requests.");
  private final ObservableList<String> missed = FXCollections.observableArrayList();
  final ListView<String> missedList = new ListView<>(missed);
  private Map<String, Integer> missedCounts = Map.of();
  final Button once = new Button("Allow once");
  final Button always = new Button("Allow always...");
  final Button deny = new Button("Deny");
  final Button replay = new Button("Replay missed events");
  final Button discard = new Button("Discard missed events");

  RequestsScreen(Link link) {
    super(link);
  }

  @Override
  String title() {
    return "Requests";
  }

  @Override
  Set<String> topics() {
    return Set.of("approvals");
  }

  @Override
  Node content() {
    Tables.column(table, "#", 50, a -> String.valueOf(a.id()));
    Tables.column(table, "State", 110, Response.ApprovalList.Item::state);
    Tables.column(table, "Rule", 180, Response.ApprovalList.Item::ruleId);
    Tables.column(table, "Layer", 90, Response.ApprovalList.Item::layer);
    Tables.column(table, "Wants to call", 140, Response.ApprovalList.Item::capability);
    Tables.column(table, "With", 260, a -> Format.args(a.args()));
    Tables.column(table, "Asked", 200, Response.ApprovalList.Item::time);
    table.setItems(rows);
    table.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> buttons());

    once.setOnAction(e -> answer("once", null));
    always.setOnAction(e -> askMissed("always"));
    deny.setOnAction(e -> answer("deny", null));
    replay.setOnAction(e -> missed("replay"));
    discard.setOnAction(e -> missed("discard"));
    missedList.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> buttons());

    Label hint =
        new Label(
            "A rule that calls something no grant covers is disabled until you answer. "
                + "Allow always adds a grant for exactly what was seen.");
    hint.setWrapText(true);
    VBox top = new VBox(6, hint, table, new HBox(8, once, always, deny));
    VBox.setVgrow(table, Priority.ALWAYS);
    Label missedTitle = new Label("Disabled rules and the events they missed");
    missedTitle.setStyle("-fx-font-weight: bold;");
    missedList.setPrefHeight(130);
    VBox bottom = new VBox(6, missedTitle, missedList, new HBox(8, replay, discard));
    VBox box = new VBox(12, top, bottom);
    VBox.setVgrow(top, Priority.ALWAYS);
    box.setPadding(new Insets(0));
    buttons();
    return framed(box);
  }

  @Override
  void refresh() {
    ask(
        new Request.Approvals(),
        Response.ApprovalList.class,
        list -> {
          List<Response.ApprovalList.Item> sorted = new ArrayList<>(list.approvals());
          sorted.sort((a, b) -> Long.compare(b.id(), a.id()));
          Long selected =
              table.getSelectionModel().getSelectedItem() == null
                  ? null
                  : table.getSelectionModel().getSelectedItem().id();
          rows.setAll(sorted);
          if (selected != null) {
            sorted.stream()
                .filter(a -> a.id() == selected)
                .findFirst()
                .ifPresent(a -> table.getSelectionModel().select(a));
          }
          missedCounts = list.missed();
          List<String> lines = new ArrayList<>();
          list.disabled()
              .forEach(
                  (rule, why) ->
                      lines.add(
                          rule
                              + " - "
                              + list.missed().getOrDefault(rule, 0)
                              + " event(s) missed - "
                              + why));
          list.missed()
              .forEach(
                  (rule, n) -> {
                    if (!list.disabled().containsKey(rule)) {
                      lines.add(
                          rule
                              + " - "
                              + n
                              + " event(s) missed, waiting to be replayed or discarded");
                    }
                  });
          missed.setAll(lines);
          buttons();
          clear();
        });
  }

  private Response.ApprovalList.Item selected() {
    return table.getSelectionModel().getSelectedItem();
  }

  private String selectedRule() {
    String line = missedList.getSelectionModel().getSelectedItem();
    return line == null ? null : line.substring(0, line.indexOf(" - "));
  }

  private void buttons() {
    Response.ApprovalList.Item item = selected();
    boolean pending = item != null && item.state().equals("PENDING");
    once.setDisable(!pending);
    always.setDisable(!pending);
    deny.setDisable(!pending);
    String rule = selectedRule();
    boolean any = rule != null && missedCounts.getOrDefault(rule, 0) > 0;
    replay.setDisable(!any);
    discard.setDisable(!any);
  }

  private void answer(String decision, String missed) {
    Response.ApprovalList.Item item = selected();
    if (item == null) {
      return;
    }
    ask(
        new Request.Answer(item.id(), decision, missed),
        Response.Done.class,
        done -> {
          said(done.message());
          refresh();
        });
  }

  /** "Allow always" has to say what to do with the events the rule missed. */
  private void askMissed(String decision) {
    Response.ApprovalList.Item item = selected();
    if (item == null) {
      return;
    }
    int choice =
        Prompts.current()
            .choose(
                "Allow always",
                "A grant will be added for "
                    + item.ruleId()
                    + " (layer "
                    + item.layer()
                    + ") to call "
                    + item.capability()
                    + " with "
                    + Format.args(item.args())
                    + ".\nThe events the rule missed meanwhile can be run now, or dropped.",
                List.of("Replay them", "Discard them"));
    if (choice == 0) {
      answer(decision, "replay");
    } else if (choice == 1) {
      answer(decision, "discard");
    }
  }

  private void missed(String action) {
    String rule = selectedRule();
    if (rule == null) {
      return;
    }
    confirm(
        (action.equals("replay") ? "Replay" : "Discard") + " the missed events of " + rule + "?",
        action.equals("replay")
            ? "They are run now, in order, if the rule may run."
            : "They are forgotten and will not be handled.",
        () ->
            ask(
                new Request.Missed(rule, action),
                Response.Done.class,
                done -> {
                  said(done.message());
                  refresh();
                }));
  }
}
