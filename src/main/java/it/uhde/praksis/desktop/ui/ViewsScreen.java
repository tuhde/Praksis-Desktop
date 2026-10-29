// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * The views of the ruleset: screens that layers describe and the daemon fills with data. This
 * screen only draws what the daemon resolved. The state of a view (for example the selected mail)
 * is kept here and sent with every request for the view, which is how a click on a row changes what
 * the other parts show.
 */
final class ViewsScreen extends Screen implements ViewRenderer.Host {
  /** The newest UI schema this program understands. */
  static final int SCHEMA = 1;

  private final ObservableList<Response.ViewList.ViewInfo> views =
      FXCollections.observableArrayList();
  final ListView<Response.ViewList.ViewInfo> list = new ListView<>(views);
  private final ScrollPane pane = new ScrollPane();
  private final Label status = new Label();
  private List<Response.CommandList.Command> commands = List.of();
  private final Map<String, Object> state = new LinkedHashMap<>();
  private String shownView;

  /** State for the view that is about to be opened (a reply opens the writing view with a mail). */
  private Map<String, Object> pendingState;

  /** The rendered view's top node, for tests. */
  Node shown;

  ViewsScreen(Link link) {
    super(link);
  }

  @Override
  String title() {
    return "Views";
  }

  @Override
  Set<String> topics() {
    return Set.of("events", "approvals");
  }

