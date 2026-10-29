// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Response;
import java.util.List;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;

/**
 * What the first screen shows, as properties that the nodes are bound to. It is changed only on the
 * JavaFX thread; {@link #connection}, {@link #status} and {@link #requests} are the three things
 * that the link tells.
 */
public final class Overview {
  /** The state of the connection. */
  public final ObjectProperty<Link.State> state = new SimpleObjectProperty<>(Link.State.CONNECTING);

  /** Why the connection is not up, or empty. */
  public final StringProperty detail = new SimpleStringProperty("");

  /** One line about the daemon, or empty when not connected. */
  public final StringProperty summary = new SimpleStringProperty("");

  public final StringProperty pid = new SimpleStringProperty("");
  public final StringProperty startedAt = new SimpleStringProperty("");
  public final StringProperty ruleset = new SimpleStringProperty("");
  public final StringProperty modules = new SimpleStringProperty("");
  public final StringProperty eventsWaiting = new SimpleStringProperty("");
  public final StringProperty protocol = new SimpleStringProperty("");

  /** How many requests for permissions wait for an answer. */
  public final StringProperty requestsWaiting = new SimpleStringProperty("0");

  /** The line for the banner, or empty when nothing waits. */
  public final StringProperty banner = new SimpleStringProperty("");

  public final BooleanProperty bannerVisible = new SimpleBooleanProperty(false);

  public void connection(Link.State next, String why) {
    state.set(next);
    detail.set(why == null ? "" : why);
    if (next != Link.State.CONNECTED) {
      summary.set("");
    }
  }

  public void status(Response.StatusReport s) {
    pid.set(String.valueOf(s.pid()));
    startedAt.set(s.startedAt());
    ruleset.set(s.ruleset() + " (" + s.rules() + " rules)");
    modules.set(s.modules().isEmpty() ? "none" : String.join(", ", s.modules()));
    eventsWaiting.set(String.valueOf(s.pending()));
    protocol.set(String.valueOf(s.protocol()));
    summary.set("pid " + s.pid() + ", " + s.ruleset() + ", " + s.rules() + " rules");
  }

  public void requests(List<Response.ApprovalList.Item> waiting) {
    requestsWaiting.set(String.valueOf(waiting.size()));
    banner.set(
        waiting.isEmpty()
            ? ""
            : waiting.size() == 1
                ? "1 request for a permission waits: "
                    + waiting.get(0).ruleId()
                    + " wants "
                    + waiting.get(0).capability()
                : waiting.size() + " requests for permissions wait");
    bannerVisible.set(!waiting.isEmpty());
  }

  /** What to tell the person about the connection. */
  public static String describe(Link.State state, String detail, String socket) {
    return switch (state) {
      case CONNECTING -> "Connecting to the daemon...";
      case CONNECTED -> "Connected";
      case DISCONNECTED ->
          "The daemon is not reachable at "
              + socket
              + ". Start it with: praksis start. This window connects again by itself.";
      case INCOMPATIBLE -> "Cannot work with this daemon: " + detail;
    };
  }
}
