// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop;

import it.uhde.praksis.shell.api.EngineException;
import it.uhde.praksis.shell.api.EngineProvider;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ServiceLoader;

/**
 * Loads the engine of the Claude Shell from its own jar, in a class loader of its own. The engine
 * brings the clients of the models and of MCP with all they need; none of it is a dependency of
 * this program, none of it is loaded unless the person has configured the tab, and none of it can
 * clash with what this program uses. Only the API package of the engine is shared, because the two
 * sides must agree about it; everything else is taken from the jar first.
 */
public final class EngineLoader {
  private EngineLoader() {}

  /** The packages that are the program's: the contract, and the JDK. */
  private static boolean shared(String name) {
    return name.startsWith("it.uhde.praksis.shell.api.")
        || name.startsWith("java.")
        || name.startsWith("javax.")
        || name.startsWith("jdk.")
        || name.startsWith("sun.");
  }

  /** The loader that looks in the jar first for everything but the shared packages. */
  static final class Isolated extends URLClassLoader {
    Isolated(URL jar, ClassLoader parent) {
      super(new URL[] {jar}, parent);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
      synchronized (getClassLoadingLock(name)) {
        Class<?> loaded = findLoadedClass(name);
        if (loaded == null) {
          if (shared(name)) {
            return super.loadClass(name, resolve);
          }
          try {
            loaded = findClass(name);
          } catch (ClassNotFoundException notInTheJar) {
            return super.loadClass(name, resolve);
          }
        }
        if (resolve) {
          resolveClass(loaded);
        }
        return loaded;
      }
    }
  }

  /** The provider of the engine in this jar. */
  public static EngineProvider provider(Path jar) throws EngineException {
    if (!Files.isRegularFile(jar)) {
      throw new EngineException(
          "there is no engine at "
              + jar
              + " (install it with './mvnw install' in Praksis-Shell, or name it with engine = ... in the"
              + " configuration)");
    }
    try {
      Isolated loader = new Isolated(jar.toUri().toURL(), EngineProvider.class.getClassLoader());
      return ServiceLoader.load(EngineProvider.class, loader)
          .findFirst()
          .orElseThrow(
              () ->
                  new EngineException(jar + " is not an engine of the Claude Shell (no provider)"));
    } catch (IOException e) {
      throw new EngineException("cannot read the engine " + jar + ": " + e.getMessage(), e);
    }
  }
}
