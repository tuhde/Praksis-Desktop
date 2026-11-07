// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.ClaudeConfig;
import it.uhde.praksis.desktop.EngineLoader;
import it.uhde.praksis.desktop.Identities;
import it.uhde.praksis.desktop.link.Approvals;
import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.desktop.link.Notifier;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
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

/**
 * The contents of the window: the state of the connection to the daemon, a banner when requests for
 * permissions wait, the overview and the screens as tabs. It holds no rules and no credentials and
 * does nothing the daemon does not describe. {@link App} puts it into a stage; tests put it into
 * one of their own.
 */
final class MainWindow {
  final Link link;
  final Overview model = new Overview();
  final BorderPane root;
  List<Screen> screens = List.of();
  TabPane tabs;
  private boolean proposalsLoaded;
  private final Identities.Identity identity;
  private ClaudeTab claude;

  /** The window of the daemon at this socket; the connection starts with {@link #start}. */
  MainWindow(Path socket, Notifier notifier, String first) {
    this(socket, notifier, first, null);
  }

  /**
   * The window of one identity: its name and colour are on top of the window, in its title, in
   * every confirmation and in every notification, so that nothing is approved or sent as the wrong
   * one.
   */
  MainWindow(Path socket, Notifier notifier, String first, Identities.Identity identity) {
    this.link = Link.to(socket);
    this.identity = identity;
    if (identity != null) {
      link.identity(identity.name());
      Notifier plain = notifier;
      notifier = (title, body) -> plain.notify(title + " (" + identity.name() + ")", body);
    }
    this.root = root(socket, first);
    link.addListener(
        new Link.Listener() {
          @Override
          public void state(Link.State state, String detail) {
            Platform.runLater(
                () -> {
                  model.connection(state, detail);
                  if (state == Link.State.CONNECTED) {
                    // proposals fetch from git, so they are asked for when the tab is opened
                    proposalsLoaded = false;
                    screens.stream()
                        .filter(s -> !(s instanceof ProposalsScreen))
                        .forEach(Screen::refresh);
                  }
                });
          }

          @Override
          public void status(Response.StatusReport status) {
            Platform.runLater(() -> model.status(status));
          }

          @Override
          public void changed(List<String> topics) {
            Platform.runLater(
                () ->
                    screens.stream()
                        .filter(s -> s.topics().stream().anyMatch(topics::contains))
                        .forEach(Screen::refresh));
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
        new Approvals(link, notifier, waiting -> Platform.runLater(() -> model.requests(waiting))));
  }

  /** The title for the stage. */
  String title() {
    return identity == null ? "Praksis" : "Praksis: " + identity.name();
  }

  /** The scene to put into a stage. */
  Scene scene() {
    return new Scene(root, 1100, 680);
  }

  /** Connects to the daemon. */
  void start() {
    link.start();
  }

  /** Closes the connection (and the conversation with a model, if one was started). */
  void close() {
    if (claude != null) {
      claude.close();
    }
    link.close();
  }

  private BorderPane root(Path socket, String first) {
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

    screens =
        List.of(
            new RequestsScreen(link),
            new RulesetScreen(link),
            new ShadowScreen(link),
            new GrantsScreen(link),
            new LogScreen(link),
            new CommandsScreen(link),
            new EntitiesScreen(link),
            new PeersScreen(link),
            new AgentScreen(link),
            new HelpScreen(link),
            new ViewsScreen(link),
            new ProposalsScreen(link));
    tabs = new TabPane(new Tab("Overview", overview()));
    tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
    for (Screen screen : screens) {
      Tab tab = new Tab(screen.title(), screen.content());
      if (screen instanceof RequestsScreen) {
        model.requestsWaiting.addListener(
            (o, was, now) ->
                tab.setText(now.equals("0") ? screen.title() : screen.title() + " (" + now + ")"));
      }
      if (screen instanceof ProposalsScreen) {
        tab.setOnSelectionChanged(
            e -> {
              if (tab.isSelected() && !proposalsLoaded && link.state() == Link.State.CONNECTED) {
                proposalsLoaded = true;
                screen.refresh();
              }
            });
      }
      tabs.getTabs().add(tab);
      if (screen instanceof AgentScreen) {
        claudeTab().ifPresent(c -> tabs.getTabs().add(c.tab()));
      }
    }

    // a view can ask for a screen by its name (the title of its tab)
    screens.stream()
        .filter(s -> s instanceof ViewsScreen)
        .map(s -> (ViewsScreen) s)
        .forEach(
            views ->
                views.screenOpener =
                    name ->
                        tabs.getTabs().stream()
                            .filter(
                                t -> t.getText().replaceAll(" \\(.*", "").equalsIgnoreCase(name))
                            .findFirst()
                            .ifPresent(t -> tabs.getSelectionModel().select(t)));
    if (first != null) {
      tabs.getSelectionModel().select(Integer.parseInt(first));
    }
    BorderPane root = new BorderPane();
    VBox top = new VBox(bar, banner);
    if (identity != null) {
      Label who = new Label(identity.name());
      who.setStyle(
          "-fx-background-color: "
              + identity.colour()
              + "; -fx-text-fill: white; -fx-font-weight: bold; -fx-padding: 4 12 4 12;");
      who.setMaxWidth(Double.MAX_VALUE);
      top.getChildren().add(0, who);
    }
    root.setTop(top);
    root.setCenter(tabs);
    return root;
  }

  /**
   * The tab for the conversation with a model, if the person has configured it: a file {@code
   * claude.toml} (or {@code claude-NAME.toml}) next to {@code identities.toml}. The engine is a jar
   * of its own that is loaded when the tab is first chosen.
   */
  private java.util.Optional<ClaudeTab> claudeTab() {
    java.nio.file.Path directory = Identities.file().getParent();
    String name = identity == null ? null : identity.name();
    java.util.Optional<java.nio.file.Path> file = ClaudeConfig.find(directory, name);
    if (file.isEmpty()) {
      return java.util.Optional.empty();
    }
    claude =
        new ClaudeTab(
            name,
            listener -> {
              java.nio.file.Path jar;
              try {
                jar =
                    ClaudeConfig.engineJar(
                            file.get(), java.nio.file.Path.of(System.getProperty("user.home")))
                        .orElseThrow(
                            () ->
                                new it.uhde.praksis.shell.api.EngineException(
                                    "there is no engine: install it with './mvnw install' in"
                                        + " Praksis-Shell, or name it with engine = ... in "
                                        + file.get()));
              } catch (IOException e) {
                throw new it.uhde.praksis.shell.api.EngineException(
                    "cannot read " + file.get() + ": " + e.getMessage(), e);
              }
              return EngineLoader.provider(jar).open(file.get(), System::getenv, listener);
            });
    return java.util.Optional.of(claude);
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
