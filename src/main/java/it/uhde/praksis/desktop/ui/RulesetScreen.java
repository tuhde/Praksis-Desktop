// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.util.ArrayList;
import java.util.List;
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
 * The ruleset in use and the layers it comes from: every rule with who wrote it and why, the
 * parameters, the rules a layer turned off, and the layers with what they are pinned to. The layers
 * can be checked for newer commits and moved; a new pin is used after a restart of the daemon.
 */
final class RulesetScreen extends Screen {
  private final ObservableList<Response.EffectiveView.Rule> rules =
      FXCollections.observableArrayList();
  private final ObservableList<Response.LayerList.Layer> layers =
      FXCollections.observableArrayList();
  final TableView<Response.EffectiveView.Rule> ruleTable = Tables.of("No rules.");
  private final TableView<Response.LayerList.Layer> layerTable = Tables.of("No layers.");
  final TextArea detail = Screen.details();
  private final Label heading = new Label();
  private final Label restart = new Label();
  final Button update = new Button();

  RulesetScreen(Link link) {
    super(link);
  }

  @Override
  String title() {
    return "Ruleset";
  }

  @Override
  Set<String> topics() {
    return Set.of("shadow");
  }

  @Override
  Node content() {
    heading.setStyle("-fx-font-weight: bold;");
    restart.setStyle("-fx-text-fill: #8a6d00;");
    Tables.column(ruleTable, "Rule", 190, Response.EffectiveView.Rule::id);
    Tables.column(ruleTable, "Owner layer", 100, Response.EffectiveView.Rule::owner);
    Tables.column(ruleTable, "Written by", 100, Response.EffectiveView.Rule::author);
    Tables.column(ruleTable, "Triggered by", 190, Response.EffectiveView.Rule::trigger);
    Tables.column(ruleTable, "On trial", 70, r -> r.onTrial() ? "yes" : "");
    ruleTable.setItems(rules);
    ruleTable
        .getSelectionModel()
        .selectedItemProperty()
        .addListener((o, was, now) -> detail.setText(now == null ? "" : Format.rule(now)));

    Tables.column(layerTable, "Layer", 90, Response.LayerList.Layer::name);
    Tables.column(layerTable, "Comes from", 320, Response.LayerList.Layer::source);
    Tables.column(
        layerTable, "Pinned to", 100, l -> l.pinned() == null ? "" : l.pinned().substring(0, 10));
    Tables.column(
        layerTable,
        "",
        260,
        l ->
            (l.aiMaintained() ? "AI may propose changes  " : "")
                + (l.stale() ? "configuration differs from the pin  " : "")
                + (l.present() ? "" : "files not on disk"));
    layerTable.setItems(layers);
    layerTable.setPrefHeight(120);

    Button check = new Button("Check for updates");
    check.setOnAction(e -> update(true, false));
    update.setText("Update layers...");
    update.setOnAction(
        e ->
            confirm(
                "Move the layers to their latest commits?",
                "The new ruleset is checked first, and nothing is changed if it has problems or"
                    + " gives a rule access that no grant covers. The daemon uses the new pins"
                    + " after a restart.",
                () -> update(false, false)));
    Button verify = new Button("Check the ruleset");
    verify.setOnAction(
        e ->
            ask(
                new Request.Verify(false, 0, false, null),
                Response.Verification.class,
                v -> show("The checks on the ruleset in use", Format.verification(v))));

    SplitPane split = new SplitPane(ruleTable, detail);
    split.setOrientation(javafx.geometry.Orientation.VERTICAL);
    split.setDividerPositions(0.45);
    VBox box =
        new VBox(
            8,
            heading,
            restart,
            split,
            new Label("Layers"),
            layerTable,
            new HBox(8, check, update, verify));
    VBox.setVgrow(split, Priority.ALWAYS);
    return framed(box);
  }

  @Override
  void refresh() {
    ask(
        new Request.Effective(),
        Response.EffectiveView.class,
        view -> {
          Response.EffectiveView.Rule selected = ruleTable.getSelectionModel().getSelectedItem();
          rules.setAll(view.rules());
          if (selected != null) {
            view.rules().stream()
                .filter(r -> r.id().equals(selected.id()))
                .findFirst()
                .ifPresent(r -> ruleTable.getSelectionModel().select(r));
          }
          if (ruleTable.getSelectionModel().isEmpty() && !rules.isEmpty()) {
            ruleTable.getSelectionModel().select(0);
          }
          List<String> extra = new ArrayList<>();
          view.params().forEach(p -> extra.add(p.name() + " = " + p.value()));
          heading.setText(
              view.ruleset()
                  + " - "
                  + view.rules().size()
                  + " rules"
                  + (extra.isEmpty() ? "" : " - parameters: " + String.join(", ", extra)));
          restart.setText(
              view.pinsChanged()
                  ? "The pins now give another ruleset: restart the daemon to use it."
                  : "");
          view.disabled()
              .forEach(d -> extra.add("turned off by layer " + d.layer() + ": " + d.rule()));
          clear();
        });
    ask(new Request.Layers(), Response.LayerList.class, list -> layers.setAll(list.layers()));
  }

  private void update(boolean dryRun, boolean acceptNewAccess) {
    ask(
        new Request.LayersUpdate(dryRun, acceptNewAccess, null),
        Response.Lines.class,
        result -> {
          show(
              dryRun ? "Check for updates" : result.ok() ? "Layers updated" : "Not updated",
              result.lines());
          if (!dryRun
              && !result.ok()
              && !acceptNewAccess
              && result.lines().stream().anyMatch(l -> l.contains("--accept-new-access"))) {
            confirm(
                "Update anyway?",
                "Some rules would get access that no grant covers. Their calls stay denied until"
                    + " you grant them. Move the pins anyway?",
                () -> update(false, true));
          }
          refresh();
        });
  }
}
