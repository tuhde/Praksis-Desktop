// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import javafx.application.Platform;
import javafx.stage.Window;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * What the tests with a robot (TestFX) share. Other tests in the same JVM leave windows open, which
 * would cover the one that the robot clicks; this extension hides them before each test. List it
 * before {@code ApplicationExtension}.
 *
 * <p>With {@code -Dtestfx.visible=true} (profile {@code visible}) the tests run on the screen of
 * the person and {@link #pause} waits between the steps, so that what happens can be followed.
 */
final class RobotSupport implements BeforeEachCallback {
  static final boolean VISIBLE = Boolean.getBoolean("testfx.visible");

  @Override
  public void beforeEach(ExtensionContext context) throws Exception {
    if (FxSupport.toolkit()) {
      FxSupport.onFx(
          () -> {
            for (Window w : java.util.List.copyOf(Window.getWindows())) {
              w.hide();
            }
            return null;
          });
    }
    Platform.setImplicitExit(false);
  }

  /**
   * Clicks what the query finds once it is on the screen: a view is drawn some time after it is
   * asked for.
   */
  static void click(org.testfx.api.FxRobot robot, String query) throws Exception {
    FxSupport.await(
        "'" + query + "' on the screen", () -> robot.lookup(query).tryQuery().isPresent());
    // the view is drawn again when a command is done, which can take the node away under the robot
    for (int attempt = 1; ; attempt++) {
      try {
        robot.clickOn(query);
        return;
      } catch (RuntimeException e) {
        if (attempt == 5) {
          throw e;
        }
        Thread.sleep(300);
      }
    }
  }

  /** Waits a moment if a person is watching; does nothing in the build. */
  static void pause(long millis) {
    if (VISIBLE) {
      try {
        Thread.sleep(millis);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }
}
