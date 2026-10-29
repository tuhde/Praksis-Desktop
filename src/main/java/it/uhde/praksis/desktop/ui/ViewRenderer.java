// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.protocol.Response;
import it.uhde.praksis.protocol.Response.ViewComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Draws a resolved view. The description holds values only: nothing here evaluates an expression or
 * asks for data. What a person does comes back through the {@link Host}: a click on a row sets a
 * view parameter, a button starts a command, a form starts one with the arguments typed in. A part
 * of a type this program does not know, from a daemon that is newer, is shown as such and the rest
 * of the view still works.
 */
final class ViewRenderer {
  /** What the drawn view can ask for. */
  interface Host {
    /**
     * The person selected something: set the view parameter, put the parameters in {@code clear}
     * back to their defaults, and ask for the view again. If {@code then} is not null, that command
     * is started as well.
     */
    void select(String param, Object value, List<String> clear, ViewComponent.Action then);

    /** The person pressed a button of a row or of the view. */
    void act(ViewComponent.Action action);

    /** The person filled in a form and pressed its button. */
    void submit(String command, Map<String, Object> args);

    /** The commands of the daemon, to make forms from. */
    List<Response.CommandList.Command> commands();
  }

  private final Host host;
  private final Map<String, Object> state;
  private boolean selecting;

  ViewRenderer(Host host, Map<String, Object> state) {
    this.host = host;
    this.state = state;
  }

  Node render(Response.ResolvedView view) {
    VBox box = new VBox(10);
    box.setPadding(new Insets(8));
    Label heading = new Label(view.title());
    heading.setStyle("-fx-font-weight: bold; -fx-font-size: 140%;");
    box.getChildren().add(heading);
    for (String warning : view.warnings()) {
      Label w = new Label("! " + warning);
      w.setWrapText(true);
      w.setStyle("-fx-text-fill: #8a6d00;");
      box.getChildren().add(w);
    }
    for (ViewComponent c : view.components()) {
      Node node = component(c);
      VBox.setVgrow(node, Priority.SOMETIMES);
      box.getChildren().add(node);
    }
    return box;
  }

  Node component(ViewComponent c) {
    if (c.error() != null) {
      Label l = new Label(c.type() + ": " + c.error());
      l.setStyle("-fx-text-fill: #b03a2e;");
      l.setWrapText(true);
      return l;
    }
    Node node = part(c);
    if (c.width() != null && node instanceof javafx.scene.layout.Region region) {
      region.setMinWidth(c.width());
      region.setPrefWidth(c.width());
      region.setMaxWidth(c.width());
    }
    return node;
  }

  private Node part(ViewComponent c) {
    return switch (c.type()) {
      case "text" -> text(c);
      case "table" -> table(c);
      case "list" -> list(c);
      case "detail" -> detail(c);
      case "button" -> button(c);
      case "form" -> form(c);
      case "input" -> input(c);
      case "row" -> container(c, new HBox(12));
      case "column" -> container(c, new VBox(10));
      default -> {
        Label l =
            new Label("[a part of the type '" + c.type() + "' that this program does not know]");
        l.setStyle("-fx-text-fill: #777777;");
        yield l;
      }
    };
  }

  private Node container(ViewComponent c, javafx.scene.layout.Pane pane) {
    for (ViewComponent child : c.children()) {
      Node node = component(child);
      HBox.setHgrow(node, child.width() == null ? Priority.ALWAYS : Priority.NEVER);
      VBox.setVgrow(node, Priority.SOMETIMES);
      pane.getChildren().add(node);
    }
    return pane;
  }

  private Node text(ViewComponent c) {
    Label l = new Label(c.text() == null ? "" : c.text());
    l.setWrapText(true);
    String style = c.style() == null ? "normal" : c.style();
    l.setStyle(
        switch (style) {
          case "title" -> "-fx-font-weight: bold; -fx-font-size: 120%;";
          case "muted" -> "-fx-text-fill: #777777;";
          case "code" -> "-fx-font-family: monospace;";
          default -> "";
        });
    return l;
  }

