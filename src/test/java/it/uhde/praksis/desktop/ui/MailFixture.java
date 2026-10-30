// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import static it.uhde.praksis.desktop.ui.FxSupport.await;
import static it.uhde.praksis.desktop.ui.FxSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import com.icegreen.greenmail.imap.ImapHostManager;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetup;
import it.uhde.praksis.desktop.Home;
import it.uhde.praksis.desktop.link.Link;
import jakarta.mail.Flags;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Labeled;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;

/**
 * The mail application of the done criterion as a fixture: the real daemon (runtime image of the
 * core) with the IMAP, SMTP and contacts modules against GreenMail, the ruleset Praksis-Mail as
 * published, a local address that records every request (to prove that nothing is loaded), and the
 * real window. The tests that use it only say what a person does.
 */
abstract class MailFixture {
  static final String PIXEL = "/tracker/pixel.gif";

  GreenMail server;
  GreenMailUser me;
  ServerSocket tracker;
  final AtomicInteger trackerHits = new AtomicInteger();

  Path core;
  Path home;
  MainWindow window;
  ViewsScreen views;
  final List<String> asked = new CopyOnWriteArrayList<>();

  final Prompts prompts =
      new Prompts() {
        @Override
        public boolean confirm(String header, String text) {
          asked.add("confirm: " + header);
          return true;
        }

        @Override
        public Optional<String> input(String header, String label) {
          return Optional.empty();
        }

        @Override
        public void show(String header, List<String> lines) {
          asked.add("show: " + header);
        }

        @Override
        public int choose(String header, String text, List<String> options) {
          asked.add("choose: " + header);
          return 0;
        }
      };

  /**
   * A rule that answers every mail from a person with a short note: it must not outrun the limit.
   */
  static final String AUTO_REPLY =
      """
      id = "mail.50-auto-reply"
      effect = "external"
      needs = ["mail.send"]

      [trigger]
      kind = "event"
      type = "mail.received"
      filter = "event.data.from.contains('bot-test@example.org')"

      [[action]]
      id = "send"
      capability = "mail.send"
      args = { to = "anna@example.org", cc = "", bcc = "", subject = "Out of office", text = "I read this later." }
      """;

  @BeforeEach
  void setUp() throws Exception {
    Assumptions.assumeTrue(FxSupport.toolkit(), "JavaFX needs a display");
    core = Path.of(System.getProperty("praksis.core.image")).toAbsolutePath().normalize();
    Assumptions.assumeTrue(
        Files.isExecutable(core.resolve("bin/praksis")),
        "the runtime image of the core is needed: ./mvnw install in ../Praksis");
    Path ruleset = Path.of(System.getProperty("praksis.mail.ruleset")).toAbsolutePath().normalize();
    Assumptions.assumeTrue(
        Files.isRegularFile(ruleset.resolve("ruleset.toml")),
        "the ruleset Praksis-Mail is needed next to this repository");
    Assumptions.assumeTrue(
        Files.isRegularFile(archive("smtp")),
        "the mail modules are needed: ./mvnw install in ../Praksis-Modules-Mail");

    server =
        new GreenMail(
            new ServerSetup[] {
              new ServerSetup(0, "127.0.0.1", "imap").dynamicPort(),
              new ServerSetup(0, "127.0.0.1", "smtp").dynamicPort()
            });
    server.start();
    me = server.setUser("me@example.org", "me", "secret");
    server.setUser("anna@example.org", "anna", "x");

    // anything that reaches this address was loaded by the window or the daemon
    tracker = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
    Thread.ofVirtual()
        .start(
            () -> {
              try {
                while (true) {
                  tracker.accept().close();
                  trackerHits.incrementAndGet();
                }
              } catch (IOException closed) {
                // the test is over
              }
            });

    home = Files.createTempDirectory("pm");
    copy(ruleset, home.resolve("ruleset"));
  }

