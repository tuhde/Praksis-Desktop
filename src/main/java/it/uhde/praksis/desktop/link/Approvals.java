// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.link;

import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Watches the requests for permissions: when the daemon reports a change of the topic {@code
 * approvals} it asks for the list, and a request that has not been seen before is announced. The
 * first list this program sees is not announced, since those requests were there before it was
 * started, but its count is reported, so the person sees that something waits.
 */
public final class Approvals implements Link.Listener {
  private final Link link;
  private final Notifier notifier;
  private final Consumer<List<Response.ApprovalList.Item>> pending;
  private final Set<Long> seen = new HashSet<>();
  private boolean first = true;

  /**
   * @param pending is given the requests that wait for an answer, whenever they may have changed
   */
  public Approvals(
      Link link, Notifier notifier, Consumer<List<Response.ApprovalList.Item>> pending) {
    this.link = link;
    this.notifier = notifier;
    this.pending = pending;
  }

  @Override
  public synchronized void changed(List<String> topics) {
    if (!topics.contains("approvals")) {
      return;
    }
    try {
      if (!(link.ask(new Request.Approvals()) instanceof Response.ApprovalList list)) {
        return;
      }
      List<Response.ApprovalList.Item> waiting =
          list.approvals().stream().filter(a -> a.state().equals("PENDING")).toList();
      for (Response.ApprovalList.Item a : waiting) {
        if (seen.add(a.id()) && !first) {
          notifier.notify(
              "Praksis asks for a permission",
              "The rule "
                  + a.ruleId()
                  + " of layer "
                  + a.layer()
                  + " wants to call "
                  + a.capability()
                  + ".");
        }
      }
      first = false;
      pending.accept(waiting);
    } catch (IOException e) {
      // the connection is down; the link reports it and asks again after reconnecting
    }
  }
}
