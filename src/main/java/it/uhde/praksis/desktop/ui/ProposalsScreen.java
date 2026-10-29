// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.util.ArrayList;
import java.util.List;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Changes that an AI proposes as branches of a layer: who made which commits and why, the checks,
 * the tier and the replay. Approving names the commit that was looked at, so a branch that moved is
 * not approved; Praksis pins the layer to it and never merges or pushes.
 */
final class ProposalsScreen extends Screen {
  private final ObservableList<Response.ProposalList.Proposal> proposals =
      FXCollections.observableArrayList();
  final TableView<Response.ProposalList.Proposal> table = Tables.of("No proposals.");
  final TextArea detail = Screen.details();
  private final Label note = new Label();
  final Button approve = new Button("Approve this commit");
  final Button reject = new Button("Reject...");
  private final CheckBox withoutShadow = new CheckBox("even though shadow mode is off");
  private Response.ProposalDetail shown;

  ProposalsScreen(Link link) {
    super(link);
  }

  @Override
  String title() {
    return "Proposals";
  }

  @Override
  Node content() {
    Tables.column(table, "Proposal", 220, Response.ProposalList.Proposal::name);
    Tables.column(table, "Commit", 110, p -> p.commit().substring(0, 10));
    Tables.column(table, "Commits", 70, p -> String.valueOf(p.commits().size()));
    Tables.column(
        table, "Latest", 380, p -> p.commits().isEmpty() ? "" : p.commits().get(0).subject());
    table.setItems(proposals);
    table.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> select(now));
    approve.setDisable(true);
    reject.setDisable(true);
    approve.setOnAction(e -> approve());
    reject.setOnAction(e -> reject());
    Button reload = new Button("Look for proposals");
    reload.setOnAction(e -> refresh());

    SplitPane split = new SplitPane(table, detail);
    split.setOrientation(javafx.geometry.Orientation.VERTICAL);
    split.setDividerPositions(0.45);
    VBox box = new VBox(8, note, split, new HBox(8, approve, withoutShadow, reject, reload));
    VBox.setVgrow(split, Priority.ALWAYS);
    return framed(box);
  }

  @Override
  void refresh() {
    ask(
        new Request.Proposals(),
        Response.ProposalList.class,
        list -> {
          proposals.setAll(list.proposals());
          if (!proposals.isEmpty()) {
            table.getSelectionModel().select(0);
          }
          note.setText(list.note() == null ? "" : list.note());
          shown = null;
          detail.setText(
              list.proposals().isEmpty() ? "" : "Select a proposal to see what it changes.");
          approve.setDisable(true);
          reject.setDisable(true);
          clear();
        });
  }

  private void select(Response.ProposalList.Proposal p) {
    shown = null;
    approve.setDisable(true);
    reject.setDisable(p == null);
    if (p == null) {
      detail.setText("");
      return;
    }
    detail.setText("Checking " + p.name() + " (tests, access, replay)...");
    ask(
        new Request.ProposalShow(p.name()),
        Response.ProposalDetail.class,
        d -> {
          if (table.getSelectionModel().getSelectedItem() == null
              || !table.getSelectionModel().getSelectedItem().name().equals(p.name())) {
            return; // another proposal was selected meanwhile
          }
          shown = d;
          List<String> lines = new ArrayList<>(Format.commits(d.proposal()));
          lines.add("");
          lines.addAll(Format.verification(d.verification()));
          detail.setText(String.join("\n", lines));
          approve.setDisable(d.verification().errors() > 0);
        });
  }

  private void approve() {
    Response.ProposalDetail d = shown;
    if (d == null) {
      return;
    }
    String short10 = d.proposal().commit().substring(0, 10);
    confirm(
        "Approve " + d.proposal().name() + " at " + short10 + "?",
        "The layer is pinned to this commit and the daemon uses it after a restart. Praksis does"
            + " not merge or push: merge the branch yourself, or the next update moves the pin"
            + " back.",
        () ->
            ask(
                new Request.ProposalApprove(
                    d.proposal().name(), short10, withoutShadow.isSelected()),
                Response.Lines.class,
                result -> {
                  show(result.ok() ? "Approved" : "Not approved", result.lines());
                  refresh();
                }));
  }

  private void reject() {
    Response.ProposalList.Proposal p = table.getSelectionModel().getSelectedItem();
    if (p == null) {
      return;
    }
    input("Reject " + p.name(), "Why:")
        .ifPresent(
            reason ->
                ask(
                    new Request.ProposalReject(p.name(), reason),
                    Response.Lines.class,
                    result -> {
                      said(String.join(" ", result.lines()));
                      refresh();
                    }));
  }
}
