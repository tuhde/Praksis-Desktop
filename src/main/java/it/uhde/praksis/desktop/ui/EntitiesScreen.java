// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.ProtocolException;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import it.uhde.praksis.protocol.Wire;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * The entities of a type: a table (paged, with a filter and a sort) and a form made from the fields
 * of the type, to make, change and delete them. The person needs no grant for this (the data is
 * theirs); every change is in the audit log and starts the same events as a rule's change. The form
 * is generated: a text for a string, a check box for a bool, JSON for a list or a map, a masked
 * field for a sensitive field (its value is shown only when asked for, which is logged).
 */
final class EntitiesScreen extends Screen {
  /** How many entities a page of the table shows. */
  static final int PAGE = 100;

  private final ComboBox<Response.EntityTypeList.EntityTypeInfo> types = new ComboBox<>();
  final TableView<Map<String, Object>> table = Tables.of("No entities.");
  final ComboBox<String> filterField = new ComboBox<>();
  final TextField filterText = new TextField();
  final Button apply = new Button("Filter");
  final ComboBox<String> sortField = new ComboBox<>();
  private final CheckBox reverse = new CheckBox("descending");
  final Button previous = new Button("<");
  final Button next = new Button(">");
  private final Label range = new Label();
  private final GridPane form = new GridPane();
  private final Label meta = new Label();
  final Button save = new Button("Save");
  final Button create = new Button("New");
  final Button delete = new Button("Delete");
  private final List<Input> inputs = new ArrayList<>();
  private Response.EntityTypeList.EntityTypeInfo type;
  private Map<String, Object> shown; // the entity in the form, or null for a new one
  private Map<String, Object> filter; // the filter in use, or null
  private int offset;
  private long total;
  private boolean updating;

  EntitiesScreen(Link link) {
    super(link);
  }

  @Override
  String title() {
    return "Entities";
  }

  @Override
  Set<String> topics() {
    return Set.of("entities");
  }

  /** One field of the form: how to show a value, and what the person made of it. */
  private static final class Input {
    final Response.EntityTypeList.EntityField field;
    final Node node;
    final Supplier<Object> read;
    final java.util.function.Consumer<Object> write;
    final Button reveal;

    Input(
        Response.EntityTypeList.EntityField field,
        Node node,
        Supplier<Object> read,
        java.util.function.Consumer<Object> write,
        Button reveal) {
      this.field = field;
      this.node = node;
      this.read = read;
      this.write = write;
      this.reveal = reveal;
    }
  }

  /** The control for a field of the form, for tests. */
  Node fieldNode(String name) {
    return inputs.stream()
        .filter(in -> in.field.name().equals(name))
        .findFirst()
        .orElseThrow()
        .node;
  }

  /** The button that shows a sensitive value, for tests. */
  Button revealButton(String name) {
    return inputs.stream()
        .filter(in -> in.field.name().equals(name))
        .findFirst()
        .orElseThrow()
        .reveal;
  }

  /** What an input holds when the person left it empty. */
  private static final Object NOTHING = new Object();

  @Override
  Node content() {
    types.setId("entities-types");
    types.setPromptText("Type");
    types.setConverter(
        new javafx.util.StringConverter<>() {
          @Override
          public String toString(Response.EntityTypeList.EntityTypeInfo t) {
            return t == null ? "" : t.title() + " (" + t.id() + ")";
          }

          @Override
          public Response.EntityTypeList.EntityTypeInfo fromString(String s) {
            return null;
          }
        });
    types.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> choose(now));
    filterField.setId("entities-filter-field");
    filterField.setPromptText("Filter by");
    filterText.setId("entities-filter-text");
    filterText.setPromptText("starts with / equals");
    filterText.setOnAction(e -> applyFilter());
    apply.setId("entities-filter-apply");
    apply.setOnAction(e -> applyFilter());
    Button clearFilter = new Button("Clear");
    clearFilter.setOnAction(
        e -> {
          filterText.clear();
          applyFilter();
        });
    sortField.setId("entities-sort");
    sortField.setPromptText("Sort by");
    sortField.valueProperty().addListener((o, was, now) -> load(0));
    reverse.setOnAction(e -> load(0));
    previous.setId("entities-previous");
    previous.setOnAction(e -> load(Math.max(0, offset - PAGE)));
    next.setId("entities-next");
    next.setOnAction(e -> load(offset + PAGE));
    HBox bar =
        new HBox(
            8,
            types,
            filterField,
            filterText,
            apply,
            clearFilter,
            sortField,
            reverse,
            previous,
            range,
            next);
    bar.setPadding(new Insets(0, 0, 6, 0));

