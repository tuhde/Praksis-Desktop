# Praksis Desktop

The JavaFX frontend of [Praksis](https://github.com/tuhde/Praksis). It is a client of the daemon's
local API and shows what the daemon describes; it holds no rules and no credentials and does
nothing the daemon does not offer.

Status: early. The window shows the state of the connection to the daemon, the overview of the
daemon, and a banner (and, on Linux, a desktop notification through `notify-send`) when a request
for a permission waits. The screens of the engine, commands and views come next.

## Build

The protocol of the core must be installed first, as long as it is not published:

```
cd ../Praksis && ./mvnw install -DskipTests -DskipITs
cd ../Praksis-Desktop && ./mvnw verify
```

`verify` builds the runtime image (Java, JavaFX and the program, about 70 MB) in
`target/praksis-desktop` and runs the tests, among them a start of the image against a fake daemon.
Java 25 is needed to build.

## Run

```
target/praksis-desktop/bin/praksis-desktop [--home <dir>]
target/praksis-desktop/bin/praksis-desktop --check      # asks the daemon once, prints, exits
target/praksis-desktop/bin/praksis-desktop --version
```

The home directory is `--home`, else `$PRAKSIS_HOME`, else `~/.praksis`; the daemon's socket is
`<home>/praksis.sock`. The window connects by itself, and again when the daemon is restarted. A
daemon that speaks another protocol version is reported and not used.

From the sources, without building the image:

```
./mvnw javafx:run [-Djavafx.args="--home <dir>"]
./mvnw javafx:run@debug     # waits for a debugger on localhost:8000
```

`--check` exits with 0 if a daemon answers and speaks this program's protocol, 3 if none answers and
4 if it speaks another protocol.

## Versions

Below 1.0.0 until the first release of Praksis: a minor step may break anything.

## License

Apache License 2.0, see [LICENSE](LICENSE). Every source file carries an SPDX header.
