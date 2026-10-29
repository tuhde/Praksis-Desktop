// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import static org.assertj.core.api.Assertions.assertThat;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OverviewTest {
  @Test
  void theOverviewShowsTheStatusAndForgetsTheSummaryWhenTheConnectionIsLost() {
    Overview model = new Overview();
    model.connection(Link.State.CONNECTED, "");
    model.status(new Response.StatusReport(7, "t0", "mail", 3, List.of("imap", "maildir"), 2, 1));
    assertThat(model.summary.get()).isEqualTo("pid 7, mail, 3 rules");
    assertThat(model.ruleset.get()).isEqualTo("mail (3 rules)");
    assertThat(model.modules.get()).isEqualTo("imap, maildir");
    assertThat(model.eventsWaiting.get()).isEqualTo("2");

    model.connection(Link.State.DISCONNECTED, "gone");
    assertThat(model.summary.get()).isEmpty();
    assertThat(model.detail.get()).isEqualTo("gone");
  }

  @Test
  void requestsThatWaitShowUpInTheBanner() {
    Overview model = new Overview();
    assertThat(model.bannerVisible.get()).isFalse();
    var one =
        new Response.ApprovalList.Item(1, "t", "PENDING", "mail.a", "mine", "mail.move", Map.of());
    model.requests(List.of(one));
    assertThat(model.bannerVisible.get()).isTrue();
    assertThat(model.banner.get()).contains("mail.a").contains("mail.move");
    assertThat(model.requestsWaiting.get()).isEqualTo("1");
    model.requests(List.of(one, one));
    assertThat(model.banner.get()).isEqualTo("2 requests for permissions wait");
    model.requests(List.of());
    assertThat(model.bannerVisible.get()).isFalse();
  }

  @Test
  void theStateIsDescribedForAPerson() {
    assertThat(Overview.describe(Link.State.DISCONNECTED, "", "/h/praksis.sock"))
        .contains("/h/praksis.sock")
        .contains("praksis start");
    assertThat(Overview.describe(Link.State.INCOMPATIBLE, "protocol 9", "s"))
        .contains("protocol 9");
    assertThat(Overview.describe(Link.State.CONNECTED, "", "s")).isEqualTo("Connected");
  }
}
