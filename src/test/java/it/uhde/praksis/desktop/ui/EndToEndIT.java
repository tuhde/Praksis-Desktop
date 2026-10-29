// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import static it.uhde.praksis.desktop.ui.FxSupport.await;
import static it.uhde.praksis.desktop.ui.FxSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import it.uhde.praksis.desktop.Home;
import it.uhde.praksis.desktop.link.Link;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Labeled;
import javafx.scene.control.TableView;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The done criterion of the frontend: with the real daemon of the core and a real window, the
 * person answers a request for a permission, starts a command, and sees a view of a layer with the
 * data of a module, and what they do changes the mail on disk. The window is drawn on a virtual
 * display, see the failsafe configuration; the daemon is the runtime image of the core, which has
 * to be built next to this repository ({@code praksis.core.image}).
 */
class EndToEndIT {
  private static final String SORT =
      """
      id = "mail.sort"
      effect = "local-write"
      needs = ["mail.move"]

      [trigger]
      kind = "event"
      type = "mail.received"
      filter = "event.data.subject.startsWith('[spam]')"

      [[action]]
      id = "move"
      capability = "mail.move"
      args = { message = { cel = "event.data.message" }, folder = "Spam" }
      """;

  private static final String FILE =
      """
      id = "mail.file"
      effect = "local-write"
      needs = ["mail.move"]

      [trigger]
      kind = "command"
      title = "File a mail"
      [[trigger.param]]
      name = "message"
      type = "string"
      label = "The mail"
      [[trigger.param]]
      name = "folder"
      type = "string"
      default = "Archive"

      [[action]]
      id = "move"
      capability = "mail.move"
      args = { message = { cel = "event.data.message" }, folder = { cel = "event.data.folder" } }
      """;

  private static final String VIEW =
      """
      title = "Mail"
      [param.folder]
      type = "string"
      default = "INBOX"
      [param.message]
      type = "string"
      default = ""

      [source.messages]
      capability = "mail.list"
      args = { folder = { cel = "view.folder" } }

      [[component]]
      type = "text"
      value = { cel = "view.folder + ': ' + string(source.messages.count) + ' mail(s)'" }
      style = "title"

      [[component]]
      type = "table"
      rows = { cel = "source.messages.items" }
      empty = "No mail"
      columns = [
        { title = "From", value = { cel = "item.from" } },
        { title = "Subject", value = { cel = "item.subject" } },
      ]
      select = { param = "message", value = { cel = "item.id" } }
      [[component.row_action]]
      label = "Archive"
      command = "mail.file"
      args = { message = { cel = "item.id" } }

      [[component]]
      type = "text"
      value = { cel = "view.message == '' ? 'Select a mail.' : 'Selected: ' + view.message" }
      style = "muted"
      """;

