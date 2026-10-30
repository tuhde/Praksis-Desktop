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
        "'" + query + "' on the screen",
        () -> robot.lookup(query).match(RobotSupport::showing).tryQuery().isPresent());
    Thread.sleep(200); // a tab that was just chosen is laid out a moment later
    // the view is drawn again when a command is done, which can take the node away under the robot
    for (int attempt = 1; ; attempt++) {
      try {
        // the node that a person can see (a tab that is not chosen has hidden nodes with the same
        // text)
        robot.clickOn(robot.lookup(query).match(RobotSupport::showing).<javafx.scene.Node>query());
        return;
      } catch (RuntimeException e) {
        if (attempt == 5) {
          throw e;
        }
        Thread.sleep(300);
      }
    }
  }

  /**
   * Presses what the query finds until {@code worked} is true, as a person would press again if
   * nothing happened: the program draws a screen again now and then, and a press whose release
   * lands on a node that was made anew is not a click.
   */
  static void clickUntil(
      org.testfx.api.FxRobot robot,
      String query,
      java.util.function.BooleanSupplier worked,
      String what)
      throws Exception {
    for (int attempt = 1; attempt <= 4; attempt++) {
      click(robot, query);
      for (int i = 0; i < 60; i++) {
        if (worked.getAsBoolean()) {
          return;
        }
        Thread.sleep(50);
      }
    }
    throw new AssertionError("pressing '" + query + "' did not " + what);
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

  /**
   * Whether a person could see the node: it is in a scene and neither it nor any parent is hidden.
   * (The content of a tab that is not chosen is in the scene graph but hidden.)
   */
  static boolean showing(javafx.scene.Node node) {
    if (node.getScene() == null) {
      return false;
    }
    for (javafx.scene.Node n = node; n != null; n = n.getParent()) {
      if (!n.isVisible()) {
        return false;
      }
    }
    return true;
  }
}
