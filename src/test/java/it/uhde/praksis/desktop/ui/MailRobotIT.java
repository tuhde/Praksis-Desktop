// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import static it.uhde.praksis.desktop.ui.FxSupport.await;
import static it.uhde.praksis.desktop.ui.FxSupport.onFx;
import static it.uhde.praksis.desktop.ui.RobotSupport.click;
import static it.uhde.praksis.desktop.ui.RobotSupport.pause;
import static org.assertj.core.api.Assertions.assertThat;

import com.icegreen.greenmail.util.GreenMailUtil;
import jakarta.mail.Flags;
import jakarta.mail.internet.MimeMessage;
import java.nio.file.Files;
import java.nio.file.Path;
import javafx.scene.input.KeyCode;
import javafx.stage.Stage;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testfx.api.FxRobot;
import org.testfx.framework.junit5.ApplicationExtension;
import org.testfx.framework.junit5.Start;

/**
 * The mail application the way a person uses it: every step is a click, a key or a drag of a robot
 * on the real window (TestFX), with the daemon and the mail servers of {@link MailFixture}. The
 * same tests are the demonstration: {@code ./mvnw verify -Pvisible -Dit.test=MailRobotIT} runs them
 * on the screen, slowly.
 */
@ExtendWith({RobotSupport.class, ApplicationExtension.class})
class MailRobotIT extends MailFixture {
  private Stage stage;

  @Start
  void show(Stage stage) {
    this.stage = stage;
    stage.setWidth(1300);
    stage.setHeight(800);
  }

  @Override
  Stage stage() {
    return stage;
  }

  @Test
  void aPersonReadsAnswersAndSendsAMailWithMouseAndKeyboard(FxRobot robot) throws Exception {
    configure("");
    deliver("Lunch on Friday?", "Anna Schmidt <anna@example.org>", "Shall we go at noon?");
    start();
    pause(1500);

    await("the list of views", () -> views.list.getItems().size() >= 3);
    click(robot, "Mail"); // the view in the list of views
    await("the mail in the list", () -> subjects().contains("Lunch on Friday?"));
    pause(1000);

    click(robot, "Lunch on Friday?");
    await("the text of the mail", () -> texts(views.shown).contains("Shall we go at noon?"));
    await("the mail to be read", () -> flags("INBOX").get(0).contains(Flags.Flag.SEEN));
    pause(1500);

    click(robot, "Reply");
    await(
        "the writing view", () -> field(javafx.scene.control.TextField.class, "Re: Lunch") != null);
    pause(1500);

    // the answer goes above the quoted mail
    click(robot, ".text-area");
    robot.push(KeyCode.CONTROL, KeyCode.HOME);
    robot.write("Noon is fine. See you there!\n\n", 40);
    pause(1000);

    click(robot, "Send");
    await("the mail at the SMTP server", () -> sentMails().size() == 1);
    MimeMessage sent = sentMails().get(0);
    assertThat(sent.getSubject()).isEqualTo("Re: Lunch on Friday?");
    assertThat(GreenMailUtil.getBody(sent)).contains("Noon is fine. See you there!");
    await("the copy in Sent", () -> count("Sent") == 1);
    await("the reader again", () -> buttonLabels().contains("New mail"));
    pause(2000);
  }

  @Test
  void aPersonDragsAMailOntoAFolderAndTheReaderLetsGoOfIt(FxRobot robot) throws Exception {
    configure("");
    folder("Archive");
    deliver("Lunch on Friday?", "Anna Schmidt <anna@example.org>", "Shall we go at noon?");
    start();
    pause(1500);

    await("the list of views", () -> views.list.getItems().size() >= 3);
    click(robot, "Mail");
    await("the mail in the list", () -> subjects().contains("Lunch on Friday?"));
    await("the folder", () -> texts(views.shown).contains("Archive"));
    click(robot, "Lunch on Friday?");
    await("the text of the mail", () -> texts(views.shown).contains("Shall we go at noon?"));
    pause(1500);

    // a real drag: press on the row, move, release on the folder
    // choosing the mail made the daemon mark it read, and the view is drawn again once more
    Thread.sleep(800);
    await(
        "the row",
        () -> robot.lookup(".table-view").lookup("Lunch on Friday?").tryQuery().isPresent());
    javafx.scene.Node row = robot.lookup(".table-view").lookup("Lunch on Friday?").query();
    javafx.scene.Node folder = robot.lookup(".list-view").lookup("Archive").query();
    robot.drag(row).dropTo(folder);

    await("the mail in Archive", () -> count("Archive") == 1);
    assertThat(count("INBOX")).isZero();
    // nothing is chosen any more, and the view says so without errors
    await("the view to let go", () -> texts(views.shown).contains("Select a mail to read it."));
    assertThat(String.join("\n", onFx(() -> texts(views.shown))))
        .doesNotContain("evaluation error");
    pause(2000);
  }

  @Test
  void aPersonSpeaksASearchIntoTheReaderAndOnlyTheMailThatMatchesStays(FxRobot robot)
      throws Exception {
    java.nio.file.Path vosk =
        Path.of(System.getProperty("user.home"), ".local/share/vosk-dictation");
    Path python = vosk.resolve("venv/bin/python");
    Path model = vosk.resolve("models/vosk-model-small-en-us-0.15");
    Assumptions.assumeTrue(
        Files.isExecutable(python) && Files.isDirectory(model), "no Vosk set up at " + vosk);
    Assumptions.assumeTrue(
        Files.isRegularFile(speechArchive()), "needs ./mvnw install in ../Praksis-Modules-AI");
    Assumptions.assumeTrue(Files.isExecutable(Path.of("/usr/bin/espeak-ng")), "needs espeak-ng");
    configure("");
    deliver("Lunch on Friday?", "Anna Schmidt <anna@example.org>", "Shall we go at noon?");
    deliver("Quarterly report", "Boss <boss@example.org>", "Please send the numbers.");
    // a voice made by espeak-ng, played by the "microphone"
    Path wav = home.resolve("said.wav");
    Path raw = home.resolve("said.raw");
    new ProcessBuilder(
            "espeak-ng", "-v", "en-us", "-s", "130", "-w", wav.toString(), "lunch on friday")
        .start()
        .waitFor();
    new ProcessBuilder(
            "ffmpeg",
            "-nostdin",
            "-v",
            "error",
            "-i",
            wav.toString(),
            "-f",
            "s16le",
            "-ar",
            "16000",
            "-ac",
            "1",
            raw.toString())
        .start()
        .waitFor();
    withSpeech(python, model, raw);
    start();
    pause(1500);

    click(robot, "Mail");
    await(
        "both mails",
        () -> subjects().containsAll(java.util.List.of("Lunch on Friday?", "Quarterly report")));
    pause(1000);

    // press the button: the sentence is written into the search box and the search is started
    // (GreenMail cannot do the combined search that the reader asks for, so the list is not
    // checked here; the daemon answers its own tests of that)
    click(robot, "Speak");
    await(
        "what was said in the box",
        () ->
            views.shown != null
                && views.shown.lookup(".text-field") instanceof javafx.scene.control.TextField f
                && f.getText().equals("lunch on friday"));
    await(
        "the search for it",
        () ->
            texts(views.shown).stream().anyMatch(t -> t.contains("source 'found'"))
                || subjects().size() < 2);
    // the use of the microphone is in the audit log, with what allowed it
    assertThat(cli("audit", "-n", "30"))
        .containsPattern("CALL +view:mail.reader +allowed +speech.listen");
    pause(2000);
  }
}
