// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.link;

import static org.assertj.core.api.Assertions.assertThat;

import it.uhde.praksis.protocol.Response;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

class ApprovalsTest {
  private static Response.ApprovalList.Item request(long id, String state, String rule) {
    return new Response.ApprovalList.Item(
        id, "t", state, rule, "mine", "mail.move", Map.of("folder", "Trash"));
  }

  @Test
  void aRequestThatIsNewIsAnnouncedOnceAndTheOnesThereBeforeAreOnlyCounted() throws Exception {
    Path dir = Files.createTempDirectory("pd");
    List<String> notified = new CopyOnWriteArrayList<>();
    List<Integer> counts = new CopyOnWriteArrayList<>();
    try (FakeDaemon daemon = new FakeDaemon(FakeDaemon.socketIn(dir));
        Link link = new Link(FakeDaemon.socketIn(dir), 2000, List.of(Duration.ofMillis(30)))) {
      daemon.approvals(List.of(request(1, "PENDING", "mail.old"), request(2, "DENIED", "mail.no")));
      daemon.start();
      link.addListener(
          new Approvals(link, (title, body) -> notified.add(body), w -> counts.add(w.size())));
      link.start();

      // right after connecting: counted, not announced
      waitFor(() -> !counts.isEmpty());
      assertThat(counts.get(0)).isEqualTo(1);
      assertThat(notified).isEmpty();

      daemon.approvals(
          List.of(
              request(1, "PENDING", "mail.old"),
              request(3, "PENDING", "mail.new"),
              request(2, "DENIED", "mail.no")));
      daemon.changed("approvals");
      waitFor(() -> counts.size() >= 2);
      assertThat(counts.get(1)).isEqualTo(2);
      assertThat(notified)
          .singleElement()
          .satisfies(b -> assertThat(b).contains("mail.new").contains("mail.move"));

      // the same request again is not announced again
      daemon.changed("approvals");
      waitFor(() -> counts.size() >= 3);
      assertThat(notified).hasSize(1);

      // changes of other topics do not even ask
      daemon.changed("log");
      Thread.sleep(150);
      assertThat(counts).hasSize(3);
    }
  }

  private static void waitFor(java.util.function.BooleanSupplier c) throws Exception {
    long end = System.nanoTime() + 10_000_000_000L;
    while (!c.getAsBoolean()) {
      if (System.nanoTime() > end) {
        throw new AssertionError("timed out");
      }
      Thread.sleep(10);
    }
  }
}
