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
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The done criterion of the mail application: the real daemon (runtime image of the core) with the
 * IMAP and SMTP modules against a GreenMail server, the ruleset {@code Praksis-Mail} as it is
 * published, and the real window. A mail is read, answered and sent through the window and a copy
 * is in Sent; a mail with a remote image and a script shows neither and loads nothing; and a rule
 * that tries to send more mails than the limit allows is stopped.
 *
 * <p>The limit is the SMTP module's, per account, so it holds for rules and people alike.
 */
class MailApplicationIT {
  private static final String PIXEL = "/tracker/pixel.gif";

  private GreenMail server;
  private GreenMailUser me;
  private ServerSocket tracker;
  private final AtomicInteger trackerHits = new AtomicInteger();

  private Path core;
  private Path home;
  private MainWindow window;
  private ViewsScreen views;
  private final List<String> asked = new CopyOnWriteArrayList<>();

  private final Prompts prompts =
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
  private static final String AUTO_REPLY =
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

  private void configure(String smtpExtra) throws Exception {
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

  private void start() throws Exception {
    cli("modules", "lock");
    assertThat(cli("start")).contains("running");
    Prompts.use(prompts);
    window = onFx(() -> new MainWindow(Home.socket(home), (title, body) -> {}, null));
    onFx(
        () -> {
          Stage stage = new Stage();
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

  @Test
  void aMailIsReadAnsweredAndSentThroughTheWindowAndACopyIsInSent() throws Exception {
    configure("");
    deliver("Lunch on Friday?", "Anna Schmidt <anna@example.org>", "Shall we go at noon?");
    start();

    openView("Mail");
    await("the mail in the list", () -> subjects().contains("Lunch on Friday?"));

    // reading: choosing the row shows the mail and marks it read on the server
    onFx(
        () -> {
          TableView<?> table = mailTable();
          table.getSelectionModel().select(0);
          return null;
        });
    await("the text of the mail", () -> texts(views.shown).contains("Shall we go at noon?"));
    assertThat(texts(views.shown)).contains("Lunch on Friday?");
    await("the mail to be read", () -> flags("INBOX").get(0).contains(Flags.Flag.SEEN));

    // answering: the writing view has the recipient, the subject and the quoted mail
    pressButton("Reply");
    await("the writing view", () -> field(TextField.class, "Re: Lunch on Friday?") != null);
    TextField to = onFx(() -> field(TextField.class, "anna@example.org"));
    assertThat(to).isNotNull();
    onFx(
        () -> {
          TextArea body = (TextArea) views.shown.lookup(".text-area");
          assertThat(body.getText()).contains("Shall we go at noon?");
          body.setText("Noon is fine.\n\n" + body.getText());
          return null;
        });

    // sending asks first, because it leaves the computer
    pressButton("Send");
    await("the mail at the SMTP server", () -> sentMails().size() == 1);
    assertThat(asked).anyMatch(a -> a.startsWith("confirm:"));
    MimeMessage sent = sentMails().get(0);
    assertThat(sent.getSubject()).isEqualTo("Re: Lunch on Friday?");
    assertThat(sent.getAllRecipients()[0].toString()).contains("anna@example.org");
    assertThat(GreenMailUtil.getBody(sent)).contains("Noon is fine.");
    assertThat(sent.getHeader("In-Reply-To")).isNotNull();

    // the copy in Sent is the mail that went out, and the window is back at the reader
    await("the copy in Sent", () -> count("Sent") == 1);
    MimeMessage copy =
        server
            .getManagers()
            .getImapHostManager()
            .getFolder(me, "Sent")
            .getMessages()
            .get(0)
            .getMimeMessage();
    assertThat(copy.getHeader("Message-ID")[0]).isEqualTo(sent.getHeader("Message-ID")[0]);
    await("the reader again", () -> buttonLabels().contains("New mail"));
  }

  @Test
  void aMailWithARemoteImageAndAScriptShowsNeitherAndLoadsNothing() throws Exception {
    configure("");
    deliverHtml(
        "Autumn offer",
        "Shop <news@shop.example>",
        "<html><body><h1>Autumn offer</h1><p>Everything <b>20% off</b>.</p>"
            + "<img src=\"https://127.0.0.1:"
            + tracker.getLocalPort()
            + PIXEL
            + "\" width=\"400\" height=\"200\">"
            + "<script>document.title='owned'; alert('owned')</script>"
            + "<p>Bye</p></body></html>");
    start();

    openView("Mail");
    await("the mail in the list", () -> subjects().contains("Autumn offer"));
    onFx(
        () -> {
          mailTable().getSelectionModel().select(0);
          return null;
        });
    await("the text of the mail", () -> texts(views.shown).contains("Bye"));

    // the text is there; the script is not; the image is not drawn and is announced
    List<String> shown = onFx(() -> texts(views.shown));
    assertThat(shown).anyMatch(t -> t.contains("Everything"));
    assertThat(String.join("\n", shown)).doesNotContain("alert").doesNotContain("owned");
    assertThat(shown).contains("1 remote image is not loaded.");
    assertThat(onFx(() -> views.shown.lookupAll(".image-view").size())).isZero();

    // up to here neither the program nor the daemon has asked the address for anything
    Thread.sleep(500);
    assertThat(trackerHits.get()).as("requests before the person allowed images").isZero();

    // allowing images is a choice for this message; only then does the window go for the picture
    pressButton("Load images for this message");
    await("the note to go", () -> !texts(views.shown).contains("1 remote image is not loaded."));
    await("the window to ask for the picture", () -> trackerHits.get() > 0);
    assertThat(onFx(() -> views.shown.lookupAll(".image-view").size())).isEqualTo(1);
  }

  @Test
  void aRuleThatSendsMoreThanTheLimitIsStopped() throws Exception {
    configure("max_per_hour = 2");
    Files.writeString(home.resolve("ruleset/rules/mail.50-auto-reply.toml"), AUTO_REPLY);
    Files.writeString(
        home.resolve("policy.toml"),
        Files.readString(home.resolve("policy.toml"))
            + """

            [[grant]]
            id = "auto-reply-send"
            layer = "ruleset"
            capability = "mail.send"
            """);
    start();

    for (int i = 1; i <= 4; i++) {
      deliver("Ping " + i, "Bot <bot-test@example.org>", "x");
      Thread.sleep(300);
    }

    // the third and fourth answer are refused by the module, however the rule is started
    await("two mails sent", () -> sentMails().size() == 2);
    await("the refusals", () -> cli("audit", "-n", "200").contains("limit of 2 mails per hour"));
    Thread.sleep(1000);
    assertThat(sentMails()).hasSize(2);
    assertThat(cli("audit", "-n", "200")).doesNotContain("secret");
  }

  // ------------------------------------------------------------------------------------------

  private void deliver(String subject, String from, String text) throws Exception {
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

  private void deliverHtml(String subject, String from, String html) throws Exception {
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

  private void deliverRaw(String text) throws Exception {
    MimeMessage message =
        new MimeMessage(
            GreenMailUtil.getSession(server.getImap().getServerSetup()),
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    message.setFlag(Flags.Flag.SEEN, false);
    me.deliver(message);
  }

  /** What the SMTP server was given by the daemon: from this account, each mail once. */
  private List<MimeMessage> sentMails() throws Exception {
    java.util.Map<String, MimeMessage> byId = new java.util.LinkedHashMap<>();
    for (MimeMessage m : server.getReceivedMessages()) {
      if (m.getHeader("From")[0].contains("me@example.org")) {
        byId.putIfAbsent(m.getHeader("Message-ID")[0], m);
      }
    }
    return List.copyOf(byId.values());
  }

  private int count(String folder) {
    ImapHostManager manager = server.getManagers().getImapHostManager();
    var f = manager.getFolder(me, folder);
    return f == null ? 0 : f.getMessageCount();
  }

  private List<Flags> flags(String folder) {
    var f = server.getManagers().getImapHostManager().getFolder(me, folder);
    return f.getMessages().stream().map(m -> m.getFlags()).toList();
  }

  /** Chooses the view by its title in the list of views and waits until it is drawn. */
  private void openView(String title) throws Exception {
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
  private TableView<?> mailTable() {
    return views.shown.lookupAll(".table-view").stream()
        .map(n -> (TableView<?>) n)
        .filter(t -> t.getColumns().stream().anyMatch(c -> "Subject".equals(c.getText())))
        .findFirst()
        .orElseThrow();
  }

  /** On the JavaFX thread (an await condition runs there). */
  private List<String> subjects() {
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
  private static Stream<String> cellsOfSubject(TableView<?> table) {
    TableColumn<Object, ?> column =
        (TableColumn<Object, ?>)
            table.getColumns().stream()
                .filter(c -> "Subject".equals(c.getText()))
                .findFirst()
                .get();
    return table.getItems().stream()
        .map(item -> String.valueOf(column.getCellData(item)).strip().replaceFirst("^> ", ""));
  }

  private <T extends Node> T field(Class<T> type, String text) {
    return views.shown == null
        ? null
        : views.shown.lookupAll(".text-input").stream()
            .filter(type::isInstance)
            .map(type::cast)
            .filter(n -> n instanceof TextField f && f.getText().contains(text))
            .findFirst()
            .orElse(null);
  }

  private void pressButton(String label) throws Exception {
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

  private List<String> buttonLabels() {
    return views.shown == null
        ? List.of()
        : views.shown.lookupAll(".button").stream().map(n -> ((Button) n).getText()).toList();
  }

  private static List<String> texts(Node root) {
    List<String> out = new ArrayList<>();
    collect(root, out);
    return out;
  }

  private static void collect(Node node, List<String> out) {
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
  private <T extends Screen> T screen(Class<T> type) {
    return (T) window.screens.stream().filter(type::isInstance).findFirst().orElseThrow();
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
}
