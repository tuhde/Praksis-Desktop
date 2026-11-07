// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import static it.uhde.praksis.desktop.ui.FxSupport.await;
import static it.uhde.praksis.desktop.ui.FxSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import it.uhde.praksis.shell.api.Conversation;
import it.uhde.praksis.shell.api.ConversationListener;
import it.uhde.praksis.shell.api.EngineException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The tab for the conversation with a model, with the real controls and an engine that the test
 * scripts: what is shown, what is asked of the person, what the model cannot do from here.
 */
class ClaudeTabIT {
  /** An engine that does what the test says when it is asked. */
  private static final class Scripted implements Conversation {
    final Info info;
    final List<String> asked = new CopyOnWriteArrayList<>();
    final List<String> events = new CopyOnWriteArrayList<>();
    volatile boolean cloudAllowed;
    volatile boolean closed;
    BiConsumer<ConversationListener, String> behaviour = (l, r) -> {};
    final CountDownLatch release = new CountDownLatch(0);
    ConversationListener listener;

    Scripted(Info info, boolean cloudAllowed) {
      this.info = info;
      this.cloudAllowed = cloudAllowed;
    }

    @Override
    public Info info() {
      return info;
    }

    @Override
    public void ask(String request) {
      asked.add(request);
      behaviour.accept(listener, request);
    }

    @Override
    public void clear() {
      events.add("clear");
    }

    @Override
    public boolean cloudAllowed() {
      return cloudAllowed;
    }

    @Override
    public void allowCloud() {
      cloudAllowed = true;
      events.add("allowCloud");
    }

    @Override
    public void close() {
      closed = true;
    }
  }

  private static final Conversation.Info LOCAL =
      new Conversation.Info("qwen3.5", "local", "this machine", 21, "propose");
  private static final Conversation.Info CLOUD =
      new Conversation.Info("claude-sonnet-5-5", "cloud", "api.anthropic.com", 21, "read-only");

  private static boolean toolkit;
  private final List<String> asked = new CopyOnWriteArrayList<>();
  private volatile boolean confirmAnswer = true;

