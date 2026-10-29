// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.uhde.praksis.protocol.Response;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;

/**
 * Makes the form of a command from its typed parameters: a text field for a string, a number field
 * for an integer or a decimal, a check box for a yes or no, a text field for a time in ISO-8601,
 * and a text area for a list or a map (written as JSON) or for bytes (Base64). The values come back
 * typed, as the daemon wants them; what does not fit the type is said in words.
 */
final class Forms {
  private static final ObjectMapper JSON = new ObjectMapper();

  private Forms() {}

  /**
   * A form.
   *
   * @param node what to show
   * @param collect the values the person gave, typed; throws {@link IllegalArgumentException} with
   *     a sentence if one is missing or not of its type
   */
  record Form(Node node, Callable<Map<String, Object>> collect) {}

  /**
   * What a form needs from outside for its widgets. The calls that talk to the daemon run on a
   * background thread; none is made before a person acts.
   */
  interface Env {
    /** Copies a file to where a module can attach it from, and returns the token that names it. */
    String upload(java.nio.file.Path file) throws Exception;

    /** Suggestions for what has been typed into a recipients field; empty if there are none. */
    List<Map<String, Object>> suggest(String typed) throws Exception;

    /** Whether suggestions are available at all. */
    boolean canSuggest();

    /** No uploads, no suggestions. */
    Env NONE =
        new Env() {
          @Override
          public String upload(java.nio.file.Path file) {
            throw new IllegalStateException("files cannot be attached here");
          }

          @Override
          public List<Map<String, Object>> suggest(String typed) {
            return List.of();
          }

          @Override
          public boolean canSuggest() {
            return false;
          }
        };
  }

  /** A form without the means for files and suggestions. */
  static Form build(List<Response.CommandList.Param> params, Map<String, Object> initial) {
    return build(params, initial, Env.NONE);
  }

