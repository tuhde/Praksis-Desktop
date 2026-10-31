// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The part of Markdown that the documentation uses: headings, paragraphs, bullet and numbered
 * lists, tables, block quotes, indented and fenced code, and in the text bold, inline code and
 * links. Anything else is shown as the text it is. HTML comments are dropped. No HTML is ever
 * interpreted, and nothing here loads anything.
 */
final class Markdown {
  private Markdown() {}

  /** A piece of text in a line. */
  sealed interface Span {
    record Text(String text) implements Span {}

    record Bold(String text) implements Span {}

    record Code(String text) implements Span {}

    record Link(String text, String target) implements Span {}
  }

  /** A block of a page. */
  sealed interface Block {
    record Heading(int level, List<Span> text) implements Block {}

    record Paragraph(List<Span> text) implements Block {}

    record Quote(List<Span> text) implements Block {}

    /** The items of a list; {@code numbered} says whether they are numbered. */
    record Items(boolean numbered, List<List<Span>> items) implements Block {}

    record CodeBlock(String text) implements Block {}

    record Table(List<List<Span>> header, List<List<List<Span>>> rows) implements Block {}
  }

  private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.*?)\\s*#*$");
  private static final Pattern BULLET = Pattern.compile("^[-*]\\s+(.*)$");
  private static final Pattern NUMBER = Pattern.compile("^\\d+[.)]\\s+(.*)$");
  private static final Pattern RULER =
      Pattern.compile("^\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)*\\|?$");
  private static final Pattern INLINE =
      Pattern.compile("`([^`]+)`|\\*\\*([^*]+)\\*\\*|\\[([^\\]]+)\\]\\(([^)\\s]+)\\)");

  /** Reads a page. */
  static List<Block> parse(String page) {
    List<String> lines = List.of(page.replace("\r", "").split("\n", -1));
    List<Block> blocks = new ArrayList<>();
    int i = 0;
    while (i < lines.size()) {
      String line = lines.get(i);
      String trimmed = line.strip();
      if (trimmed.isEmpty()) {
        i++;
      } else if (trimmed.startsWith("<!--")) {
        while (i < lines.size() && !lines.get(i).contains("-->")) {
          i++;
        }
        i++;
      } else if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
        String fence = trimmed.substring(0, 3);
        StringBuilder code = new StringBuilder();
        i++;
        while (i < lines.size() && !lines.get(i).strip().startsWith(fence)) {
          code.append(lines.get(i)).append('\n');
          i++;
        }
        i++;
        blocks.add(new Block.CodeBlock(strip(code)));
      } else if (line.startsWith("    ") || line.startsWith("\t")) {
        StringBuilder code = new StringBuilder();
        while (i < lines.size()
            && (lines.get(i).startsWith("    ")
                || lines.get(i).startsWith("\t")
                || lines.get(i).isBlank())) {
          String l = lines.get(i);
          code.append(l.startsWith("\t") ? l.substring(1) : l.isBlank() ? "" : l.substring(4))
              .append('\n');
          i++;
        }
        blocks.add(new Block.CodeBlock(strip(code)));
      } else if (HEADING.matcher(trimmed).matches()) {
        Matcher m = HEADING.matcher(trimmed);
        m.matches();
        blocks.add(new Block.Heading(m.group(1).length(), spans(m.group(2))));
        i++;
      } else if (trimmed.startsWith(">")) {
        StringBuilder text = new StringBuilder();
        while (i < lines.size() && lines.get(i).strip().startsWith(">")) {
          text.append(lines.get(i).strip().substring(1).strip()).append(' ');
          i++;
        }
        blocks.add(new Block.Quote(spans(text.toString().strip())));
      } else if (BULLET.matcher(trimmed).matches() || NUMBER.matcher(trimmed).matches()) {
        boolean numbered = NUMBER.matcher(trimmed).matches();
        List<List<Span>> items = new ArrayList<>();
        StringBuilder current = null;
        while (i < lines.size() && !lines.get(i).isBlank()) {
          String l = lines.get(i);
          Matcher b = BULLET.matcher(l.strip());
          Matcher n = NUMBER.matcher(l.strip());
          boolean starts = !l.startsWith(" ") && (b.matches() || n.matches());
          if (starts) {
            if (current != null) {
              items.add(spans(current.toString()));
            }
            current = new StringBuilder((b.matches() ? b : n).group(1));
          } else if (l.startsWith(" ") && current != null) {
            current.append(' ').append(l.strip());
          } else {
            break;
          }
          i++;
        }
        if (current != null) {
          items.add(spans(current.toString()));
        }
        blocks.add(new Block.Items(numbered, items));
      } else if (trimmed.startsWith("|")
          && i + 1 < lines.size()
          && RULER.matcher(lines.get(i + 1).strip()).matches()) {
        List<List<Span>> header = cells(trimmed);
        i += 2;
        List<List<List<Span>>> rows = new ArrayList<>();
        while (i < lines.size() && lines.get(i).strip().startsWith("|")) {
          rows.add(cells(lines.get(i).strip()));
          i++;
        }
        blocks.add(new Block.Table(header, rows));
      } else {
        StringBuilder text = new StringBuilder();
        while (i < lines.size() && !lines.get(i).isBlank() && !startsBlock(lines.get(i))) {
          text.append(lines.get(i).strip()).append(' ');
          i++;
        }
        if (text.length() == 0) {
          text.append(line.strip());
          i++;
        }
        blocks.add(new Block.Paragraph(spans(text.toString().strip())));
      }
    }
    return blocks;
  }

  private static boolean startsBlock(String line) {
    String t = line.strip();
    return HEADING.matcher(t).matches()
        || BULLET.matcher(t).matches() && !line.startsWith(" ")
        || t.startsWith(">")
        || t.startsWith("```")
        || t.startsWith("~~~")
        || t.startsWith("<!--");
  }

  private static String strip(StringBuilder code) {
    return code.toString().stripTrailing();
  }

  private static List<List<Span>> cells(String row) {
    String inner = row.strip();
    if (inner.startsWith("|")) {
      inner = inner.substring(1);
    }
    if (inner.endsWith("|")) {
      inner = inner.substring(0, inner.length() - 1);
    }
    List<List<Span>> cells = new ArrayList<>();
    for (String cell : inner.split("(?<!\\\\)\\|", -1)) {
      cells.add(spans(cell.strip().replace("\\|", "|")));
    }
    return cells;
  }

  /** The spans of a line of text. */
  static List<Span> spans(String text) {
    List<Span> spans = new ArrayList<>();
    Matcher m = INLINE.matcher(text);
    int at = 0;
    while (m.find()) {
      if (m.start() > at) {
        spans.add(new Span.Text(text.substring(at, m.start())));
      }
      if (m.group(1) != null) {
        spans.add(new Span.Code(m.group(1)));
      } else if (m.group(2) != null) {
        spans.add(new Span.Bold(m.group(2)));
      } else {
        spans.add(new Span.Link(m.group(3), m.group(4)));
      }
      at = m.end();
    }
    if (at < text.length()) {
      spans.add(new Span.Text(text.substring(at)));
    }
    return spans;
  }

  /** The plain text of spans, for tests and titles. */
  static String plain(List<Span> spans) {
    StringBuilder b = new StringBuilder();
    for (Span s : spans) {
      b.append(
          switch (s) {
            case Span.Text t -> t.text();
            case Span.Bold t -> t.text();
            case Span.Code t -> t.text();
            case Span.Link t -> t.text();
          });
    }
    return b.toString();
  }
}
