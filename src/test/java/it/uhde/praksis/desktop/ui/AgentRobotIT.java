// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import static it.uhde.praksis.desktop.ui.FxSupport.await;
import static it.uhde.praksis.desktop.ui.FxSupport.onFx;
import static it.uhde.praksis.desktop.ui.RobotSupport.click;
import static it.uhde.praksis.desktop.ui.RobotSupport.clickUntil;
import static it.uhde.praksis.desktop.ui.RobotSupport.pause;
import static org.assertj.core.api.Assertions.assertThat;

import it.uhde.praksis.desktop.Home;
import it.uhde.praksis.desktop.link.Link;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testfx.api.FxRobot;
import org.testfx.framework.junit5.ApplicationExtension;
import org.testfx.framework.junit5.Start;

/**
 * The maintenance agent the way a person uses it: in the real window, with the real daemon, the
 * published ruleset of the agent, the AI module and a model server in the test process. A robot has
 * the agent write tests for a rule that has none, looks at what was staged, exports it into a
 * checkout, drops it, and follows the button of a view to the tab.
 */
@ExtendWith({RobotSupport.class, ApplicationExtension.class})
class AgentRobotIT {
  private static final String DEMO_RULE =
      """
      id = "mail.50-demo"
      description = "Moves mail whose subject starts with x to the folder Demo."
      effect = "local-write"
      needs = ["mail.move"]

      [trigger]
      kind = "event"
      type = "mail.received"
      filter = "event.data.subject.startsWith('x')"

      [[action]]
      id = "move"
      capability = "mail.move"
      args = { message = { cel = "event.data.message" }, folder = "Demo" }
      """;

  private static final String EVENT =
      "type = \"mail.received\"\n"
          + "data = { message = \"m1\", folder = \"INBOX\", size = 100, from = \"a@example.org\", to = \"me@example.org\","
          + " subject = \"%s\", message_id = \"<1@t>\", cc = \"\", date = \"2026-01-01T10:00:00Z\", list_id = \"\","
          + " precedence = \"\", x_spam_flag = \"\" }\n";

  private static final String GOOD =
      "format_version = 1\n\n[[test]]\nname = \"a subject with x is moved to Demo\"\n[test.event]\n"
          + EVENT.formatted("x marks the spot")
          + "[[test.call]]\ncapability = \"mail.move\"\nargs = { message = \"m1\", folder = \"Demo\" }\n"
          + "\n[[test]]\nname = \"another subject is left alone\"\n[test.event]\n"
          + EVENT.formatted("hello");

