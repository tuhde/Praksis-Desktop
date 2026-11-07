// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import static it.uhde.praksis.desktop.ui.FxSupport.await;
import static it.uhde.praksis.desktop.ui.FxSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import it.uhde.praksis.desktop.EngineLoader;
import it.uhde.praksis.shell.api.EngineProvider;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The tab with the real engine: the shaded jar of the Claude Shell loaded in its own class loader,
 * the real MCP server it starts, the real daemon of the core, and a model that the test scripts
 * (the only fake). It shows that the engine works when it is loaded apart from the program, which a
 * test with a scripted engine cannot.
 */
class ClaudeEngineIT {
  private Path core;
  private Path engine;
  private Path mcp;
  private Path home;
  private Path config;
  private FakeModelServer model;
  private final List<String> asked = new CopyOnWriteArrayList<>();

  private final Prompts prompts =
      new Prompts() {
        @Override
        public boolean confirm(String header, String text) {
          asked.add(header);
          return false;
        }

        @Override
        public Optional<String> input(String header, String label) {
          return Optional.empty();
        }

        @Override
        public void show(String header, List<String> lines) {}

        @Override
        public int choose(String header, String text, List<String> options) {
          return -1;
        }
      };

  @BeforeEach
  void setUp() throws Exception {
    Assumptions.assumeTrue(FxSupport.toolkit(), "JavaFX needs a display");
    core = Path.of(System.getProperty("praksis.core.image", "")).toAbsolutePath().normalize();
    engine = Path.of(System.getProperty("praksis.shell.engine", "")).toAbsolutePath().normalize();
    mcp = Path.of(System.getProperty("praksis.mcp.jar", "")).toAbsolutePath().normalize();
    Assumptions.assumeTrue(
        Files.isExecutable(core.resolve("bin/praksis"))
            && Files.isRegularFile(engine)
            && Files.isRegularFile(mcp),
        "SKIPPED: needs the runtime image of the core ("
            + core
            + "), the engine of the Claude Shell ("
            + engine
            + ") and the MCP server ("
            + mcp
            + ")");
    // short: a Unix socket path must stay under 100 bytes
    home = Files.createTempDirectory(Path.of("/dev/shm"), "pc");
    int port;
    try (ServerSocket s = new ServerSocket(0)) {
      port = s.getLocalPort();
    }
    Files.createDirectories(home.resolve("ruleset/rules"));
    Files.writeString(
        home.resolve("ruleset/ruleset.toml"), "format_version = 1\nname = \"engine-test\"\n");
    // the mail module wants a root, even when no mail comes
    Path mail = Files.createDirectories(home.resolve("mail/new"));
    Files.createDirectories(home.resolve("mail/cur"));
    Files.createDirectories(home.resolve("mail/tmp"));
    Files.writeString(
        home.resolve("praksis.toml"),
        "format_version = 1\n[module.maildir]\nroot = '"
            + mail.getParent()
            + "'\n[web]\nlisten = \"127.0.0.1:"
            + port
            + "\"\n");
    cli("modules", "lock");
    String token =
        cli("web", "token", "create", "tab", "--read-only").lines().findFirst().orElseThrow();
    assertThat(cli("start")).contains("running");

    // the model: first it calls praksis_status, and when it has the result it answers
    model =
        new FakeModelServer()
            .answering(
                request -> {
                  boolean haveResult =
                      request.body().path("messages").toString().contains("\"role\":\"tool\"");
                  return haveResult
                      ? new FakeModelServer.Reply(
                          200,
                          "{\"message\":{\"role\":\"assistant\",\"content\":\"The daemon runs the"
                              + " engine-test ruleset.\"},\"done\":true,\"prompt_eval_count\":120,"
                              + "\"eval_count\":12}")
                      : new FakeModelServer.Reply(
                          200,
                          "{\"message\":{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":"
                              + "[{\"function\":{\"name\":\"praksis_status\",\"arguments\":{}}}]},"
                              + "\"done\":true,\"prompt_eval_count\":80,\"eval_count\":5}");
                });
    config = home.resolve("claude.toml");
    Files.writeString(
        config,
        "default = \"l\"\nengine = \""
            + engine
            + "\"\n[profile.l]\napi = \"ollama\"\nurl = \""
            + model.url()
            + "\"\nmodel = \"scripted\"\ndata = \"local\"\n[mcp]\ncommand = [\""
            + Path.of(System.getProperty("java.home"), "bin", "java")
            + "\", \"-jar\", \""
            + mcp
            + "\"]\nurl = \"http://127.0.0.1:"
            + port
            + "\"\nmode = \"read-only\"\n",
        StandardCharsets.UTF_8);
    tokenValue = token;
    Prompts.use(prompts);
  }

  private String tokenValue;

  @AfterEach
  void tearDown() throws Exception {
    Prompts.use(null);
    if (model != null) {
      model.close();
    }
    if (core != null && home != null) {
      cli("stop");
      Thread.sleep(1000);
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
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    p.waitFor();
    return out;
  }

  @Test
  void theRealEngineLoadedApartRunsAConversationWithTheRealDaemon() throws Exception {
    EngineProvider[] loaded = new EngineProvider[1];
    ClaudeTab tab =
        onFx(
            () ->
                new ClaudeTab(
                    "engine-test",
                    listener -> {
                      loaded[0] = EngineLoader.provider(engine);
                      // the token is in the environment of the person; here it is given directly
                      return loaded[0].open(
                          config, n -> n.equals("PRAKSIS_TOKEN") ? tokenValue : null, listener);
                    }));
    onFx(
        () -> {
          tab.start();
          return null;
        });
    await("the engine to start", () -> tab.inputEnabled() || tab.retryShown());
    assertThat(onFx(tab::statusText)).as("it started").isEmpty();
    // loaded apart from the program, with the shared contract
    assertThat(loaded[0].getClass().getClassLoader())
        .isNotSameAs(EngineProvider.class.getClassLoader());
    assertThat(onFx(tab::headerText))
        .startsWith("Model scripted (this machine), ")
        .endsWith("mode read-only");

    onFx(
        () -> {
          tab.type("What is the state of Praksis?");
          tab.pressSend();
          return null;
        });
    await(
        "the answer",
        () ->
            tab.transcriptLines().stream().anyMatch(l -> l.startsWith("The daemon runs"))
                && tab.inputEnabled());
    List<String> lines = onFx(tab::transcriptLines);
    assertThat(lines.get(0)).isEqualTo("You: What is the state of Praksis?");
    assertThat(lines).anyMatch(l -> l.equals("-> praksis_status {}"));
    assertThat(lines).anyMatch(l -> l.matches("<- \\d+ characters"));
    assertThat(lines).contains("The daemon runs the engine-test ruleset.");
    assertThat(onFx(tab::usageText)).isEqualTo("tokens: 200 read, 17 written");
    // the real daemon was asked, through the MCP server, with the token of the tab
    assertThat(asked).isEmpty();
    onFx(
        () -> {
          tab.close();
          return null;
        });
  }
}
