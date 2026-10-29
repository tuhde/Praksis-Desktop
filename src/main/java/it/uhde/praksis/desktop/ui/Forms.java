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
   * @param params the parameters of the command
   * @param initial values to start with, by name; a parameter without one starts with its default
   */
  static Form build(List<Response.CommandList.Param> params, Map<String, Object> initial) {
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
      Label label =
          new Label((p.label() != null ? p.label() : p.name()) + (p.required() ? " *" : ""));
      Label hint = new Label(p.type() + (p.required() ? "" : ", optional"));
      hint.setStyle("-fx-text-fill: #777777; -fx-font-size: 90%;");
      Node field;
      Callable<Object> reader;
      switch (p.type()) {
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
