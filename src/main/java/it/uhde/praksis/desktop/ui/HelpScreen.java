// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import it.uhde.praksis.desktop.link.Link;
import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import java.util.List;
import java.util.Set;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

/**
 * The documentation that ships with the daemon. The pages are asked for by topic, so they always
 * describe the daemon that is running. A link to another page opens it here; a link to a web
 * address is opened only after the person confirms, as links in mail are.
 */
final class HelpScreen extends Screen {
  final ListView<Response.HelpTopics.Topic> topics = new ListView<>();
  final VBox page = new VBox(8);
  private final ObservableList<Response.HelpTopics.Topic> items =
      FXCollections.observableArrayList();
  private final ScrollPane scroll = new ScrollPane(page);
  private String current;
  private boolean selecting;

  HelpScreen(Link link) {
    super(link);
  }

  @Override
  String title() {
    return "Help";
  }

  @Override
  Set<String> topics() {
    return Set.of();
  }

  @Override
  Node content() {
    topics.setItems(items);
    topics.setCellFactory(
        v ->
            new javafx.scene.control.ListCell<>() {
              @Override
              protected void updateItem(Response.HelpTopics.Topic t, boolean empty) {
                super.updateItem(t, empty);
                setText(empty || t == null ? null : t.title());
              }
            });
    topics
        .getSelectionModel()
        .selectedItemProperty()
        .addListener(
            (o, was, now) -> {
              if (now != null && !selecting) {
                open(now.name());
              }
            });
    page.setPadding(new Insets(12));
    scroll.setFitToWidth(true);
    SplitPane split = new SplitPane(topics, scroll);
    split.setDividerPositions(0.22);
    return framed(split);
  }

  @Override
  void refresh() {
    ask(
        new Request.Help(null),
        Response.HelpTopics.class,
        t -> {
          items.setAll(t.topics());
          if (current == null && !t.topics().isEmpty()) {
            open(t.topics().get(0).name());
          }
        });
  }

  /** Shows a page. */
  void open(String topic) {
    ask(
        new Request.Help(topic),
        Response.HelpPage.class,
        p -> {
          current = p.topic();
          selecting = true;
          items.stream()
              .filter(t -> t.name().equals(p.topic()))
              .findFirst()
              .ifPresent(t -> topics.getSelectionModel().select(t));
          selecting = false;
          clear();
          show(p);
          scroll.setVvalue(0);
        });
  }

  /** The topic being shown, for tests. */
  String current() {
    return current;
  }

  private void show(Response.HelpPage p) {
    page.getChildren().setAll(render(Markdown.parse(p.text()), p.topic()));
  }

  List<Node> render(List<Markdown.Block> blocks, String topic) {
    return blocks.stream().map(b -> render(b, topic)).toList();
  }