  void configure(String smtpExtra) throws Exception {
    Files.writeString(
        home.resolve("praksis.toml"),
        """
        format_version = 1
        enabled_modules = ["imap", "smtp", "contacts"]

        [module.imap]
        host = "127.0.0.1"
        port = %d
        security = "none"
        user = "me"
        credential = "imap:me"
        initial = "none"
        poll_interval_ms = 200

        [module.smtp]
        host = "127.0.0.1"
        port = %d
        security = "none"
        user = "me"
        credential = "smtp:me"
        from = "Me <me@example.org>"
        %s

        [module.contacts]
        """
            .formatted(server.getImap().getPort(), server.getSmtp().getPort(), smtpExtra));
    StringBuilder policy =
        new StringBuilder(
            """
            format_version = 1

            [credential."imap:me"]
            command = ["sh", "-c", "printf secret"]
            capabilities = ["imap.inbox", "mail.move", "mail.folders", "mail.list", "mail.search",
                            "mail.mark", "mail.delete", "mail.attachment", "mail.get",
                            "mail.append", "mail.accounts"]

            [credential."smtp:me"]
            command = ["sh", "-c", "printf secret"]
            capabilities = ["mail.send"]
            """);
    for (String capability :
        List.of(
            "mail.folders",
            "mail.list",
            "mail.search",
            "mail.get",
            "mail.attachment",
            "mail.mark",
            "mail.move",
            "mail.accounts",
            "mail.senders",
            "mail.compose",
            "mail.reply",
            "mail.forward",
            "mail.send",
            "mail.append",
            "contacts.search",
            "contacts.add")) {
      policy.append(
          "\n[[grant]]\nid = \"%s\"\nlayer = \"ruleset\"\ncapability = \"%s\"\n"
              .formatted(capability.replace('.', '-'), capability));
    }
    Files.writeString(home.resolve("policy.toml"), policy.toString());
  }

  /**
   * The window that shows the application; a test with a robot gives the one it was started with.
   */
  Stage stage() {
    return new Stage();
  }

  /** The archive that the build of a mail module made. */
  private static Path archive(String module) {
    return Path.of(System.getProperty("praksis.mail.modules"))
        .resolve("praksis-module-" + module + "/target/" + module + ".praksis-module")
        .toAbsolutePath()
        .normalize();
  }

  /** The archive of the speech module, which is in the repository of the AI modules. */
  static Path speechArchive() {
    return Path.of(System.getProperty("praksis.ai.modules"))
        .resolve("praksis-module-speech/target/speech.praksis-module")
        .toAbsolutePath()
        .normalize();
  }

  /** Whether the speech module is installed with this fixture (see {@link #withSpeech}). */
  private boolean speech;

  /**
   * Gives the home the speech module with the Vosk of the person, and a microphone that plays a
   * recording; call it after {@link #configure}.
   */
  void withSpeech(Path python, Path model, Path recording) throws Exception {
    speech = true;
    Path toml = home.resolve("praksis.toml");
    Files.writeString(
        toml,
        Files.readString(toml)
                .replace("enabled_modules = [\"imap\"", "enabled_modules = [\"speech\", \"imap\"")
            + """

            [module.speech]
            python = ["%s"]
            record_command = ["cat", "%s"]

            [module.speech.en]
            model = "%s"
            language = "en"
            """
                .formatted(python, recording, model));
    Path policy = home.resolve("policy.toml");
    Files.writeString(
        policy,
        Files.readString(policy)
            + """

            [[grant]]
            id = "speech-listen"
            layer = "ruleset"
            capability = "speech.listen"
            """);
  }

  void start() throws Exception {
    cli("modules", "lock");
    // the mail modules are not in the image of the core: install them from their archives
    for (String module : List.of("imap", "smtp", "contacts")) {
      assertThat(cli("modules", "install", archive(module).toString())).contains("Installed");
    }
    if (speech) {
      assertThat(cli("modules", "install", speechArchive().toString())).contains("Installed");
    }
    assertThat(cli("start")).contains("running");
    Prompts.use(prompts);
    window = onFx(() -> new MainWindow(Home.socket(home), (title, body) -> {}, null));
    onFx(
        () -> {
          Stage stage = stage();
          stage.setScene(window.scene());
          stage.show();
          window.start();
          return null;
        });
    await("the connection", () -> window.model.state.get() == Link.State.CONNECTED);
    views = screen(ViewsScreen.class);
    onFx(
        () -> {
          window.tabs.getSelectionModel().select(window.tabs.getTabs().size() - 2); // Views
          views.refresh();
          return null;
        });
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
    if (tracker != null) {
      tracker.close();
    }
    if (server != null) {
      server.stop();
    }
  }

  // ------------------------------------------------------------------------------------------

  void deliver(String subject, String from, String text) throws Exception {
    deliverRaw(
        "From: "
            + from
            + "\r\nTo: me@example.org\r\nSubject: "
            + subject
            + "\r\nMessage-ID: <"
            + subject.replaceAll("\\W", ".")
            + "@t>\r\nDate: Fri, 30 Oct 2026 09:10:00 +0000\r\n\r\n"
            + text
            + "\r\n");
  }

  void deliverHtml(String subject, String from, String html) throws Exception {
    deliverRaw(
        "From: "
            + from
            + "\r\nTo: me@example.org\r\nSubject: "
            + subject
            + "\r\nMessage-ID: <"
            + subject.replaceAll("\\W", ".")
            + "@t>\r\nDate: Fri, 30 Oct 2026 09:10:00 +0000\r\nMIME-Version: 1.0\r\n"
            + "Content-Type: text/html; charset=utf-8\r\n\r\n"
            + html
            + "\r\n");
  }

