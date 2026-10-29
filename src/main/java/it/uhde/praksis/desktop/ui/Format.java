// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.protocol.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Words for what the daemon sends, shared by the screens. */
final class Format {
  private Format() {}

  /** {@code folder=Trash, message=...}, in alphabetical order. */
  static String args(Map<String, ?> args) {
    List<String> parts = new ArrayList<>();
    new TreeMap<String, Object>(args).forEach((k, v) -> parts.add(k + "=" + v));
    return String.join(", ", parts);
  }

  /** Everything about a rule in the effective view. */
  static String rule(Response.EffectiveView.Rule r) {
    StringBuilder text = new StringBuilder();
    text.append(r.id()).append('\n');
    text.append("  triggered by: ").append(r.trigger()).append('\n');
    text.append("  added by layer ")
        .append(r.layer())
        .append(", owned by layer ")
        .append(r.owner());
    text.append(" (its grants decide)\n");
    text.append("  history: ").append(String.join("; ", r.history())).append('\n');
    text.append("  ").append(r.who()).append('\n');
    if (r.reasoning() != null && !r.reasoning().isBlank()) {
      r.reasoning().lines().forEach(l -> text.append("    | ").append(l).append('\n'));
    }
    if (r.onTrial()) {
      text.append("  a new version is on trial in shadow mode\n");
    }
    text.append("  hash: ").append(r.hash()).append('\n');
    return text.toString();
  }

  /** The result of the checks, as the command line prints it. */
  static List<String> verification(Response.Verification v) {
    List<String> out = new ArrayList<>();
    out.add(
        (v.candidate() ? "Candidate " : "Ruleset ")
            + v.ruleset()
            + " ("
            + v.rules()
            + " rules): "
            + v.errors()
            + " error(s), "
            + v.warnings()
            + " warning(s)");
    for (Response.Verification.Finding f : v.findings()) {
      out.add("  " + f.severity() + " " + f.check() + " " + f.where() + ": " + f.message());
    }
    if (v.tier() != null) {
      out.add(
          switch (v.tier()) {
            case "APPROVAL" -> "This change needs your approval:";
            case "SHADOW" -> "This change runs in shadow mode first:";
            default -> "This change needs nothing more:";
          });
      if (v.decisions().isEmpty()) {
        out.add("  no rule is new, changed or removed");
      }
      for (Response.Verification.Decision d : v.decisions()) {
        out.add(
            "  "
                + d.tier()
                + " "
                + d.rule()
                + " ("
                + d.change()
                + "): "
                + String.join("; ", d.reasons()));
      }
    }
    if (v.replay() != null) {
      out.add(
          "Replay of "
              + v.replay().events()
              + " stored event(s): "
              + (v.replay().differences().size() + v.replay().more())
              + " treated differently");
      for (Response.Verification.Difference d : v.replay().differences()) {
        out.add("  event " + d.event() + " (" + d.type() + ")");
        d.now().forEach(l -> out.add("    now:       " + l));
        if (d.now().isEmpty()) {
          out.add("    now:       (nothing)");
        }
        d.candidate().forEach(l -> out.add("    candidate: " + l));
        if (d.candidate().isEmpty()) {
          out.add("    candidate: (nothing)");
        }
      }
      if (v.replay().more() > 0) {
        out.add("  ... and " + v.replay().more() + " more");
      }
    }
    return out;
  }

  /** The commits of a proposal with who made them and why. */
  static List<String> commits(Response.ProposalList.Proposal p) {
    List<String> out = new ArrayList<>();
    out.add("Proposal " + p.name() + " at " + p.commit());
    for (Response.ProposalList.Commit c : p.commits()) {
      out.add(
          "  "
              + c.commit().substring(0, Math.min(10, c.commit().length()))
              + "  "
              + c.author()
              + " ("
              + c.authorKind()
              + (c.signed() ? ", signed by " + c.signer() : ", not signed")
              + "): "
              + c.subject());
      if (c.reasoning() != null) {
        c.reasoning().lines().limit(8).forEach(l -> out.add("      | " + l));
      }
    }
    if (p.commits().isEmpty()) {
      out.add("  (nothing that the layer does not have already)");
    }
    return out;
  }

  /** What a rule on trial has been seen to do. */
  static List<String> trial(Response.ShadowList.Item r) {
    List<String> out = new ArrayList<>();
    out.add(
        r.rule()
            + (r.replaces()
                ? "  (a changed rule: the older version runs meanwhile)"
                : "  (a new rule)"));
    out.add("  since " + r.since() + ", " + r.status());
    out.add(
        "  seen with "
            + r.events()
            + " event(s): would call for "
            + r.calling()
            + ", would be refused for "
            + r.denied()
            + ", would fail on "
            + r.failing());
    out.add("  " + r.hash());
    for (Response.ShadowList.Sample s : r.samples()) {
      out.add("  event " + s.event());
      s.calls().forEach(c -> out.add("    would call   " + c));
      if (!s.note().isEmpty()) {
        out.add("    note         " + s.note());
      }
      out.add(
          "    really done  " + (s.live().isEmpty() ? "(nothing)" : String.join(", ", s.live())));
    }
    return out;
  }
}
