// SPDX-License-Identifier: Apache-2.0
/** The JavaFX frontend of Praksis: a client of the daemon's local API. */
module it.uhde.praksis.desktop {
  requires com.fasterxml.jackson.databind;
  requires javafx.controls;
  requires transitive it.uhde.praksis.protocol;
  requires it.uhde.praksis.shell.api;

  // The engine of the Claude Shell is loaded from a jar of its own when the tab is configured. It
  // needs these two platform modules (found with jdeps), which the image must therefore contain.
  requires java.net.http;
  requires java.sql;

  // JavaFX creates the Application by reflection
  exports it.uhde.praksis.desktop.ui to
      javafx.graphics;
  exports it.uhde.praksis.desktop.link;
}