  void deliverRaw(String text) throws Exception {
    MimeMessage message =
        new MimeMessage(
            GreenMailUtil.getSession(server.getImap().getServerSetup()),
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    message.setFlag(Flags.Flag.SEEN, false);
    me.deliver(message);
  }

  /** What the SMTP server was given by the daemon: from this account, each mail once. */
  List<MimeMessage> sentMails() throws Exception {
    java.util.Map<String, MimeMessage> byId = new java.util.LinkedHashMap<>();
    for (MimeMessage m : server.getReceivedMessages()) {
      if (m.getHeader("From")[0].contains("me@example.org")) {
        byId.putIfAbsent(m.getHeader("Message-ID")[0], m);
      }
    }
    return List.copyOf(byId.values());
  }

  /** Makes a folder on the server, so that the reader lists it. */
  void folder(String name) throws Exception {
    server.getManagers().getImapHostManager().createMailbox(me, name);
  }

  int count(String folder) {
    ImapHostManager manager = server.getManagers().getImapHostManager();
    var f = manager.getFolder(me, folder);
    return f == null ? 0 : f.getMessageCount();
  }

  List<Flags> flags(String folder) {
    var f = server.getManagers().getImapHostManager().getFolder(me, folder);
    return f.getMessages().stream().map(m -> m.getFlags()).toList();
  }

  /** Chooses the view by its title in the list of views and waits until it is drawn. */
  void openView(String title) throws Exception {
    await(
        "the view " + title,
        () -> views.list.getItems().stream().anyMatch(v -> v.title().equals(title)));
    onFx(
        () -> {
          views.list.getItems().stream()
              .filter(v -> v.title().equals(title))
              .findFirst()
              .ifPresent(v -> views.list.getSelectionModel().select(v));
          return null;
        });
    await("the view to be drawn", () -> views.shown != null);
  }

  /** The table of the mails: the one with a column called Subject. */
  TableView<?> mailTable() {
    return views.shown.lookupAll(".table-view").stream()
        .map(n -> (TableView<?>) n)
        .filter(t -> t.getColumns().stream().anyMatch(c -> "Subject".equals(c.getText())))
        .findFirst()
        .orElseThrow();
  }

  /** On the JavaFX thread (an await condition runs there). */
  List<String> subjects() {
    if (views.shown == null) {
      return List.of();
    }
    return views.shown.lookupAll(".table-view").stream()
        .map(n -> (TableView<?>) n)
        .filter(t -> t.getColumns().stream().anyMatch(c -> "Subject".equals(c.getText())))
        .flatMap(MailApplicationIT::cellsOfSubject)
        .toList();
  }

  @SuppressWarnings("unchecked")
  static Stream<String> cellsOfSubject(TableView<?> table) {
    TableColumn<Object, ?> column =
        (TableColumn<Object, ?>)
            table.getColumns().stream()
                .filter(c -> "Subject".equals(c.getText()))
                .findFirst()
                .get();
    return table.getItems().stream()
        .map(item -> String.valueOf(column.getCellData(item)).strip().replaceFirst("^> ", ""));
  }

  <T extends Node> T field(Class<T> type, String text) {
    return views.shown == null
        ? null
        : views.shown.lookupAll(".text-input").stream()
            .filter(type::isInstance)
            .map(type::cast)
            .filter(n -> n instanceof TextField f && f.getText().contains(text))
            .findFirst()
            .orElse(null);
  }

  void pressButton(String label) throws Exception {
    await("the button " + label, () -> buttonLabels().contains(label));
    onFx(
        () -> {
          views.shown.lookupAll(".button").stream()
              .map(n -> (Button) n)
              .filter(b -> label.equals(b.getText()))
              .findFirst()
              .orElseThrow()
              .fire();
          return null;
        });
  }

  List<String> buttonLabels() {
    return views.shown == null
        ? List.of()
        : views.shown.lookupAll(".button").stream().map(n -> ((Button) n).getText()).toList();
  }

  static List<String> texts(Node root) {
    List<String> out = new ArrayList<>();
    collect(root, out);
    return out;
  }

  static void collect(Node node, List<String> out) {
    if (node instanceof Labeled l && l.getText() != null) {
      out.add(l.getText());
    }
    if (node instanceof javafx.scene.text.Text t && t.getText() != null) {
      out.add(t.getText());
    }
    if (node instanceof javafx.scene.Parent p) {
      p.getChildrenUnmodifiable().forEach(c -> collect(c, out));
    }
  }

  @SuppressWarnings("unchecked")
  <T extends Screen> T screen(Class<T> type) {
    return (T) window.screens.stream().filter(type::isInstance).findFirst().orElseThrow();
  }

  String cli(String... args) throws Exception {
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

  static void copy(Path from, Path to) throws IOException {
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
}
