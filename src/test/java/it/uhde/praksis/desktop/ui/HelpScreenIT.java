// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import static org.assertj.core.api.Assertions.assertThat;

import it.uhde.praksis.desktop.link.FakeDaemon;
import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Hyperlink;
import javafx.scene.layout.Pane;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The Help tab with real controls and a daemon that serves two pages. */
class HelpScreenIT {
  private static boolean toolkit;

  private FakeDaemon daemon;
  private Link link;
  private final List<String> opened = new ArrayList<>();

  @BeforeAll
  static void startToolkit() {
    try {
      CompletableFuture<Void> started = new CompletableFuture<>();
      Platform.startup(() -> started.complete(null));
      started.get(30, TimeUnit.SECONDS);
      toolkit = true;
    } catch (IllegalStateException alreadyRunning) {
      toolkit = true;
    } catch (Exception | Error e) {
      toolkit = false;
    }
  }

  @BeforeEach
  void setUp() throws Exception {
    Assumptions.assumeTrue(toolkit, "JavaFX needs a display");
    Path dir = Files.createTempDirectory("pd");
    daemon = new FakeDaemon(FakeDaemon.socketIn(dir));
    daemon.start();
    link = Link.to(FakeDaemon.socketIn(dir));
    daemon.handler(
        r ->
            switch (r) {
              case Request.Help h when h.topic() == null ->
                  new Response.HelpTopics(
                      List.of(
                          new Response.HelpTopics.Topic("user/concepts", "Concepts"),
                          new Response.HelpTopics.Topic("user/rules", "Rules")));
              case Request.Help h when h.topic().equals("user/concepts") ->
                  new Response.HelpPage(
                      "user/concepts",
                      "Concepts",
                      "# Concepts\n\nSee [Rules](rules.md) and [the site](https://example.org/x).\n");
              case Request.Help h when h.topic().equals("user/rules") ->
                  new Response.HelpPage("user/rules", "Rules", "# Rules\n\n- one\n- two\n");
              default -> null;
            });
    Links.use(opened::add);
    Prompts.use(
        new Prompts() {
          @Override
          public boolean confirm(String header, String text) {
            opened.add("confirm: " + header);
            return true;
          }

          @Override
          public java.util.Optional<String> input(String header, String label) {
            return java.util.Optional.empty();
          }

          @Override
          public void show(String header, List<String> lines) {}

          @Override
          public int choose(String header, String text, List<String> options) {
            return 0;
          }
        });
  }

  @AfterEach
  void tearDown() {
    Links.use(null);
    Prompts.use(null);
    if (daemon != null) {
      daemon.close();
    }
  }

  private static <T> T onFx(Callable<T> job) throws Exception {
    CompletableFuture<T> result = new CompletableFuture<>();
    Platform.runLater(
        () -> {
          try {
            result.complete(job.call());
          } catch (Exception e) {
            result.completeExceptionally(e);
          }
        });
    return result.get(30, TimeUnit.SECONDS);
  }

  private static void await(String what, Callable<Boolean> condition) throws Exception {
    long end = System.nanoTime() + 15_000_000_000L;
    while (!onFx(condition)) {
      if (System.nanoTime() > end) {
        throw new AssertionError("timed out waiting for " + what);
      }
      Thread.sleep(20);
    }
  }

  private static List<Hyperlink> links(Node node) {
    List<Hyperlink> found = new ArrayList<>();
    if (node instanceof Hyperlink h) {
      found.add(h);
    }
    if (node instanceof javafx.scene.Parent p) {
      p.getChildrenUnmodifiable().forEach(c -> found.addAll(links(c)));
    }
    return found;
  }

  @Test
  void showsTheFirstPageThenFollowsALinkToAnotherAndAsksBeforeOpeningTheWeb() throws Exception {
    HelpScreen screen = onFx(() -> new HelpScreen(link));
    onFx(screen::content);
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the first page", () -> "user/concepts".equals(screen.current()));
    assertThat(onFx(() -> screen.topics.getItems().size())).isEqualTo(2);
    assertThat(onFx(() -> screen.topics.getSelectionModel().getSelectedItem().title()))
        .isEqualTo("Concepts");

    List<Hyperlink> links = onFx(() -> links(screen.page));
    assertThat(links).extracting(Hyperlink::getText).containsExactly("Rules", "the site");

    // a link to a web address asks first
    onFx(
        () -> {
          links.get(1).fire();
          return null;
        });
    assertThat(opened).containsExactly("confirm: Open this link?", "https://example.org/x");

    // a link to another page opens it in the tab, and the list follows
    onFx(
        () -> {
          links.get(0).fire();
          return null;
        });
    await("the second page", () -> "user/rules".equals(screen.current()));
    assertThat(onFx(() -> screen.topics.getSelectionModel().getSelectedItem().title()))
        .isEqualTo("Rules");
    assertThat(onFx(() -> ((Pane) screen.page).getChildren().size())).isEqualTo(2);
  }
}
