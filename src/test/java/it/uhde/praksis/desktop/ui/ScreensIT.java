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

  /** Answers the prompts as the test says. */
  private final Prompts prompts =
      new Prompts() {
        @Override
        public boolean confirm(String header, String text) {
          asked.add("confirm: " + header);
          return true;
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
}
