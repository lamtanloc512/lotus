# Contributing to Lotus and Lotuspad

> Vietnamese reader copy: [CONTRIBUTING.vi.md](CONTRIBUTING.vi.md).

Thank you for helping. Bug reports, ideas, documentation and code are all welcome.

## Reporting a bug

Open an issue with:

- what you did, what you expected, and what happened;
- your platform (macOS, Windows or Linux, and the CPU), and the Lotuspad version or commit;
- Lotuspad's log if it failed to start: `~/Library/Logs/Lotuspad.log` on macOS,
  `~/.local/state/lotuspad/lotuspad.log` for the AppImage, or the terminal you started it from.

## Building and testing

You need JDK 25 and Maven 3.9. On Linux, Skia also needs `libegl1`.

```bash
mvn -q verify
```

This runs every unit, property and headless UI test. The tests that start real language servers are skipped when
those servers are missing, or always with `-Dlotus.skipRealServers=true`. Run one module's tests with `-pl`:

```bash
mvn -q -pl lotus-core -am verify
```

A change to what is drawn is not done until you have looked at it. Render pictures headlessly (see the
[framework tour](docs/guide/framework.md)) or run Lotuspad (see the [README](README.md#install)), and look at the
result.

## How the code is written

The rules live in [`CLAUDE.md`](CLAUDE.md) and in the design skills under [`.claude/skills`](.claude/skills). In
short:

1. **Java 25, no preview features.** Every Maven module is a JPMS module.
2. **Functional core, OOP shell.** `update`, `view`, layout and diff are pure functions over immutable records and
   sealed types. Native resources and the event loop are objects that close. Effects are `Cmd` values.
3. **Every law has a property test** (jqwik), and core code does not merge without tests. Prefer a headless test
   (`Headless`) that types and clicks over one that calls private methods.
4. **Choose the paradigm first.** A new type, module or API starts with the `paradigm-choice` skill. Then follow
   the skill for the task (`ui-architecture`, `java-api-design`, `java-types-generics`, `java-errors-concurrency`,
   `fp-in-java`, `fp-algebraic-design`, `performance`), and run its checklist when you review.
5. **Bilingual docs.** `README.md`, `CLAUDE.md`, `CONTRIBUTING.md`, `SKILL.md` files and `docs/**/*.md` are in
   English, and each has a Vietnamese copy beside it (`*.vi.md`). Change both in the same commit. If you cannot
   write Vietnamese, say so in the pull request, and a maintainer will add the copy.

## Sending a change

1. Fork the repository and branch from the newest `main`.
2. Keep each pull request to one subject, with tests and docs in the same change.
3. Run `mvn -q spotless:apply` (Java is formatted with google-java-format 2.0.0) and `mvn -q verify` before you push.
4. Describe what changed and why. Include screenshots for anything you can see.

By sending a contribution, you agree that it is licensed under the [Apache License 2.0](LICENSE), like the rest of
the project.

## Releasing

A maintainer pushes a tag `vX.Y.Z` (with a suffix, such as `v0.2.0-rc.1`, for a pre-release); the
[release workflow](.github/workflows/release.yml) runs the tests, builds every package, signs and notarizes the macOS
apps, and publishes the release. Before the tag, every version number is one above the last release's: the root
`pom.xml` and every module's, `build-app.sh`, `app-image.sh`, `Lotuspad.iss` and the README files of the packages.

The macOS apps are signed in the `sign-macos` job only, the one job that reads the signing secrets. They live in a
GitHub environment named `release` (Settings › Environments), which should allow only `v*` tags and `main`:

| Secret | What it holds |
|---|---|
| `MACOS_CERTIFICATE_P12` | the "Developer ID Application" certificate with its private key, exported from Keychain Access as a `.p12`, then base64-encoded (`base64 -i cert.p12 \| pbcopy`) |
| `MACOS_CERTIFICATE_PASSWORD` | the password given when exporting the `.p12` |
| `NOTARY_API_KEY_P8` | an App Store Connect API key (Users and Access › Integrations › Team Keys, role Developer), the `.p8` file as it is or base64-encoded |
| `NOTARY_API_KEY_ID` | that key's ID |
| `NOTARY_API_ISSUER_ID` | the issuer ID shown above the keys |

The job signs only with a Developer ID of team `MQT3MB6VWY`. It signs the app inside out with the hardened runtime
(`sign-app.sh`, the native libraries inside the jars too, then the AOT cache made again since the jars changed), sends
it to Apple's notary service, staples the ticket and checks it with `spctl`. Without the secrets the macOS apps are
released unsigned, with a warning on the run.

GitHub's arm64 Macs are often too busy to take a job: a job that waits for one is cancelled after 15 minutes ("not
acquired by Runner of type hosted"). So the macOS arm64 build and signing run on the runner the repository variable
`MACOS_ARM64_RUNNER` names (Settings › Secrets and variables › Actions › Variables), a maintainer's Mac registered as a
self-hosted runner with that label; without the variable they run on GitHub's `macos-15`. To set one up on an Apple
Silicon Mac with Xcode's command line tools, Maven and Rust:

```bash
mkdir ~/actions-runner && cd ~/actions-runner
curl -sSfL -o runner.tar.gz https://github.com/actions/runner/releases/download/v<version>/actions-runner-osx-arm64-<version>.tar.gz
tar xzf runner.tar.gz
./config.sh --url https://github.com/<owner>/lotus-ui --token "$(gh api -X POST repos/<owner>/lotus-ui/actions/runners/registration-token -q .token)" \
  --name "$(hostname -s)" --labels lotus-mac-arm64 --unattended
echo "MAVEN_OPTS=-Dmaven.repo.local=$HOME/actions-runner/_m2" >> .env  # the runner's own Maven repository
./svc.sh install && ./svc.sh start                                        # a launch agent, in the logged-in session
gh variable set MACOS_ARM64_RUNNER --body lotus-mac-arm64
```

Run `config.sh` from a shell whose `PATH` finds `mvn` and `cargo`: the runner keeps that `PATH` (`.path`). The Mac must
be on and logged in while a release builds, since the build launches the app once to make its AOT cache. A self-hosted
runner on a public repository runs whatever a workflow sends it, so only `release.yml` names it (a tag pushed by a
maintainer, or a run by hand), and runs from forks wait for a maintainer's approval (Settings › Actions › General: "Require
approval for all outside collaborators"). The jobs leave the Mac as they found it: no GitHub cache of `~/.m2`, its own Maven
repository, and the user's keychain list put back after signing.
