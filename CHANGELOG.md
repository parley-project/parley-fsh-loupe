# Changelog

## fsh-loupe 1.1.0 (unreleased)

### Changed (2026-12-02: one debugging engine)

- The adapter's stops, steps, breakpoint conditions and hit counts are parley-fsh-debug's `DebugSession`, the engine
  Studio and fshdb use, instead of its own copy (new dependency: `parley-fsh-debug`). The Loupe breakpoints, their
  ids, statuses and log messages stay the adapter's; `DebugSession` evaluates their conditions and counts their hits.
- Step Over is by line, as in Studio and fshdb: the rest of the line's statements run, and the script stops at the first
  statement on another line (Step Into still stops at each statement).

### Changed (2026-12-01: inherits parley-parent)

- The pom inherits parley-parent (the groupId stays `us.bringardner`), so the license, developer, scm and the
  `snapshots` and `release` profiles come from the parent, and the jar records its commit, project version and build
  time in `META-INF/parley/build-info/parley-fsh-loupe.properties`.
- The jar's `Automatic-Module-Name` is `us.bringardner.parley.fsh.loupe` (it was `(none)`), the name the parent requires.

Built on fsh 1.1.0.

- Maven coordinates: `us.bringardner:fsh-loupe` → `us.bringardner:parley-fsh-loupe`, built on
  `us.bringardner:parley-fsh`.

### Added

- `FshAdapterMain --listen address:port` listens on that address of this machine (`0.0.0.0` or `*`
  for every address; an IPv6 address in brackets), so a debugger on another machine can connect:
  remote debugging. `--listen port` is still this machine only. A connection from elsewhere has no
  login and no encryption, and the adapter says so on standard error when it starts.
- Attach: with fsh-loupe on fsh's class path, `fsh --wait-for-debugger [address:]port script` waits
  there for a debugger, which sends `attach` (`FshDebuggerProvider`, fsh's `DebuggerProvider`). The
  script runs in the shell that was started, with its own input and output; when the debugger
  goes it runs on without one.
- The port `--listen` opens, and the port a script waits on, take a DAP debugger as well as a Loupe
  one: which it is is told from the debugger's first message (`DebuggerConnection`), and a DAP
  debugger is answered through parley-loupe's bridge in front of the same adapter.
- `fsh/source` (not part of Loupe): the text of a script where the adapter runs, for a debugger on
  another machine.
- A script launched over a connection is ended when the connection closes (it used to run on
  with nobody to see it).
- The launch argument `env`: environment variables (names and values) the script runs with,
  exported, over the adapter's own. fsh-ide gives it the environment a terminal's login shell has.
- As `fsh script` does, the script runs the file `FSH_ENV` names first (before the debugger is
  on, so it doesn't stop in that file).

### Fixed

- Paging frames and variables: a negative `start` or `count` is refused with `INVALID_PARAMS`, and a
  huge `count` (`start + count` past an int) gives the rest of the list; both used to throw an
  internal error.

## fsh-loupe 1.0.0 (2026-10-21)

First release: a Loupe debugging adapter for fsh, built on fsh 1.0.0 and parley-loupe 1.0.0.

- Runs a script (a path on any parley-files file system, or its text) under fsh's `DebugContext`
  and answers Loupe requests on standard input and output, or on a socket (`--listen`).
- Breakpoints with conditions, hit counts and log messages; step over, in and out; pause; the
  entry stop; terminate.
- The call stack (functions and sourced files), variables, positional arguments and the
  environment, arrays and associative arrays; evaluate, setVariable and completions.
- Through parley-loupe's DAP bridge, any editor that speaks the Debug Adapter Protocol can use it.

### Requirements

- Java 11 or later.