  private Path core;
  private Path home;
  private Path mail;
  private MainWindow window;
  private final List<String> notified = new CopyOnWriteArrayList<>();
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
          return Optional.of("because");
        }

        @Override
        public void show(String header, List<String> lines) {
          asked.add("show: " + header);
        }

        @Override
        public int choose(String header, String text, List<String> options) {
          asked.add("choose: " + header);
          return 0; // replay what was missed
        }
      };

  @BeforeEach
  void setUp() throws Exception {
    Assumptions.assumeTrue(FxSupport.toolkit(), "JavaFX needs a display");
    core = Path.of(System.getProperty("praksis.core.image")).toAbsolutePath().normalize();
    Assumptions.assumeTrue(
        Files.isExecutable(core.resolve("bin/praksis")),
        "the runtime image of the core is needed: ./mvnw install in ../Praksis");

    home = Files.createTempDirectory("pe");
    mail = home.resolve("mail");
    for (String d : new String[] {"new", "cur", "tmp"}) {
      Files.createDirectories(mail.resolve(d));
    }
    Files.createDirectories(home.resolve("ruleset/rules"));
    Files.createDirectories(home.resolve("ruleset/views"));
    Files.writeString(home.resolve("ruleset/ruleset.toml"), "format_version = 1\nname = \"e2e\"\n");
    Files.writeString(home.resolve("ruleset/rules/mail.sort.toml"), SORT);
    Files.writeString(home.resolve("ruleset/rules/mail.file.toml"), FILE);
    Files.writeString(home.resolve("ruleset/views/mail.inbox.toml"), VIEW);
    Files.writeString(
        home.resolve("praksis.toml"),
        "format_version = 1\n[module.maildir]\nroot = '" + mail + "'\npoll_interval_ms = 50\n");
    Files.writeString(
        home.resolve("policy.toml"),
        """
        format_version = 1

        [[grant]]
        id = "archive"
        layer = "ruleset"
        capability = "mail.move"
        [grant.args]
        folder = { one_of = ["Archive"] }

        [[grant]]
        id = "list"
        layer = "ruleset"
        capability = "mail.list"
        [grant.args]
        folder = { one_of = ["INBOX", "Archive"] }
        """);
    cli("modules", "lock");
    assertThat(cli("start")).contains("running");

    Prompts.use(prompts);
    window =
        onFx(() -> new MainWindow(Home.socket(home), (title, body) -> notified.add(body), null));
    onFx(
        () -> {
          Stage stage = new Stage();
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
    if (core != null && home != null) {
      cli("stop");
      // a daemon that does not stop would stay; kill what answers on our socket
      Thread.sleep(300);
    }
  }

  /** Runs the command line of the core against this home and returns what it printed. */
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

  private void deliver(String name, String from, String subject) throws IOException {
    Path tmp = mail.resolve("tmp").resolve(name);
    Files.writeString(tmp, "From: " + from + "\nSubject: " + subject + "\n\nbody\n");
    Files.move(tmp, mail.resolve("new").resolve(name));
  }

  private Path inCur(String name, String from, String subject) throws IOException {
    Path file = mail.resolve("cur").resolve(name);
    Files.writeString(file, "From: " + from + "\nSubject: " + subject + "\n\nbody\n");
    return file;
  }

  private int count(String folder) throws IOException {
    Path dir = mail.resolve("." + folder).resolve("cur");
    if (!Files.isDirectory(dir)) {
      return 0;
    }
    try (Stream<Path> files = Files.list(dir)) {
      return (int) files.count();
    }
  }

  private static void awaitDisk(String what, java.util.concurrent.Callable<Boolean> condition)
      throws Exception {
    long end = System.nanoTime() + 30_000_000_000L;
    while (!condition.call()) {
      if (System.nanoTime() > end) {
        throw new AssertionError("timed out waiting for " + what);
      }
      Thread.sleep(50);
    }
  }

  @SuppressWarnings("unchecked")
  private <T extends Screen> T screen(Class<T> type) {
    return (T) window.screens.stream().filter(type::isInstance).findFirst().orElseThrow();
  }

  // ------------------------------------------------------------------------------------------

  @Test
  void aPersonAnswersARequestForAPermissionAndTheMissedMailIsFiled() throws Exception {
    RequestsScreen requests = screen(RequestsScreen.class);
    GrantsScreen grants = screen(GrantsScreen.class);

    // a rule wants a folder that no grant names: it is disabled, and the window says so
    deliver("1.spam", "x@spam.example", "[spam] cheap");
    await(
        "the request",
        () -> requests.table.getItems().stream().anyMatch(a -> a.state().equals("PENDING")));
    await("the banner", () -> window.model.bannerVisible.get());
    assertThat(window.model.banner.get()).contains("mail.sort").contains("mail.move");
    assertThat(notified).anyMatch(n -> n.contains("mail.sort"));
    assertThat(count("Spam")).isZero();

    // the person allows it always and has the missed mail replayed
    onFx(
        () -> {
          requests.table.getSelectionModel().select(0);
          requests.always.fire();
          return null;
        });
    assertThat(asked).contains("choose: Allow always");
    awaitDisk("the mail in Spam", () -> count("Spam") == 1);
    await(
        "the answered request",
        () -> requests.table.getItems().get(0).state().equals("ALLOWED_ALWAYS"));
    await("the banner to go", () -> !window.model.bannerVisible.get());
    await(
        "the grant",
        () -> grants.grantTable.getItems().stream().anyMatch(g -> g.id().startsWith("approval-")));

    // from now on such mail needs no question
    deliver("2.spam", "y@spam.example", "[spam] more");
    awaitDisk("the second mail in Spam", () -> count("Spam") == 2);
    assertThat(
            onFx(
                () ->
                    requests.table.getItems().stream()
                        .filter(a -> a.state().equals("PENDING"))
                        .count()))
        .isZero();
  }

  @Test
  void aPersonStartsACommandFromItsFormAndSeesTheResult() throws Exception {
    CommandsScreen commands = screen(CommandsScreen.class);
    Path mailFile = inCur("1.a:2,", "ann@example.org", "Lunch");
    await("the command", () -> commands.table.getItems().size() == 1);
    await("its form", () -> commands.form() != null);

    onFx(
        () -> {
          javafx.scene.layout.GridPane grid = (javafx.scene.layout.GridPane) commands.form().node();
          javafx.scene.control.TextField message =
              (javafx.scene.control.TextField)
                  grid.getChildren().stream()
                      .filter(
                          n ->
                              javafx.scene.layout.GridPane.getRowIndex(n) == 0
                                  && javafx.scene.layout.GridPane.getColumnIndex(n) == 1)
                      .findFirst()
                      .orElseThrow();
          message.setText(mailFile.toString());
          commands.run.fire();
          return null;
        });
    await("the result", () -> commands.result.getText().contains("OK  move: mail.move"));
    assertThat(count("Archive")).isEqualTo(1);
    assertThat(mailFile).doesNotExist();
    assertThat(cli("audit", "-n", "10"))
        .containsPattern("COMMAND +mail\\.file")
        .contains("praksis-desktop");
  }

  @Test
  void aViewOfALayerShowsTheMailOfTheModuleAndItsButtonsChangeIt() throws Exception {
    ViewsScreen views = screen(ViewsScreen.class);
    inCur("1.a:2,", "ann@example.org", "Lunch");
    inCur("2.b:2,", "bob@example.org", "Minutes");
    onFx(
        () -> {
          window.tabs.getSelectionModel().select(window.tabs.getTabs().size() - 2); // Views
          views.refresh();
          return null;
        });
    await("the view", () -> views.shown != null && rows(views).size() == 2);
    assertThat(onFx(() -> texts(views.shown))).contains("INBOX: 2 mail(s)", "Select a mail.");

    // a click on a row sets the state of the view, and the view shows it
    onFx(
        () -> {
          table(views).getSelectionModel().select(0);
          return null;
        });
    await(
        "the selection",
        () -> texts(views.shown).stream().anyMatch(t -> t.startsWith("Selected: ")));

    // the button of the first row files the mail; the view then shows one mail less
    await(
        "the buttons", () -> buttons(views).stream().anyMatch(b -> b.getText().equals("Archive")));
    onFx(
        () -> {
          buttons(views).stream()
              .filter(b -> b.getText().equals("Archive"))
              .findFirst()
              .get()
              .fire();
          return null;
        });
    awaitDisk("the mail in Archive", () -> count("Archive") == 1);
    await(
        "the view to follow",
        () -> views.shown != null && texts(views.shown).contains("INBOX: 1 mail(s)"));
    assertThat(onFx(() -> rows(views))).hasSize(1);
  }

  // ------------------------------------------------------------------------------------------

  @SuppressWarnings("unchecked")
  private static TableView<it.uhde.praksis.protocol.Response.ViewComponent.Row> table(
      ViewsScreen v) {
    return (TableView<it.uhde.praksis.protocol.Response.ViewComponent.Row>)
        v.shown.lookup(".table-view");
  }

  /** The rows of the table of the view; call it on the JavaFX thread. */
  private static List<?> rows(ViewsScreen v) {
    return v.shown == null || table(v) == null ? List.of() : table(v).getItems();
  }

  private static List<Button> buttons(ViewsScreen v) {
    return v.shown.lookupAll(".button").stream().map(n -> (Button) n).toList();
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
    if (node instanceof javafx.scene.Parent p) {
      p.getChildrenUnmodifiable().forEach(c -> collect(c, out));
    }
  }
}
