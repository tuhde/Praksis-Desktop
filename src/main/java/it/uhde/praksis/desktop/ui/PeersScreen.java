// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.util.List;
import java.util.Set;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * The other daemons this one is connected to (a company's, or another identity's): who they are,
 * whether they can be reached, and what they offer under their name ({@code acme/invoice}), with
 * what cannot be used marked and why. A person pins a set of a peer here so that a grant can name
 * it, approves the change when the peer alters the set, and answers the requests that a peer causes
 * (a new function to accept). Everything that comes from a peer is shown as text.
 */
final class PeersScreen extends Screen {
  private final ObservableList<Response.PeerOverview.PeerInfo> peers =
      FXCollections.observableArrayList();
  private final ObservableList<Response.PeerOverview.Entry> entries =
      FXCollections.observableArrayList();
  private final ObservableList<Response.RemoteRequestList.Item> requests =
      FXCollections.observableArrayList();
  final TableView<Response.PeerOverview.PeerInfo> peerTable = Tables.of("No other daemons.");
  final TableView<Response.PeerOverview.Entry> entryTable = Tables.of("Nothing is offered.");
  final TableView<Response.RemoteRequestList.Item> requestTable = Tables.of("No requests.");
  private final Label own = new Label();
  final Button pin = new Button("Pin the set");
  final Button accept = new Button("Accept the change");
  final Button unpin = new Button("Remove the pin");
  final Button approve = new Button("Approve");
  final Button refuse = new Button("Refuse");

  PeersScreen(Link link) {
    super(link);
  }

  @Override
  String title() {
    return "Peers";
  }

  @Override
  Set<String> topics() {
    return Set.of("remote", "catalog", "approvals");
  }

  @Override
  Node content() {
    Tables.column(peerTable, "Name", 110, Response.PeerOverview.PeerInfo::name);
    Tables.column(peerTable, "Key", 170, Response.PeerOverview.PeerInfo::fingerprint);
    Tables.column(peerTable, "State", 110, Response.PeerOverview.PeerInfo::state);
    Tables.column(
        peerTable,
        "Catalog",
        230,
        p ->
            p.fetched() == null ? "none" : p.fetched() + (p.stale() ? "  (kept from before)" : ""));
    Tables.column(peerTable, "Reads accepted", 110, p -> p.standingRead() ? "safe reads" : "ask");
    peerTable.setItems(peers);
    peerTable
        .getSelectionModel()
        .selectedItemProperty()
        .addListener((o, was, now) -> entries.setAll(now == null ? List.of() : now.entries()));

    Tables.column(entryTable, "Kind", 90, Response.PeerOverview.Entry::kind);
    Tables.column(entryTable, "Name", 220, Response.PeerOverview.Entry::name);
    Tables.column(entryTable, "Detail", 220, e -> e.detail() == null ? "" : e.detail());
    Tables.column(entryTable, "State", 110, Response.PeerOverview.Entry::state);
    Tables.column(entryTable, "Why", 300, e -> e.why() == null ? "" : e.why());
    entryTable.setItems(entries);
    entryTable
        .getSelectionModel()
        .selectedItemProperty()
        .addListener((o, was, now) -> enablePins(now));
    pin.setOnAction(e -> pinAction("pin"));
    accept.setOnAction(e -> pinAction("accept"));
    unpin.setOnAction(e -> pinAction("unpin"));
    enablePins(null);

    Tables.column(requestTable, "#", 50, r -> String.valueOf(r.id()));
    Tables.column(requestTable, "Peer", 90, Response.RemoteRequestList.Item::peer);
    Tables.column(requestTable, "About", 220, Response.RemoteRequestList.Item::subject);
    Tables.column(requestTable, "State", 90, Response.RemoteRequestList.Item::state);
    Tables.column(requestTable, "Detail", 360, r -> String.valueOf(r.detail()));
    requestTable.setItems(requests);
    requestTable
        .getSelectionModel()
        .selectedItemProperty()
        .addListener(
            (o, was, now) -> {
              boolean open = now != null && now.state().equals("PENDING");
              approve.setDisable(!open);
              refuse.setDisable(!open);
            });
    approve.setDisable(true);
    refuse.setDisable(true);
    approve.setOnAction(e -> answer("approve"));
    refuse.setOnAction(e -> answer("refuse"));

    Label offers = new Label("What the selected peer offers");
    offers.setStyle("-fx-font-weight: bold;");
    Label asks = new Label("What the peers ask of you");
    asks.setStyle("-fx-font-weight: bold;");
    VBox box =
        new VBox(
            8,
            own,
            peerTable,
            offers,
            entryTable,
            new HBox(8, pin, accept, unpin),
            asks,
            requestTable,
            new HBox(8, approve, refuse));
    VBox.setVgrow(peerTable, Priority.SOMETIMES);
    VBox.setVgrow(entryTable, Priority.ALWAYS);
    VBox.setVgrow(requestTable, Priority.SOMETIMES);
    return framed(box);
  }

