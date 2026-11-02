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
  private volatile List<java.nio.file.Path> files = List.of();
  private volatile Optional<java.nio.file.Path> saveTarget = Optional.empty();
  private volatile Optional<java.nio.file.Path> directoryTarget = Optional.empty();
  private volatile Optional<String> pickAnswer = Optional.empty();

  /** Answers the prompts as the test says. */
  private final Prompts prompts =
      new Prompts() {
        @Override
        public boolean confirm(String header, String text) {
          asked.add("confirm: " + header + " / " + text.replace('\n', ' '));
          return confirmAnswer;
        }

        @Override
        public List<java.nio.file.Path> chooseFiles(String header) {
          asked.add("chooseFiles: " + header);
          return files;
        }

        @Override
        public Optional<java.nio.file.Path> saveAs(String header, String suggestedName) {
          asked.add("saveAs: " + header + " / " + suggestedName);
          return saveTarget;
        }

        @Override
        public Optional<String> pick(String header, String label, List<String> options) {
          asked.add("pick: " + header + " / " + options);
          return pickAnswer.isPresent() ? Optional.of(options.get(0)) : Optional.empty();
        }

        @Override
        public Optional<java.nio.file.Path> chooseDirectory(String header) {
          asked.add("chooseDirectory: " + header);
          return directoryTarget;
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
  void theStagedChangesOfTheAgentAreCheckedExportedIntoACheckoutAndDropped() throws Exception {
    var change =
        new Response.StagedList.Staged(
            "0001-abc",
            "mine",
            "mail.50-demo",
            "Tests written by the agent",
            "2026-10-30T10:00:00Z",
            List.of("tests/mail.50-demo.toml"));
    var good =
        new Response.Verification(true, "t", 3, 0, 0, List.of(), "AUTOMATIC", List.of(), null);
    var bad =
        new Response.Verification(
            true,
            "t",
            3,
            1,
            0,
            List.of(new Response.Verification.Finding("ERROR", "test", "tests/x.toml", "broken")),
            "AUTOMATIC",
            List.of(),
            null);
    java.util.concurrent.atomic.AtomicReference<Response.Verification> verification =
        new java.util.concurrent.atomic.AtomicReference<>(good);
    java.util.concurrent.atomic.AtomicBoolean dropped =
        new java.util.concurrent.atomic.AtomicBoolean();
    daemon.handler(
        r ->
            switch (r) {
              case Request.Staged s ->
                  new Response.StagedList(dropped.get() ? List.of() : List.of(change));
              case Request.StagedShow s ->
                  new Response.StagedDetail(
                      change,
                      Map.of("tests/mail.50-demo.toml", "format_version = 1\n"),
                      verification.get());
              case Request.StagedDrop d -> {
                dropped.set(true);
                yield new Response.Done("Dropped " + d.id() + ".");
              }
              default -> null;
            });
    AgentScreen screen = onFx(() -> new AgentScreen(link));
    onFx(screen::content);
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the change", () -> screen.table.getItems().size() == 1);
    await("the files", () -> screen.detail.getText().contains("format_version = 1"));
    assertThat(onFx(() -> screen.detail.getText()))
        .contains("Written by the maintenance agent for rule mail.50-demo of layer mine")
        .contains("--- tests/mail.50-demo.toml");
    assertThat(onFx(() -> screen.export.isDisable())).isFalse();

    // export writes into the directory the person chose, and never over a file
    Path checkout = Files.createTempDirectory("checkout");
    directoryTarget = Optional.of(checkout);
    onFx(
        () -> {
          screen.export.fire();
          return null;
        });
    await("the file", () -> Files.exists(checkout.resolve("tests/mail.50-demo.toml")));
    assertThat(Files.readString(checkout.resolve("tests/mail.50-demo.toml")))
        .isEqualTo("format_version = 1\n");
    await(
        "the words",
        () ->
            asked.stream()
                .anyMatch(
                    a ->
                        a.startsWith("show: Exported")
                            && a.contains("commit and push them yourself")));
    assertThat(asked).contains("chooseDirectory: Your checkout of the layer mine");
    Files.writeString(checkout.resolve("tests/mail.50-demo.toml"), "mine");
    onFx(
        () -> {
          screen.export.fire();
          return null;
        });
    await("the refusal", () -> screen.message().contains("is there already"));
    assertThat(Files.readString(checkout.resolve("tests/mail.50-demo.toml"))).isEqualTo("mine");
    directoryTarget = Optional.empty(); // a person who cancels writes nothing
    onFx(
        () -> {
          screen.export.fire();
          return null;
        });

    // a change whose checks have errors cannot be exported from here
    verification.set(bad);
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the errors", () -> screen.detail.getText().contains("ERROR test"));
    assertThat(onFx(() -> screen.export.isDisable())).isTrue();

    // dropping asks first
    confirmAnswer = true;
    onFx(
        () -> {
          screen.drop.fire();
          return null;
        });
    awaitRequest(daemon, Request.StagedDrop.class);
    assertThat(last(Request.StagedDrop.class)).isEqualTo(new Request.StagedDrop("0001-abc"));
    await("the list to be empty", () -> screen.table.getItems().isEmpty());
    assertThat(asked).anyMatch(a -> a.startsWith("confirm: Drop 0001-abc"));
  }

  @Test
  void theAgentTabOffersTheRulesWithoutATestAndStartsTheCommandThatWritesThem() throws Exception {
    java.util.concurrent.atomic.AtomicReference<List<Response.UntestedRules.Rule>> untested =
        new java.util.concurrent.atomic.AtomicReference<>(
            List.of(
                new Response.UntestedRules.Rule("mail.50-demo", "mine", "local-write"),
                new Response.UntestedRules.Rule("mail.60-other", "mine", "local-write")));
    daemon.handler(
        r ->
            switch (r) {
              case Request.Staged s -> new Response.StagedList(List.of());
              case Request.Untested u -> new Response.UntestedRules(untested.get());
              case Request.RunCommand run -> new Response.CommandStarted("ev9");
              case Request.Outcome o ->
                  new Response.Outcome(
                      true,
                      List.of(
                          new Response.LogLines.Line(
                              "t",
                              "ev9",
                              "agent.write-tests",
                              "note",
                              "OK",
                              "praksis.notes.save")));
              default -> null;
            });
    AgentScreen screen = onFx(() -> new AgentScreen(link));
    onFx(screen::content);
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the empty list", () -> screen.detail.getText().contains("has not staged anything"));

    // cancelling the choice starts nothing
    onFx(
        () -> {
          screen.write.fire();
          return null;
        });
    await("the question", () -> asked.stream().anyMatch(a -> a.startsWith("pick: Write tests")));
    assertThat(asked)
        .contains("pick: Write tests for a rule / [mail.50-demo  (mine), mail.60-other  (mine)]");
    Thread.sleep(300);
    assertThat(daemon.received().stream().filter(r -> r instanceof Request.RunCommand)).isEmpty();

    // choosing one starts the command with that rule, and the list is asked for again after it
    pickAnswer = Optional.of("x");
    int staged = (int) daemon.received().stream().filter(r -> r instanceof Request.Staged).count();
    onFx(
        () -> {
          screen.write.fire();
          return null;
        });
    awaitRequest(daemon, Request.RunCommand.class);
    assertThat(last(Request.RunCommand.class).command()).isEqualTo("agent.write-tests");
    assertThat(last(Request.RunCommand.class).args()).isEqualTo(Map.of("rule", "mail.50-demo"));
    await(
        "the list again",
        () -> daemon.received().stream().filter(r -> r instanceof Request.Staged).count() > staged);
    await("the words", () -> screen.message().contains("is done with mail.50-demo"));

    // nothing to write tests for says so
    untested.set(List.of());
    pickAnswer = Optional.empty();
    onFx(
        () -> {
          screen.write.fire();
          return null;
        });
    await("the answer", () -> screen.message().contains("has a test"));
  }

  @Test
  void aQuestionIsAskedOfTheAgentAndItsAnswerIsShownAndOldNotesCanBeRead() throws Exception {
    var note =
        new Response.NoteList.Note(
            "n1",
            "2026-10-31T09:15:00Z",
            "Answer: because",
            "It was moved by mail.10-spam.\n\nWhat I looked at: the logs.");
    daemon.handler(
        r ->
            switch (r) {
              case Request.Staged s -> new Response.StagedList(List.of());
              case Request.RunCommand run -> new Response.CommandStarted("ev7");
              case Request.Outcome o ->
                  new Response.Outcome(
                      true,
                      List.of(
                          new Response.LogLines.Line(
                              "t", "ev7", "agent.ask", "note", "OK", "praksis.notes.save")));
              case Request.Notes n -> new Response.NoteList(List.of(note));
              default -> null;
            });
    AgentScreen screen = onFx(() -> new AgentScreen(link));
    onFx(screen::content);
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the list", () -> screen.detail.getText().contains("has not staged anything"));

    onFx(
        () -> {
          screen.ask.fire();
          return null;
        });

    awaitRequest(daemon, Request.RunCommand.class);
    assertThat(last(Request.RunCommand.class).command()).isEqualTo("agent.ask");
    assertThat(last(Request.RunCommand.class).args()).isEqualTo(Map.of("question", "because"));
    await(
        "the answer",
        () ->
            asked.stream()
                .anyMatch(
                    a ->
                        a.startsWith("show: Answer: because")
                            && a.contains("It was moved by mail.10-spam.")
                            && a.contains("What I looked at")));
    assertThat(last(Request.Notes.class)).isEqualTo(new Request.Notes(1));

    // the notes can be read again: choose one by its time and title
    pickAnswer = Optional.of("x");
    asked.clear();
    onFx(
        () -> {
          screen.notes.fire();
          return null;
        });
    await(
        "the choice", () -> asked.stream().anyMatch(a -> a.startsWith("pick: Notes of the agent")));
    assertThat(asked).anyMatch(a -> a.contains("2026-10-31 09:15  Answer: because"));
    await("the note", () -> asked.stream().anyMatch(a -> a.startsWith("show: Answer: because")));
  }

  @Test
  void aPlanIsShownStepByStepAndOnlyRunWhenThePersonApprovesAndEveryStepIsCovered()
      throws Exception {
    var step =
        new Response.PlanStep(
            "mail.move",
            Map.of("folder", "Reading", "message", "m1"),
            "local-write",
            true,
            "",
            "",
            "not in your request or in what was read: message = m1");
    var plan =
        new Response.Plan(
            "1-abc", "2026-10-31T10:00:00Z", "because", "why", "mine", "PROPOSED", List.of(step));
    var refused =
        new Response.PlanStep(
            "mail.move", Map.of("folder", "Spam"), "local-write", false, "no grant", "", "");
    var blocked =
        new Response.Plan(
            "2-def", "2026-10-31T10:01:00Z", "other", "", "mine", "PROPOSED", List.of(refused));
    var done =
        new Response.Plan("1-abc", plan.created(), "because", "why", "mine", "DONE", List.of(step));
    daemon.handler(
        r ->
            switch (r) {
              case Request.Staged s -> new Response.StagedList(List.of());
              case Request.RunCommand run -> new Response.CommandStarted("ev8");
              case Request.Outcome o ->
                  new Response.Outcome(
                      true,
                      List.of(
                          new Response.LogLines.Line(
                              "t", "ev8", "agent.plan", "propose", "OK", "praksis.plan.propose")));
              case Request.AgentPlans p -> new Response.PlanList(List.of(blocked, plan));
              case Request.AgentPlanShow s ->
                  s.id().equals("1-abc")
                      ? new Response.PlanDetail(plan, true, "")
                      : new Response.PlanDetail(blocked, false, "step 1 is not covered: no grant");
              case Request.AgentPlanRun run -> new Response.PlanDetail(done, false, "");
              default -> null;
            });
    AgentScreen screen = onFx(() -> new AgentScreen(link));
    onFx(screen::content);

    // asking for a plan starts the command, then shows the plan that was made for the request
    onFx(
        () -> {
          screen.plan.fire();
          return null;
        });
    awaitRequest(daemon, Request.RunCommand.class);
    assertThat(last(Request.RunCommand.class).command()).isEqualTo("agent.plan");
    assertThat(last(Request.RunCommand.class).args()).isEqualTo(Map.of("request", "because"));
    await(
        "the plan and the question",
        () ->
            asked.stream().anyMatch(a -> a.startsWith("confirm: Run this plan?"))
                && asked.stream()
                    .anyMatch(
                        a ->
                            a.startsWith("show: Plan 1-abc")
                                && a.contains("1. mail.move [local-write]")
                                && a.contains("folder = Reading")
                                && a.contains("CHECK: not in your request")));
    // the person said yes: only now the daemon is asked to run it
    awaitRequest(daemon, Request.AgentPlanRun.class);
    assertThat(last(Request.AgentPlanRun.class)).isEqualTo(new Request.AgentPlanRun("1-abc"));

    // a plan with a step that no grant covers is shown with the reason and not offered for running
    asked.clear();
    pickAnswer = Optional.of("x");
    onFx(
        () -> {
          screen.plans.fire();
          return null;
        });
    await(
        "the choice", () -> asked.stream().anyMatch(a -> a.startsWith("pick: Plans of the agent")));
    assertThat(asked)
        .anyMatch(a -> a.contains("PROPOSED  because") && a.contains("PROPOSED  other"));
    await(
        "the plan with the reason",
        () ->
            asked.stream()
                .anyMatch(
                    a ->
                        a.startsWith("show: Plan 2-def")
                            && a.contains("NOT COVERED: no grant")
                            && a.contains("It cannot be run: step 1 is not covered")));
    Thread.sleep(300);
    assertThat(asked).noneMatch(a -> a.startsWith("confirm: Run this plan?"));
  }

  @Test
  void aButtonOfAViewCanOpenAScreenOfTheProgramByItsName() throws Exception {
    var info = new Response.ViewList.ViewInfo("agent", "Agent", null, 1, "mine", List.of());
    var button =
        new Response.ViewComponent(
            "button",
            null,
            null,
            "Open the tab Agent",
            null,
            null,
            null,
            null,
            null,
            List.of(
                new Response.ViewComponent.Action(
                    "Open the tab Agent",
                    "",
                    Map.of(),
                    null,
                    null,
                    new Response.ViewComponent.Opens("", Map.of(), "agent"))),
            null,
            null,
            null,
            null);
    daemon.handler(
        r ->
            switch (r) {
              case Request.Views v -> new Response.ViewList(List.of(info));
              case Request.Commands c -> new Response.CommandList(List.of());
              case Request.ViewResolve v ->
                  new Response.ResolvedView(
                      "agent", "Agent", 1, List.of(), List.of(button), List.of());
              default -> null;
            });
    ViewsScreen screen = onFx(() -> new ViewsScreen(link));
    List<String> opened = new java.util.concurrent.CopyOnWriteArrayList<>();
    screen.screenOpener = opened::add;
    onFx(
        () -> {
          screen.content();
          javafx.stage.Stage stage = new javafx.stage.Stage();
          stage.setScene(new javafx.scene.Scene((javafx.scene.Parent) screen.content(), 900, 600));
          stage.show();
          screen.refresh();
          return null;
        });
    await(
        "the button",
        () -> screen.shown != null && texts(screen.shown).contains("Open the tab Agent"));

    long resolved =
        daemon.received().stream().filter(r -> r instanceof Request.ViewResolve).count();
    onFx(
        () -> {
          screen.shown.lookupAll(".button").stream()
              .map(n -> (javafx.scene.control.Button) n)
              .filter(b -> "Open the tab Agent".equals(b.getText()))
              .findFirst()
              .orElseThrow()
              .fire();
          return null;
        });

    assertThat(opened).containsExactly("agent");
    // and no view was asked for in its place
    Thread.sleep(300);
    assertThat(daemon.received().stream().filter(r -> r instanceof Request.ViewResolve).count())
        .isEqualTo(resolved);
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

  @Test
  void theMicrophoneOfAnInputListensOnceAndWhatWasSaidIsSearchedForAndNothingElseHappens()
      throws Exception {
    var info = new Response.ViewList.ViewInfo("mail.inbox", "Mail", null, 1, "mine", List.of());
    java.util.function.Function<String, Response.ViewComponent> input =
        text ->
            new Response.ViewComponent(
                "input",
                text,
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
                new Response.ViewComponent.Select("query", null),
                null,
                null,
                new Response.ViewComponent.Dictate("speech.listen"));
    java.util.concurrent.atomic.AtomicReference<Response> said =
        new java.util.concurrent.atomic.AtomicReference<>(
            new Response.Dictated("invoices from anna", true));
    daemon.handler(
        r ->
            switch (r) {
              case Request.Views v -> new Response.ViewList(List.of(info));
              case Request.Commands c -> new Response.CommandList(List.of());
              case Request.ViewResolve v ->
                  new Response.ResolvedView(
                      "mail.inbox",
                      "Mail",
                      1,
                      List.of(),
                      List.of(input.apply(String.valueOf(v.params().getOrDefault("query", "")))),
                      List.of());
              case Request.Dictate d -> said.get();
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
    await("the view", () -> screen.shown != null && screen.shown.lookup("#dictate") != null);
    // nothing listens until the button is pressed
    assertThat(daemon.received().stream().filter(r -> r instanceof Request.Dictate)).isEmpty();

    onFx(
        () -> {
          ((javafx.scene.control.Button) screen.shown.lookup("#dictate")).fire();
          return null;
        });

    awaitRequest(daemon, Request.Dictate.class);
    assertThat(last(Request.Dictate.class))
        .isEqualTo(new Request.Dictate("mail.inbox", "speech.listen"));
    await(
        "the search for what was said",
        () -> "invoices from anna".equals(last(Request.ViewResolve.class).params().get("query")));
    await(
        "the button to be ready again",
        () -> {
          var b = (javafx.scene.control.Button) screen.shown.lookup("#dictate");
          return b != null && !b.isDisabled() && "Speak".equals(b.getText());
        });
    assertThat(
            onFx(
                () ->
                    ((javafx.scene.control.TextField) screen.shown.lookup(".text-field"))
                        .getText()))
        .isEqualTo("invoices from anna");

    // nothing heard: said so, nothing searched for, and the button works again
    int before = daemon.received().size();
    said.set(new Response.Dictated("", false));
    onFx(
        () -> {
          ((javafx.scene.control.Button) screen.shown.lookup("#dictate")).fire();
          return null;
        });
    await("the message", () -> screen.message().contains("Nothing was heard"));
    assertThat(
            daemon.received().stream().skip(before).filter(r -> r instanceof Request.ViewResolve))
        .isEmpty();

    // a refusal (no grant) is shown as it is
    said.set(new Response.Error("layer 'mine' has no grant"));
    onFx(
        () -> {
          ((javafx.scene.control.Button) screen.shown.lookup("#dictate")).fire();
          return null;
        });
    await("the refusal", () -> screen.message().contains("has no grant"));
    await(
        "the button to be ready again",
        () -> !((javafx.scene.control.Button) screen.shown.lookup("#dictate")).isDisabled());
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
  void aReplyOpensTheWritingViewAndTheFormTakesRecipientsTextFilesAndSeveralButtons()
      throws Exception {
    var reader = new Response.ViewList.ViewInfo("mail.reader", "Mail", null, 1, "mine", List.of());
    var compose =
        new Response.ViewList.ViewInfo("mail.compose", "Write", null, 1, "mine", List.of());
    var reply =
        new Response.ViewComponent.Action(
            "Reply",
            "",
            Map.of(),
            null,
            null,
            new Response.ViewComponent.Opens("mail.compose", Map.of("reply_to", "m1")));
    var replyButton =
        new Response.ViewComponent(
            "button",
            null,
            null,
            "Reply",
            true,
            null,
            null,
            null,
            null,
            List.of(reply),
            null,
            null,
            null);
    var form =
        new Response.ViewComponent.Form(
            "mail.send-message",
            "Send a mail",
            "Send",
            List.of(
                new Response.ViewComponent.FormField("to", "string", true, "To", "", "recipients"),
                new Response.ViewComponent.FormField(
                    "text", "string", false, "Text", "Hi,\n\nthanks.\n", "multiline"),
                new Response.ViewComponent.FormField(
                    "attachments", "list", false, "Files", null, "files")),
            List.of(new Response.ViewComponent.Submit("Save draft", "mail.save-draft")),
            new Response.ViewComponent.Lookup("contacts.search", "query"),
            "mail.reader");
    var formPart =
        new Response.ViewComponent(
            "form", null, null, null, null, null, null, null, null, null, form, null, null);
    java.nio.file.Path ticketFile = Files.createTempFile("praksis-ticket", ".part");
    var send =
        new Response.CommandList.Command(
            "mail.send-message",
            "Send a mail",
            null,
            "mine",
            "external",
            null,
            List.of(
                new Response.CommandList.Param("to", "string", true, null, null, "recipients"),
                new Response.CommandList.Param("text", "string", false, null, null, "multiline"),
                new Response.CommandList.Param("attachments", "list", false, null, null, "files")));
    var draft =
        new Response.CommandList.Command(
            "mail.save-draft",
            "Save a draft",
            null,
            "mine",
            "local-write",
            null,
            List.of(
                new Response.CommandList.Param("to", "string", false, null, null, null),
                new Response.CommandList.Param("text", "string", false, null, null, null)));
    daemon.handler(
        r ->
            switch (r) {
              case Request.Views v -> new Response.ViewList(List.of(reader, compose));
              case Request.Commands c -> new Response.CommandList(List.of(send, draft));
              case Request.ViewResolve v ->
                  v.view().equals("mail.reader")
                      ? new Response.ResolvedView(
                          "mail.reader", "Mail", 1, List.of(), List.of(replyButton), List.of())
                      : new Response.ResolvedView(
                          "mail.compose", "Write", 1, List.of(), List.of(formPart), List.of());
              case Request.Upload u ->
                  new Response.Uploaded(
                      "7c2d1d2e-0000-4000-8000-000000000001", ticketFile.toString());
              case Request.Lookup l ->
                  new Response.Suggestions(
                      List.of(
                          Map.of(
                              "address", "ann@example.org", "display", "Ann <ann@example.org>")));
              case Request.RunCommand run -> new Response.CommandStarted("ev1");
              case Request.Outcome o ->
                  new Response.Outcome(
                      true,
                      List.of(
                          new Response.LogLines.Line(
                              "t", "ev1", "mail.send-message", "send", "OK", "x")));
              default -> null;
            });
    ViewsScreen screen = onFx(() -> new ViewsScreen(link));
    javafx.scene.layout.BorderPane root = new javafx.scene.layout.BorderPane();
    onFx(
        () -> {
          root.setCenter(screen.content());
          javafx.stage.Stage stage = new javafx.stage.Stage();
          stage.setScene(new javafx.scene.Scene(root, 1000, 700));
          stage.show();
          screen.refresh();
          return null;
        });
    await("the reader", () -> screen.shown != null && texts(screen.shown).contains("Reply"));

    // Reply opens the other view with the state that the button names
    onFx(
        () -> {
          screen.shown.lookupAll(".button").stream()
              .map(n -> (javafx.scene.control.Button) n)
              .filter(b -> "Reply".equals(b.getText()))
              .findFirst()
              .orElseThrow()
              .fire();
          return null;
        });
    await(
        "the writing view",
        () -> screen.shown != null && texts(screen.shown).contains("Send a mail"));
    assertThat(last(Request.ViewResolve.class).view()).isEqualTo("mail.compose");
    assertThat(last(Request.ViewResolve.class).params()).containsEntry("reply_to", "m1");

    // the fields are drawn as their widgets say
    var area = (javafx.scene.control.TextArea) onFx(() -> screen.shown.lookup(".text-area"));
    assertThat(onFx(() -> area.getText())).isEqualTo("Hi,\n\nthanks.\n"); // kept as given
    var to = (javafx.scene.control.TextField) onFx(() -> screen.shown.lookup(".text-field"));

    // typing a recipient asks the daemon for suggestions through the lookup of the view
    onFx(
        () -> {
          to.setText("ann");
          return null;
        });
    awaitRequest(daemon, Request.Lookup.class);
    assertThat(last(Request.Lookup.class).view()).isEqualTo("mail.compose");
    assertThat(last(Request.Lookup.class).capability()).isEqualTo("contacts.search");
    assertThat(last(Request.Lookup.class).args()).containsEntry("query", "ann");

    // a file is chosen, copied to the place the daemon gave, and named by its token only
    java.nio.file.Path picked = Files.createTempFile("praksis-picked", ".txt");
    Files.writeString(picked, "the notes");
    files = List.of(picked);
    onFx(
        () -> {
          screen.shown.lookupAll(".button").stream()
              .map(n -> (javafx.scene.control.Button) n)
              .filter(b -> "Attach...".equals(b.getText()))
              .findFirst()
              .orElseThrow()
              .fire();
          return null;
        });
    await(
        "the file to be copied",
        () -> {
          try {
            return Files.readString(ticketFile).equals("the notes");
          } catch (java.io.IOException e) {
            return false;
          }
        });

    // Save draft: another command with only the fields that it has; local, so no question
    onFx(
        () -> {
          to.setText("ann@example.org");
          return null;
        });
    pressButton(screen, "Save draft");
    awaitRequest(daemon, Request.RunCommand.class);
    assertThat(last(Request.RunCommand.class).command()).isEqualTo("mail.save-draft");
    assertThat(last(Request.RunCommand.class).args())
        .containsEntry("to", "ann@example.org")
        .containsKey("text")
        .doesNotContainKey("attachments");
    assertThat(asked).noneMatch(a -> a.startsWith("confirm: Send a mail"));

    // Send leaves the machine: the person is asked; then the command gets the fields, the file by
    // token
    await("the writing view again", () -> texts(screen.shown).contains("Send a mail"));
    onFx(
        () -> {
          to.setText("ann@example.org");
          return null;
        });
    int before =
        (int) daemon.received().stream().filter(Request.RunCommand.class::isInstance).count();
    confirmAnswer = false;
    pressButton(screen, "Send");
    assertThat(asked).anyMatch(a -> a.startsWith("confirm: Send a mail"));
    assertThat(daemon.received().stream().filter(Request.RunCommand.class::isInstance).count())
        .isEqualTo(before); // no is no
    confirmAnswer = true;
    pressButton(screen, "Send");
    await(
        "the command",
        () ->
            daemon.received().stream().filter(Request.RunCommand.class::isInstance).count()
                > before);
    var sent = last(Request.RunCommand.class);
    assertThat(sent.command()).isEqualTo("mail.send-message");
    assertThat(sent.args()).containsEntry("to", "ann@example.org");
    assertThat(sent.args().get("attachments").toString())
        .contains("7c2d1d2e-0000-4000-8000-000000000001")
        .contains(picked.getFileName().toString())
        .doesNotContain(ticketFile.toString()); // the token, never a path

    // and the view that the form names is shown after it worked
    await("the reader again", () -> last(Request.ViewResolve.class).view().equals("mail.reader"));
  }

  private void pressButton(ViewsScreen screen, String label) throws Exception {
    onFx(
        () -> {
          screen.shown.lookupAll(".button").stream()
              .map(n -> (javafx.scene.control.Button) n)
              .filter(b -> label.equals(b.getText()))
              .findFirst()
              .orElseThrow()
              .fire();
          return null;
        });
  }

  private static javafx.scene.input.KeyEvent key(
      String text, javafx.scene.input.KeyCode code, boolean ctrl) {
    return new javafx.scene.input.KeyEvent(
        javafx.scene.input.KeyEvent.KEY_PRESSED, text, text, code, false, ctrl, false, false);
  }

  @Test
  void keysThatAViewGivesToButtonsAndInputsWorkExceptWhileTypingOrWithCtrl() throws Exception {
    var info = new Response.ViewList.ViewInfo("mail.reader", "Mail", null, 1, "mine", List.of());
    var archive =
        new Response.ViewComponent.Action("Archive", "mail.file", Map.of("message", "m1"), null);
    var archiveButton =
        new Response.ViewComponent(
            "button",
            null,
            null,
            "Archive",
            true,
            null,
            null,
            null,
            null,
            List.of(archive),
            null,
            null,
            null,
            null,
            null,
            null,
            "a");
    var disabledButton =
        new Response.ViewComponent(
            "button",
            null,
            null,
            "Gone",
            false,
            null,
            null,
            null,
            null,
            List.of(new Response.ViewComponent.Action("Gone", "mail.nope", Map.of(), null)),
            null,
            null,
            null,
            null,
            null,
            null,
            "g");
    var search =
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
            new Response.ViewComponent.Select("query", null),
            null,
            "/");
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
                      List.of(archiveButton, disabledButton, search),
                      List.of());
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
    await("the view", () -> screen.shown != null && texts(screen.shown).contains("Archive"));

    // the key presses the button
    onFx(
        () -> {
          javafx.event.Event.fireEvent(screen.shown, key("a", javafx.scene.input.KeyCode.A, false));
          return null;
        });
    awaitRequest(daemon, Request.RunCommand.class);
    assertThat(last(Request.RunCommand.class).command()).isEqualTo("mail.file");
    int runs =
        (int) daemon.received().stream().filter(Request.RunCommand.class::isInstance).count();

    // a button that is off does nothing, and neither does a key with Ctrl, or one nobody has
    onFx(
        () -> {
          javafx.event.Event.fireEvent(screen.shown, key("g", javafx.scene.input.KeyCode.G, false));
          return null;
        });
    onFx(
        () -> {
          javafx.event.Event.fireEvent(screen.shown, key("a", javafx.scene.input.KeyCode.A, true));
          return null;
        });
    onFx(
        () -> {
          javafx.event.Event.fireEvent(screen.shown, key("z", javafx.scene.input.KeyCode.Z, false));
          return null;
        });
    Thread.sleep(300);
    assertThat(daemon.received().stream().filter(Request.RunCommand.class::isInstance).count())
        .isEqualTo(runs);

    // "/" goes to the search box; while typing there, "a" is a letter and not the button
    onFx(
        () -> {
          javafx.event.Event.fireEvent(
              screen.shown, key("/", javafx.scene.input.KeyCode.SLASH, false));
          return null;
        });
    await(
        "the focus in the search box",
        () -> {
          var f = screen.shown.lookup(".text-field");
          return f != null && f.getScene().getFocusOwner() == f;
        });
    onFx(
        () -> {
          javafx.event.Event.fireEvent(
              screen.shown.lookup(".text-field"), key("a", javafx.scene.input.KeyCode.A, false));
          return null;
        });
    Thread.sleep(300);
    assertThat(daemon.received().stream().filter(Request.RunCommand.class::isInstance).count())
        .isEqualTo(runs);

    assertThat(ViewsScreen.keyName(key("a", javafx.scene.input.KeyCode.A, false))).isEqualTo("a");
    assertThat(ViewsScreen.keyName(key("", javafx.scene.input.KeyCode.DELETE, false)))
        .isEqualTo("Delete");
    assertThat(ViewsScreen.keyName(key("", javafx.scene.input.KeyCode.ESCAPE, false)))
        .isEqualTo("Escape");
    assertThat(ViewsScreen.keyName(key(" ", javafx.scene.input.KeyCode.SPACE, false))).isEmpty();
  }

  private static javafx.scene.input.MouseEvent mouse(
      javafx.event.EventType<javafx.scene.input.MouseEvent> type) {
    return new javafx.scene.input.MouseEvent(
        type,
        0,
        0,
        0,
        0,
        javafx.scene.input.MouseButton.PRIMARY,
        1,
        false,
        false,
        false,
        false,
        type == javafx.scene.input.MouseEvent.MOUSE_PRESSED,
        false,
        false,
        false,
        false,
        true,
        null);
  }

  @Test
  void theViewIsNotDrawnAgainWhileAMouseButtonIsDownSoThatADragIsNotBroken() throws Exception {
    var info = new Response.ViewList.ViewInfo("mail.reader", "Mail", null, 1, "mine", List.of());
    var text =
        new Response.ViewComponent(
            "text", "hello", "normal", null, null, null, null, null, null, null, null, null, null);
    daemon.handler(
        r ->
            switch (r) {
              case Request.Views v -> new Response.ViewList(List.of(info));
              case Request.Commands c -> new Response.CommandList(List.of());
              case Request.ViewResolve v ->
                  new Response.ResolvedView(
                      "mail.reader", "Mail", 1, List.of(), List.of(text), List.of());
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
    await("the view", () -> screen.shown != null);
    javafx.scene.Node first = onFx(() -> screen.shown);
    long asked = daemon.received().stream().filter(Request.ViewResolve.class::isInstance).count();

    // the button is down: the answer comes and waits
    onFx(
        () -> {
          javafx.event.Event.fireEvent(
              screen.shown, mouse(javafx.scene.input.MouseEvent.MOUSE_PRESSED));
          return null;
        });
    onFx(
        () -> {
          screen.reloadShown();
          return null;
        });
    await(
        "the answer",
        () ->
            daemon.received().stream().filter(Request.ViewResolve.class::isInstance).count()
                > asked);
    Thread.sleep(400);
    assertThat(onFx(() -> screen.shown)).isSameAs(first);

    // the button is up: it is drawn
    onFx(
        () -> {
          javafx.event.Event.fireEvent(
              screen.shown, mouse(javafx.scene.input.MouseEvent.MOUSE_RELEASED));
          return null;
        });
    await("the view drawn again", () -> screen.shown != first);
  }

  @Test
  void aDroppedRowStartsItsCommandWithTheDraggedValueAndOnlyOurOwnDropsCount() throws Exception {
    var target =
        new Response.ViewComponent.Row(
            List.of("Archive", ""),
            null,
            List.of(),
            false,
            null,
            new Response.ViewComponent.Drop("mail.file", "message", Map.of("folder", "Archive")));
    var plain = new Response.ViewComponent.Row(List.of("Lists", ""), null, List.of());
    // the rules for taking a drop: a row with a drop, something of ours, from this program
    assertThat(ViewRenderer.acceptsDrop(target, new Object(), true)).isTrue();
    assertThat(ViewRenderer.acceptsDrop(plain, new Object(), true)).isFalse();
    assertThat(ViewRenderer.acceptsDrop(target, new Object(), false)).isFalse();
    assertThat(ViewRenderer.acceptsDrop(target, null, true)).isFalse(); // from another program
    assertThat(ViewRenderer.acceptsDrop(null, new Object(), true)).isFalse();

    var file =
        new Response.CommandList.Command(
            "mail.file",
            "File",
            null,
            "mine",
            "local-write",
            null,
            List.of(
                new Response.CommandList.Param("message", "string", true, null, null),
                new Response.CommandList.Param("folder", "string", false, "Archive", null)));
    daemon.handler(
        r ->
            switch (r) {
              case Request.Views v -> new Response.ViewList(List.of());
              case Request.Commands c -> new Response.CommandList(List.of(file));
              case Request.RunCommand run -> new Response.CommandStarted("ev1");
              case Request.Outcome o ->
                  new Response.Outcome(
                      true,
                      List.of(
                          new Response.LogLines.Line("t", "ev1", "mail.file", "move", "OK", "x")));
              default -> null;
            });
    ViewsScreen screen = onFx(() -> new ViewsScreen(link));
    onFx(
        () -> {
          screen.content();
          screen.refresh();
          return null;
        });
    await("the commands", () -> true);
    Thread.sleep(300);

    onFx(
        () -> {
          screen.drop(target.drop(), "/mail/cur/1.a:2,S");
          return null;
        });

    awaitRequest(daemon, Request.RunCommand.class);
    assertThat(last(Request.RunCommand.class).command()).isEqualTo("mail.file");
    assertThat(last(Request.RunCommand.class).args())
        .containsEntry("folder", "Archive")
        .containsEntry("message", "/mail/cur/1.a:2,S");
  }

  @Test
  void aMailThatIsDroppedOnAFolderIsNoLongerTheOneThatIsChosen() throws Exception {
    var info = new Response.ViewList.ViewInfo("mail.inbox", "Mail", null, 1, "mine", List.of());
    var drop = new Response.ViewComponent.Drop("mail.file", "message", Map.of("folder", "Archive"));
    daemon.handler(
        r ->
            switch (r) {
              case Request.Views v -> new Response.ViewList(List.of(info));
              case Request.Commands c -> new Response.CommandList(List.of());
              case Request.ViewResolve v ->
                  new Response.ResolvedView(
                      "mail.inbox", "Mail", 1, List.of(), List.of(), List.of());
              case Request.RunCommand run -> new Response.CommandStarted("ev1");
              case Request.Outcome o ->
                  new Response.Outcome(
                      true,
                      List.of(
                          new Response.LogLines.Line("t", "ev1", "mail.file", "move", "OK", "x")));
              default -> null;
            });
    ViewsScreen screen = onFx(() -> new ViewsScreen(link));
    onFx(
        () -> {
          screen.content();
          screen.refresh();
          return null;
        });
    await("the view", () -> screen.shown != null);
    onFx(
        () -> {
          screen.select("message", "/mail/cur/1.a:2,S", List.of(), null);
          screen.select("folder", "INBOX", List.of(), null);
          return null;
        });
    await("the chosen mail", () -> last(Request.ViewResolve.class).params().containsKey("message"));

    onFx(
        () -> {
          screen.drop(drop, "/mail/cur/1.a:2,S");
          return null;
        });

    // the mail is gone from where it was: the next request for the view no longer names it, and
    // everything else that was chosen stays
    awaitRequest(daemon, Request.RunCommand.class);
    await(
        "the view again",
        () ->
            !last(Request.ViewResolve.class).params().containsKey("message")
                && last(Request.ViewResolve.class).params().containsKey("folder"));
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

  @Test
  void thePeersTabShowsWhatCannotBeUsedAndPinsAndAnswersOnConfirmation() throws Exception {
    var entries =
        List.of(
            new Response.PeerOverview.Entry(
                "capability", "acme/entity.read", "READ_ONLY", "ok", null),
            new Response.PeerOverview.Entry(
                "capability", "acme/entity.delete", "DESTRUCTIVE", "not accepted", "approve it"),
            new Response.PeerOverview.Entry("set", "acme/finance", "Finance", "ok", null),
            new Response.PeerOverview.Entry(
                "pin", "acme/finance", "invoice", "changed", "adds [salary], removes []"));
    var peer =
        new Response.PeerOverview.PeerInfo(
            "acme",
            "1234-5678",
            "/run/acme.sock",
            false,
            "unreachable",
            "2026-11-02T10:00:00Z",
            "2026-11-02T09:00:00Z",
            true,
            entries);
    var open =
        new Response.RemoteRequestList.Item(
            7,
            "2026-11-02T09:00:00Z",
            "acme",
            "capability",
            "capability:entity.delete",
            "PENDING",
            Map.of("effect", "DESTRUCTIVE"));
    daemon.handler(
        r ->
            switch (r) {
              case Request.Peers p -> new Response.PeerOverview("aaaa-bbbb", List.of(peer));
              case Request.RemoteRequests q -> new Response.RemoteRequestList(List.of(open));
              case Request.PinSet p -> new Response.Done("pinned");
              case Request.RemoteAnswer a -> new Response.Done("answered");
              default -> null;
            });
    PeersScreen screen = onFx(() -> new PeersScreen(link));
    onFx(screen::content);
    onFx(
        () -> {
          screen.refresh();
          return null;
        });
    await("the peer", () -> screen.peerTable.getItems().size() == 1);
    await("the request", () -> screen.requestTable.getItems().size() == 1);
    onFx(
        () -> {
          screen.peerTable.getSelectionModel().select(0);
          return null;
        });
    assertThat(onFx(() -> screen.entryTable.getItems().size())).isEqualTo(4);
    assertThat(onFx(() -> screen.pin.isDisable())).isTrue();

    // the set can be pinned
    onFx(
        () -> {
          screen.entryTable.getSelectionModel().select(2);
          screen.pin.fire();
          return null;
        });
    awaitRequest(daemon, Request.PinSet.class);
    assertThat(last(Request.PinSet.class)).isEqualTo(new Request.PinSet("acme", "finance", "pin"));
    assertThat(asked).anyMatch(a -> a.startsWith("confirm: Pin acme/finance?"));

    // a pin that the peer's set has left can be accepted, not pinned again
    onFx(
        () -> {
          screen.entryTable.getSelectionModel().select(3);
          return null;
        });
    assertThat(onFx(() -> screen.accept.isDisable())).isFalse();
    assertThat(onFx(() -> screen.pin.isDisable())).isTrue();
    onFx(
        () -> {
          screen.accept.fire();
          return null;
        });
    await(
        "the accept",
        () ->
            daemon.received().stream()
                .anyMatch(q -> q.equals(new Request.PinSet("acme", "finance", "accept"))));

    // a request is approved
    onFx(
        () -> {
          screen.requestTable.getSelectionModel().select(0);
          screen.approve.fire();
          return null;
        });
    awaitRequest(daemon, Request.RemoteAnswer.class);
    assertThat(last(Request.RemoteAnswer.class)).isEqualTo(new Request.RemoteAnswer(7, "approve"));
  }

  @Test
  void whatIsAskedNamesTheIdentityWhenThereAreSeveral() throws Exception {
    link.identity("work");
    daemon.handler(
        r ->
            switch (r) {
              case Request.Grants g ->
                  new Response.GrantList(
                      List.of(
                          new Response.GrantList.Item(
                              "mail-sort", "mail", "mail.move", Map.of(), "sort")),
                      List.of());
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
    onFx(
        () -> {
          screen.grantTable.getSelectionModel().select(0);
          screen.revoke.fire();
          return null;
        });
    awaitRequest(daemon, Request.Revoke.class);
    assertThat(asked).anyMatch(a -> a.startsWith("confirm: [work] Revoke the grant mail-sort"));
  }

  @Test
  void aWindowOfAnIdentityCarriesItsNameAndColourAndNamesItInNotifications() throws Exception {
    var identity =
        new it.uhde.praksis.desktop.Identities.Identity(
            "work", java.nio.file.Path.of("/tmp/x"), "#112233");
    List<String> notified = new ArrayList<>();
    MainWindow window =
        onFx(
            () ->
                new MainWindow(
                    FakeDaemon.socketIn(java.nio.file.Files.createTempDirectory("pd2")),
                    (title, body) -> notified.add(title + " | " + body),
                    null,
                    identity));
    assertThat(window.title()).isEqualTo("Praksis: work");
    assertThat(window.link.identity()).isEqualTo("work");
    // the first thing in the window is a strip in the colour of the identity, with its name
    var top = (javafx.scene.layout.VBox) window.root.getTop();
    var strip = (javafx.scene.control.Label) top.getChildren().get(0);
    assertThat(strip.getText()).isEqualTo("work");
    assertThat(strip.getStyle()).contains("#112233");
    window.close();
  }
}
