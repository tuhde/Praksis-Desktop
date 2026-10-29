// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.link;

import static org.assertj.core.api.Assertions.assertThat;

import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

class LinkTest {
  private static final List<Duration> FAST = List.of(Duration.ofMillis(30), Duration.ofMillis(60));

  /** Records what the link tells. */
  private static final class Recorder implements Link.Listener {
    final List<String> states = new CopyOnWriteArrayList<>();
    final List<Response.StatusReport> statuses = new CopyOnWriteArrayList<>();
    final List<List<String>> changes = new CopyOnWriteArrayList<>();

    @Override
    public void state(Link.State state, String detail) {
      states.add(state + (detail.isEmpty() ? "" : ":" + detail));
    }

    @Override
    public void status(Response.StatusReport status) {
      statuses.add(status);
    }

    @Override
    public void changed(List<String> topics) {
      changes.add(topics);
    }
  }

  private static void await(String what, BooleanSupplier condition) throws Exception {
    long end = System.nanoTime() + 10_000_000_000L;
    while (!condition.getAsBoolean()) {
      if (System.nanoTime() > end) {
        throw new AssertionError("timed out waiting for " + what);
      }
      Thread.sleep(10);
    }
  }

  @Test
  void itConnectsReportsTheStatusAndPassesOnWhatChanges() throws Exception {
    Path dir = Files.createTempDirectory("pd");
    try (FakeDaemon daemon = new FakeDaemon(FakeDaemon.socketIn(dir));
        Link link = new Link(FakeDaemon.socketIn(dir), 2000, FAST)) {
      daemon.start();
      Recorder recorder = new Recorder();
      link.addListener(recorder);
      link.start();

      await("the status", () -> !recorder.statuses.isEmpty());
      assertThat(recorder.statuses.get(0).pid()).isEqualTo(42);
      assertThat(link.state()).isEqualTo(Link.State.CONNECTED);
      await("the first topics", () -> !recorder.changes.isEmpty());
      assertThat(recorder.changes.get(0)).contains("approvals", "log");

      daemon.changed("shadow");
      await("the next change", () -> recorder.changes.size() >= 2);
      assertThat(recorder.changes.get(1)).containsExactly("shadow");

      // a request of a screen does not wait behind the long wait for changes
      assertThat(link.ask(new Request.Status())).isInstanceOf(Response.StatusReport.class);
    }
  }

  @Test
  void itConnectsAgainWhenTheDaemonGoesAwayAndComesBack() throws Exception {
    Path dir = Files.createTempDirectory("pd");
    Path socket = FakeDaemon.socketIn(dir);
    Recorder recorder = new Recorder();
    try (Link link = new Link(socket, 2000, FAST)) {
      link.addListener(recorder);
      link.start();
      await(
          "a failed attempt",
          () -> recorder.states.stream().anyMatch(s -> s.startsWith("DISCONNECTED")));
      assertThat(link.state()).isIn(Link.State.DISCONNECTED, Link.State.CONNECTING);

      FakeDaemon first = new FakeDaemon(socket);
      first.start();
      await("the connection", () -> link.state() == Link.State.CONNECTED);

      first.stop();
      await("the loss", () -> link.state() == Link.State.DISCONNECTED);

      try (FakeDaemon second = new FakeDaemon(socket)) {
        second.start();
        await("the connection again", () -> link.state() == Link.State.CONNECTED);
        await("a status of the new daemon", () -> recorder.statuses.size() >= 2);
        second.changed("log");
        await("a change", () -> recorder.changes.stream().anyMatch(c -> c.equals(List.of("log"))));
      }
    }
  }

  @Test
  void aDaemonOfAnotherProtocolIsReportedAndNotUsed() throws Exception {
    Path dir = Files.createTempDirectory("pd");
    try (FakeDaemon daemon = new FakeDaemon(FakeDaemon.socketIn(dir), 99);
        Link link = new Link(FakeDaemon.socketIn(dir), 2000, FAST)) {
      daemon.start();
      Recorder recorder = new Recorder();
      link.addListener(recorder);
      link.start();

      await("the verdict", () -> link.state() == Link.State.INCOMPATIBLE);
      assertThat(recorder.states).anyMatch(s -> s.contains("speaks protocol 99"));
      assertThat(recorder.statuses).isEmpty();
      assertThat(recorder.changes).isEmpty();
    }
  }
}
