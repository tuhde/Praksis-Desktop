// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.uhde.praksis.shell.api.Conversation;
import it.uhde.praksis.shell.api.ConversationListener;
import it.uhde.praksis.shell.api.EngineException;
import it.uhde.praksis.shell.api.EngineProvider;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;

class EngineLoaderTest {
  private static final String PROVIDER =
      """
      package fake;

      import it.uhde.praksis.shell.api.*;
      import java.nio.file.Path;
      import java.util.function.Function;

      public class Provider implements EngineProvider {
        public Conversation open(Path config, Function<String, String> env, ConversationListener l)
            throws EngineException {
          l.note("opened by " + Shared.who() + " with " + config.getFileName());
          return new Conversation() {
            public Info info() { return new Info("fake", "local", "this machine", 0, "read-only"); }
            public void ask(String r) { l.textDelta("echo " + r); l.textEnd(); }
            public void clear() {}
            public boolean cloudAllowed() { return true; }
            public void allowCloud() {}
            public void close() {}
          };
        }
      }
      """;

  private static final String SHARED =
      """
      package fake;

      public final class Shared {
        public static String who() { return "child"; }
      }
      """;

  /** Compiles the two classes against the API and puts them into a jar, with the service file. */
  private static Path engineJar(boolean withService) throws IOException {
    Path work = Files.createTempDirectory("engine");
    Path src = Files.createDirectories(work.resolve("src/fake"));
    Files.writeString(src.resolve("Provider.java"), PROVIDER);
    Files.writeString(src.resolve("Shared.java"), SHARED);
    Path classes = Files.createDirectories(work.resolve("classes"));
    // the compiler of the JDK that runs the test, as a process: the module of this program does
    // not read java.compiler
    Process javac =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "javac").toString(),
                "-d",
                classes.toString(),
                "-cp",
                System.getProperty("java.class.path"),
                src.resolve("Provider.java").toString(),
                src.resolve("Shared.java").toString())
            .redirectErrorStream(true)
            .start();
    String compiled = new String(javac.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    int result;
    try {
      result = javac.waitFor();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("interrupted");
    }
    if (result != 0) {
      throw new AssertionError("the test engine does not compile:\n" + compiled);
    }
    Path jar = work.resolve("engine.jar");
    try (OutputStream out = Files.newOutputStream(jar);
        JarOutputStream jos = new JarOutputStream(out)) {
      // every class that was compiled, with the anonymous ones
      try (var all = Files.walk(classes.resolve("fake"))) {
        for (Path file : all.filter(f -> f.toString().endsWith(".class")).toList()) {
          jos.putNextEntry(new JarEntry("fake/" + file.getFileName()));
          jos.write(Files.readAllBytes(file));
          jos.closeEntry();
        }
      }
      if (withService) {
        jos.putNextEntry(new JarEntry("META-INF/services/" + EngineProvider.class.getName()));
        jos.write("fake.Provider\n".getBytes(StandardCharsets.UTF_8));
        jos.closeEntry();
      }
    }
    return jar;
  }

  @Test
  void theEngineIsLoadedFromItsJarInALoaderOfItsOwnAndItsOwnClassesComeFirst() throws Exception {
    EngineProvider provider = EngineLoader.provider(engineJar(true));
    // loaded apart from the program
    assertThat(provider.getClass().getClassLoader())
        .isNotSameAs(EngineProvider.class.getClassLoader());
    // the contract is shared: the program can call it
    assertThat(EngineProvider.class.isInstance(provider)).isTrue();
    // a class that the program also has is taken from the jar first
    assertThat(fake.Shared.who()).isEqualTo("parent");
    List<String> said = new ArrayList<>();
    ConversationListener listener =
        new ConversationListener() {
          public void textDelta(String piece) {
            said.add("delta:" + piece);
          }

          public void textEnd() {
            said.add("end");
          }

          public void toolCall(String name, String arguments, boolean writes) {}

          public void toolResult(String name, int length, boolean error, String shortText) {}

          public void note(String text) {
            said.add("note:" + text);
          }

          public void usage(long read, long written, long limit) {}

          public boolean confirm(String name, String arguments) {
            return false;
          }
        };
    try (Conversation c = provider.open(Path.of("/x/claude.toml"), n -> null, listener)) {
      assertThat(c.info().model()).isEqualTo("fake");
      c.ask("hi");
    }
    assertThat(said)
        .containsExactly("note:opened by child with claude.toml", "delta:echo hi", "end");
  }

  @Test
  void aMissingJarOrAJarWithoutAnEngineIsSaidPlainly() throws Exception {
    assertThatThrownBy(() -> EngineLoader.provider(Path.of("/nonexistent/engine.jar")))
        .isInstanceOf(EngineException.class)
        .hasMessageContaining("there is no engine at /nonexistent/engine.jar")
        .hasMessageContaining("./mvnw install");
    Path noService = engineJar(false);
    assertThatThrownBy(() -> EngineLoader.provider(noService))
        .isInstanceOf(EngineException.class)
        .hasMessageContaining("is not an engine of the Claude Shell");
  }
}