  /**
   * @param params the parameters of the command
   * @param initial values to start with, by name; a parameter without one starts with its default
   * @param env what the widgets need
   */
  static Form build(List<Response.CommandList.Param> params, Map<String, Object> initial, Env env) {
    GridPane grid = new GridPane();
    grid.setHgap(10);
    grid.setVgap(8);
    grid.setPadding(new Insets(4, 0, 4, 0));
    javafx.scene.layout.ColumnConstraints names = new javafx.scene.layout.ColumnConstraints();
    names.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
    javafx.scene.layout.ColumnConstraints fields = new javafx.scene.layout.ColumnConstraints();
    fields.setHgrow(Priority.ALWAYS);
    javafx.scene.layout.ColumnConstraints hints = new javafx.scene.layout.ColumnConstraints();
    hints.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
    grid.getColumnConstraints().addAll(names, fields, hints);
    Map<String, Callable<Object>> readers = new LinkedHashMap<>();
    int row = 0;
    for (Response.CommandList.Param p : params) {
      Object start = initial.containsKey(p.name()) ? initial.get(p.name()) : p.defaultValue();
      String shown = start == null ? "" : text(start);
      if ("hidden".equals(p.widget())) {
        // carried along with the others and not shown, such as the thread of a reply
        readers.put(p.name(), () -> shown.isEmpty() ? null : typed(p, shown));
        continue;
      }
      Label label =
          new Label((p.label() != null ? p.label() : p.name()) + (p.required() ? " *" : ""));
      Label hint = new Label(p.type() + (p.required() ? "" : ", optional"));
      hint.setStyle("-fx-text-fill: #777777; -fx-font-size: 90%;");
      Node field;
      Callable<Object> reader;
      String widget = p.widget() == null ? "" : p.widget();
      switch (widget.isEmpty() ? p.type() : "widget:" + widget) {
        case "widget:multiline" -> {
          TextArea area = new TextArea(shown);
          area.setPrefRowCount(14);
          area.setWrapText(true);
          field = area;
          // the text is kept as it was typed: its line breaks and its spaces are the message
          reader =
              () -> {
                if (area.getText().isBlank()) {
                  if (p.required()) {
                    throw new IllegalArgumentException(
                        (p.label() != null ? p.label() : p.name()) + " is needed.");
                  }
                  return null;
                }
                return area.getText();
              };
        }
        case "widget:recipients" -> {
          TextField tf = new TextField(shown);
          tf.setPrefColumnCount(40);
          if (env.canSuggest()) {
            suggestions(tf, env);
          }
          field = tf;
          reader = () -> typed(p, tf.getText());
        }
        case "widget:files" -> {
          Files files = new Files(env);
          field = files.node;
          reader = files::collect;
        }
        case "bool" -> {
          CheckBox box = new CheckBox();
          box.setSelected(Boolean.parseBoolean(shown));
          field = box;
          reader = box::isSelected;
        }
        case "list", "map", "bytes" -> {
          TextArea area = new TextArea(shown);
          area.setPrefRowCount(3);
          field = area;
          reader = () -> typed(p, area.getText());
        }
        default -> {
          TextField tf = new TextField(shown);
          tf.setPrefColumnCount(30);
          field = tf;
          reader = () -> typed(p, tf.getText());
        }
      }
      GridPane.setHgrow(field, Priority.ALWAYS);
      grid.add(label, 0, row);
      grid.add(field, 1, row);
      grid.add(hint, 2, row);
      readers.put(p.name(), reader);
      row++;
    }
    Callable<Map<String, Object>> collect =
        () -> {
          Map<String, Object> values = new LinkedHashMap<>();
          List<String> problems = new ArrayList<>();
          for (var e : readers.entrySet()) {
            try {
              Object v = e.getValue().call();
              if (v != null) {
                values.put(e.getKey(), v);
              }
            } catch (IllegalArgumentException ex) {
              problems.add(ex.getMessage());
            }
          }
          if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join("\n", problems));
          }
          return values;
        };
    return new Form(grid, collect);
  }

  /**
   * Suggestions for the address being typed: after a pause, the part after the last comma is looked
   * up, and a choice replaces it.
   */
  private static void suggestions(TextField field, Env env) {
    javafx.scene.control.ContextMenu menu = new javafx.scene.control.ContextMenu();
    javafx.animation.PauseTransition pause =
        new javafx.animation.PauseTransition(javafx.util.Duration.millis(250));
    int[] ticket = {0};
    pause.setOnFinished(
        e -> {
          String all = field.getText();
          String token = all.substring(all.lastIndexOf(',') + 1).strip();
          int mine = ++ticket[0];
          if (token.length() < 2) {
            menu.hide();
            return;
          }
          Work.run(
              () -> env.suggest(token),
              items -> {
                if (mine != ticket[0] || !field.isFocused()) {
                  return; // the person has typed on, or has left the field
                }
                menu.getItems().clear();
                for (Map<String, Object> item : items.stream().limit(8).toList()) {
                  String display =
                      String.valueOf(item.getOrDefault("display", item.get("address")));
                  javafx.scene.control.MenuItem choice = new javafx.scene.control.MenuItem(display);
                  choice.setMnemonicParsing(false);
                  choice.setOnAction(
                      ev -> {
                        String now = field.getText();
                        String before = now.substring(0, now.lastIndexOf(',') + 1);
                        field.setText((before.isEmpty() ? "" : before + " ") + display + ", ");
                        field.positionCaret(field.getText().length());
                      });
                  menu.getItems().add(choice);
                }
                if (menu.getItems().isEmpty()) {
                  menu.hide();
                } else if (!menu.isShowing()) {
                  menu.show(field, javafx.geometry.Side.BOTTOM, 0, 0);
                }
              },
              why -> menu.hide());
        });
    field.textProperty().addListener((o, was, now) -> pause.playFromStart());
    field
        .focusedProperty()
        .addListener(
            (o, was, now) -> {
              if (!now) {
                menu.hide();
              }
            });
  }

  /**
   * The widget for files to attach: a button, and the files that were chosen, each with a way to
   * take it away. A file is copied for the module in the background; the form cannot be sent before
   * that is done. The value is a list of {@code {name, upload}} with the token of each.
   */
  private static final class Files {
    final javafx.scene.layout.VBox node = new javafx.scene.layout.VBox(4);
    private final javafx.scene.layout.VBox chosen = new javafx.scene.layout.VBox(2);
    private final List<Map<String, Object>> uploaded = new ArrayList<>();
    private final Env env;
    private int pending;

    Files(Env env) {
      this.env = env;
      javafx.scene.control.Button attach = new javafx.scene.control.Button("Attach...");
      attach.setMnemonicParsing(false);
      attach.setOnAction(e -> choose());
      node.getChildren().addAll(attach, chosen);
    }

    private void choose() {
      for (java.nio.file.Path file : Prompts.current().chooseFiles("Attach files")) {
        String name = file.getFileName().toString();
        Label line = new Label(name + "  (copying...)");
        chosen.getChildren().add(line);
        pending++;
        Work.run(
            () -> {
              long size = java.nio.file.Files.size(file);
              return new Object[] {env.upload(file), size};
            },
            result -> {
              pending--;
              Map<String, Object> entry = new LinkedHashMap<>();
              entry.put("name", name);
              entry.put("upload", result[0]);
              uploaded.add(entry);
              line.setText(name + "  (" + CellFormat.format(result[1], "bytes") + ")");
              javafx.scene.control.Button remove = new javafx.scene.control.Button("x");
              remove.setMnemonicParsing(false);
              remove.setOnAction(
                  ev -> {
                    uploaded.remove(entry);
                    chosen.getChildren().remove(line.getParent());
                  });
              javafx.scene.layout.HBox row = new javafx.scene.layout.HBox(8);
              chosen.getChildren().remove(line);
              row.getChildren().addAll(line, remove);
              chosen.getChildren().add(row);
            },
            why -> {
              pending--;
              line.setText(name + "  (not attached: " + why + ")");
              line.setStyle("-fx-text-fill: #b03a2e;");
            });
      }
    }

    Object collect() {
      if (pending > 0) {
        throw new IllegalArgumentException("Wait until the files are copied.");
      }
      return uploaded.isEmpty() ? null : List.copyOf(uploaded);
    }
  }

  private static String text(Object value) {
    if (value instanceof Map<?, ?> || value instanceof List<?>) {
      try {
        return JSON.writeValueAsString(value);
      } catch (JsonProcessingException e) {
        return String.valueOf(value);
      }
    }
    return String.valueOf(value);
  }

  /** The value of a field of the type; null if it is empty and may be. */
  static Object typed(Response.CommandList.Param p, String raw) {
    String text = raw == null ? "" : raw.strip();
    String name = p.label() != null ? p.label() : p.name();
    if (text.isEmpty()) {
      if (p.required()) {
        throw new IllegalArgumentException(name + " is needed.");
      }
      return null;
    }
    try {
      return switch (p.type()) {
        case "int" -> Long.parseLong(text);
        case "double" -> Double.parseDouble(text);
        case "timestamp" -> Instant.parse(text).toString();
        case "bytes" -> {
          Base64.getDecoder().decode(text);
          yield text;
        }
        case "list" -> {
          Object v = JSON.readValue(text, Object.class);
          if (!(v instanceof List<?>)) {
            throw new IllegalArgumentException(name + " must be a list, like [\"a\", \"b\"].");
          }
          yield v;
        }
        case "map" -> {
          Object v = JSON.readValue(text, Object.class);
          if (!(v instanceof Map<?, ?>)) {
            throw new IllegalArgumentException(name + " must be a map, like {\"key\": \"value\"}.");
          }
          yield v;
        }
        default -> text;
      };
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException(
          name + " must be " + (p.type().equals("int") ? "a whole number." : "a number."));
    } catch (DateTimeParseException e) {
      throw new IllegalArgumentException(name + " must be a time like 2026-01-31T10:00:00Z.");
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException(name + " is not valid JSON: " + e.getOriginalMessage());
    }
  }
}
