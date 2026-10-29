// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

class DesktopEntryTest {
  @Test
  void theEntryAndTheIconAreWrittenAndTakenAwayAgain() throws Exception {
    Path data = Files.createTempDirectory("share");
    Path launcher = Path.of("/opt/praksis/bin/praksis-desktop");

    Path file = DesktopEntry.install(launcher, data);

    assertThat(file).isEqualTo(data.resolve("applications/praksis-desktop.desktop"));
    assertThat(Files.readString(file))
        .contains("Name=Praksis")
        .contains("Exec=/opt/praksis/bin/praksis-desktop\n")
        .contains("Icon=praksis-desktop")
        .contains("Terminal=false")
        .doesNotContain("@EXEC@");
    assertThat(Files.readString(data.resolve("icons/hicolor/scalable/apps/praksis-desktop.svg")))
        .contains("<svg");

    // the file is valid, if the tool is there
    Process validate = null;
    try {
      validate =
          new ProcessBuilder("desktop-file-validate", file.toString())
              .redirectErrorStream(true)
              .start();
    } catch (java.io.IOException e) {
      Assumptions.abort("desktop-file-validate is not installed");
    }
    String output = new String(validate.getInputStream().readAllBytes());
    assertThat(validate.waitFor()).as(output).isZero();

    DesktopEntry.uninstall(data);
    assertThat(file).doesNotExist();
    assertThat(data.resolve("icons/hicolor/scalable/apps/praksis-desktop.svg")).doesNotExist();
    DesktopEntry.uninstall(data); // nothing left is no error
  }

  @Test
  void aPathWithSpacesOrSpecialCharactersIsQuotedAsTheSpecificationWants() {
    assertThat(DesktopEntry.exec(Path.of("/opt/praksis/bin/praksis-desktop")))
        .isEqualTo("/opt/praksis/bin/praksis-desktop");
    assertThat(DesktopEntry.exec(Path.of("/opt/my apps/praksis/bin/praksis-desktop")))
        .isEqualTo("\"/opt/my apps/praksis/bin/praksis-desktop\"");
    assertThat(DesktopEntry.exec(Path.of("/opt/a$b/x%y"))).isEqualTo("\"/opt/a\\\\$b/x%%y\"");
  }

  @Test
  void theDataDirectoryIsTheOneOfTheUser() {
    assertThat(DesktopEntry.dataHome().toString()).isNotEmpty();
  }
}