  private void enablePins(Response.PeerOverview.Entry e) {
    boolean set = e != null && e.kind().equals("set");
    boolean pinned = e != null && e.kind().equals("pin");
    pin.setDisable(!set);
    accept.setDisable(!(pinned && e.state().equals("changed")));
    unpin.setDisable(!pinned);
  }

  @Override
  void refresh() {
    ask(
        new Request.Peers(),
        Response.PeerOverview.class,
        overview -> {
          String selected =
              peerTable.getSelectionModel().getSelectedItem() == null
                  ? null
                  : peerTable.getSelectionModel().getSelectedItem().name();
          own.setText(
              "The key of this daemon, to read out to the other side: " + overview.fingerprint());
          peers.setAll(overview.peers());
          for (int i = 0; i < peers.size(); i++) {
            if (peers.get(i).name().equals(selected)) {
              peerTable.getSelectionModel().select(i);
            }
          }
          clear();
        });
    ask(
        new Request.RemoteRequests(),
        Response.RemoteRequestList.class,
        list -> requests.setAll(list.requests()));
  }

  /** The set or pin that is selected, as the peer's own name for the set. */
  private String[] selectedSet() {
    var peer = peerTable.getSelectionModel().getSelectedItem();
    var entry = entryTable.getSelectionModel().getSelectedItem();
    if (peer == null || entry == null) {
      return null;
    }
    String prefix = peer.name() + "/";
    return new String[] {peer.name(), entry.name().substring(prefix.length())};
  }

  private void pinAction(String action) {
    String[] target = selectedSet();
    if (target == null) {
      return;
    }
    String what =
        switch (action) {
          case "pin" ->
              "Grants that name "
                  + target[0]
                  + "/"
                  + target[1]
                  + " will cover exactly the members it has now.";
          case "accept" ->
              "Grants that name "
                  + target[0]
                  + "/"
                  + target[1]
                  + " will cover the members "
                  + target[0]
                  + " offers now.";
          default -> "Grants that name " + target[0] + "/" + target[1] + " will cover nothing.";
        };
    confirm(
        action.equals("unpin")
            ? "Remove the pin " + target[0] + "/" + target[1] + "?"
            : "Pin " + target[0] + "/" + target[1] + "?",
        what,
        () ->
            ask(
                new Request.PinSet(target[0], target[1], action),
                Response.Done.class,
                done -> {
                  said(done.message());
                  refresh();
                }));
  }

  private void answer(String decision) {
    Response.RemoteRequestList.Item item = requestTable.getSelectionModel().getSelectedItem();
    if (item == null) {
      return;
    }
    confirm(
        (decision.equals("approve") ? "Approve" : "Refuse") + " request #" + item.id() + "?",
        item.peer() + " asks about " + item.subject() + ": " + item.detail(),
        () ->
            ask(
                new Request.RemoteAnswer(item.id(), decision),
                Response.Done.class,
                done -> {
                  said(done.message());
                  refresh();
                }));
  }
}
