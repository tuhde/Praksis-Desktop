// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.link;

import it.uhde.praksis.protocol.Client;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import it.uhde.praksis.protocol.Wire;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The connection to the daemon. It keeps one connection that waits for changes ({@link
 * Request.Changes}) and tells the listeners what changed, and it connects again, with growing
 * pauses, when the daemon goes away or restarts. Requests of the screens use a connection of their
 * own ({@link #ask}), so a long wait for changes never holds one up. It only knows the protocol:
 * what the screens show is decided elsewhere.
 */
public final class Link implements AutoCloseable {
  /** How the connection is. */
  public enum State {
    /** Trying to connect. */
    CONNECTING,
    /** Connected and in step with the daemon. */
    CONNECTED,
    /** The daemon is not there or went away. */
    DISCONNECTED,
    /** A daemon answers but speaks another protocol; the program cannot work with it. */
    INCOMPATIBLE
  }

  /** Is told what happens, on the thread of the connection. */
  public interface Listener {
    /** The state changed; {@code detail} says why when it is not connected. */
    default void state(State state, String detail) {}

    /** The daemon's status, once per connection. */
    default void status(Response.StatusReport status) {}

    /** These topics changed (all of them right after connecting). */
    default void changed(List<String> topics) {}
  }

  private final Path socket;
  private volatile String identity;
  private final int waitMillis;
  private final List<Duration> pauses;
  private final Duration incompatiblePause;
  private final List<Listener> listeners = new CopyOnWriteArrayList<>();
  private volatile boolean closed;
  private volatile State state = State.CONNECTING;
  private Thread thread;
  private volatile Client watching;

  /**
   * @param socket the socket of the daemon
   * @param waitMillis how long one request waits for a change (the daemon allows 30 seconds)
   * @param pauses the pauses between attempts to connect; the last one repeats
   */
  public Link(Path socket, int waitMillis, List<Duration> pauses) {
    this.socket = socket;
    this.waitMillis = waitMillis;
    this.pauses = List.copyOf(pauses);
    this.incompatiblePause = pauses.get(pauses.size() - 1).multipliedBy(6);
  }

  /** The name of the identity this link is for, or null if the daemon is not one of several. */
  public String identity() {
    return identity;
  }

  /** Names the identity, so that what is asked of the person says which one it concerns. */
  public void identity(String name) {
    this.identity = name;
  }

  /** A connection with the usual pauses: 0.5 s, 1 s, 2 s, 5 s. */
  public static Link to(Path socket) {
    return new Link(
        socket,
        25_000,
        List.of(
            Duration.ofMillis(500),
            Duration.ofSeconds(1),
            Duration.ofSeconds(2),
            Duration.ofSeconds(5)));
  }

  public void addListener(Listener listener) {
    listeners.add(listener);
  }

  public State state() {
    return state;
  }

  /** Starts the connection in the background. */
  public synchronized void start() {
    if (thread == null) {
      thread = Thread.ofPlatform().name("praksis-link").daemon().start(this::run);
    }
  }

  /** Sends one request on a connection of its own and waits for the answer. */
  public Response ask(Request request) throws IOException {
    try (Client client = Client.connect(socket)) {
      return client.send(request);
    }
  }

  private void run() {
    int attempt = 0;
    while (!closed) {
      set(State.CONNECTING, "");
      long pause = pauses.get(Math.min(attempt, pauses.size() - 1)).toMillis();
      try (Client client = Client.connect(socket)) {
        watching = client;
        Response answer = client.send(new Request.Status());
        if (!(answer instanceof Response.StatusReport status)) {
          throw new IOException("the daemon answered with something unexpected");
        }
        if (status.protocol() != Wire.PROTOCOL_VERSION) {
          set(
              State.INCOMPATIBLE,
              "the daemon speaks protocol "
                  + status.protocol()
                  + ", this program protocol "
                  + Wire.PROTOCOL_VERSION);
          pause = incompatiblePause.toMillis();
        } else {
          attempt = 0;
          set(State.CONNECTED, "");
          listeners.forEach(l -> l.status(status));
          long counter = 0;
          while (!closed) {
            Response r = client.send(new Request.Changes(counter, waitMillis));
            if (!(r instanceof Response.ChangeList changes)) {
              throw new IOException("the daemon answered with something unexpected");
            }
            counter = changes.counter();
            if (!changes.topics().isEmpty()) {
              listeners.forEach(l -> l.changed(changes.topics()));
            }
          }
        }
      } catch (IOException | RuntimeException e) {
        if (!closed) {
          set(State.DISCONNECTED, e.getMessage() == null ? e.toString() : e.getMessage());
        }
        attempt++;
      } finally {
        watching = null;
      }
      if (!closed) {
        try {
          Thread.sleep(pause);
        } catch (InterruptedException e) {
          return;
        }
      }
    }
  }

  private void set(State next, String detail) {
    if (state != next) {
      state = next;
      listeners.forEach(l -> l.state(next, detail));
    } else if (next == State.DISCONNECTED || next == State.INCOMPATIBLE) {
      listeners.forEach(l -> l.state(next, detail));
    }
  }

  @Override
  public void close() {
    closed = true;
    Client client = watching;
    if (client != null) {
      try {
        client.close();
      } catch (IOException e) {
        // closing is all we wanted
      }
    }
    Thread t = thread;
    if (t != null) {
      t.interrupt();
    }
  }
}