  private Stage stage;
  private Path core;
  private Path home;
  private FakeModelServer model;
  private MainWindow window;
  private final List<String> asked = new CopyOnWriteArrayList<>();
  private volatile Optional<Path> checkout = Optional.empty();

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
          return Optional.of("what did the rules do this week?");
        }

        @Override
        public void show(String header, List<String> lines) {
          asked.add("show: " + header + " / " + String.join(" | ", lines));
        }

        @Override
        public int choose(String header, String text, List<String> options) {
          return 0;
        }

        @Override
        public Optional<String> pick(String header, String label, List<String> options) {
          asked.add("pick: " + options);
          return Optional.of(options.get(0));
        }

        @Override
        public Optional<Path> chooseDirectory(String header) {
          asked.add("chooseDirectory: " + header);
          return checkout;
        }
      };

  @Start
  void show(Stage stage) {
    this.stage = stage;
    stage.setWidth(1300);
    stage.setHeight(800);
  }

  private static void copy(Path from, Path to) throws IOException {
    try (Stream<Path> all = Files.walk(from)) {
      for (Path p : (Iterable<Path>) all::iterator) {
        Path rel = from.relativize(p);
        if (rel.toString().startsWith(".git")) {
          continue;
        }
        if (Files.isDirectory(p)) {
          Files.createDirectories(to.resolve(rel));
        } else {
          Files.copy(p, to.resolve(rel));
        }
      }
    }
  }

  @BeforeEach
  void setUp() throws Exception {
    Assumptions.assumeTrue(FxSupport.toolkit(), "JavaFX needs a display");
    core = Path.of(System.getProperty("praksis.core.image")).toAbsolutePath().normalize();
    Assumptions.assumeTrue(
        Files.isExecutable(core.resolve("bin/praksis")), "the runtime image of the core is needed");
    Path agent = Path.of(System.getProperty("praksis.agent.ruleset")).toAbsolutePath().normalize();
    Assumptions.assumeTrue(
        Files.isRegularFile(agent.resolve("ruleset.toml")), "the ruleset Praksis-Agent is needed");
    Path ai =
        Path.of(System.getProperty("praksis.ai.modules"))
            .resolve("praksis-module-ai/target/ai.praksis-module")
            .toAbsolutePath()
            .normalize();
    Assumptions.assumeTrue(
        Files.isRegularFile(ai),
        "the AI module is needed: ./mvnw install in ../Praksis-Modules-AI");

    model =
        new FakeModelServer()
            .answering(
                r -> {
                  if (r.path().equals("/api/tags")) {
                    return new FakeModelServer.Reply(200, "{\"models\":[]}");
                  }
                  String user = r.body().path("messages").get(1).path("content").asText();
                  String answer =
                      r.body().has("format")
                          ? "{\"search_text\":\"\",\"event_type\":null}" // what a question is about
                          : user.contains("The question:")
                              ? "Three events were handled." // an answer
                              : GOOD; // a test file
                  return new FakeModelServer.Reply(
                      200,
                      "{\"message\":{\"content\":"
                          + new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(answer)
                          + "},\"prompt_eval_count\":5,\"eval_count\":5}");
                });
    home = Files.createTempDirectory("pg");
    Path mail = home.resolve("mail");
    for (String d : new String[] {"new", "cur", "tmp"}) {
      Files.createDirectories(mail.resolve(d));
    }
    copy(agent, home.resolve("agent-layer"));
    Path mine = home.resolve("mine");
    Files.createDirectories(mine.resolve("rules"));
    Files.writeString(mine.resolve("ruleset.toml"), "format_version = 1\nname = \"mine\"\n");
    Files.writeString(mine.resolve("rules/mail.50-demo.toml"), DEMO_RULE);
    Files.writeString(
        home.resolve("praksis.toml"),
        """
        format_version = 1
        enabled_modules = ["maildir", "ai"]

        [module.maildir]
        root = '%s'

        [module.ai]
        default = "local"

        [module.ai.local]
        api = "ollama"
        url = "%s"
        model = "m1"
        data = "local"

        [[layer]]
        name = "agent"
        path = '%s'

        [[layer]]
        name = "mine"
        path = '%s'
        """
            .formatted(mail, model.url(), home.resolve("agent-layer"), mine));
    StringBuilder policy = new StringBuilder("format_version = 1\n");
    for (String capability :
        List.of(
            "praksis.rules.read",
            "praksis.agent.propose",
            "praksis.notes.save",
            "praksis.history.summary",
            "praksis.history.find",
            "praksis.history.trace",
            "praksis.rules.list",
            "praksis.agent.proposals",
            "praksis.notes.list")) {
      policy.append(
          "\n[[grant]]\nid = \"%s\"\nlayer = \"agent\"\ncapability = \"%s\"\n"
              .formatted(capability.replace('.', '-'), capability));
    }
    for (String capability : List.of("ai.complete", "ai.extract")) {
      policy.append(
          "\n[[grant]]\nid = \"%s\"\nlayer = \"agent\"\ncapability = \"%s\"\n[grant.args]\nprofile = { one_of = [\"local\"] }\n"
              .formatted(capability.replace('.', '-'), capability));
    }
    Files.writeString(home.resolve("policy.toml"), policy.toString());
    cli("modules", "lock");
    assertThat(cli("modules", "install", ai.toString())).contains("Installed");
    assertThat(cli("start")).contains("running");

    Prompts.use(prompts);
    window = onFx(() -> new MainWindow(Home.socket(home), (title, body) -> {}, null));
    onFx(
        () -> {
          stage.setScene(window.scene());
          stage.show();
          window.start();
          return null;
        });
    await("the connection", () -> window.model.state.get() == Link.State.CONNECTED);
  }

  @AfterEach
  void tearDown() throws Exception {
    Prompts.use(null);
    if (window != null) {
      onFx(
          () -> {
            window.close();
            return null;
          });
    }
    if (core != null && home != null && Files.exists(home.resolve("praksis.toml"))) {
      cli("stop");
      Thread.sleep(300);
    }
    if (model != null) {
      model.close();
    }
    if (home != null) {
      try (Stream<Path> all = Files.walk(home)) {
        all.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private String cli(String... args) throws Exception {
    List<String> command = new ArrayList<>();
    command.add(core.resolve("bin/praksis").toString());
    command.add(args[0]);
    command.add("--home");
    command.add(home.toString());
    command.addAll(List.of(args).subList(1, args.length));
    Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
    p.getOutputStream().close();
    String out = new String(p.getInputStream().readAllBytes());
    p.waitFor();
    return out;
  }

  private AgentScreen agentScreen() {
    return (AgentScreen)
        window.screens.stream().filter(AgentScreen.class::isInstance).findFirst().orElseThrow();
  }

  @Test
  void aPersonHasTheAgentWriteTestsLooksAtThemExportsThemAndDropsThem(FxRobot robot)
      throws Exception {
    AgentScreen agent = agentScreen();
    pause(1500);
    clickTab(robot, "Agent");
    await("nothing staged", () -> agent.detail.getText().contains("has not staged anything"));

    // the agent writes tests for the rule that has none, and the window shows what it staged
    clickUntil(
        robot,
        "Write tests...",
        () -> asked.stream().anyMatch(a -> a.startsWith("pick: ")),
        "ask which rule");
    assertThat(asked).contains("pick: [mail.50-demo  (mine)]");
    await("the staged change", () -> agent.table.getItems().size() == 1);
    await("its files and checks", () -> agent.detail.getText().contains("0 error(s)"));
    assertThat(onFx(() -> agent.detail.getText()))
        .contains("--- tests/mail.50-demo.toml")
        .contains("a subject with x is moved to Demo");
    assertThat(Files.exists(home.resolve("mine/tests"))).isFalse(); // nothing in the layer
    pause(1500);

    // exported into the checkout of the person, and nowhere else
    checkout = Optional.of(Files.createDirectories(home.resolve("checkout")));
    clickUntil(
        robot,
        "Export...",
        () -> Files.exists(home.resolve("checkout/tests/mail.50-demo.toml")),
        "write the file");
    assertThat(Files.readString(home.resolve("checkout/tests/mail.50-demo.toml")))
        .startsWith("format_version = 1");
    assertThat(Files.exists(home.resolve("mine/tests"))).isFalse();
    pause(1000);

    // dropped: the list is empty and the layer was never touched
    clickUntil(
        robot,
        "Drop...",
        () -> asked.stream().anyMatch(a -> a.startsWith("confirm: Drop ")),
        "ask before dropping");
    await("the list to be empty", () -> agent.table.getItems().isEmpty());
    assertThat(asked).anyMatch(a -> a.startsWith("confirm: Drop "));
    assertThat(cli("agent", "list")).contains("Nothing is staged");
    pause(1500);
  }

  @Test
  void theButtonOfTheViewTakesAPersonToTheTab(FxRobot robot) throws Exception {
    pause(1500);
    click(robot, "Views");
    await(
        "the views",
        () -> views().list.getItems().stream().anyMatch(v -> v.title().equals("Agent")));
    click(robot, "Agent"); // the entry of the list of views
    await("the button", () -> views().shown != null && views().shown.lookup(".button") != null);
    clickUntil(
        robot,
        "Open the tab Agent",
        () -> {
          try {
            return onFx(
                () ->
                    window.tabs.getSelectionModel().getSelectedItem() != null
                        && window
                            .tabs
                            .getSelectionModel()
                            .getSelectedItem()
                            .getText()
                            .equals("Agent"));
          } catch (Exception e) {
            return false;
          }
        },
        "open the tab Agent");
    pause(1500);
  }

  @Test
  void aPersonAsksWhatPraksisDidAndReadsTheAnswerThenReadsItAgainAsANote(FxRobot robot)
      throws Exception {
    pause(1500);
    clickTab(robot, "Agent");
    await(
        "the tab is ready",
        () -> agentScreen().detail.getText().contains("has not staged anything"));

    clickUntil(
        robot,
        "Ask...",
        () -> asked.stream().anyMatch(a -> a.startsWith("input: Ask what Praksis did")),
        "ask for the question");
    // the answer is a dialog with the text the agent left, and what it looked at
    await(
        "the answer",
        () ->
            asked.stream()
                .anyMatch(
                    a ->
                        a.startsWith(
                                "show: Answer: what did the rules do this week? / Three events were handled.")
                            && a.contains(
                                "What I looked at: the run log, the audit log and the events of the last 168 hours")));

    asked.clear();
    clickUntil(
        robot,
        "Notes...",
        () -> asked.stream().anyMatch(a -> a.startsWith("pick: ")),
        "offer the notes");
    await(
        "the note again",
        () ->
            asked.stream()
                .anyMatch(a -> a.startsWith("show: Answer: what did the rules do this week?")));
    pause(1500);
  }

  /** Presses the header of a tab, again if the first press did not choose it. */
  private void clickTab(FxRobot robot, String title) throws Exception {
    for (int attempt = 1; attempt <= 4; attempt++) {
      click(robot, title);
      for (int i = 0; i < 40; i++) {
        if (onFx(() -> window.tabs.getSelectionModel().getSelectedItem().getText().equals(title))) {
          return;
        }
        Thread.sleep(50);
      }
    }
    throw new AssertionError("the tab " + title + " could not be chosen with the mouse");
  }

  private ViewsScreen views() {
    return (ViewsScreen)
        window.screens.stream().filter(ViewsScreen.class::isInstance).findFirst().orElseThrow();
  }
}
