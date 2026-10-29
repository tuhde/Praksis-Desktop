// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import it.uhde.praksis.desktop.link.FakeDaemon;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** The runtime image, started as a person would: it runs, connects and reports. */
class ImageIT {
  private static final Path IMAGE = Path.of(System.getProperty("praksis.desktop.image"));

  private record Result(int exit, String output) {}

  private static Result run(String... args) throws Exception {
    List<String> command =
        new ArrayList<>(List.of(IMAGE.resolve("bin/praksis-desktop").toString()));
    command.addAll(List.of(args));
    Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
    p.getOutputStream().close();
    String output = new String(p.getInputStream().readAllBytes());
    return new Result(p.waitFor(), output);
  }

  @Test
  void theImageSaysItsVersion() throws Exception {
    Result r = run("--version");
    assertThat(r.exit()).isZero();
    assertThat(r.output()).contains("praksis-desktop 0.1.0-SNAPSHOT, protocol 1");
  }

  @Test
  void theImagePutsItselfIntoTheMenuOfTheDesktopAndRemovesItAgain() throws Exception {
    Path data = Files.createTempDirectory("share");
    Result done = run("--install-desktop-entry", "--data-home", data.toString());
    assertThat(done.exit()).as(done.output()).isZero();
    Path entry = data.resolve("applications/praksis-desktop.desktop");
    assertThat(Files.readString(entry))
        .contains("Exec=" + IMAGE.toAbsolutePath() + "/bin/praksis-desktop");
    assertThat(data.resolve("icons/hicolor/scalable/apps/praksis-desktop.svg")).exists();

    Result removed = run("--uninstall-desktop-entry", "--data-home", data.toString());
    assertThat(removed.exit()).isZero();
    assertThat(entry).doesNotExist();
  }

  @Test
  void theCheckTellsWhetherADaemonAnswersAndSpeaksOurProtocol() throws Exception {
    Path home = Files.createTempDirectory("pd");
    Result none = run("--check", "--home", home.toString());
    assertThat(none.exit()).isEqualTo(3);
    assertThat(none.output()).contains("no daemon answers");

    try (FakeDaemon daemon = new FakeDaemon(Home.socket(home))) {
      daemon.start();
      Result ok = run("--check", "--home", home.toString());
      assertThat(ok.exit()).as(ok.output()).isZero();
      assertThat(ok.output()).contains("daemon pid 42, ruleset mail (3 rules), protocol 1");
    }
    try (FakeDaemon other = new FakeDaemon(Home.socket(home), 99)) {
      other.start();
      assertThat(run("--check", "--home", home.toString()).exit()).isEqualTo(4);
    }
  }

  @Test
  void theWindowStartsAndConnectsToTheDaemon() throws Exception {
    Assumptions.assumeTrue(onPath("xvfb-run"), "xvfb-run is needed to open a window in a test");
    Path home = Files.createTempDirectory("pd");
    try (FakeDaemon daemon = new FakeDaemon(Home.socket(home))) {
      daemon.start();
      Process window =
          new ProcessBuilder(
                  "xvfb-run",
                  "-a",
                  IMAGE.resolve("bin/praksis-desktop").toString(),
                  "--home",
                  home.toString())
              .redirectErrorStream(true)
              .redirectOutput(ProcessBuilder.Redirect.DISCARD)
              .start();
      try {
        long end = System.nanoTime() + 60_000_000_000L;
        while (!daemon.requests().contains("Changes")) {
          assertThat(window.isAlive()).as("the window is still running").isTrue();
          assertThat(System.nanoTime()).as("the window to ask for changes").isLessThan(end);
          Thread.sleep(100);
        }
        assertThat(daemon.requests()).contains("Status", "Changes");
        // it asks about the requests for permissions after the first change, i.e. at once
        long approvalsEnd = System.nanoTime() + 20_000_000_000L;
        while (!daemon.requests().contains("Approvals") && System.nanoTime() < approvalsEnd) {
          Thread.sleep(100);
        }
        assertThat(daemon.requests()).contains("Approvals");
        assertThat(window.isAlive()).isTrue();
      } finally {
        window.descendants().forEach(ProcessHandle::destroyForcibly);
        window.destroyForcibly();
        window.waitFor(10, TimeUnit.SECONDS);
      }
    }
  }

  private static boolean onPath(String program) {
    try {
      Process p = new ProcessBuilder("which", program).redirectErrorStream(true).start();
      p.getInputStream().readAllBytes();
      return p.waitFor() == 0;
    } catch (IOException | InterruptedException e) {
      return false;
    }
  }
}