  @Override
  Node content() {
    list.setPlaceholder(new Label("No views."));
    list.setPrefWidth(200);
    list.setCellFactory(
        v ->
            new ListCell<>() {
              @Override
              protected void updateItem(Response.ViewList.ViewInfo info, boolean empty) {
                super.updateItem(info, empty);
                setText(
                    empty || info == null
                        ? null
                        : info.title()
                            + (info.schema() > SCHEMA ? "  (needs a newer program)" : ""));
              }
            });
    list.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> open(now));
    pane.setFitToWidth(true);
    Button reload = new Button("Refresh");
    reload.setOnAction(e -> reloadShown());
    VBox right = new VBox(6, new HBox(8, status, reload), pane);
    VBox.setVgrow(pane, Priority.ALWAYS);
    SplitPane split = new SplitPane(list, right);
    split.setDividerPositions(0.2);
    return framed(split);
  }

  @Override
  void refresh() {
    ask(new Request.Commands(), Response.CommandList.class, c -> commands = c.commands());
    ask(
        new Request.Views(),
        Response.ViewList.class,
        l -> {
          Response.ViewList.ViewInfo selected = list.getSelectionModel().getSelectedItem();
          views.setAll(l.views());
          if (selected != null) {
            l.views().stream()
                .filter(v -> v.id().equals(selected.id()))
                .findFirst()
                .ifPresent(v -> list.getSelectionModel().select(v));
          } else if (!l.views().isEmpty()) {
            list.getSelectionModel().select(0);
          }
          if (selected != null) {
            reloadShown();
          }
          clear();
        });
  }

  private void open(Response.ViewList.ViewInfo info) {
    state.clear();
    if (pendingState != null) {
      state.putAll(pendingState);
      pendingState = null;
    }
    shownView = null;
    shown = null;
    pane.setContent(null);
    if (info == null) {
      return;
    }
    if (info.schema() > SCHEMA) {
      failed(
          "The view '"
              + info.id()
              + "' is written for UI schema "
              + info.schema()
              + "; this program understands up to "
              + SCHEMA
              + ". Update Praksis Desktop.");
      return;
    }
    shownView = info.id();
    reloadShown();
  }

  /** Asks the daemon for the view with the state, and draws it. */
  void reloadShown() {
    String id = shownView;
    if (id == null) {
      return;
    }
    status.setText("Loading...");
    ask(
        new Request.ViewResolve(id, new LinkedHashMap<>(state), SCHEMA),
        Response.ResolvedView.class,
        view -> {
          if (!id.equals(shownView)) {
            return; // another view was opened meanwhile
          }
          shown = new ViewRenderer(this, state).render(view);
          pane.setContent(shown);
          status.setText("");
          clear();
        });
  }

  // ------------------------------------------------------------------ what the view asks for

  @Override
  public void select(
      String param, Object value, List<String> clear, Response.ViewComponent.Action then) {
    state.keySet().removeAll(clear);
    state.put(param, value);
    reloadShown();
    if (then != null) {
      act(then); // the view is drawn again when the command is done
    }
  }

  @Override
  public List<Response.CommandList.Command> commands() {
    return commands;
  }

  @Override
  public void act(Response.ViewComponent.Action action) {
    Response.CommandList.Command command =
        commands.stream().filter(c -> c.id().equals(action.command())).findFirst().orElse(null);
    Runnable go = () -> start(action.command(), action.args());
    // arguments that the view does not give are asked for in a form
    List<Response.CommandList.Param> missing =
        command == null
            ? List.of()
            : command.params().stream()
                .filter(p -> p.required() && !action.args().containsKey(p.name()))
                .toList();
    if (!missing.isEmpty()) {
      askFor(command, action.args());
      return;
    }
    if (action.confirm() != null) {
      confirm(action.label(), action.confirm(), go);
    } else if (command != null
        && (command.effect().equals("external") || command.effect().equals("destructive"))) {
      confirm(action.label(), "This command has the effect '" + command.effect() + "'.", go);
    } else {
      go.run();
    }
  }

  /**
   * Saves a file the view offers: the daemon fetches it into its private directory, the person
   * chooses where it goes, and the file is copied there. The file is never opened or run, and what
   * is left in the private directory is removed whatever the person decides.
   */
  @Override
  public void download(Response.ViewComponent.Download download) {
    String view = shownView;
    if (view == null) {
      return;
    }
    status.setText("Fetching " + download.filename() + "...");
    ask(
        new Request.Fetch(view, download.capability(), download.args(), download.filename()),
        Response.Fetched.class,
        fetched -> {
          status.setText("");
          java.nio.file.Path temporary = java.nio.file.Path.of(fetched.path());
          java.util.Optional<java.nio.file.Path> target =
              Prompts.current().saveAs("Save " + fetched.name(), fetched.name());
          if (target.isEmpty()) {
            discard(temporary);
            return;
          }
          Work.run(
              () -> {
                try {
                  java.nio.file.Files.copy(
                      temporary, target.get(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } finally {
                  discard(temporary);
                }
                return target.get();
              },
              saved -> said("Saved " + fetched.size() + " bytes to " + saved + "."),
              why -> failed("Could not save the file: " + why));
        });
  }

  private static void discard(java.nio.file.Path file) {
    try {
      java.nio.file.Files.deleteIfExists(file);
    } catch (java.io.IOException e) {
      // the daemon removes what is left after an hour
    }
  }

  @Override
  public void submit(String command, Map<String, Object> args, String thenOpen) {
    Response.CommandList.Command known =
        commands.stream().filter(c -> c.id().equals(command)).findFirst().orElse(null);
    Runnable go = () -> start(command, args, thenOpen, false);
    if (known != null
        && (known.effect().equals("external") || known.effect().equals("destructive"))) {
      confirm(
          known.title(),
          "This command has the effect '" + known.effect() + "': " + effectMeaning(known.effect()),
          go);
    } else {
      go.run();
    }
  }

  private static String effectMeaning(String effect) {
    return effect.equals("external")
        ? "it leaves this computer and cannot be taken back."
        : "it cannot be undone.";
  }

  /** Shows another view of the list, with this state. */
  @Override
  public void open(String view, Map<String, Object> params) {
    Response.ViewList.ViewInfo info =
        views.stream().filter(v -> v.id().equals(view)).findFirst().orElse(null);
    if (info == null) {
      failed("There is no view '" + view + "'.");
      return;
    }
    pendingState = new LinkedHashMap<>(params);
    if (list.getSelectionModel().getSelectedItem() == info) {
      open(info); // the same view again, with another state
    } else {
      list.getSelectionModel().select(info); // the listener opens it
    }
  }

  /** The widgets of a form talk to the daemon through these. */
  @Override
  public Forms.Env formEnv(Response.ViewComponent.Lookup lookup) {
    return env(shownView, lookup);
  }

  /** A form for the arguments that the view did not give. */
  private void askFor(Response.CommandList.Command command, Map<String, Object> given) {
    Forms.Form form = Forms.build(command.params(), given, env(shownView, null));
    List<String> names = new ArrayList<>();
    command.params().forEach(p -> names.add(p.name()));
    javafx.scene.control.Dialog<Map<String, Object>> dialog = new javafx.scene.control.Dialog<>();
    dialog.setTitle(command.title());
    dialog.getDialogPane().setContent(form.node());
    dialog
        .getDialogPane()
        .getButtonTypes()
        .addAll(javafx.scene.control.ButtonType.OK, javafx.scene.control.ButtonType.CANCEL);
    dialog.setResultConverter(
        type -> {
          if (type != javafx.scene.control.ButtonType.OK) {
            return null;
          }
          try {
            return form.collect().call();
          } catch (Exception e) {
            failed(String.valueOf(e.getMessage()));
            return null;
          }
        });
    dialog.showAndWait().ifPresent(args -> start(command.id(), args));
  }

  private void start(String command, Map<String, Object> args) {
    start(command, args, null, true);
  }

  /**
   * Starts a command and says how it went. {@code reload}: ask for the view again afterwards,
   * because its data has probably changed; a form does not, so that what a person has written is
   * not lost when a draft is saved.
   */
  private void start(String command, Map<String, Object> args, String thenOpen, boolean reload) {
    status.setText("Running " + command + "...");
    Commands.run(
        link(),
        command,
        args,
        outcome -> {
          status.setText("");
          if (Commands.succeeded(outcome)) {
            said(command + ": done.");
            if (thenOpen != null) {
              open(thenOpen, Map.of());
              return;
            }
          } else {
            failed(command + ": " + String.join("; ", Commands.lines(outcome)));
          }
          if (reload) {
            reloadShown(); // the data has probably changed
          }
        },
        why -> {
          status.setText("");
          failed(why);
        });
  }
}
