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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.scene.control.CheckBox;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The Entities tab with real JavaFX controls and a daemon that answers as scripted: the table and
 * the form made from the type, and what the tab sends when the person fills it and presses a
 * button.
 */
class EntitiesScreenIT {
  private static boolean toolkit;

  private FakeDaemon daemon;
  private Link link;
  private final List<String> asked = new ArrayList<>();
  private volatile boolean confirmAnswer = true;
  private volatile long total = 2;

  private final Prompts prompts =
      new Prompts() {
        @Override
        public boolean confirm(String header, String text) {
          asked.add("confirm: " + header + " / " + text);
          return confirmAnswer;
        }

        @Override
        public java.util.Optional<String> input(String header, String label) {
          return java.util.Optional.empty();
        }

        @Override
        public void show(String header, List<String> lines) {
          asked.add("show: " + header + " / " + String.join(" | ", lines));
        }

        @Override
        public int choose(String header, String text, List<String> options) {
          return 0;
        }
      };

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
    Prompts.use(prompts);
  }

  @AfterEach
  void tearDown() {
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

  @SuppressWarnings("unchecked")
  private <T extends Request> T last(Class<T> type) {
    List<Request> all = daemon.received();
    for (int i = all.size() - 1; i >= 0; i--) {
      if (type.isInstance(all.get(i))) {
        return (T) all.get(i);
      }
    }
    throw new AssertionError("no " + type.getSimpleName() + " was sent");
  }

  private static Response.EntityTypeList.EntityField field(
      String name, String type, boolean required, boolean sensitive, String ref) {
    return new Response.EntityTypeList.EntityField(
        name, type, required, false, sensitive, null, ref, ref == null ? null : "restrict");
  }

  private static final Response.EntityTypeList.EntityTypeInfo CONTACT =
      new Response.EntityTypeList.EntityTypeInfo(
          "contact",
          "Contact",
          null,
          "mine",
          "sha256:x",
          List.of(
              field("name", "string", true, false, null),
              field("email", "string", false, true, null),
              field("age", "int", false, false, null),
              field("vip", "bool", false, false, null),
              field("tags", "list", false, false, null),
              field("boss", "string", false, false, "contact")),
          List.of());

  private static Map<String, Object> row(String id, String name, int age) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("id", id);
    m.put("created", "2026-11-01T10:00:00Z");
    m.put("updated", "2026-11-01T11:00:00Z");
    m.put("created_by", "user");
    m.put("updated_by", "rule:x");
    m.put("name", name);
    m.put("age", age);
    m.put("vip", true);
    m.put("tags", List.of("a", "b"));
    return m;
  }

  private EntitiesScreen open() throws Exception {
    daemon.handler(
        r ->
            switch (r) {
              case Request.EntityTypes t -> new Response.EntityTypeList(List.of(CONTACT));
              case Request.EntityQuery q ->
                  new Response.EntityPage(
                      List.of(row("c1", "Mei", 41), row("c2", "Ole", 65)), total);
              case Request.EntityCreate c ->
                  new Response.EntityItem(true, row("c3", "New", 1), null);
              case Request.EntityUpdate u ->
                  new Response.EntityItem(true, row(u.id(), "Mei", 42), null);
              case Request.EntityDelete d ->
                  new Response.Done("deleted " + d.type() + " " + d.id());
              case Request.EntityRead rd ->
                  new Response.EntityItem(
                      true, row(rd.id(), "Mei", 41), Map.of("email", "mei@example.org"));
              default -> null;
            });
    EntitiesScreen screen = onFx(() -> new EntitiesScreen(link));
    onFx(screen::content);
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the table", () -> screen.table.getItems().size() == 2);
    return screen;
  }

  /** The control of a field of the form; call it on the JavaFX thread. */
  private static <T> T field(EntitiesScreen screen, String name, Class<T> type) {
    return type.cast(screen.fieldNode(name));
  }

  @Test
  void theTableAndTheFormAreMadeFromTheType() throws Exception {
    EntitiesScreen screen = open();
    List<String> columns =
        onFx(() -> screen.table.getColumns().stream().map(c -> c.getText()).toList());
    // no column for the sensitive email
    assertThat(columns).containsExactly("id", "name", "age", "vip", "tags", "boss", "updated");
    assertThat(last(Request.EntityQuery.class).type()).isEqualTo("contact");
    assertThat(last(Request.EntityQuery.class).limit()).isEqualTo(EntitiesScreen.PAGE);

    onFx(
        () -> {
          screen.table.getSelectionModel().select(0);
          return null;
        });
    assertThat(onFx(() -> field(screen, "name", TextField.class).getText())).isEqualTo("Mei");
    assertThat(onFx(() -> field(screen, "age", TextField.class).getText())).isEqualTo("41");
    assertThat(onFx(() -> field(screen, "vip", CheckBox.class).isSelected())).isTrue();
    assertThat(onFx(() -> field(screen, "tags", TextArea.class).getText()))
        .isEqualTo("[\"a\", \"b\"]");
    // the secret is not in the form
    assertThat(
            onFx(() -> field(screen, "email", javafx.scene.control.PasswordField.class).getText()))
        .isEmpty();
  }

  @Test
  void aChangeSendsOnlyWhatDiffersAndAClearedValueIsRemoved() throws Exception {
    EntitiesScreen screen = open();
    onFx(
        () -> {
          screen.table.getSelectionModel().select(0);
          return null;
        });
    // nothing changed: nothing is sent
    onFx(
        () -> {
          screen.save.fire();
          return null;
        });
    await("the message", () -> screen.message().equals("Nothing changed."));
    assertThat(daemon.received().stream().anyMatch(r -> r instanceof Request.EntityUpdate))
        .isFalse();

    onFx(
        () -> {
          field(screen, "age", TextField.class).setText("42");
          field(screen, "boss", TextField.class).setText("c2");
          field(screen, "email", javafx.scene.control.PasswordField.class).setText("new@x");
          field(screen, "tags", TextArea.class).setText("");
          screen.save.fire();
          return null;
        });
    await(
        "the update",
        () -> daemon.received().stream().anyMatch(r -> r instanceof Request.EntityUpdate));
    Request.EntityUpdate update = last(Request.EntityUpdate.class);
    assertThat(update.type()).isEqualTo("contact");
    assertThat(update.id()).isEqualTo("c1");
    Map<String, Object> expected = new LinkedHashMap<>();
    expected.put("age", "42");
    expected.put("boss", "c2");
    expected.put("email", "new@x");
    expected.put("tags", null); // cleared
    assertThat(update.values()).isEqualTo(expected);
    await("the message", () -> screen.message().equals("Saved."));
  }

  @Test
  void aNewEntityIsMadeFromTheFormWithTypedValues() throws Exception {
    EntitiesScreen screen = open();
    onFx(
        () -> {
          screen.create.fire();
          field(screen, "name", TextField.class).setText("Ida");
          field(screen, "age", TextField.class).setText("30");
          CheckBox vip = field(screen, "vip", CheckBox.class);
          vip.setIndeterminate(false);
          vip.setSelected(true);
          field(screen, "tags", TextArea.class).setText("[\"x\", 2]");
          screen.save.fire();
          return null;
        });
    await(
        "the create",
        () -> daemon.received().stream().anyMatch(r -> r instanceof Request.EntityCreate));
    Request.EntityCreate create = last(Request.EntityCreate.class);
    assertThat(create.values())
        .containsEntry("name", "Ida")
        .containsEntry("age", "30") // read as the type by the daemon
        .containsEntry("vip", true)
        .containsEntry("tags", List.of("x", 2))
        .doesNotContainKeys("email", "boss");
    await("the message", () -> screen.message().equals("Created."));
  }

  @Test
  void aWrongJsonIsSaidBeforeAnythingIsSent() throws Exception {
    EntitiesScreen screen = open();
    onFx(
        () -> {
          screen.create.fire();
          field(screen, "name", TextField.class).setText("Ida");
          field(screen, "tags", TextArea.class).setText("[1,");
          screen.save.fire();
          return null;
        });
    await("the message", () -> screen.message().contains("'tags' is not valid JSON"));
    assertThat(daemon.received().stream().anyMatch(r -> r instanceof Request.EntityCreate))
        .isFalse();
  }

  @Test
  void whatTheDaemonRefusesIsShown() throws Exception {
    EntitiesScreen screen = open();
    daemon.handler(
        r ->
            r instanceof Request.EntityCreate
                ? new Response.Error("field 'name' is required")
                : r instanceof Request.EntityQuery ? new Response.EntityPage(List.of(), 0) : null);
    onFx(
        () -> {
          screen.create.fire();
          screen.save.fire();
          return null;
        });
    await("the message", () -> screen.message().equals("field 'name' is required"));
  }

  @Test
  void deletingAsksFirstAndTheSecretIsShownOnlyOnRequest() throws Exception {
    EntitiesScreen screen = open();
    onFx(
        () -> {
          screen.table.getSelectionModel().select(1);
          return null;
        });
    onFx(
        () -> {
          screen.revealButton("email").fire();
          return null;
        });
    await(
        "the reveal",
        () -> asked.stream().anyMatch(a -> a.startsWith("show: email / mei@example.org")));
    assertThat(last(Request.EntityRead.class).reveal()).containsExactly("email");
    assertThat(last(Request.EntityRead.class).id()).isEqualTo("c2");

    confirmAnswer = false;
    onFx(
        () -> {
          screen.delete.fire();
          return null;
        });
    assertThat(asked).anyMatch(a -> a.startsWith("confirm: Delete Contact?") && a.contains("c2"));
    assertThat(daemon.received().stream().anyMatch(r -> r instanceof Request.EntityDelete))
        .isFalse();
    confirmAnswer = true;
    onFx(
        () -> {
          screen.delete.fire();
          return null;
        });
    await(
        "the delete",
        () -> daemon.received().stream().anyMatch(r -> r instanceof Request.EntityDelete));
    assertThat(last(Request.EntityDelete.class).id()).isEqualTo("c2");
    await("the message", () -> screen.message().equals("deleted contact c2"));
  }

  @Test
  void aFilterAPageAndASortAreAskedFromTheDaemon() throws Exception {
    total = 250;
    EntitiesScreen screen = open();
    assertThat(onFx(() -> screen.next.isDisabled())).isFalse();
    assertThat(onFx(() -> screen.previous.isDisabled())).isTrue();
    onFx(
        () -> {
          screen.next.fire();
          return null;
        });
    await("page two", () -> last(Request.EntityQuery.class).offset() == Integer.valueOf(100));
    assertThat(onFx(() -> screen.previous.isDisabled())).isFalse();

    onFx(
        () -> {
          screen.filterField.getSelectionModel().select("name");
          screen.filterText.setText("Me");
          screen.apply.fire();
          return null;
        });
    await("the filter", () -> last(Request.EntityQuery.class).filter() != null);
    assertThat(last(Request.EntityQuery.class).filter())
        .containsEntry("op", "prefix")
        .containsEntry("field", "name")
        .containsEntry("value", "Me");
    assertThat(last(Request.EntityQuery.class).offset()).isEqualTo(0);

    onFx(
        () -> {
          screen.filterField.getSelectionModel().select("age");
          screen.filterText.setText("41");
          screen.apply.fire();
          return null;
        });
    await(
        "the number",
        () ->
            "age"
                .equals(
                    last(Request.EntityQuery.class).filter() == null
                        ? null
                        : last(Request.EntityQuery.class).filter().get("field")));
    assertThat(last(Request.EntityQuery.class).filter()).containsEntry("op", "equals");
    assertThat(((Number) last(Request.EntityQuery.class).filter().get("value")).longValue())
        .isEqualTo(41L);

    onFx(
        () -> {
          screen.filterText.setText("many");
          screen.apply.fire();
          return null;
        });
    await("the message", () -> screen.message().equals("'many' is not a number."));

    onFx(
        () -> {
          screen.sortField.getSelectionModel().select("name");
          return null;
        });
    await("the sort", () -> "name".equals(last(Request.EntityQuery.class).sort()));
  }
}
