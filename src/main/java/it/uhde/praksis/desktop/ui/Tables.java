// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;

/** Small helpers for tables of text. */
final class Tables {
  private Tables() {}

  /** Adds a column that shows text taken from the row. */
  static <T> void column(TableView<T> table, String title, double width, Function<T, String> text) {
    TableColumn<T, String> column = new TableColumn<>(title);
    column.setCellValueFactory(c -> new ReadOnlyStringWrapper(text.apply(c.getValue())));
    column.setPrefWidth(width);
    table.getColumns().add(column);
  }

  /** A table that fills the space it is given and shows a sentence when it is empty. */
  static <T> TableView<T> of(String whenEmpty) {
    TableView<T> table = new TableView<>();
    table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_SUBSEQUENT_COLUMNS);
    table.setPlaceholder(new javafx.scene.control.Label(whenEmpty));
    return table;
  }
}
