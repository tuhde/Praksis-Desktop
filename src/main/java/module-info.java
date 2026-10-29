// SPDX-License-Identifier: Apache-2.0
/** The JavaFX frontend of Praksis: a client of the daemon's local API. */
module it.uhde.praksis.desktop {
  requires com.fasterxml.jackson.databind;
  requires javafx.controls;
  requires transitive it.uhde.praksis.protocol;

  // JavaFX creates the Application by reflection
  exports it.uhde.praksis.desktop.ui to
      javafx.graphics;
  exports it.uhde.praksis.desktop.link;
}
