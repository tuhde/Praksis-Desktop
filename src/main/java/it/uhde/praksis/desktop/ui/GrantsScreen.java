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
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * What is allowed: the grants of {@code policy.toml} and the credential bindings (never the
 * secrets). A grant can be revoked here; the file is edited by hand and read again with Reload.
 */
final class GrantsScreen extends Screen {
  private final ObservableList<Response.GrantList.Item> grants =
      FXCollections.observableArrayList();
  private final ObservableList<Response.GrantList.Credential> credentials =
      FXCollections.observableArrayList();
  final TableView<Response.GrantList.Item> grantTable = Tables.of("Nothing is allowed.");
  private final TableView<Response.GrantList.Credential> credentialTable =
      Tables.of("No credential bindings.");
  final Button revoke = new Button("Revoke");
  private final Button reload = new Button("Read policy.toml again");

  GrantsScreen(Link link) {
    super(link);
  }

  @Override
  String title() {
    return "Grants";
  }

  @Override
  Set<String> topics() {
    return Set.of("audit");
  }

  @Override
  Node content() {
    Tables.column(grantTable, "Id", 150, Response.GrantList.Item::id);
    Tables.column(grantTable, "Layer", 90, Response.GrantList.Item::layer);
    Tables.column(grantTable, "May call", 140, Response.GrantList.Item::capability);
    Tables.column(grantTable, "Only with", 300, g -> Format.args(g.args()));
    Tables.column(grantTable, "Note", 240, g -> g.note() == null ? "" : g.note());
    grantTable.setItems(grants);
    grantTable
        .getSelectionModel()
        .selectedItemProperty()
        .addListener((o, was, now) -> revoke.setDisable(now == null));
    revoke.setDisable(true);
    revoke.setOnAction(e -> revoke());
    reload.setOnAction(
        e ->
            ask(
                new Request.Reload(),
                Response.Done.class,
                done -> {
                  said(done.message());
                  refresh();
                }));

    Tables.column(credentialTable, "Name", 150, Response.GrantList.Credential::name);
    Tables.column(credentialTable, "Asked for by", 260, c -> String.join(", ", c.components()));
    Tables.column(
        credentialTable, "From the command", 160, Response.GrantList.Credential::executable);
    Tables.column(credentialTable, "Note", 240, c -> c.note() == null ? "" : c.note());
    credentialTable.setItems(credentials);

    Label credentialTitle = new Label("Credential bindings (the secrets are never shown)");
    credentialTitle.setStyle("-fx-font-weight: bold;");
    VBox box =
        new VBox(8, grantTable, new HBox(8, revoke, reload), credentialTitle, credentialTable);
    VBox.setVgrow(grantTable, Priority.ALWAYS);
    VBox.setVgrow(credentialTable, Priority.SOMETIMES);
    return framed(box);
  }

  @Override
  void refresh() {
    ask(
        new Request.Grants(),
        Response.GrantList.class,
        list -> {
          grants.setAll(list.grants());
          credentials.setAll(list.credentials());
          clear();
        });
  }

  private void revoke() {
    Response.GrantList.Item grant = grantTable.getSelectionModel().getSelectedItem();
    if (grant == null) {
      return;
    }
    confirm(
        "Revoke the grant " + grant.id() + "?",
        "Layer "
            + grant.layer()
            + " may no longer call "
            + grant.capability()
            + " with "
            + Format.args(grant.args())
            + ". Rules that need it are disabled at their next call.",
        () ->
            ask(
                new Request.Revoke(grant.id()),
                Response.Done.class,
                done -> {
                  said(done.message());
                  refresh();
                }));
  }
}
