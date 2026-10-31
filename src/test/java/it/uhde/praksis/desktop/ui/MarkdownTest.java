// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import static org.assertj.core.api.Assertions.assertThat;

import it.uhde.praksis.desktop.ui.Markdown.Block;
import it.uhde.praksis.desktop.ui.Markdown.Span;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

class MarkdownTest {
  @Test
  void readsTheBlocksOfAPage() {
    List<Block> blocks =
        Markdown.parse(
            """
            # Title

            <!-- not shown -->
            A line
            and its **bold** and `code` and [link](other.md#x).

            > Stub.

            - one
              continued
            - two

            1. first
            2. second

            | Name | Type |
            |---|---|
            | `a` | string |

                praksis start
                praksis stop
            """);
    assertThat(blocks.stream().map(b -> b.getClass().getSimpleName()))
        .containsExactly("Heading", "Paragraph", "Quote", "Items", "Items", "Table", "CodeBlock");
    assertThat(blocks.get(0)).isEqualTo(new Block.Heading(1, List.of(new Span.Text("Title"))));
    assertThat(((Block.Paragraph) blocks.get(1)).text())
        .containsExactly(
            new Span.Text("A line and its "),
            new Span.Bold("bold"),
            new Span.Text(" and "),
            new Span.Code("code"),
            new Span.Text(" and "),
            new Span.Link("link", "other.md#x"),
            new Span.Text("."));
    Block.Items bullets = (Block.Items) blocks.get(3);
    assertThat(bullets.numbered()).isFalse();
    assertThat(Markdown.plain(bullets.items().get(0))).isEqualTo("one continued");
    assertThat(((Block.Items) blocks.get(4)).numbered()).isTrue();
    Block.Table table = (Block.Table) blocks.get(5);
    assertThat(Markdown.plain(table.header().get(1))).isEqualTo("Type");
    assertThat(table.rows()).hasSize(1);
    assertThat(((Block.CodeBlock) blocks.get(6)).text()).isEqualTo("praksis start\npraksis stop");
  }

  @Test
  void fencedCodeIsKeptAsItIs() {
    List<Block> blocks = Markdown.parse("```\n# not a heading\n- not a list\n```\n");
    assertThat(blocks).containsExactly(new Block.CodeBlock("# not a heading\n- not a list"));
  }

  @Test
  void htmlIsNeverInterpreted() {
    List<Block> blocks = Markdown.parse("<script>alert(1)</script> text\n");
    assertThat(Markdown.plain(((Block.Paragraph) blocks.get(0)).text()))
        .isEqualTo("<script>alert(1)</script> text");
  }

  /** Every page of the documentation reads without leftovers of Markdown that is not handled. */
  @Test
  void theRealPagesLeaveNothingBehind() throws IOException {
    Path docs = Path.of(System.getProperty("praksis.docs", "../Praksis/docs"));
    Assumptions.assumeTrue(Files.isDirectory(docs), "the docs of the core are not at " + docs);
    try (Stream<Path> files = Files.walk(docs)) {
      for (Path file :
          files
              .filter(f -> f.toString().endsWith(".md"))
              .filter(f -> !f.getFileName().toString().equals("PLAN.md"))
              .toList()) {
        String all = Markdown.parse(Files.readString(file)).toString();
        assertThat(all).as(file.toString()).doesNotContain("**").doesNotContain("](");
      }
    }
  }
}
