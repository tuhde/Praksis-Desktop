// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputDialog;

/**
 * What the screens ask the person: to confirm, to choose, to type a line, and to read some text.
 * The dialogs are the usual ones; tests put their own in {@link #use}.
 */
interface Prompts {
  boolean confirm(String header, String text);

  Optional<String> input(String header, String label);

  void show(String header, List<String> lines);

  /** The index of the chosen option, or -1 if the person cancelled. */
  int choose(String header, String text, List<String> options);

  /** Asks which files to attach; empty if the person cancelled. */
  default List<java.nio.file.Path> chooseFiles(String header) {
    return List.of();
  }

  /** Asks to pick one of the options (a list that can be long); empty if the person cancelled. */
  default Optional<String> pick(String header, String label, List<String> options) {
    return Optional.empty();
  }

  /** Asks for a directory (a checkout to write files into); empty if the person cancelled. */
  default Optional<java.nio.file.Path> chooseDirectory(String header) {
    return Optional.empty();
  }

  /**
   * Asks where to save a file; empty if the person cancelled. The person chooses the place and the
   * name, so nothing a mail suggests is written anywhere without them.
   */
  default Optional<java.nio.file.Path> saveAs(String header, String suggestedName) {
    return Optional.empty();
  }

  /**
   * The prompts with the identity in front of every header, so that a confirmation says which of
   * several daemons it concerns.
   */
  static Prompts labelled(Prompts inner, String identity) {
    if (identity == null) {
      return inner;
    }
    String tag = "[" + identity + "] ";
    return new Prompts() {
      @Override
      public boolean confirm(String header, String text) {
        return inner.confirm(tag + header, text);
      }

      @Override
      public Optional<String> input(String header, String label) {
        return inner.input(tag + header, label);
      }

      @Override
      public void show(String header, List<String> lines) {
        inner.show(tag + header, lines);
      }

      @Override
      public int choose(String header, String text, List<String> options) {
        return inner.choose(tag + header, text, options);
      }

      @Override
      public List<java.nio.file.Path> chooseFiles(String header) {
        return inner.chooseFiles(tag + header);
      }

      @Override
      public Optional<String> pick(String header, String label, List<String> options) {
        return inner.pick(tag + header, label, options);
      }

      @Override
      public Optional<java.nio.file.Path> chooseDirectory(String header) {
        return inner.chooseDirectory(tag + header);
      }

      @Override
      public Optional<java.nio.file.Path> saveAs(String header, String suggestedName) {
        return inner.saveAs(tag + header, suggestedName);
      }
    };
  }

  /** The prompts in use. */
  static Prompts current() {
    return Holder.current;
  }

  /** Replaces the prompts, for tests. */
  static void use(Prompts prompts) {
    Holder.current = prompts == null ? Holder.DIALOGS : prompts;
  }

  /** Holds the prompts in use. */
  final class Holder {
    private Holder() {}

    static final Prompts DIALOGS =
        new Prompts() {
          @Override
          public boolean confirm(String header, String text) {
            Alert alert =
                new Alert(Alert.AlertType.CONFIRMATION, text, ButtonType.YES, ButtonType.NO);
            alert.setHeaderText(header);
            return alert.showAndWait().filter(b -> b == ButtonType.YES).isPresent();
          }

          @Override
          public Optional<String> input(String header, String label) {
            TextInputDialog dialog = new TextInputDialog();
            dialog.setHeaderText(header);
            dialog.setContentText(label);
            return dialog.showAndWait();
          }

          @Override
          public void show(String header, List<String> lines) {
            TextArea area = new TextArea(String.join("\n", lines));
            area.setEditable(false);
            area.setStyle("-fx-font-family: monospace;");
            area.setPrefSize(720, 360);
            Alert alert = new Alert(Alert.AlertType.INFORMATION);
            alert.setHeaderText(header);
            alert.getDialogPane().setContent(area);
            alert.show();
          }

          @Override
          public List<java.nio.file.Path> chooseFiles(String header) {
            javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
            chooser.setTitle(header);
            List<java.io.File> files = chooser.showOpenMultipleDialog(null);
            return files == null ? List.of() : files.stream().map(java.io.File::toPath).toList();
          }

          @Override
          public Optional<String> pick(String header, String label, List<String> options) {
            javafx.scene.control.ChoiceDialog<String> dialog =
                new javafx.scene.control.ChoiceDialog<>(options.get(0), options);
            dialog.setTitle(header);
            dialog.setHeaderText(header);
            dialog.setContentText(label);
            return dialog.showAndWait();
          }

          @Override
          public Optional<java.nio.file.Path> chooseDirectory(String header) {
            javafx.stage.DirectoryChooser chooser = new javafx.stage.DirectoryChooser();
            chooser.setTitle(header);
            java.io.File directory = chooser.showDialog(null);
            return Optional.ofNullable(directory).map(java.io.File::toPath);
          }

          @Override
          public Optional<java.nio.file.Path> saveAs(String header, String suggestedName) {
            javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
            chooser.setTitle(header);
            chooser.setInitialFileName(suggestedName);
            java.io.File file = chooser.showSaveDialog(null);
            return Optional.ofNullable(file).map(java.io.File::toPath);
          }

          @Override
          public int choose(String header, String text, List<String> options) {
            List<ButtonType> buttons = new ArrayList<>();
            for (String option : options) {
              buttons.add(new ButtonType(option, ButtonBar.ButtonData.OTHER));
            }
            buttons.add(ButtonType.CANCEL);
            Alert alert =
                new Alert(Alert.AlertType.CONFIRMATION, text, buttons.toArray(ButtonType[]::new));
            alert.setHeaderText(header);
            return alert
                .showAndWait()
                .map(buttons::indexOf)
                .filter(i -> i < options.size())
                .orElse(-1);
          }
        };

    static volatile Prompts current = DIALOGS;
  }
}
