// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.Home;
import it.uhde.praksis.desktop.Identities;
import it.uhde.praksis.desktop.link.Notifier;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;

/**
 * The application. With {@code --home} it shows the daemon of that home, as before. Otherwise it
 * reads the identities from {@code identities.toml} (see {@link Identities}): one identity opens
 * its window at once, several first show a list to pick from ({@code --identity <name>} opens one
 * directly), and without a list the daemon of the default home is shown.
 */
public final class App extends Application {
  private final List<MainWindow> windows = new ArrayList<>();
  private final Notifier notifier = Notifier.desktop();
  private String tab;

  @Override
  public void start(Stage stage) {
    Links.host(getHostServices());
    tab = getParameters().getNamed().get("tab");
    String home = getParameters().getNamed().get("home");
    if (home != null) {
      open(stage, Home.socket(Home.find(home)), null);
      return;
    }
    List<Identities.Identity> identities;
    try {
      String file = getParameters().getNamed().get("identities");
      identities = Identities.load(file == null ? Identities.file() : Path.of(file));
    } catch (IOException e) {
      System.err.println(e.getMessage());
      identities = List.of();
    }
    String wanted = getParameters().getNamed().get("identity");
    if (wanted != null) {
      List<Identities.Identity> match =
          identities.stream().filter(i -> i.name().equals(wanted)).toList();
      if (match.isEmpty()) {
        System.err.println("there is no identity '" + wanted + "' in " + Identities.file());
        javafx.application.Platform.exit();
        return;
      }
      open(stage, match.get(0).socket(), match.get(0));
    } else if (identities.isEmpty()) {
      open(stage, Home.socket(Home.find(null)), null);
    } else if (identities.size() == 1) {
      open(stage, identities.get(0).socket(), identities.get(0));
    } else {
      IdentityPicker picker =
          new IdentityPicker(
              identities, identity -> open(new Stage(), identity.socket(), identity));
      stage.setTitle("Praksis: identities");
      stage.setScene(new Scene(picker.root(), 640, 60 + 36 * identities.size()));
      stage.show();
    }
  }

  private void open(Stage stage, Path socket, Identities.Identity identity) {
    MainWindow window = new MainWindow(socket, notifier, tab, identity);
    windows.add(window);
    stage.setTitle(window.title());
    stage.setScene(window.scene());
    stage.setOnHidden(e -> window.close());
    stage.show();
    window.start();
  }

  @Override
  public void stop() {
    windows.forEach(MainWindow::close);
  }
}
