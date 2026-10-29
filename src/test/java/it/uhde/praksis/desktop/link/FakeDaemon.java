// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.link;

import it.uhde.praksis.protocol.Request;
import it.uhde.praksis.protocol.Response;
import it.uhde.praksis.protocol.Wire;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** A daemon that answers the requests of the link, for tests. */
public final class FakeDaemon implements AutoCloseable {
  private final Path socket;
  private final int protocol;
  private ServerSocketChannel server;
  private final Set<SocketChannel> connections = ConcurrentHashMap.newKeySet();
  private final Object lock = new Object();
  private long counter = 1;
  private final Map<String, Long> last = new ConcurrentHashMap<>();
  private volatile List<Response.ApprovalList.Item> approvals = List.of();
  private volatile boolean stopped;
  private final List<String> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
  private final List<Request> received = new java.util.concurrent.CopyOnWriteArrayList<>();
  private volatile java.util.function.Function<Request, Response> handler = r -> null;

  public FakeDaemon(Path socket, int protocol) {
    this.socket = socket;
    this.protocol = protocol;
  }

  public FakeDaemon(Path socket) {
    this(socket, Wire.PROTOCOL_VERSION);
  }

  public static Path socketIn(Path dir) {
    return dir.resolve("praksis.sock");
  }

  public void start() throws IOException {
    Files.deleteIfExists(socket);
    server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
    server.bind(UnixDomainSocketAddress.of(socket));
    Thread.ofPlatform()
        .daemon()
        .start(
            () -> {
              while (true) {
                try {
                  SocketChannel c = server.accept();
                  connections.add(c);
                  Thread.ofVirtual().start(() -> serve(c));
                } catch (IOException e) {
                  return;
                }
              }
            });
  }

  /** Reports a change of these topics to everyone who waits. */
  public void changed(String... topics) {
    synchronized (lock) {
      counter++;
      for (String t : topics) {
        last.put(t, counter);
      }
      lock.notifyAll();
    }
  }

  public void approvals(List<Response.ApprovalList.Item> items) {
    approvals = items;
  }

  private void serve(SocketChannel channel) {
    try (channel) {
      InputStream in = Channels.newInputStream(channel);
      OutputStream out = Channels.newOutputStream(channel);
      String line;
      while ((line = Wire.readLine(in)) != null) {
        Response answer = answer(Wire.decodeRequest(line));
        out.write((Wire.encode(answer) + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
      }
    } catch (IOException | InterruptedException e) {
      // the peer left, or the daemon was stopped
    } finally {
      connections.remove(channel);
    }
  }

  /** Answers requests itself where the function gives an answer (null means: use the default). */
  public void handler(java.util.function.Function<Request, Response> handler) {
    this.handler = handler;
  }

  /** The requests that came in, in order. */
  public List<Request> received() {
    return received;
  }

  /** The kinds of request that came in, in order. */
  public List<String> requests() {
    return requests;
  }

  private Response answer(Request request) throws InterruptedException {
    requests.add(request.getClass().getSimpleName());
    received.add(request);
    Response custom = handler.apply(request);
    if (custom != null) {
      return custom;
    }
    return switch (request) {
      case Request.Status s ->
          new Response.StatusReport(
              42, "2026-01-01T00:00:00Z", "mail", 3, List.of("maildir"), 2, protocol);
      case Request.Changes c -> changes(c.since(), c.waitMillis());
      case Request.Approvals a -> new Response.ApprovalList(approvals, Map.of(), Map.of());
      default -> new Response.Error("not in this fake: " + request);
    };
  }

  private Response changes(long since, int waitMillis) throws InterruptedException {
    List<String> all = List.of("events", "log", "approvals", "shadow", "audit");
    synchronized (lock) {
      if (since <= 0) {
        return new Response.ChangeList(counter, all);
      }
      long end = System.nanoTime() + waitMillis * 1_000_000L;
      List<String> changed = changedSince(since, all);
      while (changed.isEmpty() && !stopped) {
        long left = end - System.nanoTime();
        if (left <= 0) {
          break;
        }
        lock.wait(Math.max(1, left / 1_000_000L));
        changed = changedSince(since, all);
      }
      return new Response.ChangeList(counter, changed);
    }
  }

  private List<String> changedSince(long since, List<String> all) {
    List<String> out = new ArrayList<>();
    for (String t : all) {
      if (last.getOrDefault(t, 0L) > since) {
        out.add(t);
      }
    }
    return out;
  }

  /** Stops answering and drops every connection, as a daemon that is stopped does. */
  public void stop() {
    stopped = true;
    synchronized (lock) {
      lock.notifyAll();
    }
    try {
      if (server != null) {
        server.close();
      }
      for (SocketChannel c : connections) {
        c.close();
      }
      Files.deleteIfExists(socket);
    } catch (IOException e) {
      // nothing more to do
    }
  }

  @Override
  public void close() {
    stop();
  }
}
