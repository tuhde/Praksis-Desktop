// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.Identities;
import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.util.List;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Lists the identities with their colour and whether their daemon answers, and opens a window for
 * the one the person picks. Each window connects to its daemon itself; this list relays nothing.
 */
final class IdentityPicker {
  private final VBox root = new VBox(8);

  /**
   * @param open called with the identity to open
   */
  IdentityPicker(List<Identities.Identity> identities, Consumer<Identities.Identity> open) {
    root.setPadding(new Insets(14));
    Label title = new Label("Which identity?");
    title.setStyle("-fx-font-weight: bold;");
    root.getChildren().add(title);
    for (Identities.Identity identity : identities) {
      Label chip = new Label(" ");
      chip.setMinWidth(14);
      chip.setStyle("-fx-background-color: " + identity.colour() + ";");
      Label name = new Label(identity.name());
      name.setStyle("-fx-font-weight: bold;");
      Label state = new Label("…");
      Region gap = new Region();
      HBox.setHgrow(gap, Priority.ALWAYS);
      Button button = new Button("Open");
      button.setOnAction(e -> open.accept(identity));
      root.getChildren()
          .add(new HBox(10, chip, name, new Label(identity.home().toString()), gap, state, button));
      Work.run(() -> answers(identity), state::setText, e -> state.setText("not running"));
    }
    if (identities.size() > 1) {
      Button all = new Button("Open all");
      all.setOnAction(e -> identities.forEach(open));
      root.getChildren().add(all);
    }
  }

  Parent root() {
    return root;
  }

  /** Whether the daemon of an identity answers, and as which identity. */
  private static String answers(Identities.Identity identity) throws Exception {
    Response r = Link.to(identity.socket()).ask(new Request.Status());
    if (r instanceof Response.StatusReport s) {
      if (s.identity() != null && !s.identity().equals(identity.name())) {
        return "answers as '" + s.identity() + "'!";
      }
      return "running";
    }
    return "not running";
  }
}
