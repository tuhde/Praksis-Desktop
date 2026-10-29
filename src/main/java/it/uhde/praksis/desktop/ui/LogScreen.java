// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.util.Set;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;

/** What happened: the run log of the events and the audit log of the calls, grants and changes. */
final class LogScreen extends Screen {
  private static final int LINES = 300;

  private final ObservableList<Response.LogLines.Line> run = FXCollections.observableArrayList();
  private final ObservableList<Response.AuditLines.Line> audit =
      FXCollections.observableArrayList();

  LogScreen(Link link) {
    super(link);
  }

  @Override
  String title() {
    return "Log";
  }

  @Override
  Set<String> topics() {
    return Set.of("log", "audit");
  }

  @Override
  Node content() {
    TableView<Response.LogLines.Line> runTable = Tables.of("Nothing has run yet.");
    Tables.column(runTable, "Time", 210, Response.LogLines.Line::time);
    Tables.column(runTable, "Rule", 180, l -> l.ruleId() == null ? "" : l.ruleId());
    Tables.column(runTable, "Step", 90, l -> l.actionId() == null ? "" : l.actionId());
    Tables.column(runTable, "Outcome", 80, Response.LogLines.Line::outcome);
    Tables.column(runTable, "What", 420, Response.LogLines.Line::message);
    Tables.column(runTable, "Event", 280, Response.LogLines.Line::eventId);
    runTable.setItems(run);

    TableView<Response.AuditLines.Line> auditTable = Tables.of("Nothing is recorded yet.");
    Tables.column(auditTable, "Time", 210, Response.AuditLines.Line::time);
    Tables.column(auditTable, "Kind", 90, Response.AuditLines.Line::kind);
    Tables.column(auditTable, "Rule", 160, l -> l.ruleId() == null ? "" : l.ruleId());
    Tables.column(auditTable, "Subject", 180, Response.AuditLines.Line::subject);
    Tables.column(auditTable, "Allowed", 70, l -> l.allowed() ? "yes" : "NO");
    Tables.column(auditTable, "Detail", 420, Response.AuditLines.Line::detail);
    Tables.column(auditTable, "Error", 220, l -> l.error() == null ? "" : l.error());
    auditTable.setItems(audit);

    TabPane tabs = new TabPane(new Tab("Run log", runTable), new Tab("Audit log", auditTable));
    tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
    return framed(tabs);
  }

  @Override
  void refresh() {
    ask(new Request.Log(LINES), Response.LogLines.class, l -> run.setAll(l.lines()));
    ask(new Request.Audit(LINES), Response.AuditLines.class, l -> audit.setAll(l.lines()));
  }
}
