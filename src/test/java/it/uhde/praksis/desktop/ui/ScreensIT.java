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
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The screens of the engine with real JavaFX controls (on a virtual display, see the failsafe
 * configuration) and a daemon that answers as scripted: what a screen shows from the answers, and
 * what it sends when the person selects a row and presses a button.
 */
class ScreensIT {
  private static boolean toolkit;

  private FakeDaemon daemon;
  private Link link;
  private final List<String> asked = new ArrayList<>();
  private final List<Object> answers = new ArrayList<>();
  private volatile boolean confirmAnswer = true;
  private volatile Optional<java.nio.file.Path> saveTarget = Optional.empty();

  /** Answers the prompts as the test says. */
  private final Prompts prompts =
      new Prompts() {
        @Override
        public boolean confirm(String header, String text) {
          asked.add("confirm: " + header + " / " + text.replace('\n', ' '));
          return confirmAnswer;
        }

        @Override
        public Optional<java.nio.file.Path> saveAs(String header, String suggestedName) {
          asked.add("saveAs: " + header + " / " + suggestedName);
          return saveTarget;
        }

        @Override
        public Optional<String> input(String header, String label) {
          asked.add("input: " + header);
          return Optional.of("because");
        }

        @Override
        public void show(String header, List<String> lines) {
          asked.add("show: " + header + " / " + String.join(" | ", lines));
        }

        @Override
        public int choose(String header, String text, List<String> options) {
          asked.add("choose: " + header);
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

  private static void awaitRequest(FakeDaemon daemon, Class<? extends Request> type)
      throws Exception {
    long end = System.nanoTime() + 15_000_000_000L;
    while (daemon.received().stream().noneMatch(type::isInstance)) {
      if (System.nanoTime() > end) {
        throw new AssertionError("the daemon did not get a " + type.getSimpleName());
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

  // ------------------------------------------------------------------------------------------

  private static Response.ApprovalList.Item request(long id, String state, String rule) {
    return new Response.ApprovalList.Item(
        id, "2026-01-01T00:00:00Z", state, rule, "mine", "mail.move", Map.of("folder", "Trash"));
  }

  @Test
  void aRequestIsAnsweredWithOnceAlwaysOrDenyAndMissedEventsAreReplayed() throws Exception {
    daemon.handler(
        r ->
            switch (r) {
              case Request.Approvals a ->
                  new Response.ApprovalList(
                      List.of(
                          request(7, "PENDING", "mail.lists"), request(6, "DENIED", "mail.old")),
                      Map.of("mail.lists", 3),
                      Map.of("mail.lists", "no grant for mail.move"));
              case Request.Answer a -> new Response.Done("answered " + a.id());
              case Request.Missed m -> new Response.Done(m.action() + " done");
              default -> null;
            });
    RequestsScreen screen = onFx(() -> new RequestsScreen(link));
    onFx(screen::content);
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the requests", () -> screen.table.getItems().size() == 2);

    // the newest request first; nothing can be answered before one is selected
    assertThat(onFx(() -> screen.table.getItems().get(0).id())).isEqualTo(7L);
    assertThat(onFx(() -> screen.once.isDisable())).isTrue();
    onFx(
        () -> {
          screen.table.getSelectionModel().select(0);
          return null;
        });
    assertThat(
            onFx(
                () ->
                    screen.once.isDisable()
                        || screen.always.isDisable()
                        || screen.deny.isDisable()))
        .isFalse();

    onFx(
        () -> {
          screen.once.fire();
          return null;
        });
    awaitRequest(daemon, Request.Answer.class);
    assertThat(last(Request.Answer.class)).isEqualTo(new Request.Answer(7, "once", null));

    // "always" asks what to do with the missed events: the first choice is to replay them
    daemon.received().clear();
    onFx(
        () -> {
          screen.always.fire();
          return null;
        });
    awaitRequest(daemon, Request.Answer.class);
    assertThat(last(Request.Answer.class)).isEqualTo(new Request.Answer(7, "always", "replay"));
    assertThat(asked).contains("choose: Allow always");

    daemon.received().clear();
    onFx(
        () -> {
          screen.deny.fire();
          return null;
        });
    awaitRequest(daemon, Request.Answer.class);
    assertThat(last(Request.Answer.class)).isEqualTo(new Request.Answer(7, "deny", null));

    // a request that is answered already cannot be answered again
    onFx(
        () -> {
          screen.table.getSelectionModel().select(1);
          return null;
        });
    assertThat(onFx(() -> screen.once.isDisable())).isTrue();

    // the missed events of a disabled rule can be replayed
    assertThat(onFx(() -> screen.replay.isDisable())).isTrue();
    onFx(
        () -> {
          screen.missedList.getSelectionModel().select(0);
          return null;
        });
    assertThat(onFx(() -> screen.replay.isDisable())).isFalse();
    onFx(
        () -> {
          screen.replay.fire();
          return null;
        });
    awaitRequest(daemon, Request.Missed.class);
    assertThat(last(Request.Missed.class)).isEqualTo(new Request.Missed("mail.lists", "replay"));
  }

  @Test
  void aGrantIsRevokedAfterConfirmation() throws Exception {
    daemon.handler(
        r ->
            switch (r) {
              case Request.Grants g ->
                  new Response.GrantList(
                      List.of(
                          new Response.GrantList.Item(
                              "mail-sort",
                              "mail",
                              "mail.move",
                              Map.of("folder", "one_of = [\"Spam\"]"),
                              "sort")),
                      List.of(
                          new Response.GrantList.Credential(
                              "imap:test",
                              List.of("imap.inbox"),
                              "kwallet-query",
                              "test mailbox")));
              case Request.Revoke v -> new Response.Done("revoked " + v.id());
              default -> null;
            });
    GrantsScreen screen = onFx(() -> new GrantsScreen(link));
    onFx(screen::content);
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the grants", () -> screen.grantTable.getItems().size() == 1);
    assertThat(onFx(() -> screen.revoke.isDisable())).isTrue();
    onFx(
        () -> {
          screen.grantTable.getSelectionModel().select(0);
          return null;
        });
    onFx(
        () -> {
          screen.revoke.fire();
          return null;
        });
    awaitRequest(daemon, Request.Revoke.class);
    assertThat(last(Request.Revoke.class).id()).isEqualTo("mail-sort");
    assertThat(asked).anyMatch(a -> a.startsWith("confirm: Revoke the grant mail-sort"));
  }

  @Test
  void aRuleOnTrialIsShownWithWhatItWouldDoAndPromoted() throws Exception {
    var sample =
        new Response.ShadowList.Sample(
            "e1", List.of("mail.move folder=Spam"), "", List.of("mail.lists: OK"));
    var item =
        new Response.ShadowList.Item(
            "mail.lists",
            "sha256:1",
            "2026-01-01T00:00:00Z",
            true,
            4,
            3,
            0,
            0,
            true,
            "ready to promote",
            List.of(sample));
    daemon.handler(
        r ->
            switch (r) {
              case Request.Shadow s -> new Response.ShadowList(true, List.of(item));
              case Request.ShadowPromote p -> new Response.Done("Promoted " + p.rule());
              default -> null;
            });
    ShadowScreen screen = onFx(() -> new ShadowScreen(link));
    onFx(screen::content);
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the trial", () -> screen.table.getItems().size() == 1);
    // the first rule is selected, and the detail says what it would call
    await(
        "the detail", () -> screen.detail.getText().contains("would call   mail.move folder=Spam"));
    assertThat(onFx(() -> screen.detail.getText())).contains("really done  mail.lists: OK");
    onFx(
        () -> {
          screen.promote.fire();
          return null;
        });
    awaitRequest(daemon, Request.ShadowPromote.class);
    assertThat(last(Request.ShadowPromote.class).rule()).isEqualTo("mail.lists");
  }

  @Test
  void aProposalIsShownWithItsChecksAndApprovedForTheCommitThatWasLookedAt() throws Exception {
    var commit =
        new Response.ProposalList.Commit(
            "0123456789abcdef", "Test", "ai", false, "", "A rule", "because");
    var proposal =
        new Response.ProposalList.Proposal(
            "mine@ai-new", "mine", "ai-new", "0123456789abcdef", List.of(commit));
    var good =
        new Response.Verification(
            true,
            "t",
            3,
            0,
            0,
            List.of(),
            "SHADOW",
            List.of(new Response.Verification.Decision("06.lists", "new", "SHADOW", List.of("x"))),
            null);
    var bad =
        new Response.Verification(
            true,
            "t",
            3,
            1,
            0,
            List.of(new Response.Verification.Finding("ERROR", "access", "06.trash", "new access")),
            "APPROVAL",
            List.of(),
            null);
    daemon.handler(
        r ->
            switch (r) {
              case Request.Proposals p -> new Response.ProposalList(List.of(proposal), null);
              case Request.ProposalShow s -> new Response.ProposalDetail(proposal, good);
              case Request.ProposalApprove a ->
                  new Response.Lines(true, List.of("Approved " + a.name()));
              default -> null;
            });
    ProposalsScreen screen = onFx(() -> new ProposalsScreen(link));
    onFx(screen::content);
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the proposal", () -> screen.table.getItems().size() == 1);
    await(
        "the checks",
        () -> screen.detail.getText().contains("This change runs in shadow mode first"));
    assertThat(onFx(() -> screen.detail.getText()))
        .contains("Proposal mine@ai-new at 0123456789abcdef")
        .contains("Test (ai, not signed): A rule")
        .contains("SHADOW 06.lists (new)");
    assertThat(onFx(() -> screen.approve.isDisable())).isFalse();
    onFx(
        () -> {
          screen.approve.fire();
          return null;
        });
    awaitRequest(daemon, Request.ProposalApprove.class);
    assertThat(last(Request.ProposalApprove.class))
        .isEqualTo(new Request.ProposalApprove("mine@ai-new", "0123456789", false));

    // a proposal with errors cannot be approved from here
    daemon.handler(
        r ->
            switch (r) {
              case Request.Proposals p -> new Response.ProposalList(List.of(proposal), null);
              case Request.ProposalShow s -> new Response.ProposalDetail(proposal, bad);
              default -> null;
            });
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the errors", () -> screen.detail.getText().contains("ERROR access 06.trash"));
    assertThat(onFx(() -> screen.approve.isDisable())).isTrue();
  }

  @Test
  void anUpdateThatIsRefusedForAccessCanBeAcceptedAfterAsking() throws Exception {
    daemon.handler(
        r ->
            switch (r) {
              case Request.Effective e ->
                  new Response.EffectiveView(
                      "mail+mine",
                      false,
                      List.of(),
                      List.of(
                          new Response.EffectiveView.Rule(
                              "mail.lists",
                              "mail",
                              "mine",
                              "sha256:1",
                              List.of("mail: add", "mine: patch"),
                              "unverified",
                              "last changed by Test",
                              "why",
                              false,
                              "event mail.received")),
                      List.of());
              case Request.Layers l -> new Response.LayerList(List.of());
              case Request.LayersUpdate u ->
                  u.acceptNewAccess()
                      ? new Response.Lines(true, List.of("The pins were written."))
                      : new Response.Lines(
                          false, List.of("Not updated.", "run again with --accept-new-access"));
              default -> null;
            });
    RulesetScreen screen = onFx(() -> new RulesetScreen(link));
    onFx(screen::content);
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the rules", () -> screen.ruleTable.getItems().size() == 1);
    await("the detail", () -> screen.detail.getText().contains("history: mail: add; mine: patch"));

    onFx(
        () -> {
          screen.update.fire();
          return null;
        });
    long end = System.nanoTime() + 15_000_000_000L;
    while (daemon.received().stream().filter(Request.LayersUpdate.class::isInstance).count() < 2) {
      assertThat(System.nanoTime()).isLessThan(end);
      Thread.sleep(20);
    }
    List<Request.LayersUpdate> updates =
        daemon.received().stream()
            .filter(Request.LayersUpdate.class::isInstance)
            .map(Request.LayersUpdate.class::cast)
            .toList();
    assertThat(updates.get(0).acceptNewAccess()).isFalse();
    assertThat(updates.get(1).acceptNewAccess()).isTrue();
    assertThat(asked).anyMatch(a -> a.startsWith("confirm: Update anyway?"));
  }

  // ---------------------------------------------------------------- forms, commands and views

  private static List<Response.CommandList.Param> formParams() {
    return List.of(
        new Response.CommandList.Param("message", "string", true, null, "The mail"),
        new Response.CommandList.Param("count", "int", false, "3", null),
        new Response.CommandList.Param("ratio", "double", false, null, null),
        new Response.CommandList.Param("flag", "bool", false, "true", null),
        new Response.CommandList.Param("when", "timestamp", false, null, null),
        new Response.CommandList.Param("tags", "list", false, null, null),
        new Response.CommandList.Param("meta", "map", false, null, null));
  }

  /** The control of the n-th row of a form. */
  private static javafx.scene.Node field(Forms.Form form, int row) {
    return ((javafx.scene.layout.GridPane) form.node())
        .getChildren().stream()
            .filter(
                n ->
                    javafx.scene.layout.GridPane.getRowIndex(n) != null
                        && javafx.scene.layout.GridPane.getRowIndex(n) == row
                        && javafx.scene.layout.GridPane.getColumnIndex(n) == 1)
            .findFirst()
            .orElseThrow();
  }

  @Test
  void aFormGivesTheValuesTypedAndSaysWhatIsWrongInWords() throws Exception {
    Forms.Form form = onFx(() -> Forms.build(formParams(), Map.of("message", "m1")));

    // what the person did not touch: the defaults, typed; optional empty fields are left out
    assertThat(onFx(() -> form.collect().call()))
        .containsEntry("message", "m1")
        .containsEntry("count", 3L)
        .containsEntry("flag", true)
        .doesNotContainKeys("ratio", "when", "tags", "meta");

    onFx(
        () -> {
          ((javafx.scene.control.TextField) field(form, 0)).setText("m2");
          ((javafx.scene.control.TextField) field(form, 1)).setText("42");
          ((javafx.scene.control.TextField) field(form, 2)).setText("0.5");
          ((javafx.scene.control.CheckBox) field(form, 3)).setSelected(false);
          ((javafx.scene.control.TextField) field(form, 4)).setText("2026-01-31T10:00:00Z");
          ((javafx.scene.control.TextArea) field(form, 5)).setText("[\"a\", \"b\"]");
          ((javafx.scene.control.TextArea) field(form, 6)).setText("{\"k\": 1}");
          return null;
        });
    Map<String, Object> values = onFx(() -> form.collect().call());
    assertThat(values)
        .containsEntry("message", "m2")
        .containsEntry("count", 42L)
        .containsEntry("ratio", 0.5)
        .containsEntry("flag", false)
        .containsEntry("when", "2026-01-31T10:00:00Z")
        .containsEntry("tags", List.of("a", "b"))
        .containsEntry("meta", Map.of("k", 1));

    onFx(
        () -> {
          ((javafx.scene.control.TextField) field(form, 0)).setText("");
          ((javafx.scene.control.TextField) field(form, 1)).setText("many");
          ((javafx.scene.control.TextField) field(form, 4)).setText("yesterday");
          ((javafx.scene.control.TextArea) field(form, 5)).setText("{}");
          ((javafx.scene.control.TextArea) field(form, 6)).setText("{oops");
          return null;
        });
    String problems =
        org.junit.jupiter.api.Assertions.assertThrows(
                Exception.class, () -> onFx(() -> form.collect().call()))
            .getCause()
            .getMessage();
    assertThat(problems)
        .contains("The mail is needed.")
        .contains("count must be a whole number.")
        .contains("when must be a time like")
        .contains("tags must be a list")
        .contains("meta is not valid JSON");
  }

  @Test
  void aCommandHasAFormAndShowsWhatTheDaemonDid() throws Exception {
    var file =
        new Response.CommandList.Command(
            "mail.file",
            "File a mail",
            "Moves one mail.",
            "mine",
            "local-write",
            null,
            List.of(
                new Response.CommandList.Param("message", "string", true, null, "The mail"),
                new Response.CommandList.Param("count", "int", false, null, null)));
    var held =
        new Response.CommandList.Command(
            "mail.held", "Held", null, "mine", "local-write", "no grant for mail.move", List.of());
    daemon.handler(
        r ->
            switch (r) {
              case Request.Commands c -> new Response.CommandList(List.of(file, held));
              case Request.RunCommand run -> new Response.CommandStarted("ev1");
              case Request.Outcome o ->
                  new Response.Outcome(
                      true,
                      List.of(
                          new Response.LogLines.Line(
                              "t", "ev1", "mail.file", "move", "OK", "mail.move")));
              default -> null;
            });
    CommandsScreen screen = onFx(() -> new CommandsScreen(link));
    onFx(screen::content);
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the commands", () -> screen.table.getItems().size() == 2);

    // the first command is selected at once; a refused one cannot be run
    assertThat(onFx(() -> screen.table.getSelectionModel().getSelectedIndex())).isZero();
    assertThat(onFx(() -> screen.run.isDisable())).isFalse();
    onFx(
        () -> {
          screen.table.getSelectionModel().select(1);
          return null;
        });
    assertThat(onFx(() -> screen.run.isDisable())).isTrue();
    assertThat(onFx(() -> screen.message())).contains("no grant for mail.move");

    onFx(
        () -> {
          screen.table.getSelectionModel().select(0);
          return null;
        });
    assertThat(onFx(() -> screen.run.isDisable())).isFalse();

    // a missing argument is said before anything is sent
    onFx(
        () -> {
          screen.run.fire();
          return null;
        });
    assertThat(onFx(() -> screen.message())).contains("The mail is needed.");
    assertThat(daemon.received()).noneMatch(r -> r instanceof Request.RunCommand);

    // fill the form in and run it
    Forms.Form form = onFx(screen::form);
    onFx(
        () -> {
          ((javafx.scene.control.TextField) field(form, 0)).setText("m9");
          screen.run.fire();
          return null;
        });
    awaitRequest(daemon, Request.RunCommand.class);
    assertThat(last(Request.RunCommand.class))
        .isEqualTo(new Request.RunCommand("mail.file", Map.of("message", "m9"), "praksis-desktop"));
    try {
      await("the result", () -> screen.result.getText().contains("OK  move: mail.move"));
    } catch (AssertionError e) {
      throw new AssertionError(
          e.getMessage()
              + " / message: "
              + onFx(screen::message)
              + " / result: "
              + onFx(() -> screen.result.getText()),
          e);
    }
    assertThat(onFx(() -> screen.message())).isEqualTo("Done.");
  }

  // ------------------------------------------------------------------------------- views

  private static Response.ViewComponent part(String type) {
    return new Response.ViewComponent(
        type, null, null, null, null, null, null, null, null, null, null, null, null);
  }

  private Response.ResolvedView resolved(Object selected) {
    var action =
        new Response.ViewComponent.Action(
            "Archive", "mail.file", Map.of("message", "m1"), "Move it?");
    var rows =
        List.of(
            new Response.ViewComponent.Row(
                List.of("ann@example.org", "Lunch", 2048L),
                new Response.ViewComponent.Select("message", "m1"),
                List.of(action)),
            new Response.ViewComponent.Row(
                List.of("bob@example.org", "Minutes", 10L),
                new Response.ViewComponent.Select("message", "m2"),
                List.of()));
    var table =
        new Response.ViewComponent(
            "table",
            null,
            null,
            null,
            null,
            "No mail",
            List.of(
                new Response.ViewComponent.Column("From", "text"),
                new Response.ViewComponent.Column("Subject", "text"),
                new Response.ViewComponent.Column("Size", "bytes")),
            rows,
            null,
            null,
            null,
            null,
            null);
    var text =
        new Response.ViewComponent(
            "text",
            "Selected: " + selected,
            "title",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    var broken =
        new Response.ViewComponent(
            "table",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            "no such key: items");
    return new Response.ResolvedView(
        "mail.inbox",
        "Mail",
        1,
        List.of(),
        List.of(text, table, part("gauge"), broken),
        List.of("source 'x': down"));
  }

  @Test
  void aViewIsDrawnFromWhatTheDaemonResolvedAndAClickAsksForItAgainWithTheNewState()
      throws Exception {
    var info = new Response.ViewList.ViewInfo("mail.inbox", "Mail", null, 1, "mine", List.of());
    var newer =
        new Response.ViewList.ViewInfo("mail.new", "From the future", null, 2, "mine", List.of());
    var file =
        new Response.CommandList.Command(
            "mail.file",
            "File a mail",
            null,
            "mine",
            "local-write",
            null,
            List.of(new Response.CommandList.Param("message", "string", true, null, null)));
    daemon.handler(
        r ->
            switch (r) {
              case Request.Views v -> new Response.ViewList(List.of(info, newer));
              case Request.Commands c -> new Response.CommandList(List.of(file));
              case Request.ViewResolve v -> resolved(v.params().get("message"));
              case Request.RunCommand run -> new Response.CommandStarted("ev1");
              case Request.Outcome o ->
                  new Response.Outcome(
                      true,
                      List.of(
                          new Response.LogLines.Line("t", "ev1", "mail.file", "move", "OK", "x")));
              default -> null;
            });
    ViewsScreen screen = onFx(() -> new ViewsScreen(link));
    javafx.scene.layout.BorderPane root = new javafx.scene.layout.BorderPane();
    onFx(
        () -> {
          root.setCenter(screen.content());
          javafx.stage.Stage stage = new javafx.stage.Stage();
          stage.setScene(new javafx.scene.Scene(root, 900, 600));
          stage.show();
          screen.refresh();
          return null;
        });
    await("the first view", () -> screen.shown != null);

    // what the daemon resolved is drawn, and what this program does not know is said so
    assertThat(onFx(() -> texts(screen.shown)))
        .contains("Selected: null", "ann@example.org", "Lunch", "2 KB");
    assertThat(onFx(() -> texts(screen.shown)))
        .anyMatch(t -> t.contains("a part of the type 'gauge'"))
        .anyMatch(t -> t.contains("table: no such key: items"))
        .anyMatch(t -> t.contains("! source 'x': down"));

    // a click on a row sets the view parameter and asks for the view again
    @SuppressWarnings("unchecked")
    javafx.scene.control.TableView<Response.ViewComponent.Row> table =
        (javafx.scene.control.TableView<Response.ViewComponent.Row>)
            onFx(() -> screen.shown.lookup(".table-view"));
    onFx(
        () -> {
          table.getSelectionModel().select(1);
          return null;
        });
    await(
        "the second request",
        () ->
            daemon.received().stream().filter(Request.ViewResolve.class::isInstance).count() >= 2);
    assertThat(last(Request.ViewResolve.class).params()).containsEntry("message", "m2");
    assertThat(last(Request.ViewResolve.class).maxSchema()).isEqualTo(1);
    await("the new state", () -> texts(screen.shown).contains("Selected: m2"));

    // the button of a row starts the command with the arguments of the view, after asking
    await("the buttons of the rows", () -> screen.shown.lookupAll(".button").size() >= 1);
    onFx(
        () -> {
          ((javafx.scene.control.Button) screen.shown.lookupAll(".button").iterator().next())
              .fire();
          return null;
        });
    awaitRequest(daemon, Request.RunCommand.class);
    assertThat(last(Request.RunCommand.class).args()).isEqualTo(Map.of("message", "m1"));
    assertThat(asked).anyMatch(a -> a.startsWith("confirm: Archive"));
    await(
        "the view to be asked for again",
        () ->
            daemon.received().stream().filter(Request.ViewResolve.class::isInstance).count() >= 3);

    // a view for a newer schema is not asked for, and the person is told
    onFx(
        () -> {
          screen.list.getSelectionModel().select(1);
          return null;
        });
    await("the message", () -> screen.message().contains("UI schema 2"));
    assertThat(
            daemon.received().stream()
                .filter(Request.ViewResolve.class::isInstance)
                .map(r -> ((Request.ViewResolve) r).view()))
        .doesNotContain("mail.new");
  }

  @Test
  void aClickCanStartACommandAButtonCanSetStateAndAnInputSetsAParameterOnEnter() throws Exception {
    var info = new Response.ViewList.ViewInfo("mail.inbox", "Mail", null, 1, "mine", List.of());
    var read =
        new Response.CommandList.Command(
            "mail.read",
            "Mark as read",
            null,
            "mine",
            "local-write",
            null,
            List.of(new Response.CommandList.Param("message", "string", true, null, null)));
    var then =
        new Response.ViewComponent.Action("mail.read", "mail.read", Map.of("message", "m1"), null);
    var list =
        new Response.ViewComponent(
            "list",
            null,
            null,
            null,
            null,
            "No mail",
            List.of(),
            List.of(
                new Response.ViewComponent.Row(
                    List.of("Lunch", ""),
                    new Response.ViewComponent.Select("message", "m1", List.of(), then),
                    List.of())),
            null,
            null,
            null,
            null,
            null);
    var more =
        new Response.ViewComponent(
            "button",
            null,
            null,
            "More",
            true,
            null,
            null,
            null,
            null,
            List.of(),
            null,
            null,
            null,
            null,
            new Response.ViewComponent.Select("limit", 300, List.of("message")));
    var input =
        new Response.ViewComponent(
            "input",
            "",
            null,
            "Search",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            new Response.ViewComponent.Select("query", null));
    daemon.handler(
        r ->
            switch (r) {
              case Request.Views v -> new Response.ViewList(List.of(info));
              case Request.Commands c -> new Response.CommandList(List.of(read));
              case Request.ViewResolve v ->
                  new Response.ResolvedView(
                      "mail.inbox", "Mail", 1, List.of(), List.of(list, more, input), List.of());
              case Request.RunCommand run -> new Response.CommandStarted("ev1");
              case Request.Outcome o ->
                  new Response.Outcome(
                      true,
                      List.of(
                          new Response.LogLines.Line("t", "ev1", "mail.read", "mark", "OK", "x")));
              default -> null;
            });
    ViewsScreen screen = onFx(() -> new ViewsScreen(link));
    javafx.scene.layout.BorderPane root = new javafx.scene.layout.BorderPane();
    onFx(
        () -> {
          root.setCenter(screen.content());
          javafx.stage.Stage stage = new javafx.stage.Stage();
          stage.setScene(new javafx.scene.Scene(root, 900, 600));
          stage.show();
          screen.refresh();
          return null;
        });
    await("the first view", () -> screen.shown != null);

    // opening a row sets the parameter and starts the command of the click
    @SuppressWarnings("unchecked")
    javafx.scene.control.ListView<Response.ViewComponent.Row> rows =
        (javafx.scene.control.ListView<Response.ViewComponent.Row>)
            onFx(() -> screen.shown.lookup(".list-view"));
    onFx(
        () -> {
          rows.getSelectionModel().select(0);
          return null;
        });
    awaitRequest(daemon, Request.RunCommand.class);
    assertThat(last(Request.RunCommand.class).command()).isEqualTo("mail.read");
    assertThat(last(Request.RunCommand.class).args()).isEqualTo(Map.of("message", "m1"));
    assertThat(last(Request.ViewResolve.class).params()).containsEntry("message", "m1");

    // a button without a command only sets state, and forgets what it says to clear
    onFx(
        () -> {
          screen.shown.lookupAll(".button").stream()
              .map(n -> (javafx.scene.control.Button) n)
              .filter(b -> "More".equals(b.getText()))
              .findFirst()
              .orElseThrow()
              .fire();
          return null;
        });
    await(
        "the state of the button",
        () -> last(Request.ViewResolve.class).params().containsKey("limit"));
    assertThat(last(Request.ViewResolve.class).params())
        .containsEntry("limit", 300)
        .doesNotContainKey("message");

    // a line of input sets its parameter when Enter is pressed
    onFx(
        () -> {
          javafx.scene.control.TextField field =
              (javafx.scene.control.TextField) screen.shown.lookup(".text-field");
          assertThat(field.getPromptText()).isEqualTo("Search");
          field.setText("invoice");
          field.fireEvent(
              new javafx.event.ActionEvent(field, field)); // what Enter does in a text field
          return null;
        });
    await(
        "the search",
        () -> "invoice".equals(last(Request.ViewResolve.class).params().get("query")));
  }

  private static Response.ViewComponent richPart(Response.ViewComponent.Rich rich) {
    return new Response.ViewComponent(
        "richtext",
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        rich);
  }

  @Test
  void richTextIsOnlyDrawnAsTextLinksAskFirstImagesWaitAndAFileIsSavedWhereThePersonSays()
      throws Exception {
    var info = new Response.ViewList.ViewInfo("mail.reader", "Mail", null, 1, "mine", List.of());
    var blocks =
        List.of(
            new Response.ViewComponent.Block(
                "paragraph",
                0,
                false,
                List.of(
                    new Response.ViewComponent.Run(
                        "<script>alert(1)</script> <b>not bold</b> ",
                        false,
                        false,
                        false,
                        false,
                        null,
                        null),
                    new Response.ViewComponent.Run(
                        "click me", false, false, false, false, "https://ok.example/path", null),
                    new Response.ViewComponent.Run(
                        "javascript link",
                        false,
                        false,
                        false,
                        false,
                        "javascript:alert(1)",
                        null)),
                List.of()));
    var save =
        new Response.ViewComponent.Action(
            "Save",
            "",
            Map.of(),
            null,
            new Response.ViewComponent.Download(
                "mail.attachment", Map.of("message", "m1", "name", "report.pdf"), "report.pdf"));
    var table =
        new Response.ViewComponent(
            "table",
            null,
            null,
            null,
            null,
            null,
            List.of(new Response.ViewComponent.Column("Name", "text")),
            List.of(new Response.ViewComponent.Row(List.of("report.pdf"), null, List.of(save))),
            null,
            null,
            null,
            null,
            null);
    java.nio.file.Path temporary = Files.createTempFile("praksis-fetch", ".part");
    Files.write(temporary, new byte[] {1, 2, 3, 4});
    daemon.handler(
        r ->
            switch (r) {
              case Request.Views v -> new Response.ViewList(List.of(info));
              case Request.Commands c -> new Response.CommandList(List.of());
              case Request.ViewResolve v ->
                  new Response.ResolvedView(
                      "mail.reader",
                      "Mail",
                      1,
                      List.of(),
                      List.of(
                          richPart(new Response.ViewComponent.Rich(blocks, 2, "images")), table),
                      List.of());
              case Request.Fetch f ->
                  new Response.Fetched(temporary.toString(), "report.pdf", "application/pdf", 4);
              default -> null;
            });
    List<String> opened = new CopyOnWriteArrayList<>();
    Links.use(opened::add);
    try {
      ViewsScreen screen = onFx(() -> new ViewsScreen(link));
      javafx.scene.layout.BorderPane root = new javafx.scene.layout.BorderPane();
      onFx(
          () -> {
            root.setCenter(screen.content());
            javafx.stage.Stage stage = new javafx.stage.Stage();
            stage.setScene(new javafx.scene.Scene(root, 900, 600));
            stage.show();
            screen.refresh();
            return null;
          });
      await("the view", () -> screen.shown != null);

      // text is text: markup in a mail is shown as the characters it is
      assertThat(onFx(() -> texts(screen.shown))).contains("2 remote images are not loaded.");
      assertThat(onFx(() -> texts(screen.shown)))
          .anyMatch(t -> t.contains("<script>alert(1)</script> <b>not bold</b>"));
      // a link whose address is not allowed is not a link at all
      assertThat(onFx(() -> screen.shown.lookupAll(".hyperlink").size())).isEqualTo(1);
      // its text is still there, as plain text
      assertThat(onFx(() -> texts(screen.shown))).contains("click me", "javascript link");

      // a link asks first, with the whole address; no is no
      confirmAnswer = false;
      onFx(
          () -> {
            ((javafx.scene.control.Hyperlink) screen.shown.lookup(".hyperlink")).fire();
            return null;
          });
      assertThat(asked)
          .anyMatch(
              a ->
                  a.startsWith("confirm: Open this link?")
                      && a.contains("https://ok.example/path"));
      assertThat(opened).isEmpty();
      confirmAnswer = true;
      onFx(
          () -> {
            ((javafx.scene.control.Hyperlink) screen.shown.lookup(".hyperlink")).fire();
            return null;
          });
      assertThat(opened).containsExactly("https://ok.example/path");

      // images wait for the person, who allows them with the state of the view
      onFx(
          () -> {
            screen.shown.lookupAll(".button").stream()
                .map(n -> (javafx.scene.control.Button) n)
                .filter(b -> "Load images for this message".equals(b.getText()))
                .findFirst()
                .orElseThrow()
                .fire();
            return null;
          });
      await(
          "the view asked for again with the images allowed",
          () -> Boolean.TRUE.equals(last(Request.ViewResolve.class).params().get("images")));

      // the person cancels the dialog: nothing is saved and the fetched file is gone
      saveTarget = Optional.empty();
      pressSave(screen);
      awaitRequest(daemon, Request.Fetch.class);
      assertThat(last(Request.Fetch.class).capability()).isEqualTo("mail.attachment");
      assertThat(last(Request.Fetch.class).args()).containsEntry("name", "report.pdf");
      assertThat(last(Request.Fetch.class).view()).isEqualTo("mail.reader");
      await("the fetched file to be removed", () -> !Files.exists(temporary));
      assertThat(asked).anyMatch(a -> a.equals("saveAs: Save report.pdf / report.pdf"));

      // and now the person chooses a place: the file is copied there and the fetched one is gone
      Files.write(temporary, new byte[] {1, 2, 3, 4});
      java.nio.file.Path target = Files.createTempDirectory("praksis-saved").resolve("chosen.pdf");
      saveTarget = Optional.of(target);
      pressSave(screen);
      await("the file to be saved", () -> Files.exists(target) && !Files.exists(temporary));
      assertThat(Files.readAllBytes(target)).containsExactly(1, 2, 3, 4);
      await("the message", () -> screen.message().startsWith("Saved 4 bytes to "));
    } finally {
      Links.use(null);
    }
  }

  private void pressSave(ViewsScreen screen) throws Exception {
    onFx(
        () -> {
          screen.shown.lookupAll(".button").stream()
              .map(n -> (javafx.scene.control.Button) n)
              .filter(b -> "Save".equals(b.getText()))
              .findFirst()
              .orElseThrow()
              .fire();
          return null;
        });
  }

  @Test
  void aDaemonThatRefusesAViewForItsSchemaIsReported() throws Exception {
    var info = new Response.ViewList.ViewInfo("mail.inbox", "Mail", null, 1, "mine", List.of());
    daemon.handler(
        r ->
            switch (r) {
              case Request.Views v -> new Response.ViewList(List.of(info));
              case Request.Commands c -> new Response.CommandList(List.of());
              case Request.ViewResolve v ->
                  new Response.Error(
                      "view 'mail.inbox' is written for UI schema 3 but this frontend understands up to 1");
              default -> null;
            });
    ViewsScreen screen = onFx(() -> new ViewsScreen(link));
    onFx(screen::content);
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the message", () -> screen.message().contains("UI schema 3"));
    assertThat(onFx(() -> screen.shown)).isNull();
  }

  /** The texts of the labels, cells and buttons below a node. */
  private static List<String> texts(javafx.scene.Node root) {
    List<String> out = new ArrayList<>();
    collect(root, out);
    return out;
  }

  private static void collect(javafx.scene.Node node, List<String> out) {
    if (node instanceof javafx.scene.control.Labeled l && l.getText() != null) {
      out.add(l.getText());
    }
    if (node instanceof javafx.scene.text.Text t
        && t.getParent() instanceof javafx.scene.text.TextFlow) {
      out.add(t.getText()); // rich text; the text inside a label is the label's own
    }
    if (node instanceof javafx.scene.control.TableView<?> t) {
      for (Object row : t.getItems()) {
        if (row instanceof Response.ViewComponent.Row r) {
          for (int i = 0; i < r.cells().size(); i++) {
            String format = t.getColumns().size() > i ? null : null;
            out.add(CellFormat.format(r.cells().get(i), i == 2 ? "bytes" : null));
          }
        }
      }
    }
    if (node instanceof javafx.scene.Parent p) {
      for (javafx.scene.Node child : p.getChildrenUnmodifiable()) {
        collect(child, out);
      }
    }
  }
}
