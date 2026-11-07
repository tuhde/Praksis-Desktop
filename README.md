# Praksis Desktop

The JavaFX frontend of [Praksis](https://github.com/tuhde/Praksis). It is a client of the daemon's
local API and shows what the daemon describes; it holds no rules and no credentials and does
nothing the daemon does not offer.

Status: early. The window shows the state of the connection to the daemon, a banner (and, on Linux,
a desktop notification through `notify-send`) when a request for a permission waits, and the
screens of the engine as tabs:

| Tab | What it does |
|---|---|
| Overview | the daemon: process, start, ruleset, modules, events and requests waiting |
| Requests | allow once, allow always (replay or discard what the rule missed) or deny a request; replay or discard missed events |
| Ruleset | every rule with its layer, owner, who wrote it and why; the layers, checked for newer commits and moved; the checks on the ruleset |
| Shadow | rules on trial with what they would have done; promote or start the trial again |
| Grants | the grants and credential bindings; revoke a grant |
| Log | the run log and the audit log |
| Commands | the commands of the rules (a rule that only a person starts), each with a form made from its typed parameters; shows what the daemon did |
| Views | screens that the layers describe and the daemon fills with data: text, tables, lists, details, buttons, forms, rows and columns; a click on a row sets the state of the view, a button starts a command |
| Proposals | branches that an AI proposes: commits, checks, tier and replay; approve the commit you looked at, or reject |

A view for a newer UI schema than the program understands is listed as such and not asked for; a
part of a type it does not know is shown as unknown while the rest of the view works.

## Build

The protocol of the core must be installed first, as long as it is not published:

```
cd ../Praksis && ./mvnw install -DskipTests -DskipITs
cd ../Praksis-Desktop && ./mvnw verify
```

`verify` builds the runtime image (Java, JavaFX and the program, about 70 MB) in
`target/praksis-desktop` and runs the tests, among them a start of the image against a fake daemon
and the screens with real JavaFX controls. The tests that open windows run on a virtual display
(`xvfb-run`, if it is installed), never on yours; without it they are skipped. Java 25 is needed to
build.

The end-to-end tests (`EndToEndIT`) start the real daemon of the core in a home of their own and
use the real window: a request for a permission is answered, a command is started from its form,
and a view of a layer shows the mail of the Maildir module and files it. They need the runtime image
of the core next to this repository (`../Praksis/praksis-dist/target/praksis`, built by
`./mvnw install` there; `-Dpraksis.core.image=<dir>` says where else) and are skipped without it.

## Run

```
target/praksis-desktop/bin/praksis-desktop [--home <dir>]
target/praksis-desktop/bin/praksis-desktop --check      # asks the daemon once, prints, exits
target/praksis-desktop/bin/praksis-desktop --version
```

The home directory is `--home`, else `$PRAKSIS_HOME`, else `~/.praksis`; the daemon's socket is
`<home>/praksis.sock`. The window connects by itself, and again when the daemon is restarted. A
daemon that speaks another protocol version is reported and not used.

Several identities (one daemon per role of yours): list them in
`~/.config/praksis-desktop/identities.toml` (`[[identity]]` with `name`, and optionally `home` and
`colour`). Without `--home` the program then shows a list to pick from, or opens one at once with
`--identity <name>`; each identity gets its own window, colour and connection. See the page "Other
daemons" of the core documentation.

From the sources, without building the image:

```
./mvnw javafx:run [-Djavafx.args="--home <dir>"]
./mvnw javafx:run@debug     # waits for a debugger on localhost:8000
```

`--tab <n>` opens the n-th tab first (0 is the overview), e.g. for screenshots.

`--check` exits with 0 if a daemon answers and speaks this program's protocol, 3 if none answers and
4 if it speaks another protocol.

## The Claude tab

With a file `~/.config/praksis-desktop/claude.toml` (or `claude-<identity>.toml` for one identity)
the window has a tab **Claude**: a conversation with a model that works with Praksis through the MCP
server, and has no rights of its own. The file is the `shell.toml` of the
[Claude Shell](https://github.com/tuhde/Praksis-Shell) (the model, the MCP server with the address
of the web door and the name of the variable that holds the token, the limits) plus one line only
this program reads, `engine = "/path/praksis-shell-engine.jar"`; without it the newest
`praksis-shell-engine` that `./mvnw install` put into `~/.m2` is used. Without the file there is no
tab, and no model code is loaded.

The engine is a jar of its own, loaded in a class loader of its own when the tab is first chosen;
only the small `praksis-shell-api` is a dependency of this program. The tab shows the model's text as
it arrives (as plain text, never markup), a line for each tool call and its result, and the tokens
of the session. A tool that may change something asks you in a dialog that names the call and the
identity. A model in the cloud gets nothing until you press **Allow for this session**. The token and
the API key come from the environment of the program, never from the file. See the page "Talking to
Claude in the terminal" of the core documentation for the file.

Not in the first version: links from a remark of Claude to the tabs where you decide (Approvals,
Agent), which stay the place for every approval.

## Menu entry (Linux)

```
target/praksis-desktop/bin/praksis-desktop --install-desktop-entry     # into ~/.local/share
target/praksis-desktop/bin/praksis-desktop --uninstall-desktop-entry
```

writes a `.desktop` file and an icon into `$XDG_DATA_HOME` (else `~/.local/share`), so that Praksis
shows up in the menu of the desktop; the entry starts the image it was installed from. Nothing
outside that directory is touched. `--data-home <dir>` chooses another directory.

## Versions

Below 1.0.0 until the first release of Praksis: a minor step may break anything.

## License

Apache License 2.0, see [LICENSE](LICENSE). Every source file carries an SPDX header.

## Tests with a robot, and the demonstration

`MailRobotIT` uses [TestFX](https://github.com/TestFX/TestFX) (with JUnit 6, through `testfx-junit5`): every step is a click, a key or a drag of a robot on the real window, with the real daemon of the core and GreenMail as mail server. In the build it runs on a virtual display. To watch it on your own screen, slowly:

```sh
./mvnw verify -Pvisible -Dit.test=MailRobotIT
```

The robot moves your mouse while it runs, so leave it alone. Tests that use a robot list `RobotSupport` before `ApplicationExtension`; it hides the windows that other tests left open.
