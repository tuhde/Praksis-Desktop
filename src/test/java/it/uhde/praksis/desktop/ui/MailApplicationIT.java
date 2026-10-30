// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import static it.uhde.praksis.desktop.ui.FxSupport.await;
import static it.uhde.praksis.desktop.ui.FxSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import com.icegreen.greenmail.util.GreenMailUtil;
import jakarta.mail.Flags;
import jakarta.mail.internet.MimeMessage;
import java.nio.file.Files;
import java.util.List;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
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
class MailApplicationIT extends MailFixture {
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
}
