// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.Home;
import it.uhde.praksis.desktop.link.Approvals;
import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.desktop.link.Notifier;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.stage.Stage;

/**
 * The window. It shows the state of the connection to the daemon, a banner when requests for
 * permissions wait, and the overview of the daemon. It holds no rules and no credentials and does
 * nothing the daemon does not describe; later screens are added as tabs.
 */
public final class App extends Application {
  private Link link;
  private final Overview model = new Overview();

  @Override
  public void start(Stage stage) {
    Path home = Home.find(getParameters().getNamed().get("home"));
    Path socket = Home.socket(home);
    link = Link.to(socket);

    stage.setTitle("Praksis");
    stage.setScene(new Scene(root(socket), 900, 560));
    stage.show();

    link.addListener(
        new Link.Listener() {
          @Override
          public void state(Link.State state, String detail) {
            Platform.runLater(() -> model.connection(state, detail));
          }

          @Override
          public void status(Response.StatusReport status) {
            Platform.runLater(() -> model.status(status));
          }

          @Override
          public void changed(List<String> topics) {
            // the numbers on the overview follow events and the log
            try {
              if (link.ask(new Request.Status()) instanceof Response.StatusReport s) {
                Platform.runLater(() -> model.status(s));
              }
            } catch (IOException e) {
              // the link reports a lost connection itself
            }
          }
        });
    link.addListener(
        new Approvals(
            link, Notifier.desktop(), waiting -> Platform.runLater(() -> model.requests(waiting))));
    link.start();
  }

  @Override
  public void stop() {
    if (link != null) {
      link.close();
    }
  }

  private BorderPane root(Path socket) {
    Circle light = new Circle(7, Color.GRAY);
    Label stateText = new Label();
    Label summary = new Label();
    summary.textProperty().bind(model.summary);
    HBox bar = new HBox(8, light, stateText, summary);
    bar.setPadding(new Insets(8, 12, 8, 12));
    model.state.addListener(
        (o, was, now) -> {
          light.setFill(
              switch (now) {
                case CONNECTED -> Color.web("#2e9e4f");
                case CONNECTING -> Color.web("#d9a300");
                case DISCONNECTED -> Color.web("#c0392b");
                case INCOMPATIBLE -> Color.web("#c0392b");
              });
          stateText.setText(Overview.describe(now, model.detail.get(), socket.toString()));
        });
    stateText.setText(Overview.describe(model.state.get(), "", socket.toString()));

    Label banner = new Label();
    banner.textProperty().bind(model.banner);
    banner.setStyle("-fx-background-color: #fff3cd; -fx-padding: 8 12 8 12;");
    banner.setMaxWidth(Double.MAX_VALUE);
    banner.visibleProperty().bind(model.bannerVisible);
    banner.managedProperty().bind(model.bannerVisible);

    TabPane tabs = new TabPane(new Tab("Overview", overview()));
    tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);

    BorderPane root = new BorderPane();
    root.setTop(new VBox(bar, banner));
    root.setCenter(tabs);
    return root;
  }

  private GridPane overview() {
    GridPane grid = new GridPane();
    grid.setPadding(new Insets(16));
    grid.setHgap(16);
    grid.setVgap(8);
    row(grid, 0, "Daemon (process)", model.pid);
    row(grid, 1, "Started", model.startedAt);
    row(grid, 2, "Ruleset", model.ruleset);
    row(grid, 3, "Modules", model.modules);
    row(grid, 4, "Events waiting", model.eventsWaiting);
    row(grid, 5, "Requests for permissions waiting", model.requestsWaiting);
    row(grid, 6, "Protocol", model.protocol);
    return grid;
  }

  private static void row(
      GridPane grid, int index, String label, javafx.beans.value.ObservableValue<String> value) {
    Label name = new Label(label);
    name.setStyle("-fx-font-weight: bold;");
    Label text = new Label();
    text.textProperty().bind(value);
    grid.add(name, 0, index);
    grid.add(text, 1, index);
  }
}