  private final Prompts prompts =
      new Prompts() {
        @Override
        public boolean confirm(String header, String text) {
          asked.add("confirm: " + header + " | " + text);
          return confirmAnswer;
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
  void setUp() {
    toolkit = FxSupport.toolkit();
    Assumptions.assumeTrue(toolkit, "JavaFX needs a display");
    Prompts.use(prompts);
  }

  @AfterEach
  void tearDown() {
    Prompts.use(null);
  }

  /** A tab whose engine is this one; the listener that the tab gives is handed to the engine. */
  private ClaudeTab tab(Scripted engine) throws Exception {
    return onFx(
        () ->
            new ClaudeTab(
                "private",
                listener -> {
                  engine.listener = listener;
                  return engine;
                }));
  }

  private static void started(ClaudeTab tab) throws Exception {
    onFx(
        () -> {
          tab.start();
          return null;
        });
    await("the engine to start", () -> tab.inputEnabled());
  }

  @Test
  void theEngineIsStartedWhenTheTabIsFirstUsedAndTheHeaderSaysWhatItIs() throws Exception {
    var engine = new Scripted(LOCAL, true);
    ClaudeTab tab = tab(engine);
    assertThat(onFx(tab::headerText)).isEqualTo("Not started.");
    started(tab);
    assertThat(onFx(tab::headerText))
        .isEqualTo("Model qwen3.5 (this machine), 21 tools, mode propose");
    assertThat(onFx(tab::consentShown)).isFalse();
    // starting again does nothing
    onFx(
        () -> {
          tab.start();
          return null;
        });
  }

  @Test
  void aRequestIsShownTheAnswerStreamsInAndTheToolCallsAreLines() throws Exception {
    var engine = new Scripted(LOCAL, true);
    engine.behaviour =
        (l, request) -> {
          l.toolCall("praksis_status", "{}", false);
          l.toolResult("praksis_status", 167, false, "");
          l.textDelta("All ");
          l.textDelta("quiet.");
          l.textEnd();
          l.usage(5900, 133, 0);
        };
    ClaudeTab tab = tab(engine);
    started(tab);
    onFx(
        () -> {
          tab.type("how is it?");
          tab.pressSend();
          return null;
        });
    await("the answer", () -> tab.transcriptLines().contains("All quiet.") && tab.inputEnabled());
    assertThat(onFx(tab::transcriptLines))
        .containsExactly(
            "You: how is it?", "-> praksis_status {}", "<- 167 characters", "All quiet.");
    assertThat(onFx(tab::usageText)).isEqualTo("tokens: 5900 read, 133 written");
    assertThat(engine.asked).containsExactly("how is it?");
  }

  @Test
  void aBlankRequestIsNotSentAndTheInputIsLockedWhileTheModelWorks() throws Exception {
    var engine = new Scripted(LOCAL, true);
    CountDownLatch inside = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    engine.behaviour =
        (l, request) -> {
          inside.countDown();
          try {
            release.await(10, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          l.textDelta("done");
          l.textEnd();
        };
    ClaudeTab tab = tab(engine);
    started(tab);
    onFx(
        () -> {
          tab.type("   ");
          tab.pressSend();
          return null;
        });
    assertThat(engine.asked).isEmpty();
    onFx(
        () -> {
          tab.type("first");
          tab.pressSend();
          return null;
        });
    assertThat(inside.await(10, TimeUnit.SECONDS)).isTrue();
    assertThat(onFx(tab::inputEnabled)).isFalse();
    onFx(
        () -> {
          tab.type("second");
          tab.pressSend();
          return null;
        });
    release.countDown();
    await("the answer", () -> tab.inputEnabled());
    assertThat(engine.asked).containsExactly("first");
  }

  @Test
  void textFromTheModelIsShownAsTextAndControlCharactersAreReplaced() throws Exception {
    var engine = new Scripted(LOCAL, true);
    engine.behaviour =
        (l, request) -> {
          l.textDelta("hello\u001b[2J");
          l.textDelta("<b>world</b>\u0007");
          l.textEnd();
          l.toolCall("praksis_history_find", "{text=a\u001b]0;pwned\u0007}", false);
        };
    ClaudeTab tab = tab(engine);
    started(tab);
    onFx(
        () -> {
          tab.type("x");
          tab.pressSend();
          return null;
        });
    await("the answer", () -> tab.transcriptLines().size() == 3 && tab.inputEnabled());
    String all = String.join("\n", onFx(tab::transcriptLines));
    assertThat(all).doesNotContain("\u001b").doesNotContain("\u0007");
    assertThat(all).contains("hello�[2J<b>world</b>�");
  }

  @Test
  void aToolThatMayChangeThingsAsksThePersonAndTheModelCannotAnswer() throws Exception {
    var engine = new Scripted(LOCAL, true);
    boolean[] answers = new boolean[2];
    engine.behaviour =
        (l, request) -> {
          answers[request.equals("first") ? 0 : 1] =
              l.confirm("praksis_notes_save", "{title=About}");
          l.textEnd();
        };
    ClaudeTab tab = tab(engine);
    started(tab);
    confirmAnswer = false;
    onFx(
        () -> {
          tab.type("first");
          tab.pressSend();
          return null;
        });
    await("the first request", () -> tab.inputEnabled() && engine.asked.size() == 1);
    confirmAnswer = true;
    onFx(
        () -> {
          tab.type("second");
          tab.pressSend();
          return null;
        });
    await("the second request", () -> tab.inputEnabled() && engine.asked.size() == 2);
    assertThat(answers).containsExactly(false, true);
    assertThat(asked).hasSize(2);
    // the dialog names the identity and the call
    assertThat(asked.get(0))
        .contains("[private]")
        .contains("Claude wants to call a tool that may change something")
        .contains("praksis_notes_save {title=About}");
  }

  @Test
  void aModelInTheCloudGetsNothingUntilThePersonAllowsIt() throws Exception {
    var engine = new Scripted(CLOUD, false);
    engine.behaviour = (l, r) -> l.textDelta("hi");
    ClaudeTab tab = tab(engine);
    started(tab);
    assertThat(onFx(tab::headerText)).contains("cloud: api.anthropic.com");
    assertThat(onFx(tab::consentShown)).isTrue();
    onFx(
        () -> {
          tab.type("secret request");
          tab.pressSend();
          return null;
        });
    assertThat(engine.asked).isEmpty();
    assertThat(onFx(tab::transcriptLines)).anyMatch(l -> l.startsWith("Nothing was sent"));
    onFx(
        () -> {
          tab.pressAllow();
          return null;
        });
    assertThat(onFx(tab::consentShown)).isFalse();
    assertThat(engine.events).contains("allowCloud");
    onFx(
        () -> {
          tab.type("now");
          tab.pressSend();
          return null;
        });
    await("the answer", () -> tab.inputEnabled() && engine.asked.size() == 1);
  }

  @Test
  void anEngineThatCannotStartShowsWhyAndCanBeTriedAgain() throws Exception {
    boolean[] works = {false};
    var engine = new Scripted(LOCAL, true);
    ClaudeTab tab =
        onFx(
            () ->
                new ClaudeTab(
                    null,
                    listener -> {
                      if (!works[0]) {
                        throw new EngineException(
                            "the environment variable PRAKSIS_TOKEN is not set\u001b[31m");
                      }
                      engine.listener = listener;
                      return engine;
                    }));
    onFx(
        () -> {
          tab.start();
          return null;
        });
    await("the failure", () -> tab.retryShown());
    assertThat(onFx(tab::statusText))
        .startsWith("Cannot start: the environment variable PRAKSIS_TOKEN is not set")
        .doesNotContain("\u001b");
    assertThat(onFx(tab::inputEnabled)).isFalse();
    works[0] = true;
    onFx(
        () -> {
          tab.pressRetry();
          return null;
        });
    await("the engine to start", tab::inputEnabled);
    assertThat(onFx(tab::retryShown)).isFalse();
  }

  @Test
  void clearForgetsAndCloseStopsTheEngine() throws Exception {
    var engine = new Scripted(LOCAL, true);
    engine.behaviour = (l, r) -> l.textDelta("a");
    ClaudeTab tab = tab(engine);
    started(tab);
    onFx(
        () -> {
          tab.type("x");
          tab.pressSend();
          return null;
        });
    await("the answer", () -> tab.inputEnabled() && !tab.transcriptLines().isEmpty());
    onFx(
        () -> {
          tab.pressClear();
          return null;
        });
    assertThat(onFx(tab::transcriptLines)).isEmpty();
    assertThat(engine.events).contains("clear");
    onFx(
        () -> {
          tab.close();
          return null;
        });
    await("the engine to close", () -> engine.closed);
  }
}
