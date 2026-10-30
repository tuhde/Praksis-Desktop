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

    /**
     * The person pressed the microphone of an input: listen with the capability that the view
     * names, and say what was heard (empty if nothing was, or it failed, which is shown) when it is
     * over.
     */
    void dictate(String capability, java.util.function.Consumer<String> heard);

    /** A row was dragged onto a row that accepts it: start the command with the dragged value. */
    void drop(ViewComponent.Drop drop, String dragged);

    /** The person asked to save a file that the view offers. */
    void download(ViewComponent.Download download);

    /**
     * The person filled in a form and pressed one of its buttons. If {@code thenOpen} is not null,
     * that view is shown when the command has worked.
     */
    void submit(String command, Map<String, Object> args, String thenOpen);

    /** The person asked for another view, with this state. */
    void open(String view, Map<String, Object> params);

    /** The person asked for a screen of this program (a tab) by its name, such as {@code agent}. */
    void openScreen(String name);

    /**
     * What the widgets of a form need; {@code lookup} says where suggestions come from, or is null.
     */
    Forms.Env formEnv(ViewComponent.Lookup lookup);

    /** The commands of the daemon, to make forms from. */
    List<Response.CommandList.Command> commands();
  }

  /** What is dragged from one row to another; only the program itself makes and takes it. */
  private static final javafx.scene.input.DataFormat DRAGGED =
      new javafx.scene.input.DataFormat("application/x-praksis-dragged-row");

  private final Host host;
  private final Map<String, Object> state;
  private final Map<String, Runnable> shortcuts = new java.util.LinkedHashMap<>();
  private boolean selecting;

  /** The keys of the parts of the view drawn so far, and what each one does. */
  Map<String, Runnable> shortcuts() {
    return shortcuts;
  }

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
      case "richtext" -> richtext(c);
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
        t -> {
          javafx.scene.control.TableRow<ViewComponent.Row> tableRow =
              new javafx.scene.control.TableRow<>() {
                @Override
                protected void updateItem(ViewComponent.Row row, boolean empty) {
                  super.updateItem(row, empty);
                  setStyle(!empty && row != null && row.emphasis() ? "-fx-font-weight: bold;" : "");
                }
              };
          dragAndDrop(tableRow);
          return tableRow;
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
        v -> {
          ListCell<ViewComponent.Row> cell =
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
              };
          dragAndDrop(cell);
          return cell;
        });
    list.getItems().setAll(c.rows());
    selectable(c, list.getSelectionModel(), list.getItems());
    list.setPrefHeight(Math.max(120, Math.min(400, 20 + 48 * c.rows().size())));
    return list;
  }

  /**
   * Lets a row be dragged (if it has a value to drag) and accept a dragged row (if it has a drop).
   * Only a row of this program can be dropped: a drag that comes from another program is refused,
   * so that nothing outside can start a command.
   */
  private void dragAndDrop(javafx.scene.control.Cell<ViewComponent.Row> cell) {
    cell.setOnDragDetected(
        e -> {
          ViewComponent.Row row = cell.getItem();
          if (row == null || row.drag() == null) {
            return;
          }
          javafx.scene.input.Dragboard board =
              cell.startDragAndDrop(javafx.scene.input.TransferMode.MOVE);
          javafx.scene.input.ClipboardContent content = new javafx.scene.input.ClipboardContent();
          content.put(DRAGGED, String.valueOf(row.drag()));
          board.setContent(content);
          e.consume();
        });
    cell.setOnDragOver(
        e -> {
          if (acceptsDrop(
              cell.getItem(), e.getGestureSource(), e.getDragboard().hasContent(DRAGGED))) {
            e.acceptTransferModes(javafx.scene.input.TransferMode.MOVE);
            cell.setOpacity(0.6); // this is where it will go
          }
          e.consume();
        });
    cell.setOnDragExited(e -> cell.setOpacity(1));
    cell.setOnDragDropped(
        e -> {
          javafx.scene.input.Dragboard board = e.getDragboard();
          boolean done = false;
          if (acceptsDrop(cell.getItem(), e.getGestureSource(), board.hasContent(DRAGGED))) {
            dropped(cell.getItem(), String.valueOf(board.getContent(DRAGGED)));
            done = true;
          }
          cell.setOpacity(1);
          e.setDropCompleted(done);
          e.consume();
        });
  }

  /**
   * Whether a row takes a drop: it has one, something of ours is dragged, and it came from here.
   */
  static boolean acceptsDrop(ViewComponent.Row target, Object gestureSource, boolean ours) {
    return target != null && target.drop() != null && ours && gestureSource != null;
  }

  /** A dragged value was dropped on the row. */
  void dropped(ViewComponent.Row target, String dragged) {
    host.drop(target.drop(), dragged);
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
          if (action != null && action.opens() != null) {
            opens(action.opens());
          } else if (action != null && action.download() != null) {
            host.download(action.download());
          } else if (action != null) {
            host.act(action);
          }
        });
    box.getChildren().add(b);
    if (c.key() != null) {
      shortcuts.put(
          c.key(),
          () -> {
            if (!b.isDisabled()) {
              b.fire();
            }
          });
    }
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
    if (c.key() != null) {
      shortcuts.put(
          c.key(),
          () -> {
            field.requestFocus();
            field.selectAll();
          });
    }
    if (c.dictate() == null) {
      return field;
    }
    // push to talk: the button listens once, and what was said is written into the field and
    // sent as if the person had pressed Enter
    Button mic = new Button("Speak");
    mic.setMnemonicParsing(false);
    mic.setId("dictate");
    mic.setOnAction(
        e -> {
          mic.setDisable(true);
          mic.setText("Listening...");
          host.dictate(
              c.dictate().capability(),
              heard -> {
                mic.setDisable(false);
                mic.setText("Speak");
                if (!heard.isBlank()) {
                  field.setText(heard);
                  field.fireEvent(new javafx.event.ActionEvent());
                }
              });
        });
    HBox row = new HBox(6, field, mic);
    HBox.setHgrow(field, javafx.scene.layout.Priority.ALWAYS);
    return row;
  }

  private Node form(ViewComponent c) {
    ViewComponent.Form f = c.form();
    List<Response.CommandList.Param> params = new ArrayList<>();
    Map<String, Object> initial = new java.util.LinkedHashMap<>();
    for (ViewComponent.FormField field : f.fields()) {
      params.add(
          new Response.CommandList.Param(
              field.name(), field.type(), field.required(), null, field.label(), field.widget()));
      if (field.value() != null) {
        initial.put(field.name(), field.value());
      }
    }
    Forms.Form form = Forms.build(params, initial, host.formEnv(f.lookup()));
    Label problem = new Label();
    problem.setStyle("-fx-text-fill: #b03a2e;");
    problem.setWrapText(true);
    HBox buttons = new HBox(8);
    buttons
        .getChildren()
        .add(
            submitButton(
                f.submit() == null ? f.title() : f.submit(),
                f.command(),
                params,
                form,
                f,
                problem));
    for (ViewComponent.Submit other : f.others()) {
      buttons
          .getChildren()
          .add(submitButton(other.label(), other.command(), params, form, f, problem));
    }
    Label title = new Label(f.title());
    title.setStyle("-fx-font-weight: bold;");
    VBox box = new VBox(6, title, form.node(), buttons, problem);
    // Ctrl+Enter presses the main button, wherever in the form the person is typing
    box.addEventFilter(
        javafx.scene.input.KeyEvent.KEY_PRESSED,
        e -> {
          if (e.isControlDown() && e.getCode() == javafx.scene.input.KeyCode.ENTER) {
            ((Button) buttons.getChildren().get(0)).fire();
            e.consume();
          }
        });
    return box;
  }

  /**
   * A button of a form. It starts its command with the fields that the command has: another button
   * (save a draft) takes the same fields, and a field that the command does not have is not sent.
   */
  private Button submitButton(
      String label,
      String command,
      List<Response.CommandList.Param> fields,
      Forms.Form form,
      ViewComponent.Form f,
      Label problem) {
    Button button = new Button(label);
    button.setMnemonicParsing(false);
    button.setOnAction(
        e -> {
          try {
            problem.setText("");
            Map<String, Object> values = form.collect().call();
            Response.CommandList.Command known =
                host.commands().stream()
                    .filter(k -> k.id().equals(command))
                    .findFirst()
                    .orElse(null);
            if (known != null && !command.equals(f.command())) {
              values
                  .keySet()
                  .retainAll(
                      known.params().stream().map(Response.CommandList.Param::name).toList());
            }
            // only the main button leaves the form; saving a draft keeps what is written
            host.submit(command, values, command.equals(f.command()) ? f.done() : null);
          } catch (IllegalArgumentException ex) {
            problem.setText(ex.getMessage());
          } catch (Exception ex) {
            problem.setText(String.valueOf(ex.getMessage()));
          }
        });
    return button;
  }

  /** Another view with its state, or a screen of this program by its name. */
  private void opens(ViewComponent.Opens o) {
    if (o.screen() != null) {
      host.openScreen(o.screen());
    } else {
      host.open(o.view(), o.params());
    }
  }

  private Button actionButton(ViewComponent.Action a) {
    Button b = new Button(a.label());
    b.setMnemonicParsing(false);
    b.setOnAction(
        e -> {
          if (a.opens() != null) {
            opens(a.opens());
          } else if (a.download() != null) {
            host.download(a.download());
          } else {
            host.act(a);
          }
        });
    return b;
  }

  // ------------------------------------------------------------------------------ rich text

  /**
   * Rich text that the daemon made safe. It is drawn with text nodes only: there is no engine in
   * this program that could run or load anything from a mail, and nothing in the description is
   * given to a node as markup, a style or a mnemonic. A link asks the person before it is opened.
   */
  private Node richtext(ViewComponent c) {
    ViewComponent.Rich rich = c.rich();
    VBox box = new VBox(8);
    if (rich.blocked() > 0) {
      Label note =
          new Label(
              rich.blocked() == 1
                  ? "1 remote image is not loaded."
                  : rich.blocked() + " remote images are not loaded.");
      note.setStyle("-fx-text-fill: #8a6d00;");
      HBox banner = new HBox(8, note);
      banner.setAlignment(Pos.CENTER_LEFT);
      if (rich.imagesParam() != null) {
        Button load = new Button("Load images for this message");
        load.setMnemonicParsing(false);
        load.setOnAction(e -> host.select(rich.imagesParam(), true, List.of(), null));
        banner.getChildren().add(load);
      }
      box.getChildren().add(banner);
    }
    blocks(rich.blocks(), box, 0);
    return box;
  }

  private void blocks(List<Response.ViewComponent.Block> blocks, VBox into, int depth) {
    for (Response.ViewComponent.Block b : blocks) {
      switch (b.kind()) {
        case "rule" -> into.getChildren().add(new javafx.scene.control.Separator());
        case "quote" -> {
          VBox inner = new VBox(6);
          blocks(b.children(), inner, depth + 1);
          if (!b.runs().isEmpty()) {
            inner.getChildren().add(0, flow(b, depth));
          }
          inner.setPadding(new Insets(0, 0, 0, 10));
          inner.setStyle("-fx-border-color: #b0b0b0; -fx-border-width: 0 0 0 3;");
          into.getChildren().add(inner);
        }
        case "list" -> {
          VBox list = new VBox(3);
          list.setPadding(new Insets(0, 0, 0, 12));
          int n = 0;
          for (Response.ViewComponent.Block item : b.children()) {
            n++;
            Label marker = new Label(b.ordered() ? n + "." : "\u2022");
            marker.setMinWidth(22);
            marker.setAlignment(Pos.TOP_RIGHT);
            VBox content = new VBox(4);
            if (!item.runs().isEmpty()) {
              content.getChildren().add(flow(item, depth));
            }
            blocks(item.children(), content, depth + 1);
            HBox row = new HBox(6, marker, content);
            HBox.setHgrow(content, Priority.ALWAYS);
            row.setAlignment(Pos.TOP_LEFT);
            list.getChildren().add(row);
          }
          into.getChildren().add(list);
        }
        default -> {
          if (!b.runs().isEmpty()) {
            into.getChildren().add(flow(b, depth));
          }
          blocks(b.children(), into, depth + 1);
        }
      }
    }
  }

  /** The text of one block as a flow of text nodes, links and images. */
  private Node flow(Response.ViewComponent.Block block, int depth) {
    javafx.scene.text.TextFlow flow = new javafx.scene.text.TextFlow();
    flow.setMaxWidth(Double.MAX_VALUE);
    boolean pre = block.kind().equals("pre");
    double size =
        block.kind().equals("heading")
            ? switch (block.level()) {
              case 1 -> 22;
              case 2 -> 19;
              case 3 -> 17;
              default -> 15;
            }
            : 13;
    for (Response.ViewComponent.Run run : block.runs()) {
      javafx.scene.text.FontWeight weight =
          run.bold() || block.kind().equals("heading")
              ? javafx.scene.text.FontWeight.BOLD
              : javafx.scene.text.FontWeight.NORMAL;
      javafx.scene.text.FontPosture posture =
          run.italic()
              ? javafx.scene.text.FontPosture.ITALIC
              : javafx.scene.text.FontPosture.REGULAR;
      String family = pre || run.code() ? "Monospaced" : null;
      javafx.scene.text.Font font = javafx.scene.text.Font.font(family, weight, posture, size);
      if (run.image() != null) {
        flow.getChildren().add(image(run));
        continue;
      }
      if (run.link() != null && Links.allowed(run.link())) {
        javafx.scene.control.Hyperlink link = new javafx.scene.control.Hyperlink(run.text());
        link.setMnemonicParsing(false);
        link.setFont(font);
        link.setPadding(Insets.EMPTY);
        link.setOnAction(e -> Links.open(run.link()));
        flow.getChildren().add(link);
        continue;
      }
      javafx.scene.text.Text text = new javafx.scene.text.Text(run.text());
      text.setFont(font);
      if (run.muted()) {
        text.setFill(javafx.scene.paint.Color.GRAY);
      }
      flow.getChildren().add(text);
    }
    return flow;
  }

  /** A picture that the person allowed to be loaded: https only, loaded in the background. */
  private Node image(Response.ViewComponent.Run run) {
    if (!run.image().toLowerCase(java.util.Locale.ROOT).startsWith("https://")) {
      return new javafx.scene.text.Text("[image]");
    }
    javafx.scene.image.Image image =
        new javafx.scene.image.Image(run.image(), 480, 0, true, true, true);
    javafx.scene.image.ImageView view = new javafx.scene.image.ImageView(image);
    view.setPreserveRatio(true);
    view.setFitWidth(480);
    return view;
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