  private Node render(Markdown.Block block, String topic) {
    return switch (block) {
      case Markdown.Block.Heading h -> {
        TextFlow flow = flow(h.text(), topic, FontWeight.BOLD, size(h.level()));
        if (h.level() <= 2) {
          VBox.setMargin(flow, new Insets(8, 0, 0, 0));
        }
        yield flow;
      }
      case Markdown.Block.Paragraph p -> flow(p.text(), topic, FontWeight.NORMAL, 13);
      case Markdown.Block.Quote q -> {
        TextFlow flow = flow(q.text(), topic, FontWeight.NORMAL, 13);
        HBox box = new HBox(8, bar(), flow);
        HBox.setHgrow(flow, Priority.ALWAYS);
        yield box;
      }
      case Markdown.Block.Items list -> {
        VBox box = new VBox(3);
        int n = 1;
        for (List<Markdown.Span> item : list.items()) {
          Label mark = new Label(list.numbered() ? (n++) + "." : "•");
          mark.setMinWidth(22);
          TextFlow flow = flow(item, topic, FontWeight.NORMAL, 13);
          HBox row = new HBox(4, mark, flow);
          HBox.setHgrow(flow, Priority.ALWAYS);
          box.getChildren().add(row);
        }
        box.setPadding(new Insets(0, 0, 0, 10));
        yield box;
      }
      case Markdown.Block.CodeBlock c -> {
        Label code = new Label(c.text());
        code.setWrapText(false);
        code.setPadding(new Insets(6, 8, 6, 8));
        code.setMaxWidth(Double.MAX_VALUE);
        code.setStyle(
            "-fx-font-family: monospace; -fx-font-size: 12; -fx-background-color: #f2f2f2;");
        yield new ScrollPane(code) {
          {
            setFitToHeight(true);
            setVbarPolicy(ScrollBarPolicy.NEVER);
            setPrefViewportHeight(code.getText().lines().count() * 17 + 30);
            setMinHeight(Region.USE_PREF_SIZE);
          }
        };
      }
      case Markdown.Block.Table t -> {
        GridPane grid = new GridPane();
        grid.setHgap(18);
        grid.setVgap(4);
        for (int c = 0; c < t.header().size(); c++) {
          grid.add(flow(t.header().get(c), topic, FontWeight.BOLD, 13), c, 0);
        }
        int r = 1;
        for (List<List<Markdown.Span>> row : t.rows()) {
          for (int c = 0; c < row.size(); c++) {
            grid.add(flow(row.get(c), topic, FontWeight.NORMAL, 13), c, r);
          }
          r++;
        }
        ScrollPane wrap = new ScrollPane(grid);
        wrap.setFitToHeight(true);
        wrap.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        wrap.setMinHeight(Region.USE_PREF_SIZE);
        yield wrap;
      }
    };
  }

  private static Region bar() {
    Region bar = new Region();
    bar.setMinWidth(3);
    bar.setMaxWidth(3);
    bar.setStyle("-fx-background-color: #b8b8b8;");
    return bar;
  }

  private static double size(int level) {
    return switch (level) {
      case 1 -> 24;
      case 2 -> 18;
      case 3 -> 15;
      default -> 13;
    };
  }

  private TextFlow flow(List<Markdown.Span> spans, String topic, FontWeight weight, double size) {
    TextFlow flow = new TextFlow();
    for (Markdown.Span span : spans) {
      switch (span) {
        case Markdown.Span.Text t -> flow.getChildren().add(text(t.text(), weight, size, false));
        case Markdown.Span.Bold t ->
            flow.getChildren().add(text(t.text(), FontWeight.BOLD, size, false));
        case Markdown.Span.Code t -> flow.getChildren().add(text(t.text(), weight, size, true));
        case Markdown.Span.Link l -> {
          Hyperlink link = new Hyperlink(l.text());
          link.setStyle("-fx-font-size: " + size + "; -fx-padding: 0;");
          link.setOnAction(e -> follow(l.target(), topic));
          flow.getChildren().add(link);
        }
      }
    }
    return flow;
  }

  private static Text text(String text, FontWeight weight, double size, boolean mono) {
    Text t = new Text(text);
    t.setFont(
        mono
            ? Font.font("monospace", weight, size - 1)
            : Font.font(Font.getDefault().getFamily(), weight, size));
    return t;
  }

  /** A link inside a page: another page opens here, a web address after the person confirms. */
  void follow(String target, String from) {
    if (Links.allowed(target)) {
      Links.open(target);
      return;
    }
    if (target.startsWith("#") || target.contains(":")) {
      return;
    }
    String path = target.contains("#") ? target.substring(0, target.indexOf('#')) : target;
    if (!path.endsWith(".md")) {
      return;
    }
    String base = from.contains("/") ? from.substring(0, from.lastIndexOf('/') + 1) : "";
    String resolved = java.net.URI.create("/" + base + path).normalize().getPath().substring(1);
    open(resolved.substring(0, resolved.length() - 3));
  }
}