  private Node table(ViewComponent c) {
    TableView<ViewComponent.Row> table = new TableView<>();
    table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_SUBSEQUENT_COLUMNS);
    table.setPlaceholder(new Label(c.empty() == null ? "Nothing to show." : c.empty()));
    for (int i = 0; i < c.columns().size(); i++) {
      int index = i;
      ViewComponent.Column column = c.columns().get(i);
      TableColumn<ViewComponent.Row, String> col = new TableColumn<>(column.title());
      col.setCellValueFactory(
          r ->
              new javafx.beans.property.ReadOnlyStringWrapper(
                  CellFormat.format(r.getValue().cells().get(index), column.format())));
      table.getColumns().add(col);
    }
    boolean actions = c.rows().stream().anyMatch(r -> !r.actions().isEmpty());
    if (actions) {
      TableColumn<ViewComponent.Row, ViewComponent.Row> col = new TableColumn<>("");
      col.setCellValueFactory(r -> new ReadOnlyObjectWrapper<>(r.getValue()));
      col.setCellFactory(column -> new ActionCell());
      col.setSortable(false);
      table.getColumns().add(col);
    }
    table.setRowFactory(
        t ->
            new javafx.scene.control.TableRow<>() {
              @Override
              protected void updateItem(ViewComponent.Row row, boolean empty) {
                super.updateItem(row, empty);
                setStyle(!empty && row != null && row.emphasis() ? "-fx-font-weight: bold;" : "");
              }
            });
    table.getItems().setAll(c.rows());
    if (c.width() == null) {
      table.setPrefWidth(640);
    }
    selectable(c, table.getSelectionModel(), table.getItems());
    table.setPrefHeight(Math.max(120, Math.min(400, 40 + 26 * c.rows().size())));
    return table;
  }

  private Node list(ViewComponent c) {
    ListView<ViewComponent.Row> list = new ListView<>();
    list.setPlaceholder(new Label(c.empty() == null ? "Nothing to show." : c.empty()));
    list.setCellFactory(
        v ->
            new ListCell<>() {
              @Override
              protected void updateItem(ViewComponent.Row row, boolean empty) {
                super.updateItem(row, empty);
                if (empty || row == null) {
                  setGraphic(null);
                  return;
                }
                Label title = new Label(String.valueOf(row.cells().get(0)));
                title.setStyle(row.emphasis() ? "-fx-font-weight: bold;" : "");
                Label sub =
                    new Label(String.valueOf(row.cells().size() > 1 ? row.cells().get(1) : ""));
                sub.setStyle("-fx-text-fill: #777777;");
                VBox text = new VBox(2, title, sub);
                HBox.setHgrow(text, Priority.ALWAYS);
                HBox line = new HBox(8, text);
                line.setAlignment(Pos.CENTER_LEFT);
                for (ViewComponent.Action a : row.actions()) {
                  line.getChildren().add(actionButton(a));
                }
                setGraphic(line);
              }
            });
    list.getItems().setAll(c.rows());
    selectable(c, list.getSelectionModel(), list.getItems());
    list.setPrefHeight(Math.max(120, Math.min(400, 20 + 48 * c.rows().size())));
    return list;
  }

  /** A click on a row sets the view parameter; the row that is selected now is shown selected. */
  private void selectable(
      ViewComponent c,
      javafx.scene.control.SelectionModel<ViewComponent.Row> model,
      List<ViewComponent.Row> rows) {
    if (rows.stream().noneMatch(r -> r.select() != null)) {
      return;
    }
    for (int i = 0; i < rows.size(); i++) {
      ViewComponent.Select s = rows.get(i).select();
      if (s != null && Objects.equals(state.get(s.param()), s.value())) {
        selecting = true;
        model.select(i);
        selecting = false;
        break;
      }
    }
    model
        .selectedItemProperty()
        .addListener(
            (o, was, now) -> {
              if (!selecting && now != null && now.select() != null) {
                host.select(
                    now.select().param(),
                    now.select().value(),
                    now.select().clear(),
                    now.select().then());
              }
            });
  }

  private Node detail(ViewComponent c) {
    GridPane grid = new GridPane();
    grid.setHgap(14);
    grid.setVgap(6);
    int row = 0;
    for (ViewComponent.Field f : c.fields()) {
      Label name = new Label(f.label());
      name.setStyle("-fx-font-weight: bold;");
      Label value = new Label(CellFormat.format(f.value(), f.format()));
      value.setWrapText(true);
      grid.add(name, 0, row);
      grid.add(value, 1, row);
      row++;
    }
    return grid;
  }

  /** A button sets the state it names, then starts its command; either may be missing. */
  private Node button(ViewComponent c) {
    HBox box = new HBox(8);
    ViewComponent.Action action = c.actions().isEmpty() ? null : c.actions().get(0);
    ViewComponent.Select sets = c.select();
    String label = c.label() != null ? c.label() : action != null ? action.label() : "";
    Button b = new Button(label);
    b.setDisable(Boolean.FALSE.equals(c.enabled()));
    b.setOnAction(
        e -> {
          if (sets != null) {
            host.select(sets.param(), sets.value(), sets.clear(), sets.then());
          }
          if (action != null) {
            host.act(action);
          }
        });
    box.getChildren().add(b);
    return box;
  }

  /** A line of text that sets a view parameter when Enter is pressed (an empty one clears it). */
  private Node input(ViewComponent c) {
    javafx.scene.control.TextField field =
        new javafx.scene.control.TextField(c.text() == null ? "" : c.text());
    field.setPromptText(c.label() == null ? "" : c.label());
    ViewComponent.Select sets = c.select();
    field.setOnAction(
        e -> {
          if (!Objects.equals(state.get(sets.param()), field.getText())) {
            host.select(sets.param(), field.getText(), sets.clear(), null);
          }
        });
    return field;
  }

  private Node form(ViewComponent c) {
    ViewComponent.Form f = c.form();
    List<Response.CommandList.Param> params = new ArrayList<>();
    Map<String, Object> initial = new java.util.LinkedHashMap<>();
    for (ViewComponent.FormField field : f.fields()) {
      params.add(
          new Response.CommandList.Param(
              field.name(), field.type(), field.required(), null, field.label()));
      if (field.value() != null) {
        initial.put(field.name(), field.value());
      }
    }
    Forms.Form form = Forms.build(params, initial);
    Button submit = new Button(f.submit() == null ? f.title() : f.submit());
    Label problem = new Label();
    problem.setStyle("-fx-text-fill: #b03a2e;");
    submit.setOnAction(
        e -> {
          try {
            problem.setText("");
            host.submit(f.command(), form.collect().call());
          } catch (IllegalArgumentException ex) {
            problem.setText(ex.getMessage());
          } catch (Exception ex) {
            problem.setText(String.valueOf(ex.getMessage()));
          }
        });
    Label title = new Label(f.title());
    title.setStyle("-fx-font-weight: bold;");
    return new VBox(6, title, form.node(), submit, problem);
  }

  private Button actionButton(ViewComponent.Action a) {
    Button b = new Button(a.label());
    b.setOnAction(e -> host.act(a));
    return b;
  }

  /** The buttons of a row. */
  private final class ActionCell extends TableCell<ViewComponent.Row, ViewComponent.Row> {
    @Override
    protected void updateItem(ViewComponent.Row row, boolean empty) {
      super.updateItem(row, empty);
      if (empty || row == null || row.actions().isEmpty()) {
        setGraphic(null);
        return;
      }
      HBox box = new HBox(6);
      for (ViewComponent.Action a : row.actions()) {
        box.getChildren().add(actionButton(a));
      }
      setGraphic(box);
    }
  }
}
