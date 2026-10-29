// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.Home;
import it.uhde.praksis.desktop.link.Notifier;
import javafx.application.Application;
import javafx.stage.Stage;

/** The application: puts the window of the daemon of a home directory into a stage. */
public final class App extends Application {
  private MainWindow window;

  @Override
  public void start(Stage stage) {
    Links.host(getHostServices());
    window =
        new MainWindow(
            Home.socket(Home.find(getParameters().getNamed().get("home"))),
            Notifier.desktop(),
            getParameters().getNamed().get("tab"));
    stage.setTitle("Praksis");
    stage.setScene(window.scene());
    stage.show();
    window.start();
  }

  @Override
  public void stop() {
    if (window != null) {
      window.close();
    }
  }
}