    table.setId("entities-table");
    table.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> select(now));

    form.setHgap(8);
    form.setVgap(6);
    form.setPadding(new Insets(8));
    meta.setStyle("-fx-text-fill: #666;");
    save.setId("entities-save");
    save.setOnAction(e -> save());
    create.setId("entities-new");
    create.setOnAction(e -> startNew());
    delete.setId("entities-delete");
    delete.setOnAction(e -> delete());
    delete.setDisable(true);
    save.setDisable(true);
    create.setDisable(true);
    VBox right = new VBox(6, meta, new ScrollPane(form), new HBox(8, save, create, delete));
    ((ScrollPane) right.getChildren().get(1)).setFitToWidth(true);
    VBox.setVgrow(right.getChildren().get(1), Priority.ALWAYS);
    SplitPane split = new SplitPane(table, right);
    split.setOrientation(Orientation.HORIZONTAL);
    split.setDividerPositions(0.55);
    VBox box = new VBox(bar, split);
    VBox.setVgrow(split, Priority.ALWAYS);
    return framed(box);
  }

  @Override
  void refresh() {
    ask(
        new Request.EntityTypes(),
        Response.EntityTypeList.class,
        list -> {
          Response.EntityTypeList.EntityTypeInfo current = type;
          updating = true;
          types.getItems().setAll(list.types());
          updating = false;
          if (current != null) {
            list.types().stream()
                .filter(t -> t.id().equals(current.id()))
                .findFirst()
                .ifPresent(
                    t -> {
                      updating = true;
                      types.getSelectionModel().select(t);
                      updating = false;
                      type = t;
                    });
            load(offset);
          } else if (!list.types().isEmpty()) {
            types.getSelectionModel().select(0);
          }
        });
  }

  // --- the type and the table ---

  private void choose(Response.EntityTypeList.EntityTypeInfo now) {
    if (updating || now == null) {
      return;
    }
    type = now;
    filter = null;
    filterText.clear();
    updating = true;
    table.getColumns().clear();
    Tables.column(table, "id", 90, row -> text(row.get("id")));
    for (Response.EntityTypeList.EntityField f : now.fields()) {
      if (!f.sensitive()) {
        Tables.column(table, f.name(), 130, row -> cell(f, row.get(f.name())));
      }
    }
    Tables.column(table, "updated", 150, row -> text(row.get("updated")));
    List<String> names = new ArrayList<>(List.of("created", "updated", "id"));
    List<String> filterable = new ArrayList<>(List.of("id"));
    for (Response.EntityTypeList.EntityField f : now.fields()) {
      if (!f.sensitive() && sortable(f.type())) {
        names.add(f.name());
        filterable.add(f.name());
      }
    }
    sortField.getItems().setAll(names);
    sortField.getSelectionModel().select("created");
    filterField.getItems().setAll(filterable);
    filterField.getSelectionModel().select("id");
    reverse.setSelected(false);
    updating = false;
    buildForm(now);
    create.setDisable(false);
    load(0);
    startNew();
  }

  private static boolean sortable(String type) {
    return Set.of("string", "int", "double", "bool", "timestamp").contains(type);
  }

  private static String text(Object v) {
    return v == null ? "" : String.valueOf(v);
  }

  private static String cell(Response.EntityTypeList.EntityField f, Object v) {
    if (v == null) {
      return "";
    }
    return f.type().equals("bytes") ? "(bytes)" : String.valueOf(v);
  }

  private void applyFilter() {
    String field = filterField.getValue();
    String typed = filterText.getText();
    if (type == null || field == null || typed == null || typed.isBlank()) {
      filter = null;
      load(0);
      return;
    }
    String kind = field.equals("id") ? "string" : kindOf(field);
    Map<String, Object> f = new LinkedHashMap<>();
    f.put("field", field);
    try {
      switch (kind) {
        case "string" -> {
          f.put("op", "prefix");
          f.put("value", typed);
        }
        case "int" -> {
          f.put("op", "equals");
          f.put("value", Long.parseLong(typed.strip()));
        }
        case "double" -> {
          f.put("op", "equals");
          f.put("value", Double.parseDouble(typed.strip()));
        }
        case "bool" -> {
          f.put("op", "equals");
          f.put("value", Boolean.parseBoolean(typed.strip()));
        }
        default -> {
          f.put("op", "equals");
          f.put("value", typed.strip());
        }
      }
    } catch (NumberFormatException e) {
      failed("'" + typed + "' is not a number.");
      return;
    }
    filter = f;
    load(0);
  }

  private String kindOf(String field) {
    return type.fields().stream()
        .filter(f -> f.name().equals(field))
        .map(Response.EntityTypeList.EntityField::type)
        .findFirst()
        .orElse("string");
  }

  /** Asks for a page of the table. */
  private void load(int from) {
    if (updating || type == null) {
      return;
    }
    String id = type.id();
    String sort = sortField.getValue() == null ? "created" : sortField.getValue();
    ask(
        new Request.EntityQuery(id, filter, sort, reverse.isSelected(), PAGE, from),
        Response.EntityPage.class,
        page -> {
          if (type == null || !type.id().equals(id)) {
            return; // the person chose another type meanwhile
          }
          offset = from;
          total = page.total();
          Map<String, Object> selected = shown;
          updating = true;
          table.getItems().setAll(page.items());
          if (selected != null) {
            page.items().stream()
                .filter(row -> Objects.equals(row.get("id"), selected.get("id")))
                .findFirst()
                .ifPresent(row -> table.getSelectionModel().select(row));
          }
          updating = false;
          long last = Math.min(total, (long) offset + page.items().size());
          range.setText(total == 0 ? "0" : (offset + 1) + "-" + last + " of " + total);
          previous.setDisable(offset == 0);
          next.setDisable(offset + PAGE >= total);
        });
  }

  // --- the form ---

  private void buildForm(Response.EntityTypeList.EntityTypeInfo now) {
    form.getChildren().clear();
    inputs.clear();
    int row = 0;
    for (Response.EntityTypeList.EntityField f : now.fields()) {
      Input input = input(f);
      inputs.add(input);
      Label label =
          new Label(
              f.name() + (f.required() ? " *" : "") + (f.ref() == null ? "" : "  → " + f.ref()));
      label.setStyle("-fx-font-weight: bold;");
      form.add(label, 0, row);
      HBox cell = new HBox(6, input.node);
      HBox.setHgrow(input.node, Priority.ALWAYS);
      if (input.reveal != null) {
        cell.getChildren().add(input.reveal);
      }
      GridPane.setHgrow(cell, Priority.ALWAYS);
      form.add(cell, 1, row);
      row++;
    }
  }

  private Input input(Response.EntityTypeList.EntityField f) {
    String id = "entities-field-" + f.name();
    switch (f.type()) {
      case "bool" -> {
        CheckBox box = new CheckBox();
        box.setId(id);
        box.setAllowIndeterminate(!f.required());
        box.setIndeterminate(!f.required());
        return new Input(
            f,
            box,
            () -> box.isIndeterminate() ? NOTHING : (Object) box.isSelected(),
            v -> {
              if (v == null) {
                box.setIndeterminate(!f.required());
                box.setSelected(false);
              } else {
                box.setIndeterminate(false);
                box.setSelected(Boolean.parseBoolean(String.valueOf(v)));
              }
            },
            null);
      }
      case "list", "map" -> {
        TextArea area = new TextArea();
        area.setId(id);
        area.setPrefRowCount(3);
        area.setPromptText(f.type().equals("list") ? "[\"a\", \"b\"]" : "{\"key\": \"value\"}");
        return new Input(
            f,
            area,
            () -> {
              String t = area.getText();
              if (t == null || t.isBlank()) {
                return NOTHING;
              }
              try {
                Map<String, Object> wrapper = Wire.parseObject("{\"v\":" + t + "}");
                return wrapper.get("v");
              } catch (ProtocolException e) {
                throw new IllegalArgumentException(
                    "'" + f.name() + "' is not valid JSON: " + e.getMessage());
              }
            },
            v -> area.setText(v == null ? "" : json(v)),
            null);
      }
      default -> {
        if (f.sensitive()) {
          PasswordField secret = new PasswordField();
          secret.setId(id);
          secret.setPromptText("(not shown; type a new value to change it)");
          Button reveal = new Button("Show");
          reveal.setId(id + "-reveal");
          reveal.setOnAction(e -> reveal(f));
          return new Input(
              f,
              secret,
              () -> secret.getText().isEmpty() ? NOTHING : secret.getText(),
              v -> secret.clear(),
              reveal);
        }
        TextField field = new TextField();
        field.setId(id);
        if (f.type().equals("timestamp")) {
          field.setPromptText("2026-11-01T10:00:00Z");
        } else if (f.type().equals("bytes")) {
          field.setPromptText("Base64");
        }
        return new Input(
            f,
            field,
            () -> field.getText().isEmpty() ? NOTHING : field.getText(),
            v -> field.setText(v == null ? "" : String.valueOf(v)),
            null);
      }
    }
  }

  private static String json(Object v) {
    return switch (v) {
      case Map<?, ?> m -> {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (var e : m.entrySet()) {
          sb.append(first ? "" : ", ")
              .append(quote(String.valueOf(e.getKey())))
              .append(": ")
              .append(json(e.getValue()));
          first = false;
        }
        yield sb.append('}').toString();
      }
      case List<?> l -> {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (Object o : l) {
          sb.append(first ? "" : ", ").append(json(o));
          first = false;
        }
        yield sb.append(']').toString();
      }
      case String s -> quote(s);
      case null -> "null";
      default -> String.valueOf(v);
    };
  }

  private static String quote(String s) {
    return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
  }

  private void select(Map<String, Object> row) {
    if (updating || row == null || type == null) {
      return;
    }
    shown = row;
    for (Input in : inputs) {
      in.write.accept(row.get(in.field.name()));
    }
    meta.setText(
        "id "
            + text(row.get("id"))
            + "  ·  made "
            + text(row.get("created"))
            + " by "
            + text(row.get("created_by"))
            + "  ·  changed "
            + text(row.get("updated"))
            + " by "
            + text(row.get("updated_by")));
    inputs.stream().filter(in -> in.reveal != null).forEach(in -> in.reveal.setDisable(false));
    save.setDisable(false);
    delete.setDisable(false);
    clear();
  }

  private void startNew() {
    if (type == null) {
      return;
    }
    shown = null;
    updating = true;
    table.getSelectionModel().clearSelection();
    updating = false;
    for (Input in : inputs) {
      in.write.accept(null);
    }
    meta.setText("A new " + type.title() + ".");
    inputs.stream().filter(in -> in.reveal != null).forEach(in -> in.reveal.setDisable(true));
    save.setDisable(false);
    delete.setDisable(true);
    clear();
  }

  /** What the form holds, for a new entity, or only what differs for a changed one. */
  Map<String, Object> values() {
    Map<String, Object> out = new LinkedHashMap<>();
    for (Input in : inputs) {
      Object v = in.read.get();
      Object before = shown == null ? null : shown.get(in.field.name());
      if (v == NOTHING) {
        // empty: nothing for a new entity; a value that was there is removed (not a secret, which
        // is never shown and so is left alone)
        if (shown != null && before != null && !in.field.sensitive()) {
          out.put(in.field.name(), null);
        }
      } else if (shown == null || !sameValue(in.field, before, v)) {
        out.put(in.field.name(), v);
      }
    }
    return out;
  }

  private static boolean sameValue(
      Response.EntityTypeList.EntityField f, Object before, Object now) {
    if (before == null || f.sensitive()) {
      return false;
    }
    if (before instanceof Number a && now instanceof Number b) {
      return a.doubleValue() == b.doubleValue();
    }
    return Objects.equals(String.valueOf(before), String.valueOf(now))
        || Objects.equals(before, now);
  }

  private void save() {
    if (type == null) {
      return;
    }
    Map<String, Object> values;
    try {
      values = values();
    } catch (IllegalArgumentException e) {
      failed(e.getMessage());
      return;
    }
    String typeId = type.id();
    if (shown == null) {
      ask(
          new Request.EntityCreate(typeId, values),
          Response.EntityItem.class,
          item -> {
            said("Created.");
            shown = item.entity();
            load(offset);
          });
    } else {
      if (values.isEmpty()) {
        said("Nothing changed.");
        return;
      }
      String id = String.valueOf(shown.get("id"));
      ask(
          new Request.EntityUpdate(typeId, id, values),
          Response.EntityItem.class,
          item -> {
            if (!item.found()) {
              failed("The entity is gone.");
            } else {
              said("Saved.");
              shown = item.entity();
            }
            load(offset);
          });
    }
  }

  private void delete() {
    if (type == null || shown == null) {
      return;
    }
    String id = String.valueOf(shown.get("id"));
    String typeId = type.id();
    confirm(
        "Delete " + type.title() + "?",
        "Delete "
            + type.title()
            + " "
            + id
            + "? Entities that refer to it may be deleted or changed too,"
            + " as the type says.",
        () ->
            ask(
                new Request.EntityDelete(typeId, id),
                Response.Done.class,
                done -> {
                  shown = null;
                  startNew();
                  said(done.message()); // after the form was cleared, which clears the line
                  load(offset);
                }));
  }

  /** Shows the value of a sensitive field of the entity in the form; the daemon logs it. */
  private void reveal(Response.EntityTypeList.EntityField f) {
    if (type == null || shown == null) {
      return;
    }
    ask(
        new Request.EntityRead(type.id(), String.valueOf(shown.get("id")), List.of(f.name())),
        Response.EntityItem.class,
        item -> {
          Object value = item.revealed() == null ? null : item.revealed().get(f.name());
          Prompts.current()
              .show(f.name(), List.of(value == null ? "(no value)" : String.valueOf(value)));
        });
  }
}
