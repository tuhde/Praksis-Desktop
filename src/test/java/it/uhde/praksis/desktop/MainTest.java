// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import it.uhde.praksis.desktop.link.FakeDaemon;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class MainTest {
  @Test
  void theCheckSaysWhetherADaemonAnswersAndSpeaksOurProtocol() throws Exception {
    Path dir = Files.createTempDirectory("pd");
    Path socket = Home.socket(dir);
    assertThat(Main.check(socket)).isEqualTo(3);
    try (FakeDaemon ok = new FakeDaemon(socket)) {
      ok.start();
      assertThat(Main.check(socket)).isZero();
    }
    try (FakeDaemon other = new FakeDaemon(socket, 99)) {
      other.start();
      assertThat(Main.check(socket)).isEqualTo(4);
    }
  }

  @Test
  void theHomeIsTheArgumentThenTheEnvironmentThenTheUsersDirectory() {
    assertThat(Home.find("/tmp/x/../h")).isEqualTo(Path.of("/tmp/h"));
    assertThat(Home.find(null).toString()).isNotEmpty();
    assertThat(Home.socket(Path.of("/h"))).isEqualTo(Path.of("/h/praksis.sock"));
  }
}
